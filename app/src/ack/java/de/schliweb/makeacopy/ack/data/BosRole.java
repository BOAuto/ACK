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

/** Represents an authorization role inside BOS (e.g., SuperUser, warehouse, Driver, verify). */
public class BosRole {

  public String name;

  public BosRole() {}

  public BosRole(String name) {
    this.name = name;
  }

  public BosRole copy() {
    return new BosRole(name);
  }
}
