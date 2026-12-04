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

import androidx.annotation.Nullable;

/** Represents a delivery assignment created by a warehouse user for a driver or courier partner. */
public class DeliveryTask {

  public static final String FULFILLMENT_DRIVER = "DRIVER";
  public static final String FULFILLMENT_COURIER = "COURIER";

  public static final String STATUS_ASSIGNED = "ASSIGNED";
  public static final String STATUS_DELIVERED_WITH_ACK = "DELIVERED_WITH_ACK";
  public static final String STATUS_DELIVERED_WITHOUT_ACK = "DELIVERED_WITHOUT_ACK";
  public static final String STATUS_UNDELIVERED = "UNDELIVERED";

  public static final String STATUS_COURIER_DISPATCHED = "COURIER_DISPATCHED";
  public static final String STATUS_COURIER_DELIVERED = "COURIER_DELIVERED";
  public static final String STATUS_COURIER_MAILED = "COURIER_MAILED";
  public static final String STATUS_COURIER_ACK_RECEIVED = "COURIER_ACK_RECEIVED";

  public static final String HANDOVER_PENDING_VERIFY = "PENDING_VERIFY";
  public static final String HANDOVER_VERIFIER_ACCEPTED = "VERIFIER_ACCEPTED";
  public static final String HANDOVER_VERIFIED = "VERIFIED";
  public static final String HANDOVER_NEEDS_ATTENTION = "NEEDS_ATTENTION";
  public static final String HANDOVER_RECEIVED = "HANDOVER_RECEIVED";

  public static final String ORDER_PENDING_ACCEPT = "ORDER_PENDING_ACCEPT";
  public static final String ORDER_ACCEPTED = "ORDER_ACCEPTED";

  public static final String INVOICE_PENDING_ACCEPT = "INVOICE_PENDING_ACCEPT";
  public static final String INVOICE_STAGE_NEW = "INVOICE_NEW";
  public static final String INVOICE_STAGE_MONTHEND = "INVOICE_MONTHEND";
  public static final String INVOICE_STAGE_PO_BASED = "INVOICE_PO_BASED";
  public static final String INVOICE_STAGE_INVOICED = "INVOICE_INVOICED";

  public static final String INVOICE_ACK_OBTAINED = "ACK_OBTAINED";
  public static final String INVOICE_ACK_NOT_NEEDED = "ACK_NOT_NEEDED";

  public static final String CUSTODY_UNCLAIMED = "UNCLAIMED";
  public static final String CUSTODY_HELD = "HELD";
  public static final String CUSTODY_PENDING_ACCEPT = "PENDING_ACCEPT";

  public String id;
  public String targetSegment;
  public String warehouseSegment;
  @Nullable public String financialYear;
  @Nullable public String primaryDocType;
  @Nullable public String challanNumber;
  @Nullable public String invoiceNumber;
  @Nullable public String customerCompany;
  @Nullable public String shippingAddress;
  @Nullable public String receiverName;
  @Nullable public String receiverPhone;
  public String fulfillmentType;
  @Nullable public String driverPhone;
  @Nullable public String driverName;
  @Nullable public String courierPartnerId;
  @Nullable public String courierParty;
  @Nullable public String awbNumber;
  @Nullable public String docketCopyUri;
  @Nullable public String docketDriveFileId;
  @Nullable public String docketDrivePath;
  @Nullable public String scannedInvImageUri;
  @Nullable public String scannedInvDriveFileId;
  @Nullable public String scannedInvDrivePath;
  @Nullable public String scannedDcImageUri;
  @Nullable public String scannedDcDriveFileId;
  @Nullable public String scannedDcDrivePath;
  public int orderIndex;
  public String status;
  @Nullable public String handoverStage;
  @Nullable public String handoverVerifierPhone;
  @Nullable public String handoverVerifierName;
  @Nullable public String orderAssigneePhone;
  @Nullable public String orderAssigneeName;
  @Nullable public String invoiceAssigneePhone;
  @Nullable public String invoiceAssigneeName;
  @Nullable public String attentionReason;
  @Nullable public String invoiceAckStatus;
  public boolean ackPresent;
  @Nullable public String attachedDocumentUri;
  @Nullable public String attachedDocumentTitle;
  @Nullable public String attachedOcrText;
  @Nullable public String ackDriveFileId;
  @Nullable public String ackDrivePath;
  @Nullable public String custodyState;
  @Nullable public CustodyHolder currentHolder;
  @Nullable public CustodyHolder pendingTarget;
  public java.util.List<CustodyEvent> custodyHistory = new java.util.ArrayList<>();
  @Nullable public String note;
  public String createdByPhone;
  public long createdAtEpochMs;
  public long updatedAtEpochMs;

  public DeliveryTask() {}

  public DeliveryTask copy() {
    DeliveryTask t = new DeliveryTask();
    t.id = id;
    t.targetSegment = targetSegment;
    t.warehouseSegment = warehouseSegment;
    t.financialYear = financialYear;
    t.primaryDocType = primaryDocType;
    t.challanNumber = challanNumber;
    t.invoiceNumber = invoiceNumber;
    t.customerCompany = customerCompany;
    t.shippingAddress = shippingAddress;
    t.receiverName = receiverName;
    t.receiverPhone = receiverPhone;
    t.fulfillmentType = fulfillmentType;
    t.driverPhone = driverPhone;
    t.driverName = driverName;
    t.courierPartnerId = courierPartnerId;
    t.courierParty = courierParty;
    t.awbNumber = awbNumber;
    t.docketCopyUri = docketCopyUri;
    t.docketDriveFileId = docketDriveFileId;
    t.docketDrivePath = docketDrivePath;
    t.scannedInvImageUri = scannedInvImageUri;
    t.scannedInvDriveFileId = scannedInvDriveFileId;
    t.scannedInvDrivePath = scannedInvDrivePath;
    t.scannedDcImageUri = scannedDcImageUri;
    t.scannedDcDriveFileId = scannedDcDriveFileId;
    t.scannedDcDrivePath = scannedDcDrivePath;
    t.orderIndex = orderIndex;
    t.status = status;
    t.handoverStage = handoverStage;
    t.handoverVerifierPhone = handoverVerifierPhone;
    t.handoverVerifierName = handoverVerifierName;
    t.orderAssigneePhone = orderAssigneePhone;
    t.orderAssigneeName = orderAssigneeName;
    t.invoiceAssigneePhone = invoiceAssigneePhone;
    t.invoiceAssigneeName = invoiceAssigneeName;
    t.attentionReason = attentionReason;
    t.invoiceAckStatus = invoiceAckStatus;
    t.ackPresent = ackPresent;
    t.attachedDocumentUri = attachedDocumentUri;
    t.attachedDocumentTitle = attachedDocumentTitle;
    t.attachedOcrText = attachedOcrText;
    t.ackDriveFileId = ackDriveFileId;
    t.ackDrivePath = ackDrivePath;
    t.custodyState = custodyState;
    t.currentHolder = currentHolder != null ? currentHolder.copy() : null;
    t.pendingTarget = pendingTarget != null ? pendingTarget.copy() : null;
    if (custodyHistory != null) {
      for (CustodyEvent e : custodyHistory) {
        t.custodyHistory.add(e.copy());
      }
    }
    t.note = note;
    t.createdByPhone = createdByPhone;
    t.createdAtEpochMs = createdAtEpochMs;
    t.updatedAtEpochMs = updatedAtEpochMs;
    return t;
  }
}
