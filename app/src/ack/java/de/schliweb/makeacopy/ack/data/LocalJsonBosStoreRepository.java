/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.data;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Local JSON file-backed implementation of {@link BosStoreRepository}. Seeds from {@code
 * assets/bos_initial_data.json} on first launch and writes atomically to {@code
 * filesDir/ack_data/bos_store.json}.
 */
public class LocalJsonBosStoreRepository implements BosStoreRepository {

  private static final String SEED_ASSET_NAME = "bos_initial_data.json";
  private static final String STORE_DIR_NAME = "ack_data";
  private static final String STORE_FILE_NAME = "bos_store.json";

  public static final String SEGMENT_PAN_INDIA = "PanIndia";
  public static final String ROLE_SUPER_USER = "SuperUser";
  public static final String ROLE_WAREHOUSE = "warehouse";
  public static final String ROLE_DRIVER = "Driver";
  public static final String ROLE_COURIER = "courier";
  public static final String ROLE_INVOICE = "invoice";
  public static final String ROLE_VERIFY = "verify";
  public static final String DEFAULT_RESET_PASSCODE = "0000";

  private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
  private final Object lock = new Object();
  private final File storeFile;
  private final MutableLiveData<BosStore> storeLiveData = new MutableLiveData<>();
  private BosStore store;

  public LocalJsonBosStoreRepository(@NonNull Context context) {
    File dir = new File(context.getApplicationContext().getFilesDir(), STORE_DIR_NAME);
    this.storeFile = new File(dir, STORE_FILE_NAME);
    synchronized (lock) {
      this.store = loadOrSeedFromContext(context.getApplicationContext());
      ensureDefaultsPopulated(this.store);
      persistLocked();
      notifyStoreUpdatedLocked();
    }
  }

  /** Package-private constructor for JVM unit tests without an Android Context. */
  LocalJsonBosStoreRepository(@NonNull File storeFile, @Nullable BosStore initialSeed) {
    this.storeFile = storeFile;
    synchronized (lock) {
      if (storeFile.isFile() && storeFile.length() > 0) {
        this.store = readStoreFile(storeFile);
      } else {
        this.store = initialSeed != null ? initialSeed.copy() : createDefaultSeedStore();
      }
      ensureDefaultsPopulated(this.store);
      persistLocked();
      notifyStoreUpdatedLocked();
    }
  }

  @NonNull
  @Override
  public LiveData<BosStore> observeStore() {
    return storeLiveData;
  }

  @NonNull
  @Override
  public BosStore getSnapshot() {
    synchronized (lock) {
      return store.copy();
    }
  }

  @Nullable
  @Override
  public BosUser authenticate(@NonNull String phone, @NonNull String passcode) {
    String cleanPhone = BosValidation.trimOrEmpty(phone);
    String cleanPasscode = BosValidation.trimOrEmpty(passcode);
    synchronized (lock) {
      for (BosUser user : store.users) {
        if (cleanPhone.equals(user.phone) && cleanPasscode.equals(user.passcode)) {
          return user.copy();
        }
      }
      return null;
    }
  }

  @Nullable
  @Override
  public BosUser findUserByPhone(@NonNull String phone) {
    String cleanPhone = BosValidation.trimOrEmpty(phone);
    synchronized (lock) {
      for (BosUser user : store.users) {
        if (cleanPhone.equals(user.phone)) {
          return user.copy();
        }
      }
      return null;
    }
  }

  @Override
  public void upsertUser(@NonNull BosUser user, @Nullable String originalPhone) {
    String phone = BosValidation.trimOrEmpty(user.phone);
    String name = BosValidation.trimOrEmpty(user.name);
    String segment = BosValidation.trimOrEmpty(user.segment);
    String role = BosValidation.trimOrEmpty(user.role);
    String passcode = BosValidation.trimOrEmpty(user.passcode);

    if (!BosValidation.isValidPhone(phone)) {
      throw new IllegalArgumentException("Phone must be exactly 10 digits.");
    }
    if (name.isEmpty()) {
      throw new IllegalArgumentException("User name is required.");
    }
    if (segment.isEmpty()) {
      throw new IllegalArgumentException("Segment is required.");
    }
    if (role.isEmpty()) {
      throw new IllegalArgumentException("Role is required.");
    }
    if (!BosValidation.isValidPasscode(passcode)) {
      throw new IllegalArgumentException("Passcode must be exactly 4 digits.");
    }

    synchronized (lock) {
      String matchPhone =
          originalPhone != null && !originalPhone.trim().isEmpty() ? originalPhone.trim() : phone;
      int existingIdx = -1;
      for (int i = 0; i < store.users.size(); i++) {
        BosUser candidate = store.users.get(i);
        if (candidate.phone.equals(phone) && !candidate.phone.equals(matchPhone)) {
          throw new IllegalArgumentException("A user with phone " + phone + " already exists.");
        }
        if (candidate.phone.equals(matchPhone)) {
          existingIdx = i;
        }
      }

      BosUser saved = new BosUser(phone, name, segment, role, passcode);
      if (existingIdx >= 0) {
        store.users.set(existingIdx, saved);
      } else {
        store.users.add(saved);
      }
      persistAndNotifyLocked();
    }
  }

