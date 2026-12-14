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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Persisted metadata entry for a processed PDF produced by the {@code Scanner} role. */
public class ScannerSavedRecord {

  @NonNull public String id = "";
  @NonNull public String docType = "INV";
  @NonNull public String category = "UNIDENTIFIED";
  @NonNull public String fileName = "";
  @NonNull public String savedUri = "";
  @NonNull public String folderSubdir = "";
  @Nullable public String resolvedDocRef;
  @Nullable public String derivedSegment;
  public int pageCount = 1;
  @NonNull public List<String> perPageDocRefs = new ArrayList<>();
  @NonNull public List<Integer> mismatchedPages = new ArrayList<>();
  @NonNull public String note = "";
  public long createdAtEpochMs;
  @Nullable public String actorPhone;
  @Nullable public String actorName;
  public boolean savedToChosenTree;

  public ScannerSavedRecord() {}

  @NonNull
  public ScannerSavedRecord copy() {
    ScannerSavedRecord c = new ScannerSavedRecord();
    c.id = id;
    c.docType = docType;
    c.category = category;
    c.fileName = fileName;
    c.savedUri = savedUri;
    c.folderSubdir = folderSubdir;
    c.resolvedDocRef = resolvedDocRef;
    c.derivedSegment = derivedSegment;
    c.pageCount = pageCount;
    c.perPageDocRefs = perPageDocRefs != null ? new ArrayList<>(perPageDocRefs) : new ArrayList<>();
    c.mismatchedPages =
        mismatchedPages != null ? new ArrayList<>(mismatchedPages) : new ArrayList<>();
    c.note = note;
    c.createdAtEpochMs = createdAtEpochMs;
    c.actorPhone = actorPhone;
    c.actorName = actorName;
    c.savedToChosenTree = savedToChosenTree;
    return c;
  }
}
