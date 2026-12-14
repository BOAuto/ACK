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
  public static final String ROLE_ORDER = "order";
  public static final String ROLE_SCANNER = "Scanner";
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
    return getUsersByRoleForSegment(ROLE_VERIFY, segment);
  }

  @NonNull
  @Override
  public List<BosUser> getOrderUsersForSegment(@NonNull String segment) {
    return getUsersByRoleForSegment(ROLE_ORDER, segment);
  }

  @NonNull
  @Override
  public List<BosUser> getCourierUsersForSegment(@NonNull String segment) {
    return getUsersByRoleForSegment(ROLE_COURIER, segment);
  }

  @NonNull
  @Override
  public List<BosUser> getInvoiceUsersForSegment(@NonNull String segment) {
    return getUsersByRoleForSegment(ROLE_INVOICE, segment);
  }

  private List<BosUser> getUsersByRoleForSegment(
      @NonNull String roleName, @NonNull String segment) {
    String cleanSeg = BosValidation.trimOrEmpty(segment);
    synchronized (lock) {
      List<BosUser> scoped = new ArrayList<>();
      List<BosUser> allMatchingRole = new ArrayList<>();
      for (BosUser u : store.users) {
        if (roleName.equalsIgnoreCase(u.role)) {
          allMatchingRole.add(u.copy());
          if (SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
              || SEGMENT_PAN_INDIA.equalsIgnoreCase(u.segment)
              || cleanSeg.equalsIgnoreCase(u.segment)) {
            scoped.add(u.copy());
          }
        }
      }
      List<BosUser> result = !scoped.isEmpty() ? scoped : allMatchingRole;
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

    if (saved.primaryDocType == null || saved.primaryDocType.isEmpty()) {
      if (isNonEmpty(saved.invoiceNumber)) {
        saved.primaryDocType = "INV";
      } else if (isNonEmpty(saved.challanNumber)) {
        saved.primaryDocType = "DC";
      }
    }
    if (saved.financialYear == null || saved.financialYear.isEmpty()) {
      String fy = BosValidation.extractFinancialYear(saved.invoiceNumber);
      if (fy == null) {
        fy = BosValidation.extractFinancialYear(saved.challanNumber);
      }
      saved.financialYear = fy;
    }
    saved.ackPresent = hasAckContent(saved);
    if (saved.custodyHistory == null) {
      saved.custodyHistory = new ArrayList<>();
    }

    if (DeliveryTask.FULFILLMENT_DRIVER.equals(saved.fulfillmentType)) {
      saved.custodyState = DeliveryTask.CUSTODY_HELD;
      String driverName =
          isNonEmpty(saved.driverName) ? saved.driverName : findUserNameLocked(saved.driverPhone);
      saved.driverName = driverName;
      saved.currentHolder = new CustodyHolder(ROLE_DRIVER, saved.driverPhone, driverName);
      saved.pendingTarget = null;
    } else {
      saved.custodyState = DeliveryTask.CUSTODY_UNCLAIMED;
      saved.currentHolder = null;
      saved.pendingTarget = null;
    }
    String creatorName = findUserNameLocked(saved.createdByPhone);
    appendCustodyEvent(
        saved, "ASSIGNED", ROLE_WAREHOUSE, saved.createdByPhone, creatorName, null, now);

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
        boolean visibleToDriver =
            t.handoverStage == null
                || t.handoverStage.isEmpty()
                || DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage);
        if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)
            && cleanPhone.equals(t.driverPhone)
            && visibleToDriver) {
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
        if (matchesSegmentScope(cleanSeg, t)) {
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
            && !isAcceptedByInvoice(t.handoverStage)
            && matchesSegmentScope(cleanSeg, t)) {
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
        if (matchesAssigneeOrScope(t.handoverVerifierPhone, cleanPhone, cleanSeg, t)) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
      return result;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getVerifyTasksForUser(
      @NonNull String verifierPhone, @NonNull String verifierSegment) {
    String cleanPhone = BosValidation.trimOrEmpty(verifierPhone);
    String cleanSeg = BosValidation.trimOrEmpty(verifierSegment);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)) {
          continue;
        }
        boolean inVerifyPipeline =
            DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage)
                || DeliveryTask.HANDOVER_VERIFIER_ACCEPTED.equals(t.handoverStage)
                || DeliveryTask.HANDOVER_VERIFIED.equals(t.handoverStage)
                || DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(t.handoverStage)
                || DeliveryTask.ORDER_PENDING_ACCEPT.equals(t.handoverStage)
                || DeliveryTask.INVOICE_PENDING_ACCEPT.equals(t.handoverStage);
        if (inVerifyPipeline
            && matchesAssigneeOrScope(t.handoverVerifierPhone, cleanPhone, cleanSeg, t)) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
      return result;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getOrderTasksForUser(
      @NonNull String orderPhone, @NonNull String orderSegment) {
    String cleanPhone = BosValidation.trimOrEmpty(orderPhone);
    String cleanSeg = BosValidation.trimOrEmpty(orderSegment);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        boolean inOrderPipeline =
            DeliveryTask.ORDER_PENDING_ACCEPT.equals(t.handoverStage)
                || DeliveryTask.ORDER_ACCEPTED.equals(t.handoverStage);
        if (inOrderPipeline
            && matchesAssigneeOrScope(t.orderAssigneePhone, cleanPhone, cleanSeg, t)) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
      return result;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> getInvoiceTasksForUser(
      @NonNull String invoicePhone, @NonNull String invoiceSegment) {
    String cleanPhone = BosValidation.trimOrEmpty(invoicePhone);
    String cleanSeg = BosValidation.trimOrEmpty(invoiceSegment);
    synchronized (lock) {
      List<DeliveryTask> result = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (DeliveryTask.INVOICE_PENDING_ACCEPT.equals(t.handoverStage)) {
          if (matchesAssigneeOrScope(t.invoiceAssigneePhone, cleanPhone, cleanSeg, t)) {
            result.add(t.copy());
          }
        } else if (isAcceptedByInvoice(t.handoverStage) && matchesSegmentScope(cleanSeg, t)) {
          result.add(t.copy());
        }
      }
      result.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
      return result;
    }
  }

  private static boolean isAcceptedByInvoice(@Nullable String stage) {
    return DeliveryTask.INVOICE_STAGE_NEW.equals(stage)
        || DeliveryTask.INVOICE_STAGE_MONTHEND.equals(stage)
        || DeliveryTask.INVOICE_STAGE_PO_BASED.equals(stage)
        || DeliveryTask.INVOICE_STAGE_INVOICED.equals(stage);
  }

  private static boolean matchesSegmentScope(String cleanSeg, DeliveryTask t) {
    return SEGMENT_PAN_INDIA.equalsIgnoreCase(cleanSeg)
        || cleanSeg.equalsIgnoreCase(t.warehouseSegment)
        || cleanSeg.equalsIgnoreCase(t.targetSegment);
  }

  private static boolean matchesAssigneeOrScope(
      @Nullable String assigneePhone, String cleanPhone, String cleanSeg, DeliveryTask t) {
    if (assigneePhone != null && !assigneePhone.trim().isEmpty()) {
      return cleanPhone.equals(assigneePhone.trim());
    }
    return matchesSegmentScope(cleanSeg, t);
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

  @NonNull
  @Override
  public List<String> getExistingDocRefs() {
    synchronized (lock) {
      List<String> refs = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        if (isNonEmpty(t.invoiceNumber)) {
          refs.add(t.invoiceNumber.trim());
        }
        if (isNonEmpty(t.challanNumber)) {
          refs.add(t.challanNumber.trim());
        }
      }
      return refs;
    }
  }

  @NonNull
  @Override
  public List<DeliveryTask> findTasksByBaseDocRef(@NonNull String query) {
    String cleanQ = BosValidation.trimOrEmpty(query).toUpperCase(Locale.ROOT);
    if (cleanQ.isEmpty()) return new ArrayList<>();
    String cleanBase = BosValidation.stripDuplicateSuffix(cleanQ);
    synchronized (lock) {
      List<DeliveryTask> out = new ArrayList<>();
      for (DeliveryTask t : store.tasks) {
        String inv = t.invoiceNumber != null ? t.invoiceNumber.trim().toUpperCase(Locale.ROOT) : "";
        String dc = t.challanNumber != null ? t.challanNumber.trim().toUpperCase(Locale.ROOT) : "";
        String company =
            t.customerCompany != null ? t.customerCompany.trim().toUpperCase(Locale.ROOT) : "";
        String awb = t.awbNumber != null ? t.awbNumber.trim().toUpperCase(Locale.ROOT) : "";
        boolean match =
            (!inv.isEmpty()
                    && (inv.contains(cleanQ)
                        || BosValidation.stripDuplicateSuffix(inv).equals(cleanBase)))
                || (!dc.isEmpty()
                    && (dc.contains(cleanQ)
                        || BosValidation.stripDuplicateSuffix(dc).equals(cleanBase)))
                || (!company.isEmpty() && company.contains(cleanQ))
                || (!awb.isEmpty() && awb.contains(cleanQ));
        if (match) {
          out.add(t.copy());
        }
      }
      out.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
      return out;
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
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.status = DeliveryTask.STATUS_DELIVERED_WITH_ACK;
          t.handoverStage = null;
          t.handoverVerifierPhone = null;
          t.handoverVerifierName = null;
          t.attachedDocumentUri = documentUri;
          t.attachedDocumentTitle = documentTitle;
          t.attachedOcrText = ocrText;
          t.ackPresent = hasAckContent(t);
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder =
              resolveActorLocked(ROLE_DRIVER, t.driverPhone, t.driverName, null, null);
          t.pendingTarget = null;
          appendCustodyEvent(
              t,
              "ACK_UPLOADED",
              ROLE_DRIVER,
              t.driverPhone,
              t.currentHolder.name,
              documentTitle,
              now);
          t.updatedAtEpochMs = now;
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
      long now = System.currentTimeMillis();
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
          t.ackDriveFileId = null;
          t.ackDrivePath = null;
          t.ackPresent = false;
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder =
              resolveActorLocked(ROLE_DRIVER, t.driverPhone, t.driverName, null, null);
          t.pendingTarget = null;
          appendCustodyEvent(
              t, status, ROLE_DRIVER, t.driverPhone, t.currentHolder.name, note, now);
          t.updatedAtEpochMs = now;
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
      String resolvedVerifierName =
          isNonEmpty(verifierName) ? verifierName.trim() : findUserNameLocked(cleanVerifierPhone);
      for (DeliveryTask t : store.tasks) {
        boolean hasUploadedDoc =
            DeliveryTask.STATUS_DELIVERED_WITH_ACK.equals(t.status) && hasAckContent(t);
        if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)
            && taskIds.contains(t.id)
            && hasUploadedDoc) {
          t.handoverStage = DeliveryTask.HANDOVER_PENDING_VERIFY;
          t.handoverVerifierPhone = cleanVerifierPhone;
          t.handoverVerifierName = resolvedVerifierName;
          t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
          t.currentHolder =
              resolveActorLocked(ROLE_DRIVER, t.driverPhone, t.driverName, null, null);
          t.pendingTarget =
              new CustodyHolder(ROLE_VERIFY, cleanVerifierPhone, resolvedVerifierName);
          appendCustodyEvent(
              t, "HANDOVER_INITIATED", ROLE_DRIVER, t.driverPhone, t.currentHolder.name, null, now);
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
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.handoverStage = DeliveryTask.HANDOVER_RECEIVED;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_VERIFY, t.handoverVerifierPhone, t.handoverVerifierName, null, null);
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "HANDOVER_RECEIVED", ROLE_VERIFY, holder.phone, holder.name, null, now);
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void acceptVerifyHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      for (DeliveryTask t : store.tasks) {
        if (taskIds.contains(t.id)
            && DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage)) {
          t.handoverStage = DeliveryTask.HANDOVER_VERIFIER_ACCEPTED;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_VERIFY,
                  actorPhone,
                  actorName,
                  t.handoverVerifierPhone,
                  t.handoverVerifierName);
          if (isNonEmpty(holder.phone)) {
            t.handoverVerifierPhone = holder.phone;
            t.handoverVerifierName = holder.name;
          }
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "HANDOVER_ACCEPTED", ROLE_VERIFY, holder.phone, holder.name, null, now);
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
  public void markVerifyApproved(
      @NonNull String taskId, @Nullable String actorPhone, @Nullable String actorName) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.handoverStage = DeliveryTask.HANDOVER_VERIFIED;
          t.attentionReason = null;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_VERIFY,
                  actorPhone,
                  actorName,
                  t.handoverVerifierPhone,
                  t.handoverVerifierName);
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(t, "VERIFIED", ROLE_VERIFY, holder.phone, holder.name, null, now);
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void markVerifyNeedsAttention(
      @NonNull String taskId,
      @Nullable String reason,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.handoverStage = DeliveryTask.HANDOVER_NEEDS_ATTENTION;
          t.attentionReason =
              reason != null && !reason.trim().isEmpty() ? reason.trim() : "Needs Attention";
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_VERIFY,
                  actorPhone,
                  actorName,
                  t.handoverVerifierPhone,
                  t.handoverVerifierName);
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "NEEDS_ATTENTION", ROLE_VERIFY, holder.phone, holder.name, t.attentionReason, now);
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void submitVerifyToInvoice(
      @NonNull List<String> taskIds,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    String cleanPhone = BosValidation.trimOrEmpty(invoicePhone);
    if (taskIds.isEmpty() || cleanPhone.isEmpty()) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      String resolvedInvoiceName =
          isNonEmpty(invoiceName) ? invoiceName.trim() : findUserNameLocked(cleanPhone);
      for (DeliveryTask t : store.tasks) {
        if (taskIds.contains(t.id) && DeliveryTask.HANDOVER_VERIFIED.equals(t.handoverStage)) {
          t.handoverStage = DeliveryTask.INVOICE_PENDING_ACCEPT;
          t.invoiceAssigneePhone = cleanPhone;
          t.invoiceAssigneeName = resolvedInvoiceName;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_VERIFY,
                  actorPhone,
                  actorName,
                  t.handoverVerifierPhone,
                  t.handoverVerifierName);
          t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
          t.currentHolder = holder;
          t.pendingTarget = new CustodyHolder(ROLE_INVOICE, cleanPhone, resolvedInvoiceName);
          appendCustodyEvent(
              t, "HANDOVER_INITIATED", ROLE_VERIFY, holder.phone, holder.name, null, now);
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
  public void submitVerifyToOrder(
      @NonNull List<String> taskIds,
      @NonNull String orderPhone,
      @Nullable String orderName,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    String cleanPhone = BosValidation.trimOrEmpty(orderPhone);
    if (taskIds.isEmpty() || cleanPhone.isEmpty()) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      String resolvedOrderName =
          isNonEmpty(orderName) ? orderName.trim() : findUserNameLocked(cleanPhone);
      for (DeliveryTask t : store.tasks) {
        if (taskIds.contains(t.id)
            && DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(t.handoverStage)) {
          t.handoverStage = DeliveryTask.ORDER_PENDING_ACCEPT;
          t.orderAssigneePhone = cleanPhone;
          t.orderAssigneeName = resolvedOrderName;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_VERIFY,
                  actorPhone,
                  actorName,
                  t.handoverVerifierPhone,
                  t.handoverVerifierName);
          t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
          t.currentHolder = holder;
          t.pendingTarget = new CustodyHolder(ROLE_ORDER, cleanPhone, resolvedOrderName);
          appendCustodyEvent(
              t, "HANDOVER_INITIATED", ROLE_VERIFY, holder.phone, holder.name, null, now);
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
  public void acceptOrderHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      for (DeliveryTask t : store.tasks) {
        if (taskIds.contains(t.id) && DeliveryTask.ORDER_PENDING_ACCEPT.equals(t.handoverStage)) {
          t.handoverStage = DeliveryTask.ORDER_ACCEPTED;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_ORDER, actorPhone, actorName, t.orderAssigneePhone, t.orderAssigneeName);
          if (isNonEmpty(holder.phone)) {
            t.orderAssigneePhone = holder.phone;
            t.orderAssigneeName = holder.name;
          }
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "HANDOVER_ACCEPTED", ROLE_ORDER, holder.phone, holder.name, null, now);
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
  public void returnOrderTaskToVerify(
      @NonNull String taskId,
      @Nullable String resolutionNote,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          if (resolutionNote != null && !resolutionNote.trim().isEmpty()) {
            t.note = resolutionNote.trim();
          }
          t.attentionReason = null;
          t.handoverStage = DeliveryTask.HANDOVER_VERIFIER_ACCEPTED;
          CustodyHolder actor =
              resolveActorLocked(
                  ROLE_ORDER, actorPhone, actorName, t.orderAssigneePhone, t.orderAssigneeName);
          CustodyHolder verifierHolder =
              resolveActorLocked(
                  ROLE_VERIFY, t.handoverVerifierPhone, t.handoverVerifierName, null, null);
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = verifierHolder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "RETURNED_TO_VERIFY", ROLE_ORDER, actor.phone, actor.name, t.note, now);
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void submitOrderTaskToInvoice(
      @NonNull String taskId,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String resolutionNote,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    String cleanPhone = BosValidation.trimOrEmpty(invoicePhone);
    if (cleanPhone.isEmpty()) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      String resolvedInvoiceName =
          isNonEmpty(invoiceName) ? invoiceName.trim() : findUserNameLocked(cleanPhone);
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          if (resolutionNote != null && !resolutionNote.trim().isEmpty()) {
            t.note = resolutionNote.trim();
          }
          t.attentionReason = null;
          t.handoverStage = DeliveryTask.INVOICE_PENDING_ACCEPT;
          t.invoiceAssigneePhone = cleanPhone;
          t.invoiceAssigneeName = resolvedInvoiceName;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_ORDER, actorPhone, actorName, t.orderAssigneePhone, t.orderAssigneeName);
          t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
          t.currentHolder = holder;
          t.pendingTarget = new CustodyHolder(ROLE_INVOICE, cleanPhone, resolvedInvoiceName);
          appendCustodyEvent(
              t, "HANDOVER_INITIATED", ROLE_ORDER, holder.phone, holder.name, t.note, now);
          t.updatedAtEpochMs = now;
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
  public boolean claimOrUpdateCourierTask(
      @NonNull String taskId,
      @NonNull String status,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    String cleanActor = BosValidation.trimOrEmpty(actorPhone);
    synchronized (lock) {
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          if (!canCourierMutateLocked(t, cleanActor)) {
            return false;
          }
          boolean wasUnclaimed =
              t.currentHolder == null
                  || !isNonEmpty(t.currentHolder.phone)
                  || DeliveryTask.CUSTODY_UNCLAIMED.equals(t.custodyState);
          t.status = status;
          if (!cleanActor.isEmpty()) {
            CustodyHolder holder =
                resolveActorLocked(ROLE_COURIER, cleanActor, actorName, null, null);
            t.custodyState = DeliveryTask.CUSTODY_HELD;
            t.currentHolder = holder;
            t.pendingTarget = null;
            appendCustodyEvent(
                t,
                wasUnclaimed ? "COURIER_CLAIMED" : status,
                ROLE_COURIER,
                holder.phone,
                holder.name,
                wasUnclaimed ? status : null,
                now);
          }
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return true;
        }
      }
      return false;
    }
  }

  @Override
  public void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    String cleanActor = BosValidation.trimOrEmpty(actorPhone);
    synchronized (lock) {
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.status = DeliveryTask.STATUS_COURIER_ACK_RECEIVED;
          t.handoverStage = null;
          t.invoiceAssigneePhone = null;
          t.invoiceAssigneeName = null;
          t.attachedDocumentUri = documentUri;
          t.attachedDocumentTitle = documentTitle;
          t.attachedOcrText = ocrText;
          t.ackPresent = hasAckContent(t);
          CustodyHolder holder;
          if (!cleanActor.isEmpty()) {
            holder = resolveActorLocked(ROLE_COURIER, cleanActor, actorName, null, null);
          } else if (t.currentHolder != null
              && ROLE_COURIER.equalsIgnoreCase(t.currentHolder.role)
              && isNonEmpty(t.currentHolder.phone)) {
            holder = t.currentHolder.copy();
          } else {
            holder = new CustodyHolder(ROLE_COURIER, null, null);
          }
          if (isNonEmpty(holder.phone)) {
            t.custodyState = DeliveryTask.CUSTODY_HELD;
            t.currentHolder = holder;
          }
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "ACK_UPLOADED", ROLE_COURIER, holder.phone, holder.name, documentTitle, now);
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void submitCourierToCourier(
      @NonNull List<String> taskIds,
      @NonNull String targetCourierPhone,
      @Nullable String targetCourierName,
      @NonNull String actorPhone,
      @Nullable String actorName) {
    String cleanTarget = BosValidation.trimOrEmpty(targetCourierPhone);
    String cleanActor = BosValidation.trimOrEmpty(actorPhone);
    if (taskIds.isEmpty() || cleanTarget.isEmpty() || cleanActor.isEmpty()) return;
    if (cleanTarget.equals(cleanActor)) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      String resolvedTargetName =
          isNonEmpty(targetCourierName)
              ? targetCourierName.trim()
              : findUserNameLocked(cleanTarget);
      CustodyHolder holder = resolveActorLocked(ROLE_COURIER, cleanActor, actorName, null, null);
      for (DeliveryTask t : store.tasks) {
        if (DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)
            && !isAcceptedByInvoice(t.handoverStage)
            && !DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState)
            && taskIds.contains(t.id)
            && canCourierMutateLocked(t, cleanActor)) {
          t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
          t.currentHolder = holder.copy();
          t.pendingTarget = new CustodyHolder(ROLE_COURIER, cleanTarget, resolvedTargetName);
          appendCustodyEvent(
              t, "COURIER_HANDOVER_INITIATED", ROLE_COURIER, holder.phone, holder.name, null, now);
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
  public void acceptCourierHandovers(
      @NonNull List<String> taskIds, @NonNull String actorPhone, @Nullable String actorName) {
    String cleanActor = BosValidation.trimOrEmpty(actorPhone);
    if (taskIds.isEmpty() || cleanActor.isEmpty()) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      CustodyHolder holder = resolveActorLocked(ROLE_COURIER, cleanActor, actorName, null, null);
      for (DeliveryTask t : store.tasks) {
        boolean isPendingCourier =
            DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)
                && DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState)
                && t.pendingTarget != null
                && ROLE_COURIER.equalsIgnoreCase(t.pendingTarget.role)
                && (!isNonEmpty(t.pendingTarget.phone)
                    || cleanActor.equals(t.pendingTarget.phone.trim()));
        if (taskIds.contains(t.id) && isPendingCourier) {
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder.copy();
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "COURIER_HANDOVER_ACCEPTED", ROLE_COURIER, holder.phone, holder.name, null, now);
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
  public void submitCourierToInvoice(
      @NonNull List<String> taskIds,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    String cleanPhone = BosValidation.trimOrEmpty(invoicePhone);
    String cleanActor = BosValidation.trimOrEmpty(actorPhone);
    if (taskIds.isEmpty() || cleanPhone.isEmpty()) return;
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      String resolvedInvoiceName =
          isNonEmpty(invoiceName) ? invoiceName.trim() : findUserNameLocked(cleanPhone);
      for (DeliveryTask t : store.tasks) {
        boolean eligible =
            DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)
                && DeliveryTask.STATUS_COURIER_ACK_RECEIVED.equals(t.status)
                && hasAckContent(t)
                && (cleanActor.isEmpty() || canCourierMutateLocked(t, cleanActor));
        if (taskIds.contains(t.id) && eligible) {
          t.handoverStage = DeliveryTask.INVOICE_PENDING_ACCEPT;
          t.invoiceAssigneePhone = cleanPhone;
          t.invoiceAssigneeName = resolvedInvoiceName;
          String existingHolderPhone = t.currentHolder != null ? t.currentHolder.phone : null;
          String existingHolderName = t.currentHolder != null ? t.currentHolder.name : null;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_COURIER, cleanActor, actorName, existingHolderPhone, existingHolderName);
          t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
          t.currentHolder = holder;
          t.pendingTarget = new CustodyHolder(ROLE_INVOICE, cleanPhone, resolvedInvoiceName);
          appendCustodyEvent(
              t, "HANDOVER_INITIATED", ROLE_COURIER, holder.phone, holder.name, null, now);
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
  public void acceptInvoiceHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName) {
    synchronized (lock) {
      long now = System.currentTimeMillis();
      boolean changed = false;
      for (DeliveryTask t : store.tasks) {
        if (taskIds.contains(t.id) && DeliveryTask.INVOICE_PENDING_ACCEPT.equals(t.handoverStage)) {
          t.handoverStage = DeliveryTask.INVOICE_STAGE_NEW;
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_INVOICE,
                  actorPhone,
                  actorName,
                  t.invoiceAssigneePhone,
                  t.invoiceAssigneeName);
          if (isNonEmpty(holder.phone)) {
            t.invoiceAssigneePhone = holder.phone;
            t.invoiceAssigneeName = holder.name;
          }
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, "HANDOVER_ACCEPTED", ROLE_INVOICE, holder.phone, holder.name, null, now);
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
  public void moveInvoiceTaskStage(
      @NonNull String taskId,
      @NonNull String targetStage,
      @Nullable String invoiceAckStatus,
      @Nullable String actorPhone,
      @Nullable String actorName) {
    if (!isAcceptedByInvoice(targetStage)) {
      throw new IllegalArgumentException("Invalid invoice stage: " + targetStage);
    }
    synchronized (lock) {
      long now = System.currentTimeMillis();
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          t.handoverStage = targetStage;
          if (DeliveryTask.INVOICE_STAGE_INVOICED.equals(targetStage)) {
            if (invoiceAckStatus != null && !invoiceAckStatus.trim().isEmpty()) {
              t.invoiceAckStatus = invoiceAckStatus.trim();
            }
          } else {
            t.invoiceAckStatus = null;
          }
          CustodyHolder holder =
              resolveActorLocked(
                  ROLE_INVOICE,
                  actorPhone,
                  actorName,
                  t.invoiceAssigneePhone,
                  t.invoiceAssigneeName);
          t.custodyState = DeliveryTask.CUSTODY_HELD;
          t.currentHolder = holder;
          t.pendingTarget = null;
          appendCustodyEvent(
              t, targetStage, ROLE_INVOICE, holder.phone, holder.name, t.invoiceAckStatus, now);
          t.updatedAtEpochMs = now;
          persistAndNotifyLocked();
          return;
        }
      }
    }
  }

  @Override
  public void attachDriveFileMetadata(
      @NonNull String taskId,
      boolean isDocket,
      @NonNull String driveFileId,
      @NonNull String drivePath) {
    attachDriveFileMetadata(taskId, isDocket ? "DOCKET" : "ACK", driveFileId, drivePath);
  }

  @Override
  public void attachDriveFileMetadata(
      @NonNull String taskId,
      @NonNull String docRole,
      @NonNull String driveFileId,
      @NonNull String drivePath) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          if ("DOCKET".equals(docRole)) {
            t.docketDriveFileId = driveFileId;
            t.docketDrivePath = drivePath;
          } else if ("ORIGIN_INV".equals(docRole)) {
            t.scannedInvDriveFileId = driveFileId;
            t.scannedInvDrivePath = drivePath;
          } else if ("ORIGIN_DC".equals(docRole)) {
            t.scannedDcDriveFileId = driveFileId;
            t.scannedDcDrivePath = drivePath;
          } else {
            t.ackDriveFileId = driveFileId;
            t.ackDrivePath = drivePath;
            t.ackPresent = hasAckContent(t);
          }
          persistLockedOnlyNotificationLocked();
          return;
        }
      }
    }
  }

  @Override
  public void setLocalDocumentUri(
      @NonNull String taskId, boolean isDocket, @NonNull String localUri) {
    setLocalDocumentUri(taskId, isDocket ? "DOCKET" : "ACK", localUri);
  }

  @Override
  public void setLocalDocumentUri(
      @NonNull String taskId, @NonNull String docRole, @NonNull String localUri) {
    synchronized (lock) {
      for (DeliveryTask t : store.tasks) {
        if (taskId.equals(t.id)) {
          if ("DOCKET".equals(docRole)) {
            t.docketCopyUri = localUri;
          } else if ("ORIGIN_INV".equals(docRole)) {
            t.scannedInvImageUri = localUri;
          } else if ("ORIGIN_DC".equals(docRole)) {
            t.scannedDcImageUri = localUri;
          } else {
            t.attachedDocumentUri = localUri;
            t.ackPresent = hasAckContent(t);
          }
          persistLockedOnlyNotificationLocked();
          return;
        }
      }
    }
  }

  @Override
  public void applySyncedStoreSnapshot(@NonNull BosStore remoteStore) {
    synchronized (lock) {
      BosStore next = remoteStore.copy();
      ensureDefaultsPopulated(next);
      this.store = next;
      persistLocked();
      notifyStoreUpdatedLocked();
    }
  }

  @NonNull
  @Override
  public List<CourierPartner> getCourierPartners() {
    synchronized (lock) {
      List<CourierPartner> list = new ArrayList<>();
      if (store.courierPartners != null) {
        for (CourierPartner c : store.courierPartners) {
          list.add(c.copy());
        }
      }
      list.sort(Comparator.comparing(c -> c.name.toLowerCase(Locale.ROOT)));
      return list;
    }
  }

  @NonNull
  @Override
  public CourierPartner upsertCourierPartner(@NonNull String name, @Nullable String existingId) {
    String cleanName = BosValidation.trimOrEmpty(name);
    if (cleanName.isEmpty()) {
      throw new IllegalArgumentException("Courier provider name cannot be empty.");
    }
    synchronized (lock) {
      if (store.courierPartners == null) {
        store.courierPartners = new ArrayList<>();
      }
      for (CourierPartner existing : store.courierPartners) {
        boolean sameEntity = existingId != null && existingId.equals(existing.id);
        if (!sameEntity && cleanName.equalsIgnoreCase(existing.name)) {
          throw new IllegalArgumentException("Courier partner already exists: " + cleanName);
        }
      }
      long now = System.currentTimeMillis();
      if (existingId != null && !existingId.trim().isEmpty()) {
        for (CourierPartner existing : store.courierPartners) {
          if (existingId.equals(existing.id)) {
            existing.name = cleanName;
            existing.updatedAtEpochMs = now;
            persistAndNotifyLocked();
            return existing.copy();
          }
        }
      }
      CourierPartner created = new CourierPartner(UUID.randomUUID().toString(), cleanName);
      created.updatedAtEpochMs = now;
      store.courierPartners.add(created);
      persistAndNotifyLocked();
      return created.copy();
    }
  }

  @Override
  public void deleteCourierPartner(@NonNull String partnerId) {
    String cleanId = BosValidation.trimOrEmpty(partnerId);
    synchronized (lock) {
      if (store.courierPartners != null) {
        store.courierPartners.removeIf(p -> cleanId.equals(p.id));
        persistAndNotifyLocked();
      }
    }
  }

  @Override
  public void configureCourierPartnerTracking(
      @NonNull String partnerId,
      @NonNull String trackingUrl,
      @NonNull String inputSelector,
      @Nullable String inputTagDescription) {
    String cleanId = BosValidation.trimOrEmpty(partnerId);
    String cleanUrl = BosValidation.trimOrEmpty(trackingUrl);
    String cleanSelector = BosValidation.trimOrEmpty(inputSelector);
    if (cleanUrl.isEmpty() || cleanSelector.isEmpty()) {
      throw new IllegalArgumentException("Tracking URL and docket input selector are required.");
    }
    synchronized (lock) {
      if (store.courierPartners == null) return;
      for (CourierPartner p : store.courierPartners) {
        if (cleanId.equals(p.id)) {
          p.trackingUrl = cleanUrl;
          p.inputSelector = cleanSelector;
          p.inputTagDescription =
              inputTagDescription != null ? inputTagDescription.trim() : cleanSelector;
          p.updatedAtEpochMs = System.currentTimeMillis();
          persistAndNotifyLocked();
          return;
        }
      }
      throw new IllegalArgumentException("Courier partner not found: " + cleanId);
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

  private static boolean isNonEmpty(@Nullable String s) {
    return s != null && !s.trim().isEmpty();
  }

  private static boolean hasAckContent(@NonNull DeliveryTask t) {
    return t.ackPresent || isNonEmpty(t.attachedDocumentUri) || isNonEmpty(t.ackDriveFileId);
  }

  @Nullable
  private String findUserNameLocked(@Nullable String phone) {
    if (!isNonEmpty(phone)) return null;
    String clean = phone.trim();
    for (BosUser u : store.users) {
      if (clean.equals(u.phone)) {
        return u.name;
      }
    }
    return null;
  }

  @NonNull
  private CustodyHolder resolveActorLocked(
      @NonNull String role,
      @Nullable String primaryPhone,
      @Nullable String primaryName,
      @Nullable String fallbackPhone,
      @Nullable String fallbackName) {
    String phone =
        isNonEmpty(primaryPhone) ? primaryPhone.trim() : BosValidation.trimOrEmpty(fallbackPhone);
    String name =
        isNonEmpty(primaryName)
            ? primaryName.trim()
            : (isNonEmpty(fallbackName) ? fallbackName.trim() : findUserNameLocked(phone));
    return new CustodyHolder(role, phone.isEmpty() ? null : phone, isNonEmpty(name) ? name : null);
  }

  private static boolean canCourierMutateLocked(
      @NonNull DeliveryTask t, @NonNull String cleanActorPhone) {
    if (DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState)) {
      return false;
    }
    if (DeliveryTask.CUSTODY_HELD.equals(t.custodyState)
        && t.currentHolder != null
        && ROLE_COURIER.equalsIgnoreCase(t.currentHolder.role)
        && isNonEmpty(t.currentHolder.phone)
        && !cleanActorPhone.isEmpty()) {
      return cleanActorPhone.equals(t.currentHolder.phone.trim());
    }
    return true;
  }

  private static void appendCustodyEvent(
      @NonNull DeliveryTask t,
      @NonNull String action,
      @NonNull String byRole,
      @Nullable String byPhone,
      @Nullable String byName,
      @Nullable String note,
      long atEpochMs) {
    if (t.custodyHistory == null) {
      t.custodyHistory = new ArrayList<>();
    }
    CustodyEvent ev = new CustodyEvent();
    ev.atEpochMs = atEpochMs;
    ev.action = action;
    ev.byRole = byRole;
    ev.byPhone = isNonEmpty(byPhone) ? byPhone.trim() : null;
    ev.byName = isNonEmpty(byName) ? byName.trim() : null;
    if (t.currentHolder != null) {
      ev.holderRole = t.currentHolder.role;
      ev.holderPhone = t.currentHolder.phone;
    }
    if (t.pendingTarget != null) {
      ev.toRole = t.pendingTarget.role;
      ev.toPhone = t.pendingTarget.phone;
    }
    ev.note = isNonEmpty(note) ? note.trim() : null;
    t.custodyHistory.add(ev);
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
    if (target.courierPartners == null) target.courierPartners = new ArrayList<>();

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
      for (String requiredRole :
          Arrays.asList(ROLE_COURIER, ROLE_VERIFY, ROLE_ORDER, ROLE_INVOICE, ROLE_SCANNER)) {
        boolean exists = false;
        for (BosRole r : target.roles) {
          if (requiredRole.equalsIgnoreCase(r.name)) {
            exists = true;
            break;
          }
        }
        if (!exists) {
          target.roles.add(new BosRole(requiredRole));
        }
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

    for (DeliveryTask t : target.tasks) {
      ensureTaskBackfilled(t);
    }
  }

  private static void ensureTaskBackfilled(@NonNull DeliveryTask t) {
    if (t.custodyHistory == null) {
      t.custodyHistory = new ArrayList<>();
    }
    if (!isNonEmpty(t.primaryDocType)) {
      if (isNonEmpty(t.invoiceNumber)) {
        t.primaryDocType = "INV";
      } else if (isNonEmpty(t.challanNumber)) {
        t.primaryDocType = "DC";
      }
    }
    if (!isNonEmpty(t.financialYear)) {
      String fy = BosValidation.extractFinancialYear(t.invoiceNumber);
      if (fy == null) {
        fy = BosValidation.extractFinancialYear(t.challanNumber);
      }
      t.financialYear = fy;
    }
    t.ackPresent = hasAckContent(t);
    if (isNonEmpty(t.custodyState)) {
      return;
    }
    String stage = t.handoverStage;
    if (isAcceptedByInvoice(stage)) {
      t.custodyState = DeliveryTask.CUSTODY_HELD;
      t.currentHolder =
          new CustodyHolder(ROLE_INVOICE, t.invoiceAssigneePhone, t.invoiceAssigneeName);
    } else if (DeliveryTask.INVOICE_PENDING_ACCEPT.equals(stage)) {
      t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
      if (DeliveryTask.FULFILLMENT_COURIER.equals(t.fulfillmentType)) {
        t.currentHolder = new CustodyHolder(ROLE_COURIER, null, null);
      } else if (isNonEmpty(t.orderAssigneePhone)) {
        t.currentHolder = new CustodyHolder(ROLE_ORDER, t.orderAssigneePhone, t.orderAssigneeName);
      } else {
        t.currentHolder =
            new CustodyHolder(ROLE_VERIFY, t.handoverVerifierPhone, t.handoverVerifierName);
      }
      t.pendingTarget =
          new CustodyHolder(ROLE_INVOICE, t.invoiceAssigneePhone, t.invoiceAssigneeName);
    } else if (DeliveryTask.ORDER_ACCEPTED.equals(stage)) {
      t.custodyState = DeliveryTask.CUSTODY_HELD;
      t.currentHolder = new CustodyHolder(ROLE_ORDER, t.orderAssigneePhone, t.orderAssigneeName);
    } else if (DeliveryTask.ORDER_PENDING_ACCEPT.equals(stage)) {
      t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
      t.currentHolder =
          new CustodyHolder(ROLE_VERIFY, t.handoverVerifierPhone, t.handoverVerifierName);
      t.pendingTarget = new CustodyHolder(ROLE_ORDER, t.orderAssigneePhone, t.orderAssigneeName);
    } else if (DeliveryTask.HANDOVER_VERIFIER_ACCEPTED.equals(stage)
        || DeliveryTask.HANDOVER_VERIFIED.equals(stage)
        || DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(stage)
        || DeliveryTask.HANDOVER_RECEIVED.equals(stage)) {
      t.custodyState = DeliveryTask.CUSTODY_HELD;
      t.currentHolder =
          new CustodyHolder(ROLE_VERIFY, t.handoverVerifierPhone, t.handoverVerifierName);
    } else if (DeliveryTask.HANDOVER_PENDING_VERIFY.equals(stage)) {
      t.custodyState = DeliveryTask.CUSTODY_PENDING_ACCEPT;
      t.currentHolder = new CustodyHolder(ROLE_DRIVER, t.driverPhone, t.driverName);
      t.pendingTarget =
          new CustodyHolder(ROLE_VERIFY, t.handoverVerifierPhone, t.handoverVerifierName);
    } else if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)) {
      t.custodyState = DeliveryTask.CUSTODY_HELD;
      t.currentHolder = new CustodyHolder(ROLE_DRIVER, t.driverPhone, t.driverName);
    } else {
      t.custodyState = DeliveryTask.CUSTODY_UNCLAIMED;
      t.currentHolder = null;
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
        new BosRole(ROLE_VERIFY),
        new BosRole(ROLE_ORDER),
        new BosRole(ROLE_INVOICE),
        new BosRole(ROLE_SCANNER));
  }

  private void persistAndNotifyLocked() {
    store.syncVersion++;
    persistLocked();
    notifyStoreUpdatedLocked();
  }

  private void persistLockedOnlyNotificationLocked() {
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