  @Override
  public void deleteUser(@NonNull String phone) {
    String cleanPhone = BosValidation.trimOrEmpty(phone);
    synchronized (lock) {
      BosUser target = null;
      int superUserCount = 0;
      for (BosUser u : store.users) {
        if (ROLE_SUPER_USER.equalsIgnoreCase(u.role)) {
          superUserCount++;
        }
        if (cleanPhone.equals(u.phone)) {
          target = u;
        }
      }
      if (target == null) return;
      if (ROLE_SUPER_USER.equalsIgnoreCase(target.role) && superUserCount <= 1) {
        throw new IllegalStateException("Cannot delete the last SuperUser.");
      }
      store.users.remove(target);
      persistAndNotifyLocked();
    }
  }

  @Override
  public void upsertSegment(@NonNull BosSegment segment, @Nullable String originalName) {
    String name = BosValidation.trimOrEmpty(segment.name);
    String inv = BosValidation.normalizePrefix(segment.invoicePrefix);
    String chal = BosValidation.normalizePrefix(segment.challanPrefix);
    if (name.isEmpty()) {
      throw new IllegalArgumentException("Segment name is required.");
    }
    boolean isPanIndia = SEGMENT_PAN_INDIA.equalsIgnoreCase(name);
    if (!isPanIndia) {
      if (!BosValidation.isValidFourLetterPrefix(inv)) {
        throw new IllegalArgumentException("Invoice prefix must be exactly 4 letters.");
      }
      if (!BosValidation.isValidFourLetterPrefix(chal)) {
        throw new IllegalArgumentException("Delivery challan prefix must be exactly 4 letters.");
      }
    } else {
      inv = "";
      chal = "";
    }

    synchronized (lock) {
      String matchName =
          originalName != null && !originalName.trim().isEmpty() ? originalName.trim() : name;
      int existingIdx = -1;
      for (int i = 0; i < store.segments.size(); i++) {
        BosSegment candidate = store.segments.get(i);
        if (candidate.name.equalsIgnoreCase(name) && !candidate.name.equalsIgnoreCase(matchName)) {
          throw new IllegalArgumentException("Segment " + name + " already exists.");
        }
        if (candidate.name.equalsIgnoreCase(matchName)) {
          existingIdx = i;
        } else if (!isPanIndia && candidate.hasSeries()) {
          if (inv.equalsIgnoreCase(candidate.invoicePrefix)
              || inv.equalsIgnoreCase(candidate.challanPrefix)) {
            throw new IllegalArgumentException(
                "Invoice prefix " + inv + " is already used by segment " + candidate.name + ".");
          }
          if (chal.equalsIgnoreCase(candidate.invoicePrefix)
              || chal.equalsIgnoreCase(candidate.challanPrefix)) {
            throw new IllegalArgumentException(
                "Challan prefix " + chal + " is already used by segment " + candidate.name + ".");
          }
        }
      }
      BosSegment saved = new BosSegment(name, inv, chal);
      if (existingIdx >= 0) {
        String oldName = store.segments.get(existingIdx).name;
        store.segments.set(existingIdx, saved);
        if (!oldName.equals(name)) {
          for (BosUser u : store.users) {
            if (oldName.equalsIgnoreCase(u.segment)) u.segment = name;
          }
        }
      } else {
        store.segments.add(saved);
      }
      persistAndNotifyLocked();
    }
  }

  @Override
  public void deleteSegment(@NonNull String name) {
    String clean = BosValidation.trimOrEmpty(name);
    synchronized (lock) {
      if (SEGMENT_PAN_INDIA.equalsIgnoreCase(clean)) {
        throw new IllegalStateException("Cannot delete PanIndia segment.");
      }
      store.segments.removeIf(s -> clean.equalsIgnoreCase(s.name));
      persistAndNotifyLocked();
    }
  }

