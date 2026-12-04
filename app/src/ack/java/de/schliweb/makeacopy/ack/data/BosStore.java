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

import java.util.ArrayList;
import java.util.List;

/** Root JSON document representing the complete BOS application state. */
public class BosStore {

  public int schemaVersion = 1;
  public long syncVersion;
  public long lastSyncedEpochMs;
  public boolean manualEntryEnabled;
  public boolean showSegmentSelector;
  public List<BosUser> users = new ArrayList<>();
  public List<BosSegment> segments = new ArrayList<>();
  public List<BosRole> roles = new ArrayList<>();
  public List<DeliveryTask> tasks = new ArrayList<>();
  public List<CourierPartner> courierPartners = new ArrayList<>();

  public BosStore() {}

  public BosStore copy() {
    BosStore copy = new BosStore();
    copy.schemaVersion = schemaVersion;
    copy.syncVersion = syncVersion;
    copy.lastSyncedEpochMs = lastSyncedEpochMs;
    copy.manualEntryEnabled = manualEntryEnabled;
    copy.showSegmentSelector = showSegmentSelector;
    if (users != null) {
      for (BosUser u : users) copy.users.add(u.copy());
    }
    if (segments != null) {
      for (BosSegment s : segments) copy.segments.add(s.copy());
    }
    if (roles != null) {
      for (BosRole r : roles) copy.roles.add(r.copy());
    }
    if (tasks != null) {
      for (DeliveryTask t : tasks) copy.tasks.add(t.copy());
    }
    if (courierPartners != null) {
      for (CourierPartner c : courierPartners) copy.courierPartners.add(c.copy());
    }
    return copy;
  }
}
