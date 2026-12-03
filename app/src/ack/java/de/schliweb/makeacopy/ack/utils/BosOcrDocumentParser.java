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

import android.graphics.RectF;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.utils.ocr.RecognizedWord;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts BOS document references ({@code <4-letter prefix>/<5 digits>/<FY e.g. 26-27>}), derives
 * the operational segment from the prefix, and parses Shipping Details (company name + address
 * beneath "Shipping Details") from MakeACopy OCR output.
 */
public final class BosOcrDocumentParser {

  public static final String DOC_TYPE_INV = "INV";
  public static final String DOC_TYPE_DC = "DC";

  private static final Pattern DOC_REF_PATTERN =
      Pattern.compile(
          "(?<![A-Za-z0-9])([A-Za-z0-9]{4})\\s*/\\s*(\\d{5})\\s*/\\s*(\\d{2}\\s*-\\s*\\d{2})(?![A-Za-z0-9])");

  private static final List<String> STOP_KEYWORDS =
      List.of(
          "description",
          "hsn",
          "sac",
          "qty",
          "quantity",
          "rate",
          "amount",
          "gstin",
          "pan no",
          "pan:",
          "invoice",
          "challan",
          "delivery challan",
          "order no",
          "po no",
          "terms",
          "authorized",
          "authorised",
          "subtotal",
          "total",
          "cgst",
          "sgst",
          "igst");

  private BosOcrDocumentParser() {}

  /** Framework-free bounding box wrapper so spatial line/column parsing is unit-testable on JVM. */
  public static final class WordBox {
    public final String text;
    public final float left;
    public final float top;
    public final float right;
    public final float bottom;

    public WordBox(String text, float left, float top, float right, float bottom) {
      this.text = text;
      this.left = left;
      this.top = top;
      this.right = right;
      this.bottom = bottom;
    }

    float centerX() {
      return (left + right) * 0.5f;
    }

    float centerY() {
      return (top + bottom) * 0.5f;
    }

    float height() {
      return Math.max(0.01f, bottom - top);
    }
  }

  public static final class ParsedOcrDocument {
    public String docType;
    @Nullable public String documentNumber;
    @Nullable public String matchedPrefix;
    @Nullable public String derivedSegment;
    @Nullable public String customerCompany;
    @Nullable public String shippingAddress;
    @Nullable public String rawText;

    public boolean hasExtractedDetails() {
      return (documentNumber != null && !documentNumber.isEmpty())
          || (customerCompany != null && !customerCompany.isEmpty())
          || (shippingAddress != null && !shippingAddress.isEmpty());
    }
  }

  @NonNull
  public static ParsedOcrDocument parse(
      @Nullable String ocrText,
      @Nullable List<RecognizedWord> words,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType) {
    List<WordBox> boxes = toWordBoxes(words);
    return parseWithBoxes(ocrText, boxes, segments, expectedDocType);
  }

  @NonNull
  static ParsedOcrDocument parseWithBoxes(
      @Nullable String ocrText,
      @Nullable List<WordBox> boxes,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType) {
    ParsedOcrDocument result = new ParsedOcrDocument();
    result.docType = expectedDocType != null ? expectedDocType : DOC_TYPE_INV;
    result.rawText = ocrText;

    String normalizedText = ocrText != null ? ocrText : "";
    if (normalizedText.trim().isEmpty() && boxes != null && !boxes.isEmpty()) {
      normalizedText = buildTextFromBoxes(boxes);
      result.rawText = normalizedText;
    }

    extractDocumentReference(normalizedText, segments, expectedDocType, result);
    if (boxes == null
        || !hasNonZeroGeometry(boxes)
        || !extractShippingFromSpatialBoxes(boxes, result)) {
      extractShippingFromLines(normalizedText, result);
    }
    return result;
  }

  private static List<WordBox> toWordBoxes(@Nullable List<RecognizedWord> words) {
    if (words == null || words.isEmpty()) return Collections.emptyList();
    List<WordBox> boxes = new ArrayList<>(words.size());
    for (RecognizedWord w : words) {
      if (w == null || w.getText() == null) continue;
      RectF r = w.getBoundingBox();
      if (r == null) continue;
      boxes.add(new WordBox(w.getText(), r.left, r.top, r.right, r.bottom));
    }
    return boxes;
  }

