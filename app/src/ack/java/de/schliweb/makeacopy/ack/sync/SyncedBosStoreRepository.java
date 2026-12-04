/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.sync;

import android.content.Context;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.lifecycle.LiveData;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import de.schliweb.makeacopy.ack.data.BosRole;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Offline-first {@link BosStoreRepository} wrapper that persists every mutation immediately to
 * {@link LocalJsonBosStoreRepository} and synchronizes state plus private ACK PDFs / Docket images
 * asynchronously with {@link DriveAppsScriptClient}.
 */
public class SyncedBosStoreRepository implements BosStoreRepository {

  public static class AuthOutcome {
    @Nullable public final BosUser user;
    public final boolean fromCloud;
    @Nullable public final String errorMessage;

    AuthOutcome(@Nullable BosUser user, boolean fromCloud, @Nullable String errorMessage) {
      this.user = user;
      this.fromCloud = fromCloud;
      this.errorMessage = errorMessage;
    }
  }

  public static class SyncOutcome {
    public final boolean ok;
    @NonNull public final String message;

    SyncOutcome(boolean ok, @NonNull String message) {
      this.ok = ok;
      this.message = message;
    }
  }

  private static final String OPS_DIR = "ack_data";
  private static final String OPS_FILE = "pending_sync_ops.json";
  private static final String DRIVE_CACHE_SUBDIR = "scans/bos_drive_cache";

  private final Context appContext;
  private final LocalJsonBosStoreRepository localDelegate;
  private final DriveSyncConfig syncConfig;
  private final DriveAppsScriptClient client;
  private final AckSessionManager sessionManager;
  private final ExecutorService syncExecutor = Executors.newSingleThreadExecutor();
  private final Object queueLock = new Object();
  private final File queueFile;
  private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

  public SyncedBosStoreRepository(
      @NonNull Context appContext,
      @NonNull LocalJsonBosStoreRepository localDelegate,
      @NonNull DriveSyncConfig syncConfig,
      @NonNull AckSessionManager sessionManager) {
    this.appContext = appContext.getApplicationContext();
    this.localDelegate = localDelegate;
    this.syncConfig = syncConfig;
    this.client = new DriveAppsScriptClient(syncConfig);
    this.sessionManager = sessionManager;
    this.queueFile = new File(new File(this.appContext.getFilesDir(), OPS_DIR), OPS_FILE);
  }

  @NonNull
  public DriveSyncConfig getSyncConfig() {
    return syncConfig;
  }

  /**
   * Attempts cloud login via Apps Script when configured, merging the latest remote store down to
   * local cache, and falls back seamlessly to local authentication when offline or unconfigured.
   */
  public void authenticateAsync(
      @NonNull String phone, @NonNull String passcode, @NonNull Consumer<AuthOutcome> onComplete) {
    if (!syncConfig.isConfigured()) {
      BosUser local = localDelegate.authenticate(phone, passcode);
      onComplete.accept(new AuthOutcome(local, false, null));
      return;
    }
    syncExecutor.execute(
        () -> {
          try {
            DriveSyncModels.StoreResponse resp = client.login(phone, passcode);
            if (resp.ok && resp.user != null) {
              if (resp.sessionToken != null && !resp.sessionToken.isEmpty()) {
                syncConfig.setSessionToken(resp.sessionToken);
              }
              if (resp.store != null) {
                BosStore merged =
                    DriveSyncModels.mergeStores(localDelegate.getSnapshot(), resp.store);
                localDelegate.applySyncedStoreSnapshot(merged);
              }
              syncConfig.recordSyncResult(System.currentTimeMillis(), null);
              BosUser resolved = localDelegate.findUserByPhone(phone);
              onComplete.accept(
                  new AuthOutcome(resolved != null ? resolved : resp.user, true, null));
              flushQueueInternal();
              return;
            }
            // If cloud responded definitively that credentials don't match, check if local user is
            // freshly created/offline or genuinely wrong
            if (resp.error != null
                && resp.error.toLowerCase(Locale.ROOT).contains("invalid phone")) {
              onComplete.accept(new AuthOutcome(null, true, resp.error));
              return;
            }
          } catch (IOException | RuntimeException ignored) {
            // Network unreachable -> fall back to offline cached store
          }
          BosUser localFallback = localDelegate.authenticate(phone, passcode);
          onComplete.accept(new AuthOutcome(localFallback, false, null));
        });
  }

