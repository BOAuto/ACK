/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.schliweb.makeacopy.ack.data.BosSegment;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Classifies single- and multi-page Scanner captures into root matched documents, {@code cross
 * check}, or {@code unidentified}, computing prefix/suffix filenames and mismatch tags ({@code
 * F<N>_} and {@code M<k>_<pages>_}).
 */
public final class ScannerDocumentClassifier {

  public static final String CATEGORY_MATCHED = "MATCHED";
  public static final String CATEGORY_CROSS_CHECK = "CROSS_CHECK";
  public static final String CATEGORY_UNIDENTIFIED = "UNIDENTIFIED";

  public static final String SUBDIR_ROOT = "";
  public static final String SUBDIR_CROSS_CHECK = "cross check";
  public static final String SUBDIR_UNIDENTIFIED = "unidentified";

  private ScannerDocumentClassifier() {}

  public static final class ClassificationResult {
    @NonNull public final String category;
    @NonNull public final String subdir;
    @NonNull public final String fileBaseName;
    @Nullable public final String chosenDocRef;
    @Nullable public final String derivedSegment;
    public final boolean usedFirstPageRule;
    @NonNull public final List<Integer> mismatchedPages;
    @NonNull public final List<String> normalizedPageRefs;
    @NonNull public final String note;

    ClassificationResult(
        @NonNull String category,
        @NonNull String subdir,
        @NonNull String fileBaseName,
        @Nullable String chosenDocRef,
        @Nullable String derivedSegment,
        boolean usedFirstPageRule,
        @NonNull List<Integer> mismatchedPages,
        @NonNull List<String> normalizedPageRefs,
        @NonNull String note) {
      this.category = category;
      this.subdir = subdir;
      this.fileBaseName = fileBaseName;
      this.chosenDocRef = chosenDocRef;
      this.derivedSegment = derivedSegment;
      this.usedFirstPageRule = usedFirstPageRule;
      this.mismatchedPages = Collections.unmodifiableList(mismatchedPages);
      this.normalizedPageRefs = Collections.unmodifiableList(normalizedPageRefs);
      this.note = note;
    }
  }

  /**
   * Computes bounded worker thread count from available CPU cores and heap budget so background OCR
   * runs concurrently without native OOM crashes.
   */
  public static int computeWorkerThreadCount(int availableProcessors, long maxHeapBytes) {
    long maxHeapMb = maxHeapBytes / (1024L * 1024L);
    if (maxHeapMb > 0 && maxHeapMb < 256L) {
      return 1;
    }
    int cores = Math.max(1, availableProcessors);
    return Math.max(1, Math.min(4, Math.max(1, cores / 2)));
  }

