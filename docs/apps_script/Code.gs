/**
 * Ack / BOS — Private Google Apps Script Drive Middleware
 *
 * Security & Storage Model:
 * 1. Deploy as Web App -> Execute as: "Me" (Drive Owner) | Who has access: "Anyone".
 * 2. Set Script Property: BOS_APP_SECRET = <strong random 32+ char hex/base64 secret>.
 * 3. Optional Script Property: ACK_ROOT_FOLDER_NAME = "Ack" (defaults to "Ack").
 * 4. Requests without valid HMAC-SHA256 signature + fresh timestamp + unused nonce are rejected.
 * 5. Uploaded ACK PDFs and Docket images are stored strictly private under:
 *      My Drive / Ack / <SEGMENT> / <FY> / INV   (when invoiceNumber / primaryDocType=INV)
 *      My Drive / Ack / <SEGMENT> / <FY> / DC    (when only challanNumber exists)
 *      My Drive / Ack / <SEGMENT> / <FY> / DOCKETS
 *    Shared ONLY via authenticated `downloadFile` bytes through this script (no public Drive links).
 * 6. State snapshots are serialized via LockService into:
 *      My Drive / Ack / _bos_state / master_store.json
 *      My Drive / Ack / _bos_state / users / <phone>.json
 */

const PROP_SECRET = 'BOS_APP_SECRET';
const PROP_ROOT_NAME = 'ACK_ROOT_FOLDER_NAME';
const DEFAULT_ROOT_NAME = 'Ack';
const STATE_DIR_NAME = '_bos_state';
const USERS_DIR_NAME = 'users';
const MASTER_FILE_NAME = 'master_store.json';
const MAX_CLOCK_SKEW_MS = 5 * 60 * 1000;
const TOKEN_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const MAX_NONCE_TTL_SEC = 600;

function doGet(e) {
  return jsonOut({ ok: true, service: 'ack-bos-drive-sync', status: 'ready' });
}

function doPost(e) {
  try {
    if (!e || !e.postData || !e.postData.contents) {
      return jsonOut({ ok: false, error: 'Empty request body' });
    }
    const req = JSON.parse(e.postData.contents);
    const authError = verifyHmacEnvelope_(req);
    if (authError) {
      return jsonOut({ ok: false, error: authError });
    }

    const action = String(req.action || '').trim();
    if (action === 'ping') {
      return handlePing_();
    }
    if (action === 'login') {
      return handleLogin_(req);
    }

    const tokenUser = verifySessionToken_(req.sessionToken);
    if (!tokenUser) {
      return jsonOut({ ok: false, error: 'Unauthorized: invalid or expired sessionToken' });
    }

    if (action === 'pullStore') {
      return handlePullStore_(tokenUser);
    }
    if (action === 'pushStore') {
      return handlePushStore_(req, tokenUser);
    }
    if (action === 'uploadFile') {
      return handleUploadFile_(req, tokenUser);
    }
    if (action === 'downloadFile') {
      return handleDownloadFile_(req, tokenUser);
    }
    return jsonOut({ ok: false, error: 'Unknown action: ' + action });
  } catch (err) {
    return jsonOut({ ok: false, error: String(err && err.message ? err.message : err) });
  }
}

function getSecret_() {
  const s = PropertiesService.getScriptProperties().getProperty(PROP_SECRET);
  if (!s || s.trim().length < 16) {
    throw new Error('Server misconfigured: BOS_APP_SECRET Script Property is missing or too short.');
  }
  return s.trim();
}

function verifyHmacEnvelope_(req) {
  const secret = getSecret_();
  const action = String(req.action || '').trim();
  const ts = Number(req.ts || 0);
  const nonce = String(req.nonce || '').trim();
  const sig = String(req.sig || '').trim().toLowerCase();

  if (!action || !ts || !nonce || !sig) {
    return 'Missing signature fields';
  }
  const now = Date.now();
  if (Math.abs(now - ts) > MAX_CLOCK_SKEW_MS) {
    return 'Request timestamp expired';
  }
  const cache = CacheService.getScriptCache();
  const nonceKey = 'nonce_' + nonce;
  if (cache.get(nonceKey)) {
    return 'Replay detected';
  }
  const canonical = action + '|' + ts + '|' + nonce + '|' + String(req.actorPhone || '') + '|' + String(req.payloadHash || '');
  const expected = hmacSha256Hex_(secret, canonical);
  if (!constantTimeEquals_(expected, sig)) {
    return 'Invalid HMAC signature';
  }
  cache.put(nonceKey, '1', MAX_NONCE_TTL_SEC);
  return null;
}