  @Override
  public void upsertRole(@NonNull BosRole role, @Nullable String originalName) {
    String name = BosValidation.trimOrEmpty(role.name);
    if (name.isEmpty()) {
      throw new IllegalArgumentException("Role name is required.");
    }
    synchronized (lock) {
      String matchName =
          originalName != null && !originalName.trim().isEmpty() ? originalName.trim() : name;
      int existingIdx = -1;
      for (int i = 0; i < store.roles.size(); i++) {
        BosRole candidate = store.roles.get(i);
        if (candidate.name.equalsIgnoreCase(name) && !candidate.name.equalsIgnoreCase(matchName)) {
          throw new IllegalArgumentException("Role " + name + " already exists.");
        }
        if (candidate.name.equalsIgnoreCase(matchName)) {
          existingIdx = i;
        }
      }
      BosRole saved = new BosRole(name);
      if (existingIdx >= 0) {
        String oldName = store.roles.get(existingIdx).name;
        store.roles.set(existingIdx, saved);
        if (!oldName.equals(name)) {
          for (BosUser u : store.users) {
            if (oldName.equalsIgnoreCase(u.role)) u.role = name;
          }
        }
      } else {
        store.roles.add(saved);
      }
      persistAndNotifyLocked();
    }
  }

  @Override
  public void deleteRole(@NonNull String name) {
    String clean = BosValidation.trimOrEmpty(name);
    synchronized (lock) {
      if (ROLE_SUPER_USER.equalsIgnoreCase(clean)) {
        throw new IllegalStateException("Cannot delete SuperUser role.");
      }
      store.roles.removeIf(r -> clean.equalsIgnoreCase(r.name));
      persistAndNotifyLocked();
    }
  }

  @NonNull
  @Override
  public List<BosUser> getDriversForSegment(@NonNull String segment) {
    String cleanSeg = BosValidation.trimOrEmpty(segment);
    synchronized (lock) {
      List<BosUser> result = new ArrayList<>();
      for (BosUser u : store.users) {
        if (ROLE_DRIVER.equalsIgnoreCase(u.role)
            && (SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
                || cleanSeg.equalsIgnoreCase(u.segment))) {
          result.add(u.copy());
        }
      }
      result.sort(Comparator.comparing(u -> u.name.toLowerCase(Locale.ROOT)));
      return result;
    }
  }

  @NonNull
  @Override
  public List<BosUser> getVerifiersForSegment(@NonNull String segment) {
    String cleanSeg = BosValidation.trimOrEmpty(segment);
    synchronized (lock) {
      List<BosUser> scoped = new ArrayList<>();
      List<BosUser> allVerifiers = new ArrayList<>();
      for (BosUser u : store.users) {
        if (ROLE_VERIFY.equalsIgnoreCase(u.role)) {
          allVerifiers.add(u.copy());
          if (SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
              || SEGMENT_PAN_INDIA.equalsIgnoreCase(u.segment)
              || cleanSeg.equalsIgnoreCase(u.segment)) {
            scoped.add(u.copy());
          }
        }
      }
      List<BosUser> result = !scoped.isEmpty() ? scoped : allVerifiers;
      result.sort(Comparator.comparing(u -> u.name.toLowerCase(Locale.ROOT)));
      return result;
    }
  }

  @Override
  public void resetDriverPasscode(@NonNull String driverPhone) {
    String cleanPhone = BosValidation.trimOrEmpty(driverPhone);
    synchronized (lock) {
      for (BosUser u : store.users) {
        if (cleanPhone.equals(u.phone)) {
          u.passcode = DEFAULT_RESET_PASSCODE;
          persistAndNotifyLocked();
          return;
        }
      }
      throw new IllegalArgumentException("Driver not found: " + cleanPhone);
    }
  }

  @NonNull
  @Override
  public DeliveryTask assignDeliveryTask(@NonNull DeliveryTask task) {
    synchronized (lock) {
      DeliveryTask saved = prepareTaskLocked(task, System.currentTimeMillis());
      store.tasks.add(saved);
      persistAndNotifyLocked();
      return saved.copy();
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> assignDeliveryTasksBatch(@NonNull List<DeliveryTask> tasks) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      List<DeliveryTask> savedList = new ArrayList<>(tasks.size());
      for (DeliveryTask t : tasks) {
        DeliveryTask saved = prepareTaskLocked(t, now);
        store.tasks.add(saved);
        savedList.add(saved.copy());
      }
      persistAndNotifyLocked();
      return savedList;
    }
  }

