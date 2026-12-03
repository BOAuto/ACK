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

/** Represents a Courier Partner configured by name and optional WebView tracking selector. */
public class CourierPartner {

  public String id;
  public String name;
  @Nullable public String trackingUrl;
  @Nullable public String inputSelector;
  @Nullable public String inputTagDescription;
  public long updatedAtEpochMs;

  public CourierPartner() {}

  public CourierPartner(String id, String name) {
    this.id = id;
    this.name = name;
  }

  public boolean isTrackingConfigured() {
    return trackingUrl != null
        && !trackingUrl.trim().isEmpty()
        && inputSelector != null
        && !inputSelector.trim().isEmpty();
  }

  public CourierPartner copy() {
    CourierPartner c = new CourierPartner();
    c.id = id;
    c.name = name;
    c.trackingUrl = trackingUrl;
    c.inputSelector = inputSelector;
    c.inputTagDescription = inputTagDescription;
    c.updatedAtEpochMs = updatedAtEpochMs;
    return c;
  }
}