function createSessionToken_(user) {
  const secret = getSecret_();
  const exp = Date.now() + TOKEN_TTL_MS;
  const payload = String(user.phone) + ':' + String(user.role) + ':' + String(user.segment) + ':' + exp;
  const mac = hmacSha256Hex_(secret, 'tok|' + payload);
  return payload + ':' + mac;
}

function verifySessionToken_(token) {
  if (!token || typeof token !== 'string') return null;
  const parts = token.split(':');
  if (parts.length !== 5) return null;
  const payload = parts.slice(0, 4).join(':');
  const mac = parts[4].toLowerCase();
  const exp = Number(parts[3]);
  if (!exp || Date.now() > exp) return null;
  const expected = hmacSha256Hex_(getSecret_(), 'tok|' + payload);
  if (!constantTimeEquals_(expected, mac)) return null;
  return { phone: parts[0], role: parts[1], segment: parts[2] };
}

function handlePing_() {
  const root = getOrCreateRootFolder_();
  const stateDir = getOrCreateSubfolder_(root, STATE_DIR_NAME);
  const existing = stateDir.getFilesByName(MASTER_FILE_NAME);
  return jsonOut({
    ok: true,
    serverEpochMs: Date.now(),
    rootFolderName: root.getName(),
    hasMasterStore: existing.hasNext()
  });
}

function handleLogin_(req) {
  const phone = String(req.phone || '').trim();
  const passcode = String(req.passcode || '').trim();
  const lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    const store = readOrInitMasterStoreLocked_();
    const matched = (store.users || []).find(
      (u) => String(u.phone || '').trim() === phone && String(u.passcode || '').trim() === passcode
    );
    if (!matched) {
      return jsonOut({ ok: false, error: 'Invalid phone number or passcode' });
    }
    const token = createSessionToken_(matched);
    writeUserSnapshotLocked_(matched, store);
    return jsonOut({
      ok: true,
      serverEpochMs: Date.now(),
      sessionToken: token,
      user: matched,
      store: store
    });
  } finally {
    lock.releaseLock();
  }
}

function handlePullStore_(tokenUser) {
  const lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    const store = readOrInitMasterStoreLocked_();
    const userObj = (store.users || []).find((u) => String(u.phone || '') === tokenUser.phone) || tokenUser;
    writeUserSnapshotLocked_(userObj, store);
    return jsonOut({
      ok: true,
      serverEpochMs: Date.now(),
      store: store
    });
  } finally {
    lock.releaseLock();
  }
}

function handlePushStore_(req, tokenUser) {
  const incomingStore = req.store;
  if (!incomingStore || typeof incomingStore !== 'object') {
    return jsonOut({ ok: false, error: 'Missing store payload' });
  }
  const lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    const existing = readOrInitMasterStoreLocked_();
    const merged = mergeStores_(existing, incomingStore);
    merged.syncVersion = Number(existing.syncVersion || 0) + 1;
    merged.lastSyncedEpochMs = Date.now();
    writeMasterStoreLocked_(merged);
    refreshAllUserSnapshotsLocked_(merged);
    return jsonOut({
      ok: true,
      serverEpochMs: merged.lastSyncedEpochMs,
      store: merged
    });
  } finally {
    lock.releaseLock();
  }
}