  private DeliveryTask prepareTaskLocked(DeliveryTask task, long now) {
    DeliveryTask saved = task.copy();
    if (saved.id == null || saved.id.trim().isEmpty()) {
      saved.id = UUID.randomUUID().toString();
    }
    saved.createdAtEpochMs = now;
    saved.updatedAtEpochMs = now;
    if (saved.status == null || saved.status.isEmpty()) {
      saved.status =
          DeliveryTask.FULFILLMENT_COURIER.equals(saved.fulfillmentType)
              ? DeliveryTask.STATUS_COURIER_DISPATCHED
              : DeliveryTask.STATUS_ASSIGNED;
    }

    int nextOrder = 0;
    if (DeliveryTask.FULFILLMENT_DRIVER.equals(saved.fulfillmentType)
        && saved.driverPhone != null) {
      for (DeliveryTask existing : store.tasks) {
        if (saved.driverPhone.equals(existing.driverPhone)) {
          nextOrder = Math.max(nextOrder, existing.orderIndex + 1);
        }
      }
    }
    saved.orderIndex = nextOrder;
    return saved;
  }

  @NonNull
  @Override
  public List<DeliveryTask> getTasksForDriver(@NonNull String driverPhone) {
    String cleanPhone = BosValidation.trimOrEmpty(driverPhone);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)
            && cleanPhone.equals(t.driverPhone)
            && !DeliveryTask.HANDOVER_RECEIVED.equals(t.handoverStage)) {
          result.add(t.copy());
        }
      }
      result.sort(
          Comparator.comparingInt((DeliveryTask t) -> t.orderIndex)
              .thenComparingLong(t -> t.createdAtEpochMs));
      return result;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getTasksForSegmentScope(@NonNull String warehouseSegment) {
    String cleanSeg = BosValidation.trimOrEmpty(warehouseSegment);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)) {
          continue;
        }
        if (SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
            || cleanSeg.equalsIgnoreCase(t.warehouseSegment)
            || cleanSeg.equalsIgnoreCase(t.targetSegment)) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.createdAtEpochMs, a.createdAtEpochMs));
      return result;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getCourierTasksForSegmentScope(@NonNull String segment) {
    String cleanSeg = BosValidation.trimOrEmpty(segment);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)
            && (SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
                || cleanSeg.equalsIgnoreCase(t.warehouseSegment)
                || cleanSeg.equalsIgnoreCase(t.targetSegment))) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.createdAtEpochMs, a.createdAtEpochMs));
      return result;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getTasksPendingVerifyForVerifier(
      @NonNull String verifierPhone, @NonNull String verifierSegment) {
    String cleanPhone = BosValidation.trimOrEmpty(verifierPhone);
    String cleanSeg = BosValidation.trimOrEmpty(verifierSegment);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (!DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage)) {
          continue;
        }
        if (t.handoverVerifierPhone != null && !t.handoverVerifierPhone.trim().isEmpty()) {
          if (cleanPhone.equals(t.handoverVerifierPhone.trim())) {
            result.add(t.copy());
          }
        } else if (SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
            || cleanSeg.equalsIgnoreCase(t.warehouseSegment)
            || cleanSeg.equalsIgnoreCase(t.targetSegment)) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
      return result;
    }
  }

  @Nullable
  @Override
  public DeliveryTask findTaskById(@NonNull String taskId) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          return t.copy();
        }
      }
      return null;
    }
  }

  @Override
  public void reorderDriverTasks(
      @NonNull String driverPhone, @NonNull List<String> orderedTaskIds) {
    String cleanPhone = BosValidation.trimOrEmpty(driverPhone);
    synchronized (lock) {
      Map<String, Integer> orderMap = new HashMap<>();
      for (int i = 0; i < orderedTaskIds.size(); i++) {
        orderMap.put(orderedTaskIds.get(i), i);
      }
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (cleanPhone.equals(t.driverPhone) && orderMap.containsKey(t.id)) {
          t.orderIndex = orderMap.get(t.id);
          t.updatedAtEpochMs = now;
        }
      }
      persistAndNotifyLocked();
    }
  }

  @Override
  public void markTaskDeliveredWithAck(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.status = DeliveryTask.STATUS_DELIVERED_WITH_ACK;
          t.handoverStage = null;
          t.handoverVerifierPhone = null;
          t.handoverVerifierName = null;
          t.attachedDocumentUri = documentUri;
          t.attachedDocumentTitle = documentTitle;
          t.attachedOcrText = ocrText;
          t.updatedAtEpochMs = System.currentTimeMillis();
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void markTaskDeliveredWithoutAck(@NonNull String taskId, @Nullable String note) {
    updateDriverNonAckStatus(taskId, DeliveryTask.STATUS_DELIVERED_WITHOUT_ACK, note);
  }

  @Override
  public void markTaskUndelivered(@NonNull String taskId, @Nullable String note) {
    updateDriverNonAckStatus(taskId, DeliveryTask.STATUS_UNDELIVERED, note);
  }

  private void updateDriverNonAckStatus(
      @NonNull String taskId, @NonNull String status, @Nullable String note) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.status = status;
          t.note = note;
          t.handoverStage = null;
          t.handoverVerifierPhone = null;
          t.handoverVerifierName = null;
          t.attachedDocumentUri = null;
          t.attachedDocumentTitle = null;
          t.attachedOcrText = null;
          t.updatedAtEpochMs = System.currentTimeMillis();
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void submitDriverHandover(
      @NonNull List<String> taskIds, @NonNull String verifierPhone, @Nullable String verifierName) {
    String cleanVerifierPhone = BosValidation.trimOrEmpty(verifierPhone);
    if (taskIds.isEmpty() || cleanVerifierPhone.isEmpty()) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      for (DeliveryTask t : store.tasks) {
        boolean hasUploadedDoc =
            DeliveryTask.STATUS_DELIVERED_WITH_ACK.equals(t.status)
                && t.attachedDocumentUri != null
                && !t.attachedDocumentUri.trim().isEmpty();
        if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)
            && taskIds.contains(t.id)
            && hasUploadedDoc) {
          t.handoverStage = DeliveryTask.HANDOVER_PENDING_VERIFY;
          t.handoverVerifierPhone = cleanVerifierPhone;
          t.handoverVerifierName = verifierName;
          t.updatedAtEpochMs = now;
          changed = true;
        }
      }
      if (changed) {
        persistAndNotifyLocked();
      }
    }
  }

  @Override
  public void markVerifierHandoverReceived(@NonNull String taskId) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.handoverStage = DeliveryTask.HANDOVER_RECEIVED;
          t.updatedAtEpochMs = System.currentTimeMillis();
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void updateCourierTaskStatus(@NonNull String taskId, @NonNull String status) {
    updateTaskStatus(taskId, status, null);
  }

  @Override
  public void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.status = DeliveryTask.STATUS_COURIER_ACK_RECEIVED;
          t.handoverStage = DeliveryTask.HANDOVER_PENDING_VERIFY;
          t.attachedDocumentUri = documentUri;
          t.attachedDocumentTitle = documentTitle;
          t.attachedOcrText = ocrText;
          t.updatedAtEpochMs = System.currentTimeMillis();
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void setManualEntryEnabled(boolean enabled) {
    synchronized (lock) {
      store.manualEntryEnabled = enabled;
      persistAndNotifyLocked();
    }
  }

  @Override
  public void setShowSegmentSelector(boolean enabled) {
    synchronized (lock) {
      store.showSegmentSelector = enabled;
      persistAndNotifyLocked();
    }
  }

  private void updateTaskStatus(
      @NonNull String taskId, @NonNull String status, @Nullable String note) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.status = status;
          t.note = note;
          t.updatedAtEpochMs = System.currentTimeMillis();
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  private BosStore loadOrSeedFromContext(Context context) {
    if (storeFile.isFile() && storeFile.length() > 0) {
      try {
        return readStoreFile(storeFile);
      } catch (RuntimeException ignored) {
        // Fall through to re-seed if file is unreadable/corrupted
      }
    }
    try (InputStream is = context.getAssets().open(SEED_ASSET_NAME);
        InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
      BosStore seeded = gson.fromJson(reader, BosStore.class);
      return seeded != null ? seeded : createDefaultSeedStore();
    } catch (IOException e) {
      return createDefaultSeedStore();
    }
  }

  private BosStore readStoreFile(File file) {
    try (FileInputStream fis = new FileInputStream(file);
        InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
      BosStore parsed = gson.fromJson(reader, BosStore.class);
      return parsed != null ? parsed : createDefaultSeedStore();
    } catch (IOException e) {
      throw new IllegalStateException("Failed to read BOS store JSON", e);
    }
  }

  private void ensureDefaultsPopulated(BosStore target) {
    if (target.users == null) target.users = new ArrayList<>();
    if (target.segments == null) target.segments = new ArrayList<>();
    if (target.roles == null) target.roles = new ArrayList<>();
    if (target.tasks == null) target.tasks = new ArrayList<>();

    if (target.segments.isEmpty()) {
      target.segments.addAll(defaultSegments());
    } else {
      for (BosSegment s : target.segments) {
        if ("PUN".equalsIgnoreCase(s.name)
            && "MUSI".equalsIgnoreCase(s.invoicePrefix)
            && "MUDC".equalsIgnoreCase(s.challanPrefix)) {
          s.invoicePrefix = "PUSI";
          s.challanPrefix = "PUDC";
        }
      }
    }
    if (target.roles.isEmpty()) {
      target.roles.addAll(defaultRoles());
    } else {
      boolean hasCourier = false;
      for (BosRole r : target.roles) {
        if (ROLE_COURIER.equalsIgnoreCase(r.name)) {
          hasCourier = true;
          break;
        }
      }
      if (!hasCourier) {
        target.roles.add(new BosRole(ROLE_COURIER));
      }
    }
    boolean hasSuperUser = false;
    for (BosUser u : target.users) {
      if (ROLE_SUPER_USER.equalsIgnoreCase(u.role)) {
        hasSuperUser = true;
        break;
      }
    }
    if (!hasSuperUser) {
      target.users.add(
          new BosUser(
              "8792879325",
              "Sujit Kumar",
              SEGMENT_PAN_INDIA,
              ROLE_SUPER_USER,
              DEFAULT_RESET_PASSCODE));
    }
  }

  public static BosStore createDefaultSeedStore() {
    BosStore s = new BosStore();
    s.schemaVersion = 1;
    s.users.add(
        new BosUser(
            "8792879325",
            "Sujit Kumar",
            SEGMENT_PAN_INDIA,
            ROLE_SUPER_USER,
            DEFAULT_RESET_PASSCODE));
    s.segments.addAll(defaultSegments());
    s.roles.addAll(defaultRoles());
    return s;
  }

  private static List<BosSegment> defaultSegments() {
    return Arrays.asList(
        new BosSegment("BLR", "BOSI", "BODC"),
        new BosSegment("MUM", "MUSI", "MUDC"),
        new BosSegment("PUN", "PUSI", "PUDC"),
        new BosSegment("DEL", "DESI", "DEDC"),
        new BosSegment("KOL", "KOSI", "KODC"),
        new BosSegment("HYD", "HYSI", "HYDC"),
        new BosSegment("CHE", "CHSI", "CHDC"),
        new BosSegment(SEGMENT_PAN_INDIA, "", ""));
  }

  private static List<BosRole> defaultRoles() {
    return Arrays.asList(
        new BosRole(ROLE_SUPER_USER),
        new BosRole(ROLE_WAREHOUSE),
        new BosRole(ROLE_DRIVER),
        new BosRole(ROLE_COURIER),
        new BosRole("verify"),
        new BosRole("invoice"));
  }

  private void persistAndNotifyLocked() {
    persistLocked();
    notifyStoreUpdatedLocked();
  }

  private void notifyStoreUpdatedLocked() {
    try {
      storeLiveData.postValue(store.copy());
    } catch (RuntimeException ignored) {
      // Plain JVM unit tests without MainLooper/InstantTaskExecutorRule skip LiveData dispatch.
    }
  }

  private void persistLocked() {
    File parent = storeFile.getParentFile();
    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
      throw new IllegalStateException("Cannot create store directory: " + parent);
    }
    File tmpFile = new File(storeFile.getParentFile(), storeFile.getName() + ".tmp");
    try (FileOutputStream fos = new FileOutputStream(tmpFile);
        OutputStreamWriter writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
      gson.toJson(store, writer);
      writer.flush();
    } catch (IOException e) {
      throw new IllegalStateException("Failed writing BOS store JSON", e);
    }
    if (storeFile.exists() && !storeFile.delete()) {
      throw new IllegalStateException("Failed replacing BOS store JSON");
    }
    if (!tmpFile.renameTo(storeFile)) {
      throw new IllegalStateException("Failed renaming temp BOS store JSON");
    }
  }
}
