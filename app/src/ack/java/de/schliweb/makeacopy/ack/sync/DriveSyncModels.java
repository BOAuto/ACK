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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Pure Java sync DTOs, HMAC signing, deterministic store merge, and Drive path helpers. */
public final class DriveSyncModels {

  private DriveSyncModels() {}

  public static class PingResponse {
    public boolean ok;
    @Nullable public String error;
    public long serverEpochMs;
    @Nullable public String rootFolderName;
    public boolean hasMasterStore;
  }

  public static class StoreResponse {
    public boolean ok;
    @Nullable public String error;
    public long serverEpochMs;
    @Nullable public String sessionToken;
    @Nullable public BosUser user;
    @Nullable public BosStore store;
  }

  public static class UploadFileResponse {
    public boolean ok;
    @Nullable public String error;
    @Nullable public String fileId;
    @Nullable public String drivePath;
    @Nullable public String fileName;
    @Nullable public String mimeType;
  }

  public static class DownloadFileResponse {
    public boolean ok;
    @Nullable public String error;
    @Nullable public String fileId;
    @Nullable public String fileName;
    @Nullable public String mimeType;
    @Nullable public String base64Data;
  }

  public static class PendingSyncOp {
    public static final String OP_PUSH_STORE = "PUSH_STORE";
    public static final String OP_UPLOAD_FILE = "UPLOAD_FILE";

    public String id;
    public String opType;
    @Nullable public String taskId;
    public boolean isDocket;
    @Nullable public String localUri;
    public long createdAtEpochMs;

    public PendingSyncOp() {}

    public PendingSyncOp(
        @NonNull String id,
        @NonNull String opType,
        @Nullable String taskId,
        boolean isDocket,
        @Nullable String localUri,
        long createdAtEpochMs) {
      this.id = id;
      this.opType = opType;
      this.taskId = taskId;
      this.isDocket = isDocket;
      this.localUri = localUri;
      this.createdAtEpochMs = createdAtEpochMs;
    }
  }

  /** Resolves target Drive subfolder: {@code INV}, {@code DC}, or {@code DOCKETS}. */
  @NonNull
  public static String resolveDriveFolderKind(@NonNull DeliveryTask task, boolean isDocket) {
    if (isDocket) {
      return "DOCKETS";
    }
    if ((task.invoiceNumber != null && !task.invoiceNumber.trim().isEmpty())
        || "INV".equalsIgnoreCase(task.primaryDocType)) {
      return "INV";
    }
    return "DC";
  }

  /** Sanitizes segment directory name under {@code My Drive/Ack/}. */
  @NonNull
  public static String resolveDriveSegment(@NonNull DeliveryTask task) {
    String raw =
        (task.targetSegment != null && !task.targetSegment.trim().isEmpty())
            ? task.targetSegment
            : task.warehouseSegment;
    return sanitizePathPart(raw, "GEN").toUpperCase(Locale.ROOT);
  }

  /** Resolves financial year ({@code 25-26}, {@code 26-27}, ...) from task/doc refs or clock. */
  @NonNull
  public static String resolveDriveFinancialYear(@NonNull DeliveryTask task) {
    if (task.financialYear != null && !task.financialYear.trim().isEmpty()) {
      String clean = sanitizePathPart(task.financialYear, "");
      if (!clean.isEmpty()) return clean;
    }
    String fy = BosValidation.extractFinancialYear(task.invoiceNumber);
    if (fy == null) {
      fy = BosValidation.extractFinancialYear(task.challanNumber);
    }
    if (fy != null && !fy.isEmpty()) {
      return sanitizePathPart(fy, currentIndianFinancialYear());
    }
    return currentIndianFinancialYear();
  }

  @NonNull
  public static String currentIndianFinancialYear() {
    Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kolkata"));
    int year = cal.get(Calendar.YEAR);
    int monthZeroBased = cal.get(Calendar.MONTH);
    int startYear = monthZeroBased >= Calendar.APRIL ? year : year - 1;
    int endYear = startYear + 1;
    return String.format(Locale.ROOT, "%02d-%02d", startYear % 100, endYear % 100);
  }

  @NonNull
  public static String resolveDriveFileName(
      @NonNull DeliveryTask task, boolean isDocket, @Nullable String extension) {
    String docRef =
        (task.invoiceNumber != null && !task.invoiceNumber.trim().isEmpty())
            ? task.invoiceNumber.trim()
            : (task.challanNumber != null && !task.challanNumber.trim().isEmpty()
                ? task.challanNumber.trim()
                : (task.id != null ? task.id : "task"));
    String safeRef = docRef.replace('/', '_').replaceAll("[^a-zA-Z0-9._-]", "_");
    String ext =
        extension != null && !extension.trim().isEmpty()
            ? extension.trim().toLowerCase(Locale.ROOT)
            : (isDocket ? "jpg" : "pdf");
    if (ext.startsWith(".")) ext = ext.substring(1);
    return safeRef + (isDocket ? "_docket." : "_ack.") + ext;
  }