  private static boolean hasNonZeroGeometry(List<WordBox> boxes) {
    for (WordBox b : boxes) {
      if (b.right > b.left || b.bottom > b.top) return true;
    }
    return false;
  }

  private static void extractDocumentReference(
      String text,
      List<BosSegment> segments,
      @Nullable String expectedDocType,
      ParsedOcrDocument out) {
    if (text == null || text.isEmpty()) return;

    Matcher matcher = DOC_REF_PATTERN.matcher(text);
    int bestScore = -1;
    String bestNumber = null;
    String bestPrefix = null;
    String bestSegment = null;
    String bestDocType = out.docType;

    while (matcher.find()) {
      String rawPrefix = matcher.group(1);
      String seq = matcher.group(2);
      String fy = matcher.group(3) != null ? matcher.group(3).replaceAll("\\s+", "") : "";
      if (rawPrefix == null || seq == null) continue;

      PrefixMatch match = resolvePrefix(rawPrefix, segments, expectedDocType);
      String finalPrefix =
          match.matchedPrefix != null ? match.matchedPrefix : rawPrefix.toUpperCase(Locale.ROOT);
      int score = match.score;

      if (score == 0 && !finalPrefix.matches("^[A-Z]{4}$")) {
        continue;
      }

      if (score > bestScore) {
        bestScore = score;
        bestPrefix = finalPrefix;
        bestNumber = finalPrefix + "/" + seq + "/" + fy;
        bestSegment = match.segmentName;
        if (match.docType != null) {
          bestDocType = match.docType;
        }
      }
    }

    out.documentNumber = bestNumber;
    out.matchedPrefix = bestPrefix;
    out.derivedSegment = bestSegment;
    out.docType = bestDocType;
  }

  private static final class PrefixMatch {
    final int score;
    @Nullable final String matchedPrefix;
    @Nullable final String segmentName;
    @Nullable final String docType;

    PrefixMatch(
        int score,
        @Nullable String matchedPrefix,
        @Nullable String segmentName,
        @Nullable String docType) {
      this.score = score;
      this.matchedPrefix = matchedPrefix;
      this.segmentName = segmentName;
      this.docType = docType;
    }
  }

  private static PrefixMatch resolvePrefix(
      String rawPrefix, List<BosSegment> segments, @Nullable String expectedDocType) {
    String upper = rawPrefix.toUpperCase(Locale.ROOT);
    String ocrCorrected = normalizeOcrPrefixLookalikes(upper);

    for (BosSegment seg : segments) {
      if (!seg.hasSeries()) continue;
      if (upper.equalsIgnoreCase(seg.invoicePrefix)) {
        int score = DOC_TYPE_INV.equals(expectedDocType) ? 100 : 70;
        return new PrefixMatch(score, seg.invoicePrefix, seg.name, DOC_TYPE_INV);
      }
      if (upper.equalsIgnoreCase(seg.challanPrefix)) {
        int score = DOC_TYPE_DC.equals(expectedDocType) ? 100 : 70;
        return new PrefixMatch(score, seg.challanPrefix, seg.name, DOC_TYPE_DC);
      }
    }

    for (BosSegment seg : segments) {
      if (!seg.hasSeries()) continue;
      if (ocrCorrected.equalsIgnoreCase(seg.invoicePrefix)) {
        int score = DOC_TYPE_INV.equals(expectedDocType) ? 90 : 60;
        return new PrefixMatch(score, seg.invoicePrefix, seg.name, DOC_TYPE_INV);
      }
      if (ocrCorrected.equalsIgnoreCase(seg.challanPrefix)) {
        int score = DOC_TYPE_DC.equals(expectedDocType) ? 90 : 60;
        return new PrefixMatch(score, seg.challanPrefix, seg.name, DOC_TYPE_DC);
      }
    }

    return new PrefixMatch(0, null, null, null);
  }

