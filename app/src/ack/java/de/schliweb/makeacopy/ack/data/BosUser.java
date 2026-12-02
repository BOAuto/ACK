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

/** Represents a BOS user account identified uniquely by their 10-digit phone number. */
public class BosUser {

  public String phone;
  public String name;
  public String segment;
  public String role;
  public String passcode;

  public BosUser() {}

  public BosUser(String phone, String name, String segment, String role, String passcode) {
    this.phone = phone;
    this.name = name;
    this.segment = segment;
    this.role = role;
    this.passcode = passcode;
  }

  public BosUser copy() {
    return new BosUser(phone, name, segment, role, passcode);
  }
}