  public void syncNowAsync(@NonNull Consumer<SyncOutcome> callback) {
    if (!syncConfig.isConfigured()) {
      callback.accept(new SyncOutcome(false, "Cloud Sync URL & App Secret are not configured."));
      return;
    }
    syncExecutor.execute(
        () -> {
          try {
            DriveSyncModels.PingResponse ping = client.ping();
            if (!ping.ok) {
              String err = ping.error != null ? ping.error : "Ping rejected by server.";
              syncConfig.recordSyncResult(System.currentTimeMillis(), err);
              callback.accept(new SyncOutcome(false, err));
              return;
            }
            if (syncConfig.getSessionToken() == null) {
              String phone = sessionManager.getLoggedInPhone();
              BosUser u = phone != null ? localDelegate.findUserByPhone(phone) : null;
              if (u != null && u.passcode != null) {
                DriveSyncModels.StoreResponse loginResp = client.login(u.phone, u.passcode);
                if (loginResp.ok && loginResp.sessionToken != null) {
                  syncConfig.setSessionToken(loginResp.sessionToken);
                }
              }
            }
            if (syncConfig.getSessionToken() == null) {
              String err = "Server reachable (" + ping.rootFolderName + "), log in to get token.";
              syncConfig.recordSyncResult(System.currentTimeMillis(), err);
              callback.accept(new SyncOutcome(false, err));
              return;
            }

            flushQueueInternal();
            String actorPhone = sessionManager.getLoggedInPhone();
            DriveSyncModels.StoreResponse pull = client.pullStore(actorPhone);
            if (!pull.ok || pull.store == null) {
              String err = pull.error != null ? pull.error : "Pull failed";
              syncConfig.recordSyncResult(System.currentTimeMillis(), err);
              callback.accept(new SyncOutcome(false, err));
              return;
            }
            BosStore merged = DriveSyncModels.mergeStores(localDelegate.getSnapshot(), pull.store);
            localDelegate.applySyncedStoreSnapshot(merged);
            syncConfig.recordSyncResult(System.currentTimeMillis(), null);
            callback.accept(
                new SyncOutcome(
                    true,
                    "Synced (" + merged.tasks.size() + " tasks, v" + merged.syncVersion + ")"));
          } catch (IOException | RuntimeException ex) {
            String err = ex.getMessage() != null ? ex.getMessage() : "Sync error";
            syncConfig.recordSyncResult(System.currentTimeMillis(), err);
            callback.accept(new SyncOutcome(false, err));
          }
        });
  }

  public void fetchDocumentToLocalCacheAsync(
      @NonNull DeliveryTask task,
      boolean isDocket,
      @NonNull Consumer<Uri> onSuccess,
      @NonNull Consumer<String> onError) {
    fetchDocumentToLocalCacheAsync(
        task,
        isDocket
            ? DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET
            : DriveSyncModels.PendingSyncOp.DOC_ROLE_ACK,
        onSuccess,
        onError);
  }