function handleUploadFile_(req, tokenUser) {
  const taskId = String(req.taskId || '').trim();
  const segment = sanitizeFolderPart_(req.segment || 'GEN');
  const financialYear = sanitizeFolderPart_(req.financialYear || currentIndianFy_());
  const folderKind = sanitizeFolderPart_(req.folderKind || 'INV').toUpperCase();
  const docRole = String(req.docRole || (folderKind === 'DOCKETS' ? 'DOCKET' : 'ACK')).trim().toUpperCase();
  const allowedKinds = ['INV', 'DC', 'DOCKETS'];
  const effectiveKind = allowedKinds.indexOf(folderKind) >= 0 ? folderKind : 'INV';
  const fileName = sanitizeFileName_(req.fileName || ('ack_' + Date.now() + '.pdf'));
  const mimeType = String(req.mimeType || 'application/pdf').trim();
  const base64Data = String(req.base64Data || '').trim();

  if (!base64Data) {
    return jsonOut({ ok: false, error: 'Empty file data' });
  }

  const lock = LockService.getScriptLock();
  lock.waitLock(15000);
  try {
    const root = getOrCreateRootFolder_();
    const segDir = getOrCreateSubfolder_(root, segment);
    const fyDir = getOrCreateSubfolder_(segDir, financialYear);
    const leafDir = getOrCreateSubfolder_(fyDir, effectiveKind);
    const drivePath = root.getName() + '/' + segment + '/' + financialYear + '/' + effectiveKind + '/' + fileName;

    const bytes = Utilities.base64Decode(base64Data);
    const blob = Utilities.newBlob(bytes, mimeType, fileName);

    // Replace existing same-name file in same leaf folder if re-uploaded
    const dupIter = leafDir.getFilesByName(fileName);
    while (dupIter.hasNext()) {
      dupIter.next().setTrashed(true);
    }

    const created = leafDir.createFile(blob);
    created.setDescription('Ack BOS taskId=' + taskId + ' role=' + docRole + ' uploadedBy=' + tokenUser.phone);
    // Explicitly keep private to Drive owner only
    try {
      created.setSharing(DriveApp.Access.PRIVATE, DriveApp.Permission.NONE);
    } catch (ignored) {}

    if (taskId) {
      const store = readOrInitMasterStoreLocked_();
      const targetTask = (store.tasks || []).find((t) => String(t.id || '') === taskId);
      if (targetTask) {
        if (docRole === 'DOCKET' || effectiveKind === 'DOCKETS') {
          targetTask.docketDriveFileId = created.getId();
          targetTask.docketDrivePath = drivePath;
        } else if (docRole === 'ORIGIN_INV') {
          targetTask.scannedInvDriveFileId = created.getId();
          targetTask.scannedInvDrivePath = drivePath;
        } else if (docRole === 'ORIGIN_DC') {
          targetTask.scannedDcDriveFileId = created.getId();
          targetTask.scannedDcDrivePath = drivePath;
        } else {
          targetTask.ackDriveFileId = created.getId();
          targetTask.ackDrivePath = drivePath;
          targetTask.ackPresent = true;
        }
        store.syncVersion = Number(store.syncVersion || 0) + 1;
        store.lastSyncedEpochMs = Date.now();
        writeMasterStoreLocked_(store);
      }
    }

    return jsonOut({
      ok: true,
      fileId: created.getId(),
      drivePath: drivePath,
      fileName: fileName,
      mimeType: mimeType
    });
  } finally {
    lock.releaseLock();
  }
}

function handleDownloadFile_(req, tokenUser) {
  const fileId = String(req.fileId || '').trim();
  if (!fileId) {
    return jsonOut({ ok: false, error: 'Missing fileId' });
  }
  const store = readOrInitMasterStoreLocked_();
  const knownFile = (store.tasks || []).some(
    (t) =>
      t.ackDriveFileId === fileId ||
      t.docketDriveFileId === fileId ||
      t.scannedInvDriveFileId === fileId ||
      t.scannedDcDriveFileId === fileId
  );
  if (!knownFile) {
    return jsonOut({ ok: false, error: 'Access denied: file not linked to a BOS task' });
  }
  const file = DriveApp.getFileById(fileId);
  const blob = file.getBlob();
  return jsonOut({
    ok: true,
    fileId: fileId,
    fileName: file.getName(),
    mimeType: blob.getContentType(),
    base64Data: Utilities.base64Encode(blob.getBytes())
  });
}

function getOrCreateRootFolder_() {
  const rootName = PropertiesService.getScriptProperties().getProperty(PROP_ROOT_NAME) || DEFAULT_ROOT_NAME;
  const iter = DriveApp.getFoldersByName(rootName);
  if (iter.hasNext()) {
    return iter.next();
  }
  return DriveApp.createFolder(rootName);
}

function getOrCreateSubfolder_(parent, name) {
  const iter = parent.getFoldersByName(name);
  if (iter.hasNext()) {
    return iter.next();
  }
  return parent.createFolder(name);
}

function readOrInitMasterStoreLocked_() {
  const root = getOrCreateRootFolder_();
  const stateDir = getOrCreateSubfolder_(root, STATE_DIR_NAME);
  const iter = stateDir.getFilesByName(MASTER_FILE_NAME);
  if (iter.hasNext()) {
    const file = iter.next();
    try {
      const parsed = JSON.parse(file.getBlob().getDataAsString('UTF-8'));
      if (parsed && typeof parsed === 'object') {
        return parsed;
      }
    } catch (ignored) {}
  }
  const seeded = createDefaultSeedStore_();
  writeMasterStoreLocked_(seeded);
  return seeded;
}