  @NonNull
  public static String sanitizePathPart(@Nullable String raw, @NonNull String fallback) {
    if (raw == null) return fallback;
    String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_-]", "");
    if (cleaned.length() > 32) {
      cleaned = cleaned.substring(0, 32);
    }
    return cleaned.isEmpty() ? fallback : cleaned;
  }

  /** Computes lowercase hex HMAC-SHA256 matching Apps Script {@code hmacSha256Hex_}. */
  @NonNull
  public static String computeHmacSha256Hex(@NonNull String secret, @NonNull String message) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      SecretKeySpec keySpec =
          new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
      mac.init(keySpec);
      byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
      return toHexLower(digest);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HMAC-SHA256 unavailable", e);
    }
  }

  @NonNull
  public static String sha256Hex(@NonNull String payload) {
    try {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
      return toHexLower(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 unavailable", e);
    }
  }

  @NonNull
  private static String toHexLower(byte[] bytes) {
    StringBuilder sb = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) {
      sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
    }
    return sb.toString();
  }

  /**
   * Deterministically merges {@code local} and {@code remote} stores while preserving newer task
   * updates and Drive file references from both sides.
   */
  @NonNull
  public static BosStore mergeStores(@NonNull BosStore local, @NonNull BosStore remote) {
    BosStore merged = new BosStore();
    boolean preferRemoteMeta = remote.syncVersion >= local.syncVersion;
    BosStore metaSource = preferRemoteMeta ? remote : local;

    merged.schemaVersion = Math.max(local.schemaVersion, remote.schemaVersion);
    merged.syncVersion = Math.max(local.syncVersion, remote.syncVersion);
    merged.lastSyncedEpochMs = Math.max(local.lastSyncedEpochMs, remote.lastSyncedEpochMs);
    merged.manualEntryEnabled = metaSource.manualEntryEnabled;
    merged.showSegmentSelector = metaSource.showSegmentSelector;

    for (BosUser u : !metaSource.users.isEmpty() ? metaSource.users : local.users) {
      merged.users.add(u.copy());
    }
    for (BosSegment s : !metaSource.segments.isEmpty() ? metaSource.segments : local.segments) {
      merged.segments.add(s.copy());
    }
    merged.roles.addAll(!metaSource.roles.isEmpty() ? metaSource.roles : local.roles);

    Map<String, CourierPartner> partnerMap = new LinkedHashMap<>();
    if (local.courierPartners != null) {
      for (CourierPartner p : local.courierPartners) {
        if (p != null && p.id != null) partnerMap.put(p.id, p.copy());
      }
    }
    if (remote.courierPartners != null) {
      for (CourierPartner p : remote.courierPartners) {
        if (p == null || p.id == null) continue;
        CourierPartner prev = partnerMap.get(p.id);
        if (prev == null || p.updatedAtEpochMs >= prev.updatedAtEpochMs) {
          partnerMap.put(p.id, p.copy());
        }
      }
    }
    merged.courierPartners = new ArrayList<>(partnerMap.values());

    Map<String, DeliveryTask> taskMap = new LinkedHashMap<>();
    if (local.tasks != null) {
      for (DeliveryTask t : local.tasks) {
        if (t != null && t.id != null) taskMap.put(t.id, t.copy());
      }
    }
    if (remote.tasks != null) {
      for (DeliveryTask r : remote.tasks) {
        if (r == null || r.id == null) continue;
        DeliveryTask prev = taskMap.get(r.id);
        if (prev == null) {
          taskMap.put(r.id, r.copy());
        } else {
          DeliveryTask winner =
              r.updatedAtEpochMs >= prev.updatedAtEpochMs ? r.copy() : prev.copy();
          DeliveryTask loser = r.updatedAtEpochMs >= prev.updatedAtEpochMs ? prev : r;
          if (isBlank(winner.ackDriveFileId) && !isBlank(loser.ackDriveFileId)) {
            winner.ackDriveFileId = loser.ackDriveFileId;
            winner.ackDrivePath = loser.ackDrivePath;
          }
          if (isBlank(winner.docketDriveFileId) && !isBlank(loser.docketDriveFileId)) {
            winner.docketDriveFileId = loser.docketDriveFileId;
            winner.docketDrivePath = loser.docketDrivePath;
          }
          if (isBlank(winner.attachedDocumentUri) && !isBlank(loser.attachedDocumentUri)) {
            winner.attachedDocumentUri = loser.attachedDocumentUri;
          }
          if (isBlank(winner.docketCopyUri) && !isBlank(loser.docketCopyUri)) {
            winner.docketCopyUri = loser.docketCopyUri;
          }
          winner.ackPresent =
              winner.ackPresent
                  || !isBlank(winner.ackDriveFileId)
                  || !isBlank(winner.attachedDocumentUri);
          taskMap.put(r.id, winner);
        }
      }
    }
    merged.tasks = new ArrayList<>(taskMap.values());
    return merged;
  }

  private static boolean isBlank(@Nullable String s) {
    return s == null || s.trim().isEmpty();
  }
}
