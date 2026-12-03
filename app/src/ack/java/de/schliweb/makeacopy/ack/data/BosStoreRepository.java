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

  @NonNull
  List<BosUser> getOrderUsersForSegment(@NonNull String segment);

  @NonNull
  List<BosUser> getInvoiceUsersForSegment(@NonNull String segment);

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

  @NonNull
  List<DeliveryTask> getVerifyTasksForUser(
      @NonNull String verifierPhone, @NonNull String verifierSegment);

  @NonNull
  List<DeliveryTask> getOrderTasksForUser(@NonNull String orderPhone, @NonNull String orderSegment);

  @NonNull
  List<DeliveryTask> getInvoiceTasksForUser(
      @NonNull String invoicePhone, @NonNull String invoiceSegment);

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

  void acceptVerifyHandovers(@NonNull List<String> taskIds);

  void markVerifyApproved(@NonNull String taskId);

  void markVerifyNeedsAttention(@NonNull String taskId, @Nullable String reason);

  void submitVerifyToInvoice(
      @NonNull List<String> taskIds, @NonNull String invoicePhone, @Nullable String invoiceName);

  void submitVerifyToOrder(
      @NonNull List<String> taskIds, @NonNull String orderPhone, @Nullable String orderName);

  void acceptOrderHandovers(@NonNull List<String> taskIds);

  void returnOrderTaskToVerify(@NonNull String taskId, @Nullable String resolutionNote);

  void submitOrderTaskToInvoice(
      @NonNull String taskId,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String resolutionNote);

  void updateCourierTaskStatus(@NonNull String taskId, @NonNull String status);

  void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText);

  void submitCourierToInvoice(
      @NonNull List<String> taskIds, @NonNull String invoicePhone, @Nullable String invoiceName);

  void acceptInvoiceHandovers(@NonNull List<String> taskIds);

  void moveInvoiceTaskStage(
      @NonNull String taskId, @NonNull String targetStage, @Nullable String invoiceAckStatus);

  @NonNull
  List<CourierPartner> getCourierPartners();

  @NonNull
  CourierPartner upsertCourierPartner(@NonNull String name, @Nullable String existingId);

  void deleteCourierPartner(@NonNull String partnerId);

  void configureCourierPartnerTracking(
      @NonNull String partnerId,
      @NonNull String trackingUrl,
      @NonNull String inputSelector,
      @Nullable String inputTagDescription);

  void setManualEntryEnabled(boolean enabled);

  void setShowSegmentSelector(boolean enabled);
}