function writeMasterStoreLocked_(store) {
  const root = getOrCreateRootFolder_();
  const stateDir = getOrCreateSubfolder_(root, STATE_DIR_NAME);
  writeJsonFile_(stateDir, MASTER_FILE_NAME, store);
}

function refreshAllUserSnapshotsLocked_(store) {
  const root = getOrCreateRootFolder_();
  const stateDir = getOrCreateSubfolder_(root, STATE_DIR_NAME);
  const usersDir = getOrCreateSubfolder_(stateDir, USERS_DIR_NAME);
  const users = store.users || [];
  users.forEach((u) => {
    writeUserSnapshotToDir_(usersDir, u, store);
  });
}

function writeUserSnapshotLocked_(user, store) {
  if (!user || !user.phone) return;
  const root = getOrCreateRootFolder_();
  const stateDir = getOrCreateSubfolder_(root, STATE_DIR_NAME);
  const usersDir = getOrCreateSubfolder_(stateDir, USERS_DIR_NAME);
  writeUserSnapshotToDir_(usersDir, user, store);
}

function writeUserSnapshotToDir_(usersDir, user, store) {
  const myTasks = (store.tasks || []).filter((t) => {
    const segMatch =
      String(user.segment || '').toLowerCase() === 'panindia' ||
      String(user.role || '').toLowerCase() === 'superuser' ||
      String(t.targetSegment || '').toLowerCase() === String(user.segment || '').toLowerCase() ||
      String(t.warehouseSegment || '').toLowerCase() === String(user.segment || '').toLowerCase();
    const holderMatch = t.currentHolder && String(t.currentHolder.phone || '') === String(user.phone);
    const pendingMatch = t.pendingTarget && String(t.pendingTarget.phone || '') === String(user.phone);
    return segMatch || holderMatch || pendingMatch;
  });

  const userDoc = {
    phone: user.phone,
    name: user.name,
    role: user.role,
    segment: user.segment,
    syncVersion: store.syncVersion || 1,
    updatedAtEpochMs: Date.now(),
    heldCount: myTasks.filter(
      (t) => t.currentHolder && String(t.currentHolder.phone || '') === String(user.phone)
    ).length,
    pendingAcceptCount: myTasks.filter(
      (t) =>
        t.custodyState === 'PENDING_ACCEPT' &&
        t.pendingTarget &&
        String(t.pendingTarget.phone || '') === String(user.phone)
    ).length,
    tasks: myTasks
  };
  writeJsonFile_(usersDir, sanitizeFileName_(user.phone) + '.json', userDoc);
}

function writeJsonFile_(folder, name, obj) {
  const content = JSON.stringify(obj, null, 2);
  const existing = folder.getFilesByName(name);
  if (existing.hasNext()) {
    const file = existing.next();
    file.setContent(content);
    return file;
  }
  return folder.createFile(name, content, MimeType.PLAIN_TEXT);
}

