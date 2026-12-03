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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import java.util.List;

/**
 * Abstraction over the BOS data store (currently local JSON; designed for future swap to Google
 * Drive or S3 via Hilt without changing UI/ViewModels).
 */
public interface BosStoreRepository {

  @NonNull
  LiveData<BosStore> observeStore();

  @NonNull
  BosStore getSnapshot();

  @Nullable
  BosUser authenticate(@NonNull String phone, @NonNull String passcode);

  @Nullable
  BosUser findUserByPhone(@NonNull String phone);

  void upsertUser(@NonNull BosUser user, @Nullable String originalPhone);

  void deleteUser(@NonNull String phone);

  void upsertSegment(@NonNull BosSegment segment, @Nullable String originalName);

  void deleteSegment(@NonNull String name);

  void upsertRole(@NonNull BosRole role, @Nullable String originalName);

  void deleteRole(@NonNull String name);

  @NonNull
  List<BosUser> getDriversForSegment(@NonNull String segment);

  @NonNull
  List<BosUser> getVerifiersForSegment(@NonNull String segment);

  void resetDriverPasscode(@NonNull String driverPhone);

  @NonNull
  DeliveryTask assignDeliveryTask(@NonNull DeliveryTask task);

  @NonNull
  List<DeliveryTask> assignDeliveryTasksBatch(@NonNull List<DeliveryTask> tasks);

  @NonNull
  List<DeliveryTask> getTasksForDriver(@NonNull String driverPhone);

  @NonNull
  List<DeliveryTask> getTasksForSegmentScope(@NonNull String warehouseSegment);

  @NonNull
  List<DeliveryTask> getCourierTasksForSegmentScope(@NonNull String segment);

  @NonNull
  List<DeliveryTask> getTasksPendingVerifyForVerifier(
      @NonNull String verifierPhone, @NonNull String verifierSegment);

  @Nullable
  DeliveryTask findTaskById(@NonNull String taskId);

  void reorderDriverTasks(@NonNull String driverPhone, @NonNull List<String> orderedTaskIds);

  void markTaskDeliveredWithAck(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText);

  void markTaskDeliveredWithoutAck(@NonNull String taskId, @Nullable String note);

  void markTaskUndelivered(@NonNull String taskId, @Nullable String note);

  void submitDriverHandover(
      @NonNull List<String> taskIds, @NonNull String verifierPhone, @Nullable String verifierName);

  void markVerifierHandoverReceived(@NonNull String taskId);

  void updateCourierTaskStatus(@NonNull String taskId, @NonNull String status);

  void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText);

  void setManualEntryEnabled(boolean enabled);

  void setShowSegmentSelector(boolean enabled);
}