  private static String normalizeOcrPrefixLookalikes(String s) {
    return s.replace('0', 'O').replace('1', 'I').replace('5', 'S').replace('8', 'B');
  }

  private static final class VisualLine {
    final float top;
    final float bottom;
    final float left;
    final String text;
    final List<WordBox> words;

    VisualLine(float top, float bottom, float left, String text, List<WordBox> words) {
      this.top = top;
      this.bottom = bottom;
      this.left = left;
      this.text = text;
      this.words = words;
    }
  }

  private static boolean extractShippingFromSpatialBoxes(
      List<WordBox> boxes, ParsedOcrDocument out) {
    List<VisualLine> lines = groupBoxesIntoLines(boxes);
    if (lines.isEmpty()) return false;

    int anchorIdx = -1;
    float anchorLeft = 0f;
    float anchorBottom = 0f;
    float anchorHeight = 0.02f;

    for (int i = 0; i < lines.size(); i++) {
      VisualLine line = lines.get(i);
      String lower = line.text.toLowerCase(Locale.ROOT);
      if (indexOfShippingAnchor(lower) >= 0) {
        anchorIdx = i;
        anchorBottom = line.bottom;
        anchorHeight = Math.max(0.01f, line.bottom - line.top);
        anchorLeft = findWordLeftForAnchor(line, line.left);
        break;
      }
    }
    if (anchorIdx < 0) return false;

    float minX = anchorLeft > 0.25f ? Math.max(0f, anchorLeft - 0.06f) : 0f;
    float maxX = Float.MAX_VALUE;
    if (anchorLeft <= 0.25f) {
      for (VisualLine candidate : lines) {
        if (Math.abs(candidate.top - lines.get(anchorIdx).top) <= anchorHeight * 1.5f
            && candidate.left > 0.40f) {
          maxX = candidate.left - 0.02f;
          break;
        }
      }
    }

    List<String> capturedLines = new ArrayList<>();
    float prevBottom = anchorBottom;
    for (int i = anchorIdx + 1; i < lines.size(); i++) {
      VisualLine line = lines.get(i);
      if (line.top < anchorBottom - anchorHeight * 0.2f) continue;

      String colText = sliceLineByColumn(line, minX, maxX);
      if (colText.isEmpty()) continue;

      if (!capturedLines.isEmpty() && (line.top - prevBottom) > anchorHeight * 3.5f) {
        break;
      }
      if (isStopLine(colText)) {
        break;
      }

      capturedLines.add(colText);
      prevBottom = line.bottom;
      if (capturedLines.size() >= 6) break;
    }

    return assignCapturedShippingLines(capturedLines, out);
  }

  private static float findWordLeftForAnchor(VisualLine line, float fallback) {
    for (WordBox w : line.words) {
      if (w.text == null) continue;
      if (w.text.toLowerCase(Locale.ROOT).contains("ship")) {
        return w.left;
      }
    }
    return fallback;
  }

  private static String sliceLineByColumn(VisualLine line, float minX, float maxX) {
    StringBuilder sb = new StringBuilder();
    for (WordBox w : line.words) {
      if (w.text == null) continue;
      float cx = w.centerX();
      if (cx >= minX && cx <= maxX) {
        if (sb.length() > 0) sb.append(' ');
        sb.append(w.text.trim());
      }
    }
    return sb.toString().trim();
  }

  private static void extractShippingFromLines(String text, ParsedOcrDocument out) {
    if (text == null || text.trim().isEmpty()) return;
    String[] rawLines = text.split("\\r?\\n");
    int anchorIdx = -1;
    for (int i = 0; i < rawLines.length; i++) {
      if (indexOfShippingAnchor(rawLines[i].toLowerCase(Locale.ROOT)) >= 0) {
        anchorIdx = i;
        break;
      }
    }
    if (anchorIdx < 0) return;

    List<String> captured = new ArrayList<>();
    for (int i = anchorIdx + 1; i < rawLines.length; i++) {
      String trimmed = rawLines[i].trim();
      if (trimmed.isEmpty()) {
        if (!captured.isEmpty()) break;
        continue;
      }
      if (isStopLine(trimmed)) break;
      captured.add(trimmed);
      if (captured.size() >= 6) break;
    }
    assignCapturedShippingLines(captured, out);
  }

