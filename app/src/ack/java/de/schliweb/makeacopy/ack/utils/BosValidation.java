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
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Input validation helpers for BOS users, segments, roles, and structured document refs. */
public final class BosValidation {

  private static final Pattern PHONE_PATTERN = Pattern.compile("^\\d{10}$");
  private static final Pattern PASSCODE_PATTERN = Pattern.compile("^\\d{4}$");
  private static final Pattern PREFIX_PATTERN = Pattern.compile("^[A-Za-z]{4}$");
  private static final Pattern STRICT_DOC_REF_PATTERN =
      Pattern.compile(
          "^([A-Za-z0-9]{4})\\s*/\\s*(\\d{5})\\s*/\\s*(\\d{2}\\s*-\\s*\\d{2})(?:\\s*_\\s*(\\d+))?$");

  private BosValidation() {}

  /** Parsed and validated BOS document reference ({@code <PREFIX>/<5-DIGITS>/<NN-NN>[_<N>]}). */
  public static final class ParsedDocRef {
    public final String normalizedRef;
    public final String baseRef;
    public final String prefix;
    public final String sequence;
    public final String financialYear;
    public final String segmentName;
    public final String docType;
    public final int suffixIndex;

    public ParsedDocRef(
        String normalizedRef,
        String baseRef,
        String prefix,
        String sequence,
        String financialYear,
        String segmentName,
        String docType,
        int suffixIndex) {
      this.normalizedRef = normalizedRef;
      this.baseRef = baseRef;
      this.prefix = prefix;
      this.sequence = sequence;
      this.financialYear = financialYear;
      this.segmentName = segmentName;
      this.docType = docType;
      this.suffixIndex = suffixIndex;
    }
  }

  public static String trimOrEmpty(@Nullable String value) {
    if (value == null) return "";
    return value.replace('\u00A0', ' ').replace("\u200B", "").replace("\uFEFF", "").trim();
  }

  /**
   * Cleans OCR-extracted tokens (leading/trailing spaces, non-breaking/zero-width spaces, and stray
   * internal whitespace).
   */
  @NonNull
  public static String cleanOcrText(@Nullable String value) {
    return trimOrEmpty(value).replaceAll("\\s+", " ").trim();
  }

  public static boolean isValidPhone(@Nullable String phone) {
    return phone != null && PHONE_PATTERN.matcher(phone.trim()).matches();
  }

  public static boolean isValidPasscode(@Nullable String passcode) {
    return passcode != null && PASSCODE_PATTERN.matcher(passcode.trim()).matches();
  }

  public static boolean isCustomPasscode(@Nullable String passcode) {
    return isValidPasscode(passcode) && !"0000".equals(passcode.trim());
  }

  public static boolean isValidFourLetterPrefix(@Nullable String prefix) {
    return prefix != null && PREFIX_PATTERN.matcher(prefix.trim()).matches();
  }

  public static String normalizePrefix(@Nullable String prefix) {
    return trimOrEmpty(prefix).toUpperCase(Locale.ROOT);
  }

  /**
   * Maps common OCR character confusions inside 4-letter document prefixes (including {@code L->I}
   * such as {@code BOSL -> BOSI}, and digit lookalikes {@code 0->O, 1->I, 5->S, 8->B}).
   */
  @NonNull
  public static String normalizeOcrPrefixLookalikes(@Nullable String prefix) {
    return trimOrEmpty(prefix)
        .toUpperCase(Locale.ROOT)
        .replace('0', 'O')
        .replace('1', 'I')
        .replace('5', 'S')
        .replace('8', 'B')
        .replace('L', 'I');
  }

