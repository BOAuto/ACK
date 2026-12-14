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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LocalJsonBosStoreRepositoryTest {

  @Rule public TemporaryFolder tempFolder = new TemporaryFolder();

  private LocalJsonBosStoreRepository newRepo() throws Exception {
    File storeFile = new File(tempFolder.newFolder("ack_data"), "bos_store.json");
    return new LocalJsonBosStoreRepository(storeFile, null);
  }

  @Test
  public void seedContainsSujitKumarEightSegmentsWithUniquePrefixesAndFiveRoles() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    BosUser superUser = repo.authenticate("8792879325", "0000");
    assertNotNull(superUser);
    assertEquals("Sujit Kumar", superUser.name);
    assertEquals("PanIndia", superUser.segment);
    assertEquals("SuperUser", superUser.role);

    BosStore snapshot = repo.getSnapshot();
    assertEquals(8, snapshot.segments.size());
    assertEquals(8, snapshot.roles.size());
    boolean hasScanner = false;
    for (BosRole r : snapshot.roles) {
      if (LocalJsonBosStoreRepository.ROLE_SCANNER.equals(r.name)) {
        hasScanner = true;
        break;
      }
    }
    assertTrue("Expected default Scanner role", hasScanner);

    assertSegmentPrefixes(snapshot, "BLR", "BOSI", "BODC", true);
    assertSegmentPrefixes(snapshot, "MUM", "MUSI", "MUDC", true);
    assertSegmentPrefixes(snapshot, "PUN", "PUSI", "PUDC", true);
    assertSegmentPrefixes(snapshot, "CHE", "CHSI", "CHDC", true);
    assertSegmentPrefixes(snapshot, "HYD", "HYSI", "HYDC", true);
    assertSegmentPrefixes(snapshot, "KOL", "KOSI", "KODC", true);
    assertSegmentPrefixes(snapshot, "DEL", "DESI", "DEDC", true);
    assertSegmentPrefixes(snapshot, "PanIndia", "", "", false);
  }

  @Test
  public void duplicatePrefixAcrossSegmentsIsRejected() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    assertThrows(
        IllegalArgumentException.class,
        () -> repo.upsertSegment(new BosSegment("GOA", "BOSI", "GOAD"), null));
  }

  private static void assertSegmentPrefixes(
      BosStore store, String name, String inv, String chal, boolean hasSeries) {
    BosSegment found = null;
    for (BosSegment s : store.segments) {
      if (name.equals(s.name)) {
        found = s;
        break;
      }
    }
    assertNotNull("Missing segment " + name, found);
    assertEquals(inv, found.invoicePrefix);
    assertEquals(chal, found.challanPrefix);
    assertEquals(hasSeries, found.hasSeries());
  }

  @Test
  public void superUserCrudUsersSegmentsAndRoles() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();

    repo.upsertSegment(new BosSegment("GOA", "goai", "goad"), null);
    repo.upsertRole(new BosRole("dispatch"), null);
    repo.upsertUser(new BosUser("9111111111", "Alice", "GOA", "dispatch", "1234"), null);

    BosUser loggedIn = repo.authenticate("9111111111", "1234");
    assertNotNull(loggedIn);
    assertEquals("GOA", loggedIn.segment);

    repo.upsertSegment(new BosSegment("GOA2", "goaj", "goak"), "GOA");
    assertEquals("GOA2", repo.findUserByPhone("9111111111").segment);

    repo.deleteUser("9111111111");
    assertNull(repo.findUserByPhone("9111111111"));

    repo.deleteSegment("GOA2");
    repo.deleteRole("dispatch");
  }

  @Test
  public void warehouseDriverBatchAssignmentReorderAndStatuses() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    repo.upsertUser(new BosUser("9222222222", "Ravi", "MUM", "Driver", "4321"), null);
    repo.upsertUser(new BosUser("9333333333", "Kiran", "BLR", "Driver", "1111"), null);

    List<BosUser> mumDrivers = repo.getDriversForSegment("MUM");
    assertEquals(1, mumDrivers.size());
    assertEquals("9222222222", mumDrivers.get(0).phone);

    List<BosUser> panIndiaDrivers = repo.getDriversForSegment("PanIndia");
    assertEquals(2, panIndiaDrivers.size());

    repo.resetDriverPasscode("9222222222");
    assertNotNull(repo.authenticate("9222222222", "0000"));

    DeliveryTask t1 = new DeliveryTask();
    t1.targetSegment = "BLR";
    t1.warehouseSegment = "MUM";
    t1.challanNumber = "BODC/00101/26-27";
    t1.invoiceNumber = "BOSI/00201/26-27";
    t1.customerCompany = "Acme Corp";
    t1.shippingAddress = "Peenya, Bengaluru";
    t1.receiverName = "Ramesh";
    t1.receiverPhone = "+919876543210";
    t1.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
    t1.driverPhone = "9222222222";
    t1.driverName = "Ravi";
    t1.createdByPhone = "8792879325";

    DeliveryTask t2 = new DeliveryTask();
    t2.targetSegment = "PUN";
    t2.warehouseSegment = "MUM";
    t2.invoiceNumber = "PUSI/00202/26-27";
    t2.customerCompany = "Sahyadri LLP";
    t2.shippingAddress = "Hinjewadi, Pune";
    t2.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
    t2.driverPhone = "9222222222";
    t2.driverName = "Ravi";
    t2.createdByPhone = "8792879325";

    List<DeliveryTask> batch = repo.assignDeliveryTasksBatch(Arrays.asList(t1, t2));
    assertEquals(2, batch.size());
    DeliveryTask saved1 = batch.get(0);
    DeliveryTask saved2 = batch.get(1);

    repo.reorderDriverTasks("9222222222", Arrays.asList(saved2.id, saved1.id));
    List<DeliveryTask> driverTasks = repo.getTasksForDriver("9222222222");
    assertEquals(saved2.id, driverTasks.get(0).id);
    assertEquals(saved1.id, driverTasks.get(1).id);
    assertEquals("Acme Corp", driverTasks.get(1).customerCompany);
    assertEquals("Ramesh", driverTasks.get(1).receiverName);
    assertEquals("+919876543210", driverTasks.get(1).receiverPhone);

    repo.markTaskDeliveredWithAck(saved1.id, "content://pdf/1", "ack1.pdf", "signed");
    repo.markTaskDeliveredWithoutAck(saved2.id, "customer accepted");

    repo.upsertUser(new BosUser("9444444444", "Vikram", "BLR", "verify", "1234"), null);
    List<BosUser> verifiers = repo.getVerifiersForSegment("BLR");
    assertEquals(1, verifiers.size());
    assertEquals("9444444444", verifiers.get(0).phone);

    List<DeliveryTask> updated = repo.getTasksForDriver("9222222222");
    assertEquals(DeliveryTask.STATUS_DELIVERED_WITHOUT_ACK, updated.get(0).status);
    assertNull(updated.get(0).handoverStage);
    assertEquals(DeliveryTask.STATUS_DELIVERED_WITH_ACK, updated.get(1).status);
    assertNull(updated.get(1).handoverStage);
    assertTrue("content://pdf/1".equals(updated.get(1).attachedDocumentUri));

    // Only uploaded-doc task (saved1) enters Handover; saved2 (Delivered w/o Ack) must stay out
    repo.submitDriverHandover(Arrays.asList(saved1.id, saved2.id), "9444444444", "Vikram");
    DeliveryTask afterHandover1 = repo.findTaskById(saved1.id);
    DeliveryTask afterHandover2 = repo.findTaskById(saved2.id);
    assertEquals(DeliveryTask.HANDOVER_PENDING_VERIFY, afterHandover1.handoverStage);
    assertEquals("9444444444", afterHandover1.handoverVerifierPhone);
    assertEquals("Vikram", afterHandover1.handoverVerifierName);
    assertNull(afterHandover2.handoverStage);

    List<DeliveryTask> verifierQueue = repo.getTasksPendingVerifyForVerifier("9444444444", "BLR");
    assertEquals(1, verifierQueue.size());
    assertEquals(saved1.id, verifierQueue.get(0).id);

    // Once Verifier marks it received, task disappears from Driver's phone and Verifier queue
    repo.markVerifierHandoverReceived(saved1.id);
    assertEquals(DeliveryTask.HANDOVER_RECEIVED, repo.findTaskById(saved1.id).handoverStage);
    assertEquals(0, repo.getTasksPendingVerifyForVerifier("9444444444", "BLR").size());
    List<DeliveryTask> remainingDriverTasks = repo.getTasksForDriver("9222222222");
    assertEquals(1, remainingDriverTasks.size());
    assertEquals(saved2.id, remainingDriverTasks.get(0).id);
  }

  @Test
  public void courierWorkflowAndAckHandover() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    DeliveryTask courier = new DeliveryTask();
    courier.targetSegment = "BLR";
    courier.warehouseSegment = "BLR";
    courier.invoiceNumber = "BOSI/00555/26-27";
    courier.customerCompany = "Zenith Logistics";
    courier.shippingAddress = "Electronic City, Bengaluru";
    courier.fulfillmentType = DeliveryTask.FULFILLMENT_COURIER;
    courier.courierParty = "BlueDart";
    courier.awbNumber = "BD99887766";
    courier.docketCopyUri = "file:///tmp/docket.jpg";
    courier.createdByPhone = "8792879325";

    List<DeliveryTask> saved = repo.assignDeliveryTasksBatch(Arrays.asList(courier));
    assertEquals(1, saved.size());
    DeliveryTask task = saved.get(0);
    assertEquals(DeliveryTask.STATUS_COURIER_DISPATCHED, task.status);
    assertEquals("file:///tmp/docket.jpg", task.docketCopyUri);

    BosStore snapshot = repo.getSnapshot();
    assertEquals(false, snapshot.manualEntryEnabled);
    assertEquals(false, snapshot.showSegmentSelector);
    repo.setManualEntryEnabled(true);
    repo.setShowSegmentSelector(true);
    assertEquals(true, repo.getSnapshot().manualEntryEnabled);
    assertEquals(true, repo.getSnapshot().showSegmentSelector);
    repo.setManualEntryEnabled(false);
    repo.setShowSegmentSelector(false);

    List<DeliveryTask> blrDriversOnly = repo.getTasksForSegmentScope("BLR");
    assertEquals(0, blrDriversOnly.size());

    List<DeliveryTask> blrCouriers = repo.getCourierTasksForSegmentScope("BLR");
    assertEquals(1, blrCouriers.size());
    assertEquals(0, repo.getCourierTasksForSegmentScope("DEL").size());

    repo.updateCourierTaskStatus(task.id, DeliveryTask.STATUS_COURIER_DELIVERED);
    assertEquals(DeliveryTask.STATUS_COURIER_DELIVERED, repo.findTaskById(task.id).status);

    repo.updateCourierTaskStatus(task.id, DeliveryTask.STATUS_COURIER_MAILED);
    assertEquals(DeliveryTask.STATUS_COURIER_MAILED, repo.findTaskById(task.id).status);

    repo.markCourierAckReceived(task.id, "content://pdf/courier1", "courier_ack.pdf", "signed");
    DeliveryTask completed = repo.findTaskById(task.id);
    assertEquals(DeliveryTask.STATUS_COURIER_ACK_RECEIVED, completed.status);
    assertNull(completed.handoverStage);
    assertEquals("content://pdf/courier1", completed.attachedDocumentUri);

    // Courier Partner creation, WebView DOM selector config, and handover to Invoice
    CourierPartner partner = repo.upsertCourierPartner("BlueDart", null);
    repo.configureCourierPartnerTracking(
        partner.id, "https://track.example.com", "#awb-input", "input#awb-input");
    List<CourierPartner> savedPartners = repo.getCourierPartners();
    assertEquals(1, savedPartners.size());
    assertTrue(savedPartners.get(0).isTrackingConfigured());
    assertEquals("#awb-input", savedPartners.get(0).inputSelector);

    repo.upsertUser(new BosUser("9666666666", "Meera", "BLR", "invoice", "1234"), null);
    repo.submitCourierToInvoice(Arrays.asList(task.id), "9666666666", "Meera");
    assertEquals(DeliveryTask.INVOICE_PENDING_ACCEPT, repo.findTaskById(task.id).handoverStage);

    List<DeliveryTask> invoiceQueue = repo.getInvoiceTasksForUser("9666666666", "BLR");
    assertEquals(1, invoiceQueue.size());
    repo.acceptInvoiceHandovers(Arrays.asList(task.id));
    assertEquals(DeliveryTask.INVOICE_STAGE_NEW, repo.findTaskById(task.id).handoverStage);
    assertEquals(0, repo.getCourierTasksForSegmentScope("BLR").size());
  }

  @Test
  public void verifyFourStageOrderNeedsAttentionAndInvoiceLifecycle() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    repo.upsertUser(new BosUser("9222222222", "Ravi", "BLR", "Driver", "1234"), null);
    repo.upsertUser(new BosUser("9444444444", "Vikram", "BLR", "verify", "1234"), null);
    repo.upsertUser(new BosUser("9555555551", "Arjun", "BLR", "order", "1234"), null);
    repo.upsertUser(new BosUser("9666666666", "Meera", "BLR", "invoice", "1234"), null);

    DeliveryTask t = new DeliveryTask();
    t.targetSegment = "BLR";
    t.warehouseSegment = "BLR";
    t.invoiceNumber = "BOSI/00701/26-27";
    t.customerCompany = "Orion Engineering";
    t.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
    t.driverPhone = "9222222222";
    t.driverName = "Ravi";
    t.createdByPhone = "8792879325";

    DeliveryTask saved = repo.assignDeliveryTask(t);
    repo.markTaskDeliveredWithAck(saved.id, "content://pdf/ack701", "ack701.pdf", "signed");
    repo.submitDriverHandover(Arrays.asList(saved.id), "9444444444", "Vikram");

    // 1. Verify accepts handover -> clears from Driver, enters Verify tab
    repo.acceptVerifyHandovers(Arrays.asList(saved.id));
    assertEquals(0, repo.getTasksForDriver("9222222222").size());
    assertEquals(
        DeliveryTask.HANDOVER_VERIFIER_ACCEPTED, repo.findTaskById(saved.id).handoverStage);

    // 2. Verify flags Needs Attention -> hands over to Order -> Order accepts & returns to Verify
    repo.markVerifyNeedsAttention(saved.id, "Missing stamp");
    repo.submitVerifyToOrder(Arrays.asList(saved.id), "9555555551", "Arjun");
    assertEquals(DeliveryTask.ORDER_PENDING_ACCEPT, repo.findTaskById(saved.id).handoverStage);

    repo.acceptOrderHandovers(Arrays.asList(saved.id));
    assertEquals(DeliveryTask.ORDER_ACCEPTED, repo.findTaskById(saved.id).handoverStage);
    assertEquals(0, repo.getVerifyTasksForUser("9444444444", "BLR").size());

    repo.returnOrderTaskToVerify(saved.id, "Corrected");
    assertEquals(
        DeliveryTask.HANDOVER_VERIFIER_ACCEPTED, repo.findTaskById(saved.id).handoverStage);

    // 3. Verify approves -> submits for Invoice -> Invoice accepts -> MonthEnd/PO/Invoiced + Ack
    // status
    repo.markVerifyApproved(saved.id);
    repo.submitVerifyToInvoice(Arrays.asList(saved.id), "9666666666", "Meera");
    repo.acceptInvoiceHandovers(Arrays.asList(saved.id));
    assertEquals(0, repo.getVerifyTasksForUser("9444444444", "BLR").size());
    assertEquals(DeliveryTask.INVOICE_STAGE_NEW, repo.findTaskById(saved.id).handoverStage);

    repo.moveInvoiceTaskStage(saved.id, DeliveryTask.INVOICE_STAGE_MONTHEND, null);
    assertEquals(DeliveryTask.INVOICE_STAGE_MONTHEND, repo.findTaskById(saved.id).handoverStage);

    repo.moveInvoiceTaskStage(saved.id, DeliveryTask.INVOICE_STAGE_PO_BASED, null);
    assertEquals(DeliveryTask.INVOICE_STAGE_PO_BASED, repo.findTaskById(saved.id).handoverStage);

    repo.moveInvoiceTaskStage(
        saved.id, DeliveryTask.INVOICE_STAGE_INVOICED, DeliveryTask.INVOICE_ACK_OBTAINED);
    DeliveryTask invoiced = repo.findTaskById(saved.id);
    assertEquals(DeliveryTask.INVOICE_STAGE_INVOICED, invoiced.handoverStage);
    assertEquals(DeliveryTask.INVOICE_ACK_OBTAINED, invoiced.invoiceAckStatus);

    repo.moveInvoiceTaskStage(
        saved.id, DeliveryTask.INVOICE_STAGE_INVOICED, DeliveryTask.INVOICE_ACK_NOT_NEEDED);
    assertEquals(DeliveryTask.INVOICE_ACK_NOT_NEEDED, repo.findTaskById(saved.id).invoiceAckStatus);
  }

  @Test
  public void changingDefaultPasscodePersistsAcrossSubsequentLogins() throws Exception {
    File storeFile = new File(tempFolder.newFolder("ack_data_pw"), "bos_store.json");
    LocalJsonBosStoreRepository repo = new LocalJsonBosStoreRepository(storeFile, null);
    BosUser driver = new BosUser("9555555555", "Ravi", "BLR", "Driver", "0000");
    repo.upsertUser(driver, null);

    BosUser initial = repo.authenticate("9555555555", "0000");
    assertNotNull(initial);

    BosUser updated = initial.copy();
    updated.passcode = "2580";
    repo.upsertUser(updated, updated.phone);

    // Reload repository from disk to verify persistence across sessions
    LocalJsonBosStoreRepository reloaded = new LocalJsonBosStoreRepository(storeFile, null);
    assertNull(reloaded.authenticate("9555555555", "0000"));
    BosUser loggedIn = reloaded.authenticate("9555555555", "2580");
    assertNotNull(loggedIn);
    assertEquals("Ravi", loggedIn.name);
  }

  @Test
  public void custodyTrackingAndCourierPeerHandoverAndDocLookup() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    repo.upsertUser(new BosUser("9777777771", "CourierA", "BLR", "courier", "1234"), null);
    repo.upsertUser(new BosUser("9777777772", "CourierB", "BLR", "courier", "1234"), null);
    repo.upsertUser(new BosUser("9666666666", "Meera", "BLR", "invoice", "1234"), null);

    DeliveryTask cTask = new DeliveryTask();
    cTask.targetSegment = "BLR";
    cTask.warehouseSegment = "BLR";
    cTask.invoiceNumber = "BOSI/00901/25-26";
    cTask.customerCompany = "Delta Pharma";
    cTask.fulfillmentType = DeliveryTask.FULFILLMENT_COURIER;
    cTask.courierParty = "DTDC";
    cTask.awbNumber = "DT112233";
    cTask.createdByPhone = "8792879325";

    DeliveryTask saved = repo.assignDeliveryTask(cTask);
    assertEquals("25-26", saved.financialYear);
    assertEquals("INV", saved.primaryDocType);
    assertEquals(DeliveryTask.CUSTODY_UNCLAIMED, saved.custodyState);
    assertNull(saved.currentHolder);
    assertEquals(false, saved.ackPresent);

    // Courier A self-claims by updating status -> Courier B cannot overwrite it
    assertTrue(
        repo.claimOrUpdateCourierTask(
            saved.id, DeliveryTask.STATUS_COURIER_DELIVERED, "9777777771", "CourierA"));
    DeliveryTask afterClaim = repo.findTaskById(saved.id);
    assertEquals(DeliveryTask.CUSTODY_HELD, afterClaim.custodyState);
    assertNotNull(afterClaim.currentHolder);
    assertEquals("9777777771", afterClaim.currentHolder.phone);
    assertEquals(
        false,
        repo.claimOrUpdateCourierTask(
            saved.id, DeliveryTask.STATUS_COURIER_MAILED, "9777777772", "CourierB"));

    // Courier A initiates handover to Courier B -> holder stays Courier A until accepted
    repo.submitCourierToCourier(
        Arrays.asList(saved.id), "9777777772", "CourierB", "9777777771", "CourierA");
    DeliveryTask pendingPeer = repo.findTaskById(saved.id);
    assertEquals(DeliveryTask.CUSTODY_PENDING_ACCEPT, pendingPeer.custodyState);
    assertEquals("9777777771", pendingPeer.currentHolder.phone);
    assertEquals("9777777772", pendingPeer.pendingTarget.phone);

    // Courier B accepts handover -> holder switches to Courier B
    repo.acceptCourierHandovers(Arrays.asList(saved.id), "9777777772", "CourierB");
    DeliveryTask acceptedPeer = repo.findTaskById(saved.id);
    assertEquals(DeliveryTask.CUSTODY_HELD, acceptedPeer.custodyState);
    assertEquals("9777777772", acceptedPeer.currentHolder.phone);
    assertNull(acceptedPeer.pendingTarget);

    // Courier B uploads ACK & searches by base doc ref
    repo.markCourierAckReceived(
        saved.id, "content://pdf/c901", "c901.pdf", "signed", "9777777772", "CourierB");
    DeliveryTask withAck = repo.findTaskById(saved.id);
    assertEquals(true, withAck.ackPresent);
    assertEquals(1, repo.findTasksByBaseDocRef("BOSI/00901/25-26").size());
    assertTrue(repo.getExistingDocRefs().contains("BOSI/00901/25-26"));
  }

  @Test
  public void retainsProcessedOriginImageUrisAcrossAssignmentAndCopy() throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    DeliveryTask task = new DeliveryTask();
    task.targetSegment = "BLR";
    task.warehouseSegment = "BLR";
    task.invoiceNumber = "BOSI/00950/26-27";
    task.challanNumber = "BODC/00950/26-27";
    task.customerCompany = "Delta Precision";
    task.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
    task.driverPhone = "9888888881";
    task.driverName = "DriverA";
    task.scannedInvImageUri = "content://de.schliweb.makeacopy.fileprovider/scans/ocr_inv.jpg";
    task.scannedDcImageUri = "content://de.schliweb.makeacopy.fileprovider/scans/ocr_dc.jpg";
    task.createdByPhone = "8792879325";

    List<DeliveryTask> saved = repo.assignDeliveryTasksBatch(Arrays.asList(task));
    assertEquals(1, saved.size());
    DeliveryTask loaded = repo.findTaskById(saved.get(0).id);
    assertNotNull(loaded);
    assertEquals(task.scannedInvImageUri, loaded.scannedInvImageUri);
    assertEquals(task.scannedDcImageUri, loaded.scannedDcImageUri);

    DeliveryTask copied = loaded.copy();
    assertEquals(task.scannedInvImageUri, copied.scannedInvImageUri);
    assertEquals(task.scannedDcImageUri, copied.scannedDcImageUri);
  }
}
