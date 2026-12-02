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

/**
 * Represents an operational segment/branch with optional 4-letter prefixes for invoices and
 * delivery challans (PanIndia has no own series and accesses all segments).
 */
public class BosSegment {

  public String name;
  public String invoicePrefix;
  public String challanPrefix;

  public BosSegment() {}

  public BosSegment(String name, String invoicePrefix, String challanPrefix) {
    this.name = name;
    this.invoicePrefix = invoicePrefix;
    this.challanPrefix = challanPrefix;
  }

  public boolean hasSeries() {
    return invoicePrefix != null
        && !invoicePrefix.trim().isEmpty()
        && challanPrefix != null
        && !challanPrefix.trim().isEmpty();
  }

  public BosSegment copy() {
    return new BosSegment(name, invoicePrefix, challanPrefix);
  }
}