  /**
   * Parses and validates a structured document reference ({@code <4-letter>/<5-digits>/<NN-NN>}
   * with optional {@code _N} duplicate suffix) against registered {@link BosSegment} prefixes.
   * Returns {@code null} if invalid or unmatched.
   */
  @Nullable
  public static ParsedDocRef parseStrictDocRef(
      @Nullable String raw, @NonNull List<BosSegment> segments, @Nullable String expectedDocType) {
    String clean = trimOrEmpty(raw);
    if (clean.isEmpty()) return null;
    Matcher m = STRICT_DOC_REF_PATTERN.matcher(clean);
    if (!m.matches()) return null;

    String rawPrefix = m.group(1).toUpperCase(Locale.ROOT);
    String seq = m.group(2);
    String fy = m.group(3).replaceAll("\\s+", "");
    String suffixStr = m.group(4);
    int suffix = 0;
    if (suffixStr != null && !suffixStr.isEmpty()) {
      try {
        suffix = Integer.parseInt(suffixStr);
      } catch (NumberFormatException ignored) {
        return null;
      }
      if (suffix <= 0) return null;
    }

    String lookalikePrefix = normalizeOcrPrefixLookalikes(rawPrefix);

    BosSegment matchedSeg = null;
    String matchedDocType = null;
    for (String candidate : new String[] {rawPrefix, lookalikePrefix}) {
      for (BosSegment seg : segments) {
        if (!seg.hasSeries()) continue;
        if (candidate.equalsIgnoreCase(seg.invoicePrefix)
            && (expectedDocType == null || "INV".equals(expectedDocType))) {
          matchedSeg = seg;
          matchedDocType = "INV";
          rawPrefix = seg.invoicePrefix.toUpperCase(Locale.ROOT);
          break;
        }
        if (candidate.equalsIgnoreCase(seg.challanPrefix)
            && (expectedDocType == null || "DC".equals(expectedDocType))) {
          matchedSeg = seg;
          matchedDocType = "DC";
          rawPrefix = seg.challanPrefix.toUpperCase(Locale.ROOT);
          break;
        }
      }
      if (matchedSeg != null) break;
    }
    if (matchedSeg == null || matchedDocType == null) {
      return null;
    }

    String base = rawPrefix + "/" + seq + "/" + fy;
    String full = suffix > 0 ? (base + "_" + suffix) : base;
    return new ParsedDocRef(
        full, base, rawPrefix, seq, fy, matchedSeg.name, matchedDocType, suffix);
  }

  /** Strips an optional trailing {@code _N} duplicate suffix from a document reference. */
  @NonNull
  public static String stripDuplicateSuffix(@Nullable String docRef) {
    String clean = trimOrEmpty(docRef);
    return clean.replaceFirst("_\\d+$", "").toUpperCase(Locale.ROOT);
  }

  /** Extracts trailing 5-character financial year ({@code NN-NN}) from a document reference. */
  @Nullable
  public static String extractFinancialYear(@Nullable String docRef) {
    String base = stripDuplicateSuffix(docRef);
    if (base.isEmpty()) return null;
    Matcher m = STRICT_DOC_REF_PATTERN.matcher(base);
    if (m.matches()) {
      return m.group(3).replaceAll("\\s+", "");
    }
    int lastSlash = base.lastIndexOf('/');
    if (lastSlash >= 0 && lastSlash + 1 < base.length()) {
      String tail = base.substring(lastSlash + 1).trim();
      if (tail.matches("^\\d{2}-\\d{2}$")) return tail;
    }
    return null;
  }

  /**
   * Computes the next unique duplicate reference ({@code <baseRef>_1}, {@code <baseRef>_2}, ...)
   * given existing normalized references, or returns {@code baseRef} directly if unused.
   */
  @NonNull
  public static String nextAvailableDocRef(
      @NonNull String baseRef, @NonNull List<String> existingRefs) {
    String baseUpper = stripDuplicateSuffix(baseRef);
    boolean baseUsed = false;
    int maxSuffix = 0;
    for (String ref : existingRefs) {
      if (ref == null || ref.trim().isEmpty()) continue;
      String upper = ref.trim().toUpperCase(Locale.ROOT);
      if (upper.equals(baseUpper)) {
        baseUsed = true;
      } else if (upper.startsWith(baseUpper + "_")) {
        baseUsed = true;
        String tail = upper.substring(baseUpper.length() + 1);
        try {
          int n = Integer.parseInt(tail);
          if (n > maxSuffix) maxSuffix = n;
        } catch (NumberFormatException ignored) {
          // Ignore non-numeric suffix
        }
      }
    }
    if (!baseUsed) return baseUpper;
    return baseUpper + "_" + (maxSuffix + 1);
  }

  public static boolean hasBaseDocRefCollision(
      @Nullable String docRef, @NonNull List<String> existingRefs) {
    String baseUpper = stripDuplicateSuffix(docRef);
    if (baseUpper.isEmpty()) return false;
    for (String ref : existingRefs) {
      if (ref != null && stripDuplicateSuffix(ref).equals(baseUpper)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Converts a scanned document reference number (e.g. {@code BOSI/00123/26-27_1}) into a
   * filesystem-safe base name ({@code BOSI_00123_26-27_1}), returning {@code fallback} if blank.
   */
  @NonNull
  public static String toSafeFileBaseName(@Nullable String docRef, @NonNull String fallback) {
    String clean = trimOrEmpty(docRef);
    if (clean.isEmpty()) {
      return fallback;
    }
    String safe = clean.replace('/', '_').replaceAll("[^a-zA-Z0-9._-]", "_");
    while (safe.contains("__")) {
      safe = safe.replace("__", "_");
    }
    safe = safe.replaceAll("^_+|_+$", "");
    return safe.isEmpty() ? fallback : safe;
  }
}