function mergeStores_(existing, incoming) {
  const merged = {};
  merged.schemaVersion = Math.max(Number(existing.schemaVersion || 1), Number(incoming.schemaVersion || 1));
  merged.manualEntryEnabled =
    typeof incoming.manualEntryEnabled === 'boolean'
      ? incoming.manualEntryEnabled
      : Boolean(existing.manualEntryEnabled);
  merged.showSegmentSelector =
    typeof incoming.showSegmentSelector === 'boolean'
      ? incoming.showSegmentSelector
      : Boolean(existing.showSegmentSelector);

  merged.users = (incoming.users && incoming.users.length) ? incoming.users : (existing.users || []);
  merged.segments = (incoming.segments && incoming.segments.length) ? incoming.segments : (existing.segments || []);
  merged.roles = (incoming.roles && incoming.roles.length) ? incoming.roles : (existing.roles || []);

  // Merge courierPartners by id (newer updatedAtEpochMs wins)
  const partnerMap = {};
  (existing.courierPartners || []).forEach((p) => { if (p && p.id) partnerMap[p.id] = p; });
  (incoming.courierPartners || []).forEach((p) => {
    if (!p || !p.id) return;
    const prev = partnerMap[p.id];
    if (!prev || Number(p.updatedAtEpochMs || 0) >= Number(prev.updatedAtEpochMs || 0)) {
      partnerMap[p.id] = p;
    }
  });
  merged.courierPartners = Object.keys(partnerMap).map((k) => partnerMap[k]);

  // Merge tasks by id (newer updatedAtEpochMs wins, preserving Drive file IDs from either copy)
  const taskMap = {};
  (existing.tasks || []).forEach((t) => { if (t && t.id) taskMap[t.id] = t; });
  (incoming.tasks || []).forEach((t) => {
    if (!t || !t.id) return;
    const prev = taskMap[t.id];
    if (!prev) {
      taskMap[t.id] = t;
    } else {
      const winner = Number(t.updatedAtEpochMs || 0) >= Number(prev.updatedAtEpochMs || 0) ? Object.assign({}, t) : Object.assign({}, prev);
      const loser = winner === t ? prev : t;
      if (!winner.ackDriveFileId && loser.ackDriveFileId) {
        winner.ackDriveFileId = loser.ackDriveFileId;
        winner.ackDrivePath = loser.ackDrivePath;
      }
      if (!winner.docketDriveFileId && loser.docketDriveFileId) {
        winner.docketDriveFileId = loser.docketDriveFileId;
        winner.docketDrivePath = loser.docketDrivePath;
      }
      if (!winner.scannedInvDriveFileId && loser.scannedInvDriveFileId) {
        winner.scannedInvDriveFileId = loser.scannedInvDriveFileId;
        winner.scannedInvDrivePath = loser.scannedInvDrivePath;
      }
      if (!winner.scannedDcDriveFileId && loser.scannedDcDriveFileId) {
        winner.scannedDcDriveFileId = loser.scannedDcDriveFileId;
        winner.scannedDcDrivePath = loser.scannedDcDrivePath;
      }
      if (!winner.ackPresent && (winner.ackDriveFileId || winner.attachedDocumentUri)) {
        winner.ackPresent = true;
      }
      taskMap[t.id] = winner;
    }
  });
  merged.tasks = Object.keys(taskMap).map((k) => taskMap[k]);
  return merged;
}

function createDefaultSeedStore_() {
  return {
    schemaVersion: 1,
    syncVersion: 1,
    lastSyncedEpochMs: Date.now(),
    manualEntryEnabled: false,
    showSegmentSelector: false,
    users: [
      { phone: '8792879325', name: 'Sujit Kumar', segment: 'PanIndia', role: 'SuperUser', passcode: '0000' }
    ],
    segments: [
      { name: 'BLR', invoicePrefix: 'BOSI', challanPrefix: 'BODC' },
      { name: 'MUM', invoicePrefix: 'MUSI', challanPrefix: 'MUDC' },
      { name: 'PUN', invoicePrefix: 'PUSI', challanPrefix: 'PUDC' },
      { name: 'DEL', invoicePrefix: 'DESI', challanPrefix: 'DEDC' },
      { name: 'KOL', invoicePrefix: 'KOSI', challanPrefix: 'KODC' },
      { name: 'HYD', invoicePrefix: 'HYSI', challanPrefix: 'HYDC' },
      { name: 'CHE', invoicePrefix: 'CHSI', challanPrefix: 'CHDC' },
      { name: 'PanIndia', invoicePrefix: '', challanPrefix: '' }
    ],
    roles: [
      { name: 'SuperUser' },
      { name: 'warehouse' },
      { name: 'Driver' },
      { name: 'courier' },
      { name: 'verify' },
      { name: 'order' },
      { name: 'invoice' }
    ],
    courierPartners: [],
    tasks: []
  };
}

function currentIndianFy_() {
  const d = new Date();
  const y = d.getFullYear();
  const m = d.getMonth() + 1;
  const start = m >= 4 ? y : y - 1;
  const end = start + 1;
  return String(start % 100).padStart(2, '0') + '-' + String(end % 100).padStart(2, '0');
}

function sanitizeFolderPart_(val) {
  return String(val || 'GEN').replace(/[^a-zA-Z0-9_-]/g, '').substring(0, 32) || 'GEN';
}

function sanitizeFileName_(val) {
  return String(val || 'file').replace(/[^a-zA-Z0-9._-]/g, '_').substring(0, 96) || 'file';
}

function hmacSha256Hex_(secret, message) {
  const raw = Utilities.computeHmacSha256Signature(message, secret);
  return raw
    .map((b) => ('0' + (b & 0xff).toString(16)).slice(-2))
    .join('')
    .toLowerCase();
}

function constantTimeEquals_(a, b) {
  if (!a || !b || a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function jsonOut(obj) {
  return ContentService.createTextOutput(JSON.stringify(obj)).setMimeType(ContentService.MimeType.JSON);
}
