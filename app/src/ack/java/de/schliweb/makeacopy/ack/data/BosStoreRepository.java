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
  List<BosUser> getCourierUsersForSegment(@NonNull String segment);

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

  @NonNull
  List<String> getExistingDocRefs();

  @NonNull
  List<DeliveryTask> findTasksByBaseDocRef(@NonNull String query);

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

  default void acceptVerifyHandovers(@NonNull List<String> taskIds) {
    acceptVerifyHandovers(taskIds, null, null);
  }

  void acceptVerifyHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName);

  default void markVerifyApproved(@NonNull String taskId) {
    markVerifyApproved(taskId, null, null);
  }

  void markVerifyApproved(
      @NonNull String taskId, @Nullable String actorPhone, @Nullable String actorName);

  default void markVerifyNeedsAttention(@NonNull String taskId, @Nullable String reason) {
    markVerifyNeedsAttention(taskId, reason, null, null);
  }

  void markVerifyNeedsAttention(
      @NonNull String taskId,
      @Nullable String reason,
      @Nullable String actorPhone,
      @Nullable String actorName);

  default void submitVerifyToInvoice(
      @NonNull List<String> taskIds, @NonNull String invoicePhone, @Nullable String invoiceName) {
    submitVerifyToInvoice(taskIds, invoicePhone, invoiceName, null, null);
  }

  void submitVerifyToInvoice(
      @NonNull List<String> taskIds,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String actorPhone,
      @Nullable String actorName);

  default void submitVerifyToOrder(
      @NonNull List<String> taskIds, @NonNull String orderPhone, @Nullable String orderName) {
    submitVerifyToOrder(taskIds, orderPhone, orderName, null, null);
  }

  void submitVerifyToOrder(
      @NonNull List<String> taskIds,
      @NonNull String orderPhone,
      @Nullable String orderName,
      @Nullable String actorPhone,
      @Nullable String actorName);

  default void acceptOrderHandovers(@NonNull List<String> taskIds) {
    acceptOrderHandovers(taskIds, null, null);
  }

  void acceptOrderHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName);

  default void returnOrderTaskToVerify(@NonNull String taskId, @Nullable String resolutionNote) {
    returnOrderTaskToVerify(taskId, resolutionNote, null, null);
  }

  void returnOrderTaskToVerify(
      @NonNull String taskId,
      @Nullable String resolutionNote,
      @Nullable String actorPhone,
      @Nullable String actorName);

  default void submitOrderTaskToInvoice(
      @NonNull String taskId,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String resolutionNote) {
    submitOrderTaskToInvoice(taskId, invoicePhone, invoiceName, resolutionNote, null, null);
  }

  void submitOrderTaskToInvoice(
      @NonNull String taskId,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String resolutionNote,
      @Nullable String actorPhone,
      @Nullable String actorName);

  void updateCourierTaskStatus(@NonNull String taskId, @NonNull String status);

  boolean claimOrUpdateCourierTask(
      @NonNull String taskId,
      @NonNull String status,
      @Nullable String actorPhone,
      @Nullable String actorName);

  default void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText) {
    markCourierAckReceived(taskId, documentUri, documentTitle, ocrText, null, null);
  }

  void markCourierAckReceived(
      @NonNull String taskId,
      @Nullable String documentUri,
      @Nullable String documentTitle,
      @Nullable String ocrText,
      @Nullable String actorPhone,
      @Nullable String actorName);

  void submitCourierToCourier(
      @NonNull List<String> taskIds,
      @NonNull String targetCourierPhone,
      @Nullable String targetCourierName,
      @NonNull String actorPhone,
      @Nullable String actorName);

  void acceptCourierHandovers(
      @NonNull List<String> taskIds, @NonNull String actorPhone, @Nullable String actorName);

  default void submitCourierToInvoice(
      @NonNull List<String> taskIds, @NonNull String invoicePhone, @Nullable String invoiceName) {
    submitCourierToInvoice(taskIds, invoicePhone, invoiceName, null, null);
  }

  void submitCourierToInvoice(
      @NonNull List<String> taskIds,
      @NonNull String invoicePhone,
      @Nullable String invoiceName,
      @Nullable String actorPhone,
      @Nullable String actorName);

  default void acceptInvoiceHandovers(@NonNull List<String> taskIds) {
    acceptInvoiceHandovers(taskIds, null, null);
  }

  void acceptInvoiceHandovers(
      @NonNull List<String> taskIds, @Nullable String actorPhone, @Nullable String actorName);

  default void moveInvoiceTaskStage(
      @NonNull String taskId, @NonNull String targetStage, @Nullable String invoiceAckStatus) {
    moveInvoiceTaskStage(taskId, targetStage, invoiceAckStatus, null, null);
  }

  void moveInvoiceTaskStage(
      @NonNull String taskId,
      @NonNull String targetStage,
      @Nullable String invoiceAckStatus,
      @Nullable String actorPhone,
      @Nullable String actorName);

  void attachDriveFileMetadata(
      @NonNull String taskId,
      boolean isDocket,
      @NonNull String driveFileId,
      @NonNull String drivePath);

  default void attachDriveFileMetadata(
      @NonNull String taskId,
      @NonNull String docRole,
      @NonNull String driveFileId,
      @NonNull String drivePath) {
    attachDriveFileMetadata(taskId, "DOCKET".equals(docRole), driveFileId, drivePath);
  }

  void setLocalDocumentUri(@NonNull String taskId, boolean isDocket, @NonNull String localUri);

  default void setLocalDocumentUri(
      @NonNull String taskId, @NonNull String docRole, @NonNull String localUri) {
    setLocalDocumentUri(taskId, "DOCKET".equals(docRole), localUri);
  }

  void applySyncedStoreSnapshot(@NonNull BosStore remoteStore);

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
