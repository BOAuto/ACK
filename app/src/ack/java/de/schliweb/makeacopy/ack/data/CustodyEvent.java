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

/** Immutable audit trail record describing one custody or acknowledgement transition. */
public class CustodyEvent {

  public long atEpochMs;
  public String action;
  @Nullable public String byRole;
  @Nullable public String byPhone;
  @Nullable public String byName;
  @Nullable public String holderRole;
  @Nullable public String holderPhone;
  @Nullable public String toRole;
  @Nullable public String toPhone;
  @Nullable public String note;

  public CustodyEvent() {}

  public CustodyEvent(
      long atEpochMs,
      String action,
      @Nullable String byRole,
      @Nullable String byPhone,
      @Nullable String byName,
      @Nullable String holderRole,
      @Nullable String holderPhone,
      @Nullable String toRole,
      @Nullable String toPhone,
      @Nullable String note) {
    this.atEpochMs = atEpochMs;
    this.action = action;
    this.byRole = byRole;
    this.byPhone = byPhone;
    this.byName = byName;
    this.holderRole = holderRole;
    this.holderPhone = holderPhone;
    this.toRole = toRole;
    this.toPhone = toPhone;
    this.note = note;
  }

  public CustodyEvent copy() {
    return new CustodyEvent(
        atEpochMs, action, byRole, byPhone, byName, holderRole, holderPhone, toRole, toPhone, note);
  }
}