  private static boolean assignCapturedShippingLines(
      List<String> capturedLines, ParsedOcrDocument out) {
    if (capturedLines.isEmpty()) return false;
    String company = cleanLeadingPunctuation(capturedLines.get(0));
    if (company.isEmpty()) return false;
    out.customerCompany = company;
    if (capturedLines.size() > 1) {
      List<String> addrLines = capturedLines.subList(1, capturedLines.size());
      out.shippingAddress = cleanLeadingPunctuation(String.join(", ", addrLines));
    }
    return true;
  }

  private static int indexOfShippingAnchor(String lowerLine) {
    int idx = lowerLine.indexOf("shipping details");
    if (idx >= 0) return idx;
    idx = lowerLine.indexOf("shipping detail");
    if (idx >= 0) return idx;
    idx = lowerLine.indexOf("ship to");
    if (idx >= 0) return idx;
    return lowerLine.indexOf("shipping address");
  }

  private static boolean isStopLine(String line) {
    String lower = line.toLowerCase(Locale.ROOT);
    for (String kw : STOP_KEYWORDS) {
      if (lower.startsWith(kw) || lower.contains(" " + kw + " ") || lower.contains(kw + ":")) {
        return true;
      }
    }
    return false;
  }

  private static String cleanLeadingPunctuation(String s) {
    if (s == null) return "";
    return s.replaceAll("^[:\\-\\s]+", "").trim();
  }

  private static String buildTextFromBoxes(List<WordBox> boxes) {
    List<VisualLine> lines = groupBoxesIntoLines(boxes);
    StringBuilder sb = new StringBuilder();
    for (VisualLine line : lines) {
      if (sb.length() > 0) sb.append('\n');
      sb.append(line.text);
    }
    return sb.toString();
  }

  private static List<VisualLine> groupBoxesIntoLines(List<WordBox> input) {
    List<WordBox> valid = new ArrayList<>();
    for (WordBox w : input) {
      if (w != null && w.text != null && !w.text.trim().isEmpty()) {
        valid.add(w);
      }
    }
    if (valid.isEmpty()) return Collections.emptyList();

    valid.sort(Comparator.comparingDouble(WordBox::centerY).thenComparingDouble(w -> w.left));

    List<List<WordBox>> groups = new ArrayList<>();
    for (WordBox w : valid) {
      float cy = w.centerY();
      float h = w.height();

      List<WordBox> matchedGroup = null;
      for (int i = groups.size() - 1; i >= 0; i--) {
        List<WordBox> g = groups.get(i);
        WordBox ref = g.get(0);
        if (Math.abs(cy - ref.centerY()) <= Math.max(h, ref.height()) * 0.65f) {
          matchedGroup = g;
          break;
        }
      }
      if (matchedGroup == null) {
        matchedGroup = new ArrayList<>();
        groups.add(matchedGroup);
      }
      matchedGroup.add(w);
    }

    List<VisualLine> result = new ArrayList<>(groups.size());
    for (List<WordBox> g : groups) {
      g.sort(Comparator.comparingDouble(w -> w.left));
      float minTop = Float.MAX_VALUE;
      float maxBottom = -Float.MAX_VALUE;
      float minLeft = Float.MAX_VALUE;
      StringBuilder sb = new StringBuilder();
      for (WordBox w : g) {
        minTop = Math.min(minTop, w.top);
        maxBottom = Math.max(maxBottom, w.bottom);
        minLeft = Math.min(minLeft, w.left);
        if (sb.length() > 0) sb.append(' ');
        sb.append(w.text.trim());
      }
      result.add(new VisualLine(minTop, maxBottom, minLeft, sb.toString().trim(), g));
    }
    result.sort(Comparator.comparingDouble(l -> l.top));
    return result;
  }
}
