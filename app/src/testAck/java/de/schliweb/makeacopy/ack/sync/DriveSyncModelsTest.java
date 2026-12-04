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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import org.junit.Test;

public class DriveSyncModelsTest {

  @Test
  public void drivePathRoutingAndHmacSigning() {
    DeliveryTask invTask = new DeliveryTask();
    invTask.id = "t1";
    invTask.targetSegment = "BLR";
    invTask.invoiceNumber = "BOSI/00123/25-26_1";
    invTask.challanNumber = "BODC/00123/25-26";
    invTask.financialYear = "25-26";

    assertEquals("BLR", DriveSyncModels.resolveDriveSegment(invTask));
    assertEquals("25-26", DriveSyncModels.resolveDriveFinancialYear(invTask));
    assertEquals("INV", DriveSyncModels.resolveDriveFolderKind(invTask, false));
    assertEquals("DOCKETS", DriveSyncModels.resolveDriveFolderKind(invTask, true));
    assertEquals(
        "BOSI_00123_25-26_1_ack.pdf", DriveSyncModels.resolveDriveFileName(invTask, false, "pdf"));
    assertEquals(
        "INV",
        DriveSyncModels.resolveDriveFolderKind(
            invTask, DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_INV));
    assertEquals(
        "DC",
        DriveSyncModels.resolveDriveFolderKind(
            invTask, DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_DC));
    assertEquals(
        "BOSI_00123_25-26_1.pdf",
        DriveSyncModels.resolveDriveFileName(
            invTask, DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_INV, "pdf"));
    assertEquals(
        "BODC_00123_25-26.pdf",
        DriveSyncModels.resolveDriveFileName(
            invTask, DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_DC, "pdf"));

    DeliveryTask dcOnly = new DeliveryTask();
    dcOnly.id = "t2";
    dcOnly.targetSegment = "MUM";
    dcOnly.challanNumber = "MUDC/00456/26-27";
    assertEquals("MUM", DriveSyncModels.resolveDriveSegment(dcOnly));
    assertEquals("26-27", DriveSyncModels.resolveDriveFinancialYear(dcOnly));
    assertEquals("DC", DriveSyncModels.resolveDriveFolderKind(dcOnly, false));
    assertEquals(
        "MUDC_00456_26-27_ack.pdf", DriveSyncModels.resolveDriveFileName(dcOnly, false, "pdf"));

    // RFC 4231 / deterministic HMAC-SHA256 verification
    String sig1 = DriveSyncModels.computeHmacSha256Hex("my-secret-key-123456", "ping|100|n1||");
    String sig2 = DriveSyncModels.computeHmacSha256Hex("my-secret-key-123456", "ping|100|n1||");
    assertEquals(64, sig1.length());
    assertEquals(sig1, sig2);
    assertFalse(
        sig1.equals(DriveSyncModels.computeHmacSha256Hex("other-secret-key-12", "ping|100|n1||")));
  }

  @Test
  public void mergeStoresPreservesNewerTaskAndDriveMetadata() {
    BosStore local = LocalJsonBosStoreRepository.createDefaultSeedStore();
    BosStore remote = LocalJsonBosStoreRepository.createDefaultSeedStore();
    remote.syncVersion = 5;

    DeliveryTask localTask = new DeliveryTask();
    localTask.id = "task-1";
    localTask.targetSegment = "BLR";
    localTask.invoiceNumber = "BOSI/00100/25-26";
    localTask.updatedAtEpochMs = 1000L;
    localTask.ackDriveFileId = "drive-file-123";
    localTask.ackDrivePath = "Ack/BLR/25-26/INV/BOSI_00100_25-26_ack.pdf";
    localTask.scannedInvDriveFileId = "inv-file-123";
    localTask.scannedInvDrivePath = "Ack/BLR/25-26/INV/BOSI_00100_25-26.pdf";
    local.tasks.add(localTask);

    DeliveryTask remoteTask = localTask.copy();
    remoteTask.updatedAtEpochMs = 2000L;
    remoteTask.handoverStage = DeliveryTask.HANDOVER_VERIFIER_ACCEPTED;
    remoteTask.ackDriveFileId = null;
    remoteTask.ackDrivePath = null;
    remoteTask.scannedInvDriveFileId = null;
    remoteTask.scannedInvDrivePath = null;
    remote.tasks.add(remoteTask);

    BosStore merged = DriveSyncModels.mergeStores(local, remote);
    assertEquals(5L, merged.syncVersion);
    assertEquals(1, merged.tasks.size());
    DeliveryTask winner = merged.tasks.get(0);
    assertEquals(DeliveryTask.HANDOVER_VERIFIER_ACCEPTED, winner.handoverStage);
    assertEquals("drive-file-123", winner.ackDriveFileId);
    assertEquals("inv-file-123", winner.scannedInvDriveFileId);
    assertTrue(winner.ackPresent);
  }

  @Test
  public void appsScriptClientSignsAndParsesMockResponse() throws Exception {
    DriveSyncConfig cfg =
        new DriveSyncConfig(
            "https://script.google.com/macros/s/test/exec", "supersecretkey123456", "tok123");
    final String[] capturedBody = new String[1];
    DriveAppsScriptClient client =
        new DriveAppsScriptClient(
            cfg,
            (url, jsonBody) -> {
              capturedBody[0] = jsonBody;
              return "{\"ok\":true,\"serverEpochMs\":12345,\"rootFolderName\":\"Ack\",\"hasMasterStore\":true}";
            });

    DriveSyncModels.PingResponse ping = client.ping();
    assertTrue(ping.ok);
    assertEquals("Ack", ping.rootFolderName);
    assertNotNull(capturedBody[0]);
    assertTrue(capturedBody[0].contains("\"action\":\"ping\""));
    assertTrue(capturedBody[0].contains("\"sig\":\""));
  }
}