  /**
   * Evaluates per-page OCR raw document references against registered {@link BosSegment} series and
   * returns target directory, naming base ({@code F<N>_}, {@code M<k>_<pages>_}, {@code
   * <DOC_REF>}), and per-page mismatch breakdown.
   */
  @NonNull
  public static ClassificationResult classify(
      @NonNull List<String> perPageRawRefs,
      @NonNull List<BosSegment> segments,
      @NonNull String expectedDocType,
      long createdAtEpochMs) {
    int totalPages = perPageRawRefs.size();
    List<BosValidation.ParsedDocRef> parsedPerPage = new ArrayList<>(totalPages);
    List<String> normalizedRefs = new ArrayList<>(totalPages);
    int nonNullCount = 0;

    for (String raw : perPageRawRefs) {
      String clean = BosValidation.trimOrEmpty(raw);
      BosValidation.ParsedDocRef parsed =
          clean.isEmpty()
              ? null
              : BosValidation.parseStrictDocRef(clean, segments, expectedDocType);
      parsedPerPage.add(parsed);
      if (parsed != null) {
        normalizedRefs.add(parsed.normalizedRef);
        nonNullCount++;
      } else {
        normalizedRefs.add(null);
      }
    }

    if (totalPages == 0 || nonNullCount == 0) {
      String safeType = "DC".equalsIgnoreCase(expectedDocType) ? "DC" : "INV";
      String ts = formatTimestamp(createdAtEpochMs);
      String baseName = "unidentified_" + safeType + "_P" + Math.max(1, totalPages) + "_" + ts;
      return new ClassificationResult(
          CATEGORY_UNIDENTIFIED,
          SUBDIR_UNIDENTIFIED,
          baseName,
          null,
          null,
          false,
          Collections.emptyList(),
          normalizedRefs,
          "No registered Doc Ref detected in " + Math.max(1, totalPages) + " page(s)");
    }

    String firstNonNull = null;
    BosValidation.ParsedDocRef firstNonNullParsed = null;
    Map<String, Integer> counts = new LinkedHashMap<>();
    Map<String, BosValidation.ParsedDocRef> parsedByRef = new LinkedHashMap<>();
    for (int i = 0; i < totalPages; i++) {
      BosValidation.ParsedDocRef parsed = parsedPerPage.get(i);
      if (parsed == null) continue;
      String ref = parsed.normalizedRef;
      if (firstNonNull == null) {
        firstNonNull = ref;
        firstNonNullParsed = parsed;
      }
      counts.put(ref, counts.getOrDefault(ref, 0) + 1);
      parsedByRef.putIfAbsent(ref, parsed);
    }

    // All pages yielded the exact same registered Doc Ref -> Verified match in root directory.
    if (nonNullCount == totalPages && counts.size() == 1 && firstNonNull != null) {
      String safeDoc = BosValidation.toSafeFileBaseName(firstNonNull, "doc");
      return new ClassificationResult(
          CATEGORY_MATCHED,
          SUBDIR_ROOT,
          safeDoc,
          firstNonNull,
          firstNonNullParsed != null ? firstNonNullParsed.segmentName : null,
          false,
          Collections.emptyList(),
          normalizedRefs,
          totalPages == 1
              ? "Matched Doc Ref on Page 1"
              : "All " + totalPages + " pages matched " + firstNonNull);
    }

    // Cross check: 2+ pages where >= 1 page matched a Doc Ref, but another page disagreed or
    // missed.
    String firstPageRef = normalizedRefs.get(0);
    String chosenRef;
    boolean usedFirstPageRule;

    if (totalPages == 2) {
      if (firstPageRef != null) {
        chosenRef = firstPageRef;
        usedFirstPageRule = true;
      } else {
        chosenRef = firstNonNull;
        usedFirstPageRule = false;
      }
    } else {
      int maxFreq = 0;
      for (int c : counts.values()) {
        if (c > maxFreq) maxFreq = c;
      }
      List<String> topRefs = new ArrayList<>();
      for (Map.Entry<String, Integer> entry : counts.entrySet()) {
        if (entry.getValue() == maxFreq) {
          topRefs.add(entry.getKey());
        }
      }
      if (topRefs.size() == 1 && maxFreq >= 2) {
        chosenRef = topRefs.get(0);
        usedFirstPageRule = false;
      } else if (firstPageRef != null) {
        chosenRef = firstPageRef;
        usedFirstPageRule = true;
      } else {
        chosenRef = firstNonNull;
        usedFirstPageRule = false;
      }
    }

    List<Integer> mismatchedPages = new ArrayList<>();
    for (int i = 0; i < totalPages; i++) {
      String pageRef = normalizedRefs.get(i);
      if (pageRef == null || !pageRef.equals(chosenRef)) {
        mismatchedPages.add(i + 1);
      }
    }

    String safeDoc = BosValidation.toSafeFileBaseName(chosenRef, "doc");
    StringBuilder prefixBuilder = new StringBuilder();
    if (usedFirstPageRule) {
      prefixBuilder.append("F").append(totalPages).append("_");
    }
    if (!mismatchedPages.isEmpty()) {
      prefixBuilder.append("M").append(mismatchedPages.size()).append("_");
      for (int i = 0; i < mismatchedPages.size(); i++) {
        if (i > 0) prefixBuilder.append("-");
        prefixBuilder.append(mismatchedPages.get(i));
      }
      prefixBuilder.append("_");
    }
    prefixBuilder.append(safeDoc);

    BosValidation.ParsedDocRef chosenParsed =
        chosenRef != null ? parsedByRef.get(chosenRef) : firstNonNullParsed;
    StringBuilder note = new StringBuilder();
    note.append(usedFirstPageRule ? "Named via Page 1 rule" : "Named via majority rule");
    if (!mismatchedPages.isEmpty()) {
      note.append(" • Mismatch on page(s) ");
      for (int i = 0; i < mismatchedPages.size(); i++) {
        if (i > 0) note.append(", ");
        note.append(mismatchedPages.get(i));
      }
    }

    return new ClassificationResult(
        CATEGORY_CROSS_CHECK,
        SUBDIR_CROSS_CHECK,
        prefixBuilder.toString(),
        chosenRef,
        chosenParsed != null ? chosenParsed.segmentName : null,
        usedFirstPageRule,
        mismatchedPages,
        normalizedRefs,
        note.toString());
  }

  @NonNull
  static String formatTimestamp(long epochMs) {
    SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US);
    sdf.setTimeZone(TimeZone.getDefault());
    return sdf.format(new Date(epochMs));
  }
}
