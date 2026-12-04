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

/** Identifies the BOS role, employee name, and 10-digit phone holding or receiving a document. */
public class CustodyHolder {

  @Nullable public String role;
  @Nullable public String phone;
  @Nullable public String name;

  public CustodyHolder() {}

  public CustodyHolder(@Nullable String role, @Nullable String phone, @Nullable String name) {
    this.role = role;
    this.phone = phone;
    this.name = name;
  }

  public CustodyHolder copy() {
    return new CustodyHolder(role, phone, name);
  }
}
