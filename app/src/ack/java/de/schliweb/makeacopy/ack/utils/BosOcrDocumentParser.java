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
  public static final String DOC_TYPE_DOCKET = "DOCKET";

  private static final Pattern DOC_REF_PATTERN =
      Pattern.compile(
          "(?<![A-Za-z0-9])([A-Za-z0-9]{4})\\s*/\\s*(\\d{5})\\s*/\\s*(\\d{2}\\s*-\\s*\\d{2})(?:\\s*_\\s*(\\d+))?(?![A-Za-z0-9])");

  private static final Pattern PINCODE_PATTERN =
      Pattern.compile("(?<![A-Za-z0-9])([1-9]\\d{2}\\s?\\d{3})(?![A-Za-z0-9])");

  private static final Pattern GSTIN_STOP_PATTERN =
      Pattern.compile("(?i)(?:^|\\b|\\s)(gstin|gst1n|gst\\s*no)(?:\\b|:|\\s|$)");

  private static final List<String> STOP_KEYWORDS =
      List.of(
          "description",
          "hsn",
          "sac",
          "qty",
          "quantity",
          "rate",
          "amount",
          "sl no",
          "sr no",
          "s.no",
          "item",
          "gstin",
          "gst no",
          "pan no",
          "pan:",
          "ph:",
          "phone",
          "mob:",
          "mobile",
          "tel:",
          "email",
          "e-mail",
          "contact:",
          "state code",
          "place of supply",
          "invoice no",
          "challan no",
          "order no",
          "po no",
          "terms",
          "authorized",
          "authorised",
          "subtotal",
          "total",
          "cgst",
          "sgst",
          "igst",
          "declaration");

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
      return Math.max(0.005f, bottom - top);
    }
  }

  public static final class ParsedOcrDocument {
    public String docType;
    @Nullable public String documentNumber;
    @Nullable public String matchedPrefix;
    @Nullable public String derivedSegment;
    @Nullable public String customerCompany;
    @Nullable public String shippingAddress;
    @Nullable public String docketCopyUri;
    @Nullable public String processedImageUri;
    @Nullable public String rawText;
    public int pageCount = 1;
    @NonNull public List<String> perPageDocRefs = new ArrayList<>();

    public boolean hasExtractedDetails() {
      return (documentNumber != null && !documentNumber.isEmpty())
          || (customerCompany != null && !customerCompany.isEmpty())
          || (shippingAddress != null && !shippingAddress.isEmpty())
          || (docketCopyUri != null && !docketCopyUri.isEmpty())
          || (processedImageUri != null && !processedImageUri.isEmpty());
    }
  }

  /**
   * Merges per-page parsed OCR results in exact capture order ({@code Page 1, Page 2, ...}). Uses
   * Page 1 as the primary source and fills any missing reference, segment, company, or shipping
   * address from subsequent pages while preserving ordered page text.
   */
  @NonNull
  public static ParsedOcrDocument mergeMultiPageResults(
      @NonNull List<ParsedOcrDocument> pages, @Nullable String expectedDocType) {
    ParsedOcrDocument merged = new ParsedOcrDocument();
    merged.docType = expectedDocType;
    merged.pageCount = Math.max(1, pages.size());
    StringBuilder rawBuilder = new StringBuilder();
    merged.perPageDocRefs.clear();
    for (int i = 0; i < pages.size(); i++) {
      ParsedOcrDocument p = pages.get(i);
      if (p == null) {
        merged.perPageDocRefs.add(null);
        continue;
      }
      String pageDocRef = BosValidation.trimOrEmpty(p.documentNumber);
      merged.perPageDocRefs.add(pageDocRef.isEmpty() ? null : pageDocRef);
      if (merged.docType == null && p.docType != null) {
        merged.docType = BosValidation.trimOrEmpty(p.docType);
      }
      if ((merged.documentNumber == null || merged.documentNumber.isEmpty())
          && !pageDocRef.isEmpty()) {
        merged.documentNumber = pageDocRef;
        merged.matchedPrefix =
            p.matchedPrefix != null ? BosValidation.trimOrEmpty(p.matchedPrefix) : null;
      }
      if ((merged.derivedSegment == null || merged.derivedSegment.isEmpty())
          && p.derivedSegment != null
          && !BosValidation.trimOrEmpty(p.derivedSegment).isEmpty()) {
        merged.derivedSegment = BosValidation.trimOrEmpty(p.derivedSegment);
      }
      if ((merged.customerCompany == null || merged.customerCompany.isEmpty())
          && p.customerCompany != null
          && !BosValidation.cleanOcrText(p.customerCompany).isEmpty()) {
        merged.customerCompany = BosValidation.cleanOcrText(p.customerCompany);
      }
      if ((merged.shippingAddress == null || merged.shippingAddress.isEmpty())
          && p.shippingAddress != null
          && !BosValidation.cleanOcrText(p.shippingAddress).isEmpty()) {
        merged.shippingAddress = BosValidation.cleanOcrText(p.shippingAddress);
      }
      if (p.rawText != null && !BosValidation.trimOrEmpty(p.rawText).isEmpty()) {
        if (rawBuilder.length() > 0) rawBuilder.append("\n\n");
        rawBuilder
            .append("--- Page ")
            .append(i + 1)
            .append(" ---\n")
            .append(BosValidation.trimOrEmpty(p.rawText));
      }
    }
    if (rawBuilder.length() > 0) {
      merged.rawText = rawBuilder.toString();
    }
    return merged;
  }

  @NonNull
  public static ParsedOcrDocument parse(
      @Nullable String ocrText,
      @Nullable List<RecognizedWord> words,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType) {
    return parse(ocrText, words, segments, expectedDocType, 0, 0, null);
  }

  @NonNull
  public static ParsedOcrDocument parse(
      @Nullable String ocrText,
      @Nullable List<RecognizedWord> words,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType,
      int pageW,
      int pageH) {
    return parse(ocrText, words, segments, expectedDocType, pageW, pageH, null);
  }

  @NonNull
  public static ParsedOcrDocument parse(
      @Nullable String ocrText,
      @Nullable List<RecognizedWord> words,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType,
      int pageW,
      int pageH,
      @Nullable BosShippingStrokeAnalyzer.LineRoiSampler sampler) {
    List<WordBox> boxes = toWordBoxes(words);
    return parseWithBoxes(ocrText, boxes, segments, expectedDocType, pageW, pageH, sampler);
  }

  @NonNull
  static ParsedOcrDocument parseWithBoxes(
      @Nullable String ocrText,
      @Nullable List<WordBox> boxes,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType) {
    return parseWithBoxes(ocrText, boxes, segments, expectedDocType, 0, 0, null);
  }

  @NonNull
  static ParsedOcrDocument parseWithBoxes(
      @Nullable String ocrText,
      @Nullable List<WordBox> boxes,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType,
      int pageW,
      int pageH) {
    return parseWithBoxes(ocrText, boxes, segments, expectedDocType, pageW, pageH, null);
  }

  @NonNull
  static ParsedOcrDocument parseWithBoxes(
      @Nullable String ocrText,
      @Nullable List<WordBox> boxes,
      @NonNull List<BosSegment> segments,
      @Nullable String expectedDocType,
      int pageW,
      int pageH,
      @Nullable BosShippingStrokeAnalyzer.LineRoiSampler sampler) {
    ParsedOcrDocument result = new ParsedOcrDocument();
    result.docType = expectedDocType != null ? expectedDocType : DOC_TYPE_INV;
    result.rawText = ocrText;

    if (DOC_TYPE_DOCKET.equals(expectedDocType)) {
      return result;
    }

    String normalizedText =
        ocrText != null
            ? ocrText.replace('\u00A0', ' ').replace("\u200B", "").replace("\uFEFF", "").trim()
            : "";
    if (normalizedText.isEmpty() && boxes != null && !boxes.isEmpty()) {
      normalizedText = buildTextFromBoxes(normalizeToUnitSpace(boxes, pageW, pageH)).trim();
      result.rawText = normalizedText;
    }

    extractDocumentReference(normalizedText, segments, expectedDocType, result);
    if (boxes == null
        || !hasNonZeroGeometry(boxes)
        || !extractShippingFromSpatialBoxes(
            normalizeToUnitSpace(boxes, pageW, pageH), result, sampler)) {
      extractShippingFromLines(normalizedText, result);
    }
    if (result.documentNumber != null) {
      result.documentNumber = BosValidation.trimOrEmpty(result.documentNumber);
    }
    if (result.matchedPrefix != null) {
      result.matchedPrefix = BosValidation.trimOrEmpty(result.matchedPrefix);
    }
    if (result.derivedSegment != null) {
      result.derivedSegment = BosValidation.trimOrEmpty(result.derivedSegment);
    }
    if (result.customerCompany != null) {
      result.customerCompany = BosValidation.cleanOcrText(result.customerCompany);
    }
    if (result.shippingAddress != null) {
      result.shippingAddress = BosValidation.cleanOcrText(result.shippingAddress);
    }
    result.perPageDocRefs.clear();
    if (result.documentNumber != null && !result.documentNumber.isEmpty()) {
      result.perPageDocRefs.add(result.documentNumber);
    }
    return result;
  }

  /**
   * Checks whether two company names refer to the same entity, tolerating OCR punctuation, case,
   * whitespace, and common corporate suffixes.
   */
  public static boolean companiesRoughlyMatch(@Nullable String a, @Nullable String b) {
    String na = normalizeCompanyName(a);
    String nb = normalizeCompanyName(b);
    if (na.isEmpty() || nb.isEmpty()) return true;
    if (na.equals(nb)) return true;
    if (na.length() >= 5 && nb.length() >= 5) {
      return na.contains(nb) || nb.contains(na);
    }
    return false;
  }

  private static String normalizeCompanyName(@Nullable String name) {
    if (name == null) return "";
    String cleaned =
        name.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s]", " ")
            .replaceAll("\\b(pvt|private|ltd|limited|llp|inc|co|company|m/s|ms)\\b", " ")
            .replaceAll("\\s+", " ")
            .trim();
    return cleaned;
  }

  static List<WordBox> toWordBoxes(@Nullable List<RecognizedWord> words) {
    if (words == null || words.isEmpty()) return Collections.emptyList();
    List<WordBox> boxes = new ArrayList<>(words.size());
    for (RecognizedWord w : words) {
      if (w == null || w.getText() == null) continue;
      String cleanText = BosValidation.cleanOcrText(w.getText());
      if (cleanText.isEmpty()) continue;
      RectF r = w.getBoundingBox();
      if (r == null) continue;
      boxes.add(new WordBox(cleanText, r.left, r.top, r.right, r.bottom));
    }
    return boxes;
  }

  static boolean hasNonZeroGeometry(List<WordBox> boxes) {
    for (WordBox b : boxes) {
      if (b.right > b.left || b.bottom > b.top) return true;
    }
    return false;
  }

  /**
   * Normalizes pixel-space coordinates (0..pageW, 0..pageH) into [0..1] unit space. Uses known page
   * dimensions when provided, falling back to maxRight/maxBottom across words.
   */
  static List<WordBox> normalizeToUnitSpace(List<WordBox> boxes, int pageW, int pageH) {
    float maxX = 0f;
    float maxY = 0f;
    for (WordBox b : boxes) {
      maxX = Math.max(maxX, b.right);
      maxY = Math.max(maxY, b.bottom);
    }
    if (maxX <= 1.5f && maxY <= 1.5f) {
      return boxes;
    }
    float scaleX = pageW > 0 ? Math.max((float) pageW, maxX) : Math.max(1f, maxX);
    float scaleY = pageH > 0 ? Math.max((float) pageH, maxY) : Math.max(1f, maxY);
    List<WordBox> normalized = new ArrayList<>(boxes.size());
    for (WordBox b : boxes) {
      normalized.add(
          new WordBox(
              b.text, b.left / scaleX, b.top / scaleY, b.right / scaleX, b.bottom / scaleY));
    }
    return normalized;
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
      String rawPrefix = BosValidation.trimOrEmpty(matcher.group(1));
      String seq = BosValidation.trimOrEmpty(matcher.group(2));
      String fy =
          matcher.group(3) != null
              ? BosValidation.trimOrEmpty(matcher.group(3)).replaceAll("\\s+", "")
              : "";
      String suffix = matcher.group(4) != null ? BosValidation.trimOrEmpty(matcher.group(4)) : "";
      if (rawPrefix.isEmpty() || seq.isEmpty()) continue;

      PrefixMatch match = resolvePrefix(rawPrefix, segments, expectedDocType);
      String finalPrefix =
          match.matchedPrefix != null
              ? BosValidation.trimOrEmpty(match.matchedPrefix).toUpperCase(Locale.ROOT)
              : rawPrefix.toUpperCase(Locale.ROOT);
      int score = match.score;

      if (score == 0 && !finalPrefix.matches("^[A-Z]{4}$")) {
        continue;
      }

      if (score > bestScore) {
        bestScore = score;
        bestPrefix = finalPrefix;
        String base = finalPrefix + "/" + seq + "/" + fy;
        bestNumber = !suffix.isEmpty() ? (base + "_" + suffix) : base;
        bestSegment =
            match.segmentName != null ? BosValidation.trimOrEmpty(match.segmentName) : null;
        if (match.docType != null) {
          bestDocType = BosValidation.trimOrEmpty(match.docType);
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
    return BosValidation.normalizeOcrPrefixLookalikes(s);
  }

  static final class VisualLine {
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
      List<WordBox> unitBoxes,
      ParsedOcrDocument out,
      @Nullable BosShippingStrokeAnalyzer.LineRoiSampler sampler) {
    BosShippingStrokeAnalyzer.ShippingBlock block =
        BosShippingStrokeAnalyzer.locateShippingBlock(unitBoxes);
    if (!block.anchorFound || block.contentLines.isEmpty()) {
      return false;
    }

    BosShippingStrokeAnalyzer.ShippingAnalysisResult analysis =
        BosShippingStrokeAnalyzer.analyzeAndClassify(block, sampler);
    if (analysis.companyName == null || analysis.companyName.isEmpty()) {
      return false;
    }
    out.customerCompany = analysis.companyName;
    if (analysis.shippingAddress != null && !analysis.shippingAddress.isEmpty()) {
      out.shippingAddress = analysis.shippingAddress;
    }
    return true;
  }

  static String normalizeOcrLookalikesForAnchor(String s) {
    return s.replace('0', 'o')
        .replace('1', 'i')
        .replace('5', 's')
        .replace('8', 'b')
        .replaceAll("\\s+", " ");
  }

  static float columnLineHeight(VisualLine line, float minX, float maxX) {
    float minTop = Float.MAX_VALUE;
    float maxBottom = -Float.MAX_VALUE;
    for (WordBox w : line.words) {
      if (w.text == null) continue;
      if (w.left >= minX && w.centerX() <= maxX) {
        minTop = Math.min(minTop, w.top);
        maxBottom = Math.max(maxBottom, w.bottom);
      }
    }
    return (maxBottom > minTop) ? (maxBottom - minTop) : Math.max(0.006f, line.bottom - line.top);
  }

  static float[] findAnchorHorizontalSpan(VisualLine line) {
    float left = line.left;
    float right = left + 0.2f;
    boolean foundShip = false;
    for (WordBox w : line.words) {
      if (w.text == null) continue;
      String lw = normalizeOcrLookalikesForAnchor(w.text.toLowerCase(Locale.ROOT));
      if (!foundShip && (lw.contains("ship") || lw.contains("consign") || lw.contains("deliver"))) {
        left = w.left;
        right = w.right;
        foundShip = true;
      } else if (foundShip
          && (lw.contains("detail")
              || lw.contains("address")
              || lw.equals("to")
              || lw.equals("to:"))) {
        right = Math.max(right, w.right);
        break;
      }
    }
    return new float[] {left, right};
  }

  static String sliceLineByColumn(VisualLine line, float minX, float maxX) {
    StringBuilder sb = new StringBuilder();
    for (WordBox w : line.words) {
      if (w.text == null) continue;
      if (w.left >= minX && w.centerX() <= maxX) {
        if (sb.length() > 0) sb.append(' ');
        sb.append(w.text.trim());
      }
    }
    return sb.toString().trim();
  }

  static final class AddressLineDecision {
    final String text;
    final boolean stopAfterLine;
    final boolean stopBeforeLine;

    AddressLineDecision(String text, boolean stopAfterLine, boolean stopBeforeLine) {
      this.text = text;
      this.stopAfterLine = stopAfterLine;
      this.stopBeforeLine = stopBeforeLine;
    }
  }

  static boolean containsSixDigitPincode(@Nullable String text) {
    return text != null && PINCODE_PATTERN.matcher(text).find();
  }

  static AddressLineDecision evaluateAddressLine(String cleaned, boolean allowPincodeStop) {
    if (cleaned == null || cleaned.isEmpty()) {
      return new AddressLineDecision("", false, false);
    }
    if (allowPincodeStop) {
      Matcher pin = PINCODE_PATTERN.matcher(cleaned);
      if (pin.find()) {
        String upToPin = cleaned.substring(0, pin.end()).replaceAll("[,;:\\-\\s]+$", "").trim();
        return new AddressLineDecision(upToPin, true, false);
      }
    }
    Matcher gstin = GSTIN_STOP_PATTERN.matcher(cleaned);
    if (gstin.find()) {
      String before = cleaned.substring(0, gstin.start()).replaceAll("[,;:\\-\\s]+$", "").trim();
      if (before.isEmpty()) {
        return new AddressLineDecision("", false, true);
      }
      return new AddressLineDecision(before, true, false);
    }
    if (allowPincodeStop && isStopLine(cleaned)) {
      return new AddressLineDecision("", false, true);
    }
    return new AddressLineDecision(cleaned, false, false);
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
      String trimmed = cleanLeadingPunctuation(rawLines[i].trim());
      if (trimmed.isEmpty()) {
        if (!captured.isEmpty()) break;
        continue;
      }
      if (captured.isEmpty() && isIgnorablePrefixToken(trimmed)) continue;

      AddressLineDecision decision = evaluateAddressLine(trimmed, !captured.isEmpty());
      if (decision.stopBeforeLine) break;
      if (!decision.text.isEmpty()) {
        captured.add(decision.text);
      }
      if (decision.stopAfterLine || captured.size() >= 8) break;
    }
    assignCapturedShippingLines(captured, out);
  }

  static boolean isIgnorablePrefixToken(String s) {
    String l = s.toLowerCase(Locale.ROOT);
    return l.equals("to") || l.equals("to,") || l.equals("name") || l.equals("address");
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

  static boolean hasPrimaryShippingAnchor(String lowerLine) {
    if (findPrimaryAnchorKeywordIndex(lowerLine) >= 0) return true;
    String normalized = lowerLine.replaceAll("[:\\-_./\\s]+", " ").trim();
    return findPrimaryAnchorKeywordIndex(normalized) >= 0;
  }

  static int indexOfShippingAnchor(String lowerLine) {
    int direct = findAnchorKeywordIndex(lowerLine);
    if (direct >= 0) return direct;
    String normalized = lowerLine.replaceAll("[:\\-_./\\s]+", " ").trim();
    return findAnchorKeywordIndex(normalized);
  }

  private static int findPrimaryAnchorKeywordIndex(String line) {
    int idx = line.indexOf("shipping details");
    if (idx >= 0) return idx;
    idx = line.indexOf("shippingdetails");
    if (idx >= 0) return idx;
    idx = line.indexOf("shipping detail");
    if (idx >= 0) return idx;
    idx = line.indexOf("shippingdetail");
    if (idx >= 0) return idx;
    idx = line.indexOf("shipping address");
    if (idx >= 0) return idx;
    return line.indexOf("delivery address");
  }

  private static int findAnchorKeywordIndex(String line) {
    int idx = findPrimaryAnchorKeywordIndex(line);
    if (idx >= 0) return idx;
    idx = line.indexOf("ship to");
    if (idx >= 0) return idx;
    idx = line.indexOf("deliver to");
    if (idx >= 0) return idx;
    return line.indexOf("consignee");
  }

  static boolean isStopLine(String line) {
    String lower = line.toLowerCase(Locale.ROOT);
    for (String kw : STOP_KEYWORDS) {
      if (lower.startsWith(kw) || lower.contains(" " + kw + " ") || lower.contains(kw + ":")) {
        return true;
      }
    }
    return false;
  }

  static String cleanLeadingPunctuation(String s) {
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

  static List<VisualLine> groupBoxesIntoLines(List<WordBox> input) {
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