  public void fetchDocumentToLocalCacheAsync(
      @NonNull DeliveryTask task,
      @NonNull String docRole,
      @NonNull Consumer<Uri> onSuccess,
      @NonNull Consumer<String> onError) {
    String fileId;
    if (DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET.equals(docRole)) {
      fileId = task.docketDriveFileId;
    } else if (DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_INV.equals(docRole)) {
      fileId = task.scannedInvDriveFileId;
    } else if (DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_DC.equals(docRole)) {
      fileId = task.scannedDcDriveFileId;
    } else {
      fileId = task.ackDriveFileId;
    }
    if (fileId == null || fileId.trim().isEmpty()) {
      onError.accept("No Drive file linked to this task.");
      return;
    }
    if (!syncConfig.isConfigured() || syncConfig.getSessionToken() == null) {
      onError.accept("Cloud Sync not configured or logged out.");
      return;
    }
    syncExecutor.execute(
        () -> {
          try {
            DriveSyncModels.DownloadFileResponse dl =
                client.downloadFile(sessionManager.getLoggedInPhone(), fileId.trim());
            if (!dl.ok || dl.base64Data == null || dl.base64Data.isEmpty()) {
              onError.accept(dl.error != null ? dl.error : "Download failed.");
              return;
            }
            byte[] bytes = Base64.getDecoder().decode(dl.base64Data);
            File cacheDir = new File(appContext.getFilesDir(), DRIVE_CACHE_SUBDIR);
            if (!cacheDir.isDirectory() && !cacheDir.mkdirs()) {
              onError.accept("Failed creating document cache folder.");
              return;
            }
            String safeName =
                DriveSyncModels.resolveDriveFileName(
                    task,
                    docRole,
                    dl.mimeType != null && dl.mimeType.contains("image") ? "jpg" : "pdf");
            File outFile = new File(cacheDir, safeName);
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
              fos.write(bytes);
              fos.flush();
            }
            Uri providerUri =
                FileProvider.getUriForFile(
                    appContext, appContext.getPackageName() + ".fileprovider", outFile);
            localDelegate.setLocalDocumentUri(task.id, docRole, providerUri.toString());
            onSuccess.accept(providerUri);
          } catch (IOException | RuntimeException ex) {
            onError.accept(ex.getMessage() != null ? ex.getMessage() : "Download failed.");
          }
        });
  }

  private void enqueueFileAndPush(@NonNull String taskId, boolean isDocket, @Nullable String uri) {
    enqueueFileAndPush(
        taskId,
        isDocket
            ? DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET
            : DriveSyncModels.PendingSyncOp.DOC_ROLE_ACK,
        uri);
  }

  private void enqueueFileAndPush(
      @NonNull String taskId, @NonNull String docRole, @Nullable String uri) {
    if (!syncConfig.isConfigured()) return;
    boolean isDocket = DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET.equals(docRole);
    synchronized (queueLock) {
      List<DriveSyncModels.PendingSyncOp> ops = readQueueLocked();
      long now = System.currentTimeMillis();
      if (uri != null && !uri.trim().isEmpty()) {
        ops.add(
            new DriveSyncModels.PendingSyncOp(
                UUID.randomUUID().toString(),
                DriveSyncModels.PendingSyncOp.OP_UPLOAD_FILE,
                taskId,
                isDocket,
                docRole,
                uri.trim(),
                now));
      }
      appendPushOpLocked(ops, now);
      writeQueueLocked(ops);
    }
    syncExecutor.execute(this::flushQueueSafe);
  }

  private void enqueueStorePush() {
    if (!syncConfig.isConfigured()) return;
    synchronized (queueLock) {
      List<DriveSyncModels.PendingSyncOp> ops = readQueueLocked();
      appendPushOpLocked(ops, System.currentTimeMillis());
      writeQueueLocked(ops);
    }
    syncExecutor.execute(this::flushQueueSafe);
  }

  private static void appendPushOpLocked(List<DriveSyncModels.PendingSyncOp> ops, long now) {
    if (!ops.isEmpty()) {
      DriveSyncModels.PendingSyncOp last = ops.get(ops.size() - 1);
      if (DriveSyncModels.PendingSyncOp.OP_PUSH_STORE.equals(last.opType)) {
        return;
      }
    }
    ops.add(
        new DriveSyncModels.PendingSyncOp(
            UUID.randomUUID().toString(),
            DriveSyncModels.PendingSyncOp.OP_PUSH_STORE,
            null,
            false,
            null,
            now));
  }

  private void flushQueueSafe() {
    try {
      flushQueueInternal();
    } catch (IOException | RuntimeException ex) {
      syncConfig.recordSyncResult(System.currentTimeMillis(), ex.getMessage());
    }
  }

  private void flushQueueInternal() throws IOException {
    if (!syncConfig.isConfigured() || syncConfig.getSessionToken() == null) {
      return;
    }
    while (true) {
      DriveSyncModels.PendingSyncOp head;
      synchronized (queueLock) {
        List<DriveSyncModels.PendingSyncOp> ops = readQueueLocked();
        if (ops.isEmpty()) {
          return;
        }
        head = ops.get(0);
      }

      if (DriveSyncModels.PendingSyncOp.OP_UPLOAD_FILE.equals(head.opType)) {
        processUploadOp(head);
      } else {
        DriveSyncModels.StoreResponse pushed =
            client.pushStore(localDelegate.getSnapshot(), sessionManager.getLoggedInPhone());
        if (!pushed.ok) {
          throw new IOException(pushed.error != null ? pushed.error : "Push store rejected");
        }
        if (pushed.store != null) {
          BosStore merged = DriveSyncModels.mergeStores(localDelegate.getSnapshot(), pushed.store);
          localDelegate.applySyncedStoreSnapshot(merged);
        }
      }

      synchronized (queueLock) {
        List<DriveSyncModels.PendingSyncOp> ops = readQueueLocked();
        if (!ops.isEmpty() && head.id.equals(ops.get(0).id)) {
          ops.remove(0);
          writeQueueLocked(ops);
        }
      }
      syncConfig.recordSyncResult(System.currentTimeMillis(), null);
    }
  }

  private void processUploadOp(DriveSyncModels.PendingSyncOp op) throws IOException {
    if (op.taskId == null || op.localUri == null) return;
    DeliveryTask task = localDelegate.findTaskById(op.taskId);
    if (task == null) return;

    byte[] bytes = readUriBytes(op.localUri);
    if (bytes == null || bytes.length == 0) {
      // File removed locally before upload; skip rather than blocking future queue ops
      return;
    }

    String docRole = op.effectiveDocRole();
    String lowerUri = op.localUri.toLowerCase(Locale.ROOT);
    boolean isImage =
        DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET.equals(docRole)
            || lowerUri.endsWith(".jpg")
            || lowerUri.endsWith(".jpeg")
            || lowerUri.endsWith(".png");
    String mime = isImage ? "image/jpeg" : "application/pdf";
    String ext = isImage ? "jpg" : "pdf";
    String segment = DriveSyncModels.resolveDriveSegment(task);
    String fy = DriveSyncModels.resolveDriveFinancialYear(task);
    String folderKind = DriveSyncModels.resolveDriveFolderKind(task, docRole);
    String fileName = DriveSyncModels.resolveDriveFileName(task, docRole, ext);

    DriveSyncModels.UploadFileResponse resp =
        client.uploadFile(
            sessionManager.getLoggedInPhone(),
            task.id,
            segment,
            fy,
            folderKind,
            docRole,
            fileName,
            mime,
            bytes);
    if (!resp.ok || resp.fileId == null) {
      throw new IOException(resp.error != null ? resp.error : "Drive upload failed");
    }
    localDelegate.attachDriveFileMetadata(
        task.id,
        docRole,
        resp.fileId,
        resp.drivePath != null ? resp.drivePath : (segment + "/" + fy + "/" + folderKind));
  }

  @Nullable
  private byte[] readUriBytes(@NonNull String uriStr) {
    try {
      Uri uri = Uri.parse(uriStr);
      InputStream is = null;
      if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
        File f = new File(uri.getPath());
        if (f.isFile()) {
          is = new FileInputStream(f);
        }
      } else {
        is = appContext.getContentResolver().openInputStream(uri);
      }
      if (is == null) return null;
      try (InputStream stream = is) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = stream.read(buf)) != -1) {
          bos.write(buf, 0, n);
        }
        return bos.toByteArray();
      }
    } catch (IOException | SecurityException | IllegalArgumentException ex) {
      return null;
    }
  }

  private List<DriveSyncModels.PendingSyncOp> readQueueLocked() {
    if (!queueFile.isFile() || queueFile.length() == 0) {
      return new ArrayList<>();
    }
    try (FileInputStream fis = new FileInputStream(queueFile);
        InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
      Type type = new TypeToken<List<DriveSyncModels.PendingSyncOp>>() {}.getType();
      List<DriveSyncModels.PendingSyncOp> list = gson.fromJson(reader, type);
      return list != null ? new ArrayList<>(list) : new ArrayList<>();
    } catch (IOException | RuntimeException ex) {
      return new ArrayList<>();
    }
  }

  private void writeQueueLocked(List<DriveSyncModels.PendingSyncOp> ops) {
    File parent = queueFile.getParentFile();
    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
      return;
    }
    File tmp = new File(queueFile.getParentFile(), queueFile.getName() + ".tmp");
    try (FileOutputStream fos = new FileOutputStream(tmp);
        OutputStreamWriter writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
      gson.toJson(ops, writer);
      writer.flush();
      if (queueFile.exists() && !queueFile.delete()) {
        return;
      }
      tmp.renameTo(queueFile);
    } catch (IOException ignored) {
      // Best effort local queue persistence
    }
  }

  // --- BosStoreRepository Delegation + Sync Queue Hooks ---

  @NonNull
  @Override
  public LiveData<BosStore> observeStore() {
    return localDelegate.observeStore();
  }

  @NonNull
  @Override
  public BosStore getSnapshot() {
    return localDelegate.getSnapshot();
  }

  @Nullable
  @Override
  public BosUser authenticate(@NonNull String phone, @NonNull String passcode) {
    return localDelegate.authenticate(phone, passcode);
  }

  @Nullable
  @Override
  public BosUser findUserByPhone(@NonNull String phone) {
    return localDelegate.findUserByPhone(phone);
  }

  @Override
  public void upsertUser(@NonNull BosUser user, @Nullable String originalPhone) {
    localDelegate.upsertUser(user, originalPhone);
    enqueueStorePush();
  }

  @Override
  public void deleteUser(@NonNull String phone) {
    localDelegate.deleteUser(phone);
    enqueueStorePush();
  }

  @Override
  public void upsertSegment(@NonNull BosSegment segment, @Nullable String originalName) {
    localDelegate.upsertSegment(segment, originalName);
    enqueueStorePush();
  }

  @Override
  public void deleteSegment(@NonNull String name) {
    localDelegate.deleteSegment(name);
    enqueueStorePush();
  }

  @Override
  public void upsertRole(@NonNull BosRole role, @Nullable String originalName) {
    localDelegate.upsertRole(role, originalName);
    enqueueStorePush();
  }

  @Override
  public void deleteRole(@NonNull String name) {
    localDelegate.deleteRole(name);
    enqueueStorePush();
  }

  @NonNull
  @Override
  public List<BosUser> getDriversForSegment(@NonNull String segment) {
    return localDelegate.getDriversForSegment(segment);
  }

  @NonNull
  @Override
  public List<BosUser> getVerifiersForSegment(@NonNull String segment) {
    return localDelegate.getVerifiersForSegment(segment);
  }

  @NonNull
  @Override
  public List<BosUser> getOrderUsersForSegment(@NonNull String segment) {
    return localDelegate.getOrderUsersForSegment(segment);
  }

  @NonNull
  @Override
  public List<BosUser> getCourierUsersForSegment(@NonNull String segment) {
    return localDelegate.getCourierUsersForSegment(segment);
  }

  @NonNull
  @Override
  public List<BosUser> getInvoiceUsersForSegment(@NonNull String segment) {
    return localDelegate.getInvoiceUsersForSegment(segment);
  }

  @Override
  public void resetDriverPasscode(@NonNull String driverPhone) {
    localDelegate.resetDriverPasscode(driverPhone);
    enqueueStorePush();
  }

  @NonNull
  @Override
  public DeliveryTask assignDeliveryTask(@NonNull DeliveryTask task) {
    DeliveryTask saved = localDelegate.assignDeliveryTask(task);
    enqueueOriginDocumentsForTasks(java.util.Collections.singletonList(saved));
    return saved;
  }

  @NonNull
  @Override
  public List<DeliveryTask> assignDeliveryTasksBatch(@NonNull List<DeliveryTask> tasks) {
    List<DeliveryTask> savedList = localDelegate.assignDeliveryTasksBatch(tasks);
    enqueueOriginDocumentsForTasks(savedList);
    return savedList;
  }

  private void enqueueOriginDocumentsForTasks(@NonNull List<DeliveryTask> savedList) {
    boolean enqueuedAnyFile = false;
    for (DeliveryTask saved : savedList) {
      if (saved.docketCopyUri != null && !saved.docketCopyUri.trim().isEmpty()) {
        enqueueFileAndPush(
            saved.id, DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET, saved.docketCopyUri);
        enqueuedAnyFile = true;
      }
      if (saved.scannedInvImageUri != null && !saved.scannedInvImageUri.trim().isEmpty()) {
        enqueueFileAndPush(
            saved.id, DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_INV, saved.scannedInvImageUri);
        enqueuedAnyFile = true;
      }
      if (saved.scannedDcImageUri != null && !saved.scannedDcImageUri.trim().isEmpty()) {
        enqueueFileAndPush(
            saved.id, DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_DC, saved.scannedDcImageUri);
        enqueuedAnyFile = true;
      }
    }
    if (!enqueuedAnyFile) {
      enqueueStorePush();
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getTasksForDriver(@NonNull String driverPhone) {
    return localDelegate.getTasksForDriver(driverPhone);
  }

  @NonNull
  @Override
  public List<DeliveryTask> getTasksForSegmentScope(@NonNull String warehouseSegment) {
    return localDelegate.getTasksForSegmentScope(warehouseSegment);
  }

  @NonNull
  @Override
  public List<DeliveryTask> getCourierTasksForSegmentScope(@NonNull String segment) {
    return localDelegate.getCourierTasksForSegmentScope(segment);
  }

  @NonNull
  @Override
  public List<DeliveryTask> getTasksPendingVerifyForVerifier(
      @NonNull String verifierPhone, @NonNull String verifierSegment) {
    return localDelegate.getTasksPendingVerifyForVerifier(verifierPhone, verifierSegment);
  }

  @NonNull
  @Override
  public List<DeliveryTask> getVerifyTasksForUser(
      @NonNull String verifierPhone, @NonNull String verifierSegment) {
    return localDelegate.getVerifyTasksForUser(verifierPhone, verifierSegment);
  }

  @NonNull
  @Override
  public List<DeliveryTask> getOrderTasksForUser(
      @NonNull String orderPhone, @NonNull String orderSegment) {
    return localDelegate.getOrderTasksForUser(orderPhone, orderSegment);
  }

  @NonNull
  @Override
  public List<DeliveryTask> getInvoiceTasksForUser(
      @NonNull String invoicePhone, @NonNull String invoiceSegment) {
    return localDelegate.getInvoiceTasksForUser(invoicePhone, invoiceSegment);
  }

  @Nullable
  @Override
  public DeliveryTask findTaskById(@NonNull String taskId) {
    return localDelegate.findTaskById(taskId);
  }

  @NonNull
  @Override
  public List<String> getExistingDocRefs() {
    return localDelegate.getExistingDocRefs();
  }

  @NonNull
  @Override
  public List<DeliveryTask> findTasksByBaseDocRef(@NonNull String query) {
    return localDelegate.findTasksByBaseDocRef(query);
  }

  @Override
  public void reorderDriverTasks(
      @NonNull String driverPhone, @NonNull List<String> orderedTaskIds) {
    localDelegate.reorderDriverTasks(driverPhone, orderedTaskIds);
    enqueueStorePush();
  }

  @Override
  public void markTaskDeliveredWithAck(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText) {
    localDelegate.markTaskDeliveredWithAck(taskId, documentUri, documentTitle, ocrText);
    enqueueFileAndPush(taskId, false, documentUri);
  }

  @Override
  public void markTaskDeliveredWithoutAck(@NonNull String taskId, @Nullable String note) {
    localDelegate.markTaskDeliveredWithoutAck(taskId, note);
    enqueueStorePush();
  }

  @Override
  public void markTaskUndelivered(@NonNull String taskId, @Nullable String note) {
    localDelegate.markTaskUndelivered(taskId, note);
    enqueueStorePush();
  }

  @Override
  public void submitDriverHandover(
      @NonNull List<String> taskIds, @NonNull String verifierPhone, @Nullable String verifierName) {
    localDelegate.submitDriverHandover(taskIds, verifierPhone, verifierName);
    enqueueStorePush();
  }

  @Override
  public void markVerifierHandoverReceived(@NonNull String taskId) {
    localDelegate.markVerifierHandoverReceived(taskId);
    enqueueStorePush();
  }

  @Override
  public void acceptVerifyHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName) {
    localDelegate.acceptVerifyHandovers(taskIds, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void markVerifyApproved(
      @NonNull String taskId, @Nullable String actorPhone, @Nullable String actorName) {
    localDelegate.markVerifyApproved(taskId, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void markVerifyNeedsAttention(
      @NonNull String taskId,
      @Nullable String reason,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.markVerifyNeedsAttention(taskId, reason, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void submitVerifyToInvoice(
      @NonNull List<String> taskIds,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.submitVerifyToInvoice(taskIds, invoicePhone, invoiceName, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void submitVerifyToOrder(
      @NonNull List<String> taskIds,
      @NonNull String orderPhone,
      @Nullable String orderName,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.submitVerifyToOrder(taskIds, orderPhone, orderName, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void acceptOrderHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName) {
    localDelegate.acceptOrderHandovers(taskIds, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void returnOrderTaskToVerify(
      @NonNull String taskId,
      @Nullable String resolutionNote,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.returnOrderTaskToVerify(taskId, resolutionNote, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void submitOrderTaskToInvoice(
      @NonNull String taskId,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String resolutionNote,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.submitOrderTaskToInvoice(
        taskId, invoicePhone, invoiceName, resolutionNote, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void updateCourierTaskStatus(@NonNull String taskId, @NonNull String status) {
    localDelegate.updateCourierTaskStatus(taskId, status);
    enqueueStorePush();
  }

  @Override
  public boolean claimOrUpdateCourierTask(
      @NonNull String taskId,
      @NonNull String status,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    boolean ok = localDelegate.claimOrUpdateCourierTask(taskId, status, actorPhone, actorName);
    if (ok) enqueueStorePush();
    return ok;
  }

  @Override
  public void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.markCourierAckReceived(
        taskId, documentUri, documentTitle, ocrText, actorPhone, actorName);
    enqueueFileAndPush(taskId, false, documentUri);
  }

  @Override
  public void submitCourierToCourier(
      @NonNull List<String> taskIds,
      @NonNull String targetCourierPhone,
      @Nullable String targetCourierName,
      @NonNull String actorPhone,
      @Nullable String actorName) {
    localDelegate.submitCourierToCourier(
        taskIds, targetCourierPhone, targetCourierName, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void acceptCourierHandovers(
      @NonNull List<String> taskIds, @NonNull String actorPhone, @Nullable String actorName) {
    localDelegate.acceptCourierHandovers(taskIds, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void submitCourierToInvoice(
      @NonNull List<String> taskIds,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.submitCourierToInvoice(taskIds, invoicePhone, invoiceName, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void acceptInvoiceHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName) {
    localDelegate.acceptInvoiceHandovers(taskIds, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void moveInvoiceTaskStage(
      @NonNull String taskId,
      @NonNull String targetStage,
      @Nullable String invoiceAckStatus,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    localDelegate.moveInvoiceTaskStage(
        taskId, targetStage, invoiceAckStatus, actorPhone, actorName);
    enqueueStorePush();
  }

  @Override
  public void attachDriveFileMetadata(
      @NonNull String taskId,
      boolean isDocket,
      @NonNull String driveFileId,
      @NonNull String drivePath) {
    localDelegate.attachDriveFileMetadata(taskId, isDocket, driveFileId, drivePath);
  }

  @Override
  public void attachDriveFileMetadata(
      @NonNull String taskId,
      @NonNull String docRole,
      @NonNull String driveFileId,
      @NonNull String drivePath) {
    localDelegate.attachDriveFileMetadata(taskId, docRole, driveFileId, drivePath);
  }

  @Override
  public void setLocalDocumentUri(
      @NonNull String taskId, boolean isDocket, @NonNull String localUri) {
    localDelegate.setLocalDocumentUri(taskId, isDocket, localUri);
  }

  @Override
  public void setLocalDocumentUri(
      @NonNull String taskId, @NonNull String docRole, @NonNull String localUri) {
    localDelegate.setLocalDocumentUri(taskId, docRole, localUri);
  }

  @Override
  public void applySyncedStoreSnapshot(@NonNull BosStore remoteStore) {
    localDelegate.applySyncedStoreSnapshot(remoteStore);
  }

  @NonNull
  @Override
  public List<CourierPartner> getCourierPartners() {
    return localDelegate.getCourierPartners();
  }

  @NonNull
  @Override
  public CourierPartner upsertCourierPartner(@NonNull String name, @Nullable String existingId) {
    CourierPartner saved = localDelegate.upsertCourierPartner(name, existingId);
    enqueueStorePush();
    return saved;
  }

  @Override
  public void deleteCourierPartner(@NonNull String partnerId) {
    localDelegate.deleteCourierPartner(partnerId);
    enqueueStorePush();
  }

  @Override
  public void configureCourierPartnerTracking(
      @NonNull String partnerId,
      @NonNull String trackingUrl,
      @NonNull String inputSelector,
      @Nullable String inputTagDescription) {
    localDelegate.configureCourierPartnerTracking(
        partnerId, trackingUrl, inputSelector, inputTagDescription);
    enqueueStorePush();
  }

  @Override
  public void setManualEntryEnabled(boolean enabled) {
    localDelegate.setManualEntryEnabled(enabled);
    enqueueStorePush();
  }

  @Override
  public void setShowSegmentSelector(boolean enabled) {
    localDelegate.setShowSegmentSelector(enabled);
    enqueueStorePush();
  }
}
