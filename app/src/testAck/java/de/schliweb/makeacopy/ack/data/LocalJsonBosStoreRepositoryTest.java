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
  public void seedContainsSujitKumarEightSegmentsWithCanonicalPrefixesAndFiveRoles()
      throws Exception {
    LocalJsonBosStoreRepository repo = newRepo();
    BosUser superUser = repo.authenticate("8792879325", "0000");
    assertNotNull(superUser);
    assertEquals("Sujit Kumar", superUser.name);
    assertEquals("PanIndia", superUser.segment);
    assertEquals("SuperUser", superUser.role);

    BosStore snapshot = repo.getSnapshot();
    assertEquals(8, snapshot.segments.size());
    assertEquals(5, snapshot.roles.size());

    assertSegmentPrefixes(snapshot, "BLR", "BOSI", "BODC", true);
    assertSegmentPrefixes(snapshot, "MUM", "MUSI", "MUDC", true);
    assertSegmentPrefixes(snapshot, "PUN", "MUSI", "MUDC", true);
    assertSegmentPrefixes(snapshot, "CHE", "CHSI", "CHDC", true);
    assertSegmentPrefixes(snapshot, "HYD", "HYSI", "HYDC", true);
    assertSegmentPrefixes(snapshot, "KOL", "KOSI", "KODC", true);
    assertSegmentPrefixes(snapshot, "DEL", "DESI", "DEDC", true);
    assertSegmentPrefixes(snapshot, "PanIndia", "", "", false);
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
  public void warehouseDriverAssignmentReorderAndStatuses() throws Exception {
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
    t1.challanNumber = "BODC-101";
    t1.invoiceNumber = "BOSI-201";
    t1.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
    t1.driverPhone = "9222222222";
    t1.driverName = "Ravi";
    t1.createdByPhone = "8792879325";
    DeliveryTask saved1 = repo.assignDeliveryTask(t1);

    DeliveryTask t2 = new DeliveryTask();
    t2.targetSegment = "MUM";
    t2.warehouseSegment = "MUM";
    t2.invoiceNumber = "MUSI-202";
    t2.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
    t2.driverPhone = "9222222222";
    t2.driverName = "Ravi";
    t2.createdByPhone = "8792879325";
    DeliveryTask saved2 = repo.assignDeliveryTask(t2);

    repo.reorderDriverTasks("9222222222", Arrays.asList(saved2.id, saved1.id));
    List<DeliveryTask> driverTasks = repo.getTasksForDriver("9222222222");
    assertEquals(saved2.id, driverTasks.get(0).id);
    assertEquals(saved1.id, driverTasks.get(1).id);

    repo.markTaskDeliveredWithAck(saved1.id, "content://pdf/1", "ack1.pdf", "signed");
    repo.markTaskDeliveredWithoutAck(saved2.id, "customer accepted");

    List<DeliveryTask> updated = repo.getTasksForDriver("9222222222");
    assertEquals(DeliveryTask.STATUS_DELIVERED_WITHOUT_ACK, updated.get(0).status);
    assertEquals(DeliveryTask.STATUS_DELIVERED_WITH_ACK, updated.get(1).status);
    assertTrue("content://pdf/1".equals(updated.get(1).attachedDocumentUri));
  }
}
