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

import android.graphics.Bitmap;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser.WordBox;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java bitmap ink-density and stroke-thickness analyzer for the Shipping content block beneath
 * "Shipping Details".
 *
 * <p>Uses OCR coordinates strictly as a coarse ROI locator (excluding the "Shipping Details" anchor
 * heading itself), computes a shared Otsu threshold across all candidate content lines inside the
 * Shipping block, suppresses printed border rules, measures true ink stroke width and active-column
 * ink density on the scanned pixels, and separates bold Company Name lines from normal-weight
 * Shipping Address lines.
 */
public final class BosShippingStrokeAnalyzer {

  private static final float MAX_VALID_FOREGROUND_FRACTION = 0.72f;
  private static final float MIN_VALID_FOREGROUND_FRACTION = 0.004f;
  private static final int MIN_LUMA_CONTRAST = 16;
  private static final float BOLD_RATIO_THRESHOLD = 1.12f;
  private static final float STRONG_STROKE_RATIO = 1.15f;
  private static final float DUAL_STROKE_RATIO = 1.08f;
  private static final float DUAL_DENSITY_RATIO = 1.07f;
  private static final float STRONG_HEIGHT_RATIO = 1.18f;

  private BosShippingStrokeAnalyzer() {}

  /** Grayscale ROI crop (`0..255` luminance per pixel, row-major) in OCR-aligned orientation. */
  public static final class GrayRoi {
    public final int width;
    public final int height;
    public final byte[] luma;

    public GrayRoi(int width, int height, @NonNull byte[] luma) {
      this.width = width;
      this.height = height;
      this.luma = luma;
    }
  }

  /** Supplies an OCR-aligned grayscale ROI crop for normalized `[0..1]` page bounds. */
  @FunctionalInterface
  public interface LineRoiSampler {
    @Nullable
    GrayRoi sample(float unitLeft, float unitTop, float unitRight, float unitBottom);
  }

  /** Spatial location and text of one candidate content line inside the Shipping block. */
  public static final class CandidateLine {
    public final String text;
    public final float leftUnit;
    public final float topUnit;
    public final float rightUnit;
    public final float bottomUnit;
    public final List<Integer> wordHeightsPx;

    public CandidateLine(
        @NonNull String text,
        float leftUnit,
        float topUnit,
        float rightUnit,
        float bottomUnit,
        @NonNull List<Integer> wordHeightsPx) {
      this.text = text;
      this.leftUnit = leftUnit;
      this.topUnit = topUnit;
      this.rightUnit = rightUnit;
      this.bottomUnit = bottomUnit;
      this.wordHeightsPx = wordHeightsPx;
    }
  }

  /** Coarse Shipping block located by OCR beneath "Shipping Details" (header excluded). */
  public static final class ShippingBlock {
    public final boolean anchorFound;
    public final boolean fuzzyAnchorMatch;
    @Nullable public final String anchorText;
    public final float anchorLeftUnit;
    public final float anchorRightUnit;
    public final float anchorTopUnit;
    public final float anchorBottomUnit;
    public final float scanMinXUnit;
    public final float scanMaxXUnit;
    public final List<CandidateLine> contentLines;
    public final String stopReason;

    public ShippingBlock(
        boolean anchorFound,
        boolean fuzzyAnchorMatch,
        @Nullable String anchorText,
        float anchorLeftUnit,
        float anchorRightUnit,
        float anchorTopUnit,
        float anchorBottomUnit,
        float scanMinXUnit,
        float scanMaxXUnit,
        @NonNull List<CandidateLine> contentLines,
        @NonNull String stopReason) {
      this.anchorFound = anchorFound;
      this.fuzzyAnchorMatch = fuzzyAnchorMatch;
      this.anchorText = anchorText;
      this.anchorLeftUnit = anchorLeftUnit;
      this.anchorRightUnit = anchorRightUnit;
      this.anchorTopUnit = anchorTopUnit;
      this.anchorBottomUnit = anchorBottomUnit;
      this.scanMinXUnit = scanMinXUnit;
      this.scanMaxXUnit = scanMaxXUnit;
      this.contentLines = contentLines;
      this.stopReason = stopReason;
    }
  }

  /** Bitmap pixel metrics computed inside the tight ink bounds of a single candidate line. */
  public static final class LinePixelMetrics {
    public final boolean valid;
    public final int inkPixels;
    public final int activeCols;
    public final int tightHeightPx;
    public final float strokeThicknessPx;
    public final float isoStrokePx;
    public final float iqrStrokePx;
    public final float activeInkDensity;
    public final float tightFillDensity;
    public final int suppressedBorderRows;

    private LinePixelMetrics(
        boolean valid,
        int inkPixels,
        int activeCols,
        int tightHeightPx,
        float strokeThicknessPx,
        float isoStrokePx,
        float iqrStrokePx,
        float activeInkDensity,
        float tightFillDensity,
        int suppressedBorderRows) {
      this.valid = valid;
      this.inkPixels = inkPixels;
      this.activeCols = activeCols;
      this.tightHeightPx = tightHeightPx;
      this.strokeThicknessPx = strokeThicknessPx;
      this.isoStrokePx = isoStrokePx;
      this.iqrStrokePx = iqrStrokePx;
      this.activeInkDensity = activeInkDensity;
      this.tightFillDensity = tightFillDensity;
      this.suppressedBorderRows = suppressedBorderRows;
    }

    static LinePixelMetrics invalid() {
      return new LinePixelMetrics(false, 0, 0, 0, 0f, 0f, 0f, 0f, 0f, 0);
    }
  }

  /** Classification result for one line inside the Shipping content block. */
  public static final class AnalyzedLine {
    public static final String ROLE_COMPANY = "COMPANY";
    public static final String ROLE_ADDRESS = "ADDRESS";
    public static final String ROLE_SKIPPED_PREFIX = "PREFIX";

    public final CandidateLine line;
    public final LinePixelMetrics metrics;
    public final float boldnessRatio;
    public final boolean markedBold;
    public final String role;

    AnalyzedLine(
        CandidateLine line,
        LinePixelMetrics metrics,
        float boldnessRatio,
        boolean markedBold,
        String role) {
      this.line = line;
      this.metrics = metrics;
      this.boldnessRatio = boldnessRatio;
      this.markedBold = markedBold;
      this.role = role;
    }
  }

  /** Final Shipping extraction outcome combining coarse OCR bounds and bitmap pixel analysis. */
  public static final class ShippingAnalysisResult {
    @Nullable public final String companyName;
    @Nullable public final String shippingAddress;
    public final boolean usedBitmapBoldness;
    public final int otsuThreshold;
    public final float baselineStrokePx;
    public final float baselineDensity;
    public final String decisionSummary;
    public final List<AnalyzedLine> analyzedLines;

    ShippingAnalysisResult(
        @Nullable String companyName,
        @Nullable String shippingAddress,
        boolean usedBitmapBoldness,
        int otsuThreshold,
        float baselineStrokePx,
        float baselineDensity,
        @NonNull String decisionSummary,
        @NonNull List<AnalyzedLine> analyzedLines) {
      this.companyName = companyName;
      this.shippingAddress = shippingAddress;
      this.usedBitmapBoldness = usedBitmapBoldness;
      this.otsuThreshold = otsuThreshold;
      this.baselineStrokePx = baselineStrokePx;
      this.baselineDensity = baselineDensity;
      this.decisionSummary = decisionSummary;
      this.analyzedLines = analyzedLines;
    }
  }

  /**
   * Builds a memory-efficient {@link LineRoiSampler} around an unrotated source {@link Bitmap} and
   * total OCR clockwise rotation ({@code 0, 90, 180, 270}), reading only requested line patches.
   */
  @Nullable
  public static LineRoiSampler createBitmapSampler(
      @Nullable Bitmap rawBitmap, int ocrRotationDegrees) {
    if (rawBitmap == null || rawBitmap.isRecycled()) return null;
    Bitmap readable = rawBitmap;
    if (rawBitmap.getConfig() == Bitmap.Config.HARDWARE) {
      Bitmap copied = rawBitmap.copy(Bitmap.Config.ARGB_8888, false);
      if (copied == null || copied.isRecycled()) return null;
      readable = copied;
    }
    final Bitmap bitmap = readable;
    final int rawW = bitmap.getWidth();
    final int rawH = bitmap.getHeight();
    if (rawW <= 0 || rawH <= 0) return null;
    final int rot = ((ocrRotationDegrees % 360) + 360) % 360;

    return (unitLeft, unitTop, unitRight, unitBottom) -> {
      if (bitmap.isRecycled()) return null;
      float u0 = clamp01(Math.min(unitLeft, unitRight));
      float u1 = clamp01(Math.max(unitLeft, unitRight));
      float v0 = clamp01(Math.min(unitTop, unitBottom));
      float v1 = clamp01(Math.max(unitTop, unitBottom));
      if (u1 <= u0 || v1 <= v0) return null;

      // Map normalized OCR-oriented bounds into unrotated source bitmap bounds.
      float ru0;
      float ru1;
      float rv0;
      float rv1;
      if (rot == 90) {
        ru0 = v0;
        ru1 = v1;
        rv0 = 1f - u1;
        rv1 = 1f - u0;
      } else if (rot == 180) {
        ru0 = 1f - u1;
        ru1 = 1f - u0;
        rv0 = 1f - v1;
        rv1 = 1f - v0;
      } else if (rot == 270) {
        ru0 = 1f - v1;
        ru1 = 1f - v0;
        rv0 = u0;
        rv1 = u1;
      } else {
        ru0 = u0;
        ru1 = u1;
        rv0 = v0;
        rv1 = v1;
      }

      int rx0 = clampInt((int) Math.floor(ru0 * rawW), 0, rawW - 1);
      int rx1 = clampInt((int) Math.ceil(ru1 * rawW), rx0 + 1, rawW);
      int ry0 = clampInt((int) Math.floor(rv0 * rawH), 0, rawH - 1);
      int ry1 = clampInt((int) Math.ceil(rv1 * rawH), ry0 + 1, rawH);

      int patchW = rx1 - rx0;
      int patchH = ry1 - ry0;
      if (patchW <= 0 || patchH <= 0 || (long) patchW * patchH > 2_000_000L) {
        return null;
      }

      int[] argb = new int[patchW * patchH];
      bitmap.getPixels(argb, 0, patchW, rx0, ry0, patchW, patchH);

      int dstW = (rot == 90 || rot == 270) ? patchH : patchW;
      int dstH = (rot == 90 || rot == 270) ? patchW : patchH;
      byte[] luma = new byte[dstW * dstH];

      for (int ry = 0; ry < patchH; ry++) {
        int rowOffset = ry * patchW;
        for (int rx = 0; rx < patchW; rx++) {
          int c = argb[rowOffset + rx];
          int r = (c >> 16) & 0xFF;
          int g = (c >> 8) & 0xFF;
          int b = c & 0xFF;
          int yVal = (299 * r + 587 * g + 114 * b) / 1000;

          int dx;
          int dy;
          if (rot == 90) {
            dx = patchH - 1 - ry;
            dy = rx;
          } else if (rot == 180) {
            dx = patchW - 1 - rx;
            dy = patchH - 1 - ry;
          } else if (rot == 270) {
            dx = ry;
            dy = patchW - 1 - rx;
          } else {
            dx = rx;
            dy = ry;
          }
          luma[dy * dstW + dx] = (byte) yVal;
        }
      }
      return new GrayRoi(dstW, dstH, luma);
    };
  }

  /**
   * Analyzes pixels for every candidate line inside {@code block} (excluding the "Shipping Details"
   * header) and splits bold Company Name line(s) from normal-weight Shipping Address lines.
   */
  @NonNull
  public static ShippingAnalysisResult analyzeAndClassify(
      @NonNull ShippingBlock block, @Nullable LineRoiSampler sampler) {
    List<CandidateLine> lines = block.contentLines;
    if (lines.isEmpty()) {
      return new ShippingAnalysisResult(
          null,
          null,
          false,
          -1,
          0f,
          0f,
          "No content lines beneath anchor",
          Collections.emptyList());
    }

    if (sampler == null) {
      return buildPositionFallbackResult(
          lines, -1, "No bitmap available; position fallback (line 1 = Company)");
    }

    List<GrayRoi> rois = sampleLineRois(block, lines, sampler);
    int threshold = computeSharedOtsuThreshold(rois);
    if (threshold < 0) {
      return buildPositionFallbackResult(
          lines, -1, "Low contrast / empty ROI; position fallback (line 1 = Company)");
    }

    List<LinePixelMetrics> metricsList = new ArrayList<>(lines.size());
    int validCount = 0;
    for (int i = 0; i < lines.size(); i++) {
      GrayRoi roi = rois.get(i);
      int localThreshold =
          roi != null ? computeSharedOtsuThreshold(Collections.singletonList(roi)) : -1;
      int lineThreshold =
          localThreshold >= 0
              ? clampInt((localThreshold + threshold) / 2, threshold - 24, threshold + 24)
              : threshold;
      LinePixelMetrics m = measureLinePixels(roi, lineThreshold);
      metricsList.add(m);
      if (m.valid) validCount++;
    }

    if (validCount < 2) {
      return buildFallbackWithMetrics(
          lines,
          metricsList,
          threshold,
          "Insufficient ink lines for comparison (" + validCount + "); position fallback");
    }

    // Establish body (normal-weight) baseline from the lighter cluster (~33rd percentile),
    // excluding tiny ignorable prefix tokens if multiple lines exist.
    List<LinePixelMetrics> baselinePool = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      LinePixelMetrics m = metricsList.get(i);
      if (!m.valid) continue;
      if (i == 0 && BosOcrDocumentParser.isIgnorablePrefixToken(lines.get(i).text)) continue;
      baselinePool.add(m);
    }
    if (baselinePool.size() < 2) {
      baselinePool.clear();
      for (LinePixelMetrics m : metricsList) {
        if (m.valid) baselinePool.add(m);
      }
    }

    baselinePool.sort((a, b) -> Float.compare(a.strokeThicknessPx, b.strokeThicknessPx));
    int refIdx = clampInt((baselinePool.size() - 1) / 3, 0, baselinePool.size() - 1);
    LinePixelMetrics ref = baselinePool.get(refIdx);
    float baseStroke = Math.max(0.5f, ref.strokeThicknessPx);
    float baseDensity = Math.max(0.02f, ref.activeInkDensity);
    float baseHeight = Math.max(4f, ref.tightHeightPx);

    int n = lines.size();
    float[] boldnessRatios = new float[n];
    boolean[] isBold = new boolean[n];
    for (int i = 0; i < n; i++) {
      LinePixelMetrics m = metricsList.get(i);
      if (!m.valid) {
        boldnessRatios[i] = 1f;
        continue;
      }
      float strokeRatio = m.strokeThicknessPx / baseStroke;
      float densityRatio = m.activeInkDensity / baseDensity;
      float heightRatio = m.tightHeightPx / baseHeight;
      float combined = 0.60f * strokeRatio + 0.40f * densityRatio;
      boldnessRatios[i] = combined;
      isBold[i] =
          (strokeRatio >= DUAL_STROKE_RATIO && densityRatio >= DUAL_DENSITY_RATIO)
              || combined >= BOLD_RATIO_THRESHOLD
              || (strokeRatio >= STRONG_STROKE_RATIO && densityRatio >= 1.03f)
              || (heightRatio >= STRONG_HEIGHT_RATIO && densityRatio >= 1.04f);
    }

    int startIdx = 0;
    if (n >= 3 && !isBold[0] && isBold[1] && isLikelyLeadingLabel(lines.get(0).text)) {
      startIdx = 1;
    }

    boolean usedBitmapBoldness = false;
    int companyStart = startIdx;
    int companyEndInclusive = startIdx;

    if (isBold[companyStart]) {
      usedBitmapBoldness = true;
      // Group consecutive leading bold lines (up to 3) for wrapped company names while leaving >= 1
      // address line.
      while (companyEndInclusive + 1 < n - 1
          && (companyEndInclusive - companyStart) < 2
          && isBold[companyEndInclusive + 1]) {
        companyEndInclusive++;
      }
    }

    StringBuilder companySb = new StringBuilder();
    List<String> addrParts = new ArrayList<>();
    List<AnalyzedLine> analyzed = new ArrayList<>(n);

    for (int i = 0; i < n; i++) {
      CandidateLine line = lines.get(i);
      String cleaned = BosOcrDocumentParser.cleanLeadingPunctuation(line.text);
      String role;
      if (i < companyStart) {
        role = AnalyzedLine.ROLE_SKIPPED_PREFIX;
      } else if (i <= companyEndInclusive) {
        role = AnalyzedLine.ROLE_COMPANY;
        if (!cleaned.isEmpty()) {
          if (companySb.length() > 0) companySb.append(' ');
          companySb.append(cleaned);
        }
      } else {
        role = AnalyzedLine.ROLE_ADDRESS;
        if (!cleaned.isEmpty()) {
          addrParts.add(cleaned);
        }
      }
      analyzed.add(new AnalyzedLine(line, metricsList.get(i), boldnessRatios[i], isBold[i], role));
    }

    String company = BosOcrDocumentParser.cleanLeadingPunctuation(companySb.toString());
    String address =
        addrParts.isEmpty()
            ? null
            : BosOcrDocumentParser.cleanLeadingPunctuation(String.join(", ", addrParts));
    if (company.isEmpty()) company = null;

    String summary =
        usedBitmapBoldness
            ? String.format(
                Locale.ROOT,
                "Bitmap boldness separated lines %d..%d as Company (baseline stroke=%.2fpx,"
                    + " density=%.1f%%)",
                companyStart + 1,
                companyEndInclusive + 1,
                baseStroke,
                baseDensity * 100f)
            : String.format(
                Locale.ROOT,
                "No strong stroke contrast (baseline stroke=%.2fpx, density=%.1f%%); line 1 ="
                    + " Company",
                baseStroke,
                baseDensity * 100f);

    return new ShippingAnalysisResult(
        company,
        address,
        usedBitmapBoldness,
        threshold,
        baseStroke,
        baseDensity,
        summary,
        analyzed);
  }

  private static boolean isLikelyLeadingLabel(String text) {
    if (text == null) return false;
    String t = BosOcrDocumentParser.cleanLeadingPunctuation(text).toLowerCase(Locale.ROOT);
    if (t.isEmpty()) return true;
    if (BosOcrDocumentParser.isIgnorablePrefixToken(t)) return true;
    return t.length() <= 16
        && (t.equals("m/s")
            || t.equals("m/s.")
            || t.equals("ms")
            || t.equals("to")
            || t.equals("to,")
            || t.equals("to:")
            || t.startsWith("customer")
            || t.equals("consignee")
            || t.equals("receiver")
            || t.startsWith("buyer")
            || t.equals("client")
            || t.startsWith("attn"));
  }

  private static ShippingAnalysisResult buildPositionFallbackResult(
      List<CandidateLine> lines, int threshold, String reason) {
    List<LinePixelMetrics> empty = new ArrayList<>(lines.size());
    for (int i = 0; i < lines.size(); i++) empty.add(LinePixelMetrics.invalid());
    return buildFallbackWithMetrics(lines, empty, threshold, reason);
  }

  private static ShippingAnalysisResult buildFallbackWithMetrics(
      List<CandidateLine> lines, List<LinePixelMetrics> metricsList, int threshold, String reason) {
    String company = null;
    List<String> addrParts = new ArrayList<>();
    List<AnalyzedLine> analyzed = new ArrayList<>(lines.size());
    for (int i = 0; i < lines.size(); i++) {
      String cleaned = BosOcrDocumentParser.cleanLeadingPunctuation(lines.get(i).text);
      String role;
      if (i == 0) {
        role = AnalyzedLine.ROLE_COMPANY;
        if (!cleaned.isEmpty()) company = cleaned;
      } else {
        role = AnalyzedLine.ROLE_ADDRESS;
        if (!cleaned.isEmpty()) addrParts.add(cleaned);
      }
      analyzed.add(new AnalyzedLine(lines.get(i), metricsList.get(i), 1f, false, role));
    }
    String address =
        addrParts.isEmpty()
            ? null
            : BosOcrDocumentParser.cleanLeadingPunctuation(String.join(", ", addrParts));
    return new ShippingAnalysisResult(company, address, false, threshold, 0f, 0f, reason, analyzed);
  }

  private static List<GrayRoi> sampleLineRois(
      ShippingBlock block, List<CandidateLine> lines, LineRoiSampler sampler) {
    List<GrayRoi> rois = new ArrayList<>(lines.size());
    for (int i = 0; i < lines.size(); i++) {
      CandidateLine cur = lines.get(i);
      float lineH = Math.max(0.005f, cur.bottomUnit - cur.topUnit);
      float padX = 0.008f;
      float padY = Math.max(0.002f, lineH * 0.16f);

      float minBoundY =
          (i == 0)
              ? Math.max(block.anchorBottomUnit, (block.anchorBottomUnit + cur.topUnit) * 0.5f)
              : (lines.get(i - 1).bottomUnit + cur.topUnit) * 0.5f;
      float maxBoundY =
          (i + 1 < lines.size())
              ? (cur.bottomUnit + lines.get(i + 1).topUnit) * 0.5f
              : Math.min(1f, cur.bottomUnit + padY);

      float top = Math.max(minBoundY, cur.topUnit - padY);
      float bottom = Math.min(maxBoundY, cur.bottomUnit + padY);
      float left = Math.max(0f, cur.leftUnit - padX);
      float right = Math.min(1f, cur.rightUnit + padX);

      rois.add(sampler.sample(left, top, right, bottom));
    }
    return rois;
  }

  /**
   * Computes a single shared Otsu threshold across all sampled content line ROIs so every line in
   * the Shipping block is judged against the same ink-vs-paper luminance boundary.
   */
  static int computeSharedOtsuThreshold(@NonNull List<GrayRoi> rois) {
    int[] hist = new int[256];
    int total = 0;
    int minV = 255;
    int maxV = 0;
    for (GrayRoi roi : rois) {
      if (roi == null || roi.luma == null || roi.width <= 0 || roi.height <= 0) continue;
      for (byte b : roi.luma) {
        int v = b & 0xFF;
        hist[v]++;
        total++;
        if (v < minV) minV = v;
        if (v > maxV) maxV = v;
      }
    }
    if (total < 32 || (maxV - minV) < MIN_LUMA_CONTRAST) {
      return -1;
    }

    double sum = 0;
    for (int t = minV; t <= maxV; t++) {
      sum += t * (double) hist[t];
    }

    double sumB = 0;
    int wB = 0;
    double maxBetween = -1;
    int bestThreshold = (minV + maxV) / 2;

    for (int t = minV; t < maxV; t++) {
      wB += hist[t];
      if (wB == 0) continue;
      int wF = total - wB;
      if (wF == 0) break;

      sumB += t * (double) hist[t];
      double mB = sumB / wB;
      double mF = (sum - sumB) / wF;
      double between = (double) wB * (double) wF * (mB - mF) * (mB - mF);
      if (between > maxBetween) {
        maxBetween = between;
        bestThreshold = t;
      }
    }
    return bestThreshold;
  }

  /** Computes tight-cropped stroke thickness and ink density for one grayscale line ROI. */
  @NonNull
  static LinePixelMetrics measureLinePixels(@Nullable GrayRoi roi, int threshold) {
    if (roi == null || roi.luma == null || roi.width < 4 || roi.height < 4 || threshold < 0) {
      return LinePixelMetrics.invalid();
    }
    final int w = roi.width;
    final int h = roi.height;
    boolean[] ink = new boolean[w * h];
    int rawDark = 0;
    for (int i = 0; i < w * h; i++) {
      if ((roi.luma[i] & 0xFF) <= threshold) {
        ink[i] = true;
        rawDark++;
      }
    }
    float rawFraction = rawDark / (float) (w * h);
    if (rawDark < 12
        || rawFraction < MIN_VALID_FOREGROUND_FRACTION
        || rawFraction > MAX_VALID_FOREGROUND_FRACTION) {
      return LinePixelMetrics.invalid();
    }

    int suppressedRows = suppressBorderLines(ink, w, h);

    int[] rowCounts = new int[h];
    int maxRowCount = 0;
    for (int y = 0; y < h; y++) {
      int cnt = 0;
      int off = y * w;
      for (int x = 0; x < w; x++) {
        if (ink[off + x]) cnt++;
      }
      rowCounts[y] = cnt;
      if (cnt > maxRowCount) maxRowCount = cnt;
    }
    if (maxRowCount == 0) {
      return LinePixelMetrics.invalid();
    }

    // Locate tight vertical ink band matching the main glyph mass (drops detached edge specks).
    int noiseFloor = Math.max(1, maxRowCount / 14);
    int peakY = 0;
    for (int y = 0; y < h; y++) {
      if (rowCounts[y] == maxRowCount) {
        peakY = y;
        break;
      }
    }
    int tightTop = findBandEdge(rowCounts, peakY, -1, noiseFloor);
    int tightBottom = findBandEdge(rowCounts, peakY, 1, noiseFloor);
    // Include ascenders/descenders separated by at most 1 row if substantial.
    while (tightTop > 0 && rowCounts[tightTop - 1] >= noiseFloor) tightTop--;
    while (tightBottom + 1 < h && rowCounts[tightBottom + 1] >= noiseFloor) tightBottom++;

    int tightH = Math.max(1, tightBottom - tightTop + 1);
    if (tightH < 3) {
      return LinePixelMetrics.invalid();
    }

    int inkPixels = 0;
    int activeCols = 0;
    int tightLeft = w;
    int tightRight = -1;
    for (int x = 0; x < w; x++) {
      boolean hasInk = false;
      for (int y = tightTop; y <= tightBottom; y++) {
        if (ink[y * w + x]) {
          inkPixels++;
          hasInk = true;
        }
      }
      if (hasInk) {
        activeCols++;
        if (x < tightLeft) tightLeft = x;
        if (x > tightRight) tightRight = x;
      }
    }
    if (inkPixels < 10 || activeCols <= 0 || tightRight < tightLeft) {
      return LinePixelMetrics.invalid();
    }

    int tightW = tightRight - tightLeft + 1;
    int[] hRun = new int[w * tightH];
    int[] vRun = new int[w * tightH];

    for (int ly = 0; ly < tightH; ly++) {
      int y = tightTop + ly;
      int rowOff = y * w;
      int localOff = ly * w;
      int x = tightLeft;
      while (x <= tightRight) {
        if (!ink[rowOff + x]) {
          x++;
          continue;
        }
        int start = x;
        while (x <= tightRight && ink[rowOff + x]) x++;
        int len = x - start;
        for (int k = start; k < x; k++) {
          hRun[localOff + k] = len;
        }
      }
    }

    for (int x = tightLeft; x <= tightRight; x++) {
      int ly = 0;
      while (ly < tightH) {
        if (!ink[(tightTop + ly) * w + x]) {
          ly++;
          continue;
        }
        int start = ly;
        while (ly < tightH && ink[(tightTop + ly) * w + x]) ly++;
        int len = ly - start;
        for (int k = start; k < ly; k++) {
          vRun[k * w + x] = len;
        }
      }
    }

    int[] localStrokes = new int[inkPixels];
    int idx = 0;
    int boundaryEdges = 0;

    for (int ly = 0; ly < tightH; ly++) {
      int y = tightTop + ly;
      int rowOff = y * w;
      int localOff = ly * w;
      for (int x = tightLeft; x <= tightRight; x++) {
        if (!ink[rowOff + x]) continue;
        localStrokes[idx++] = Math.min(hRun[localOff + x], vRun[localOff + x]);

        if (x == 0 || !ink[rowOff + x - 1]) boundaryEdges++;
        if (x == w - 1 || !ink[rowOff + x + 1]) boundaryEdges++;
        if (y == 0 || !ink[(y - 1) * w + x]) boundaryEdges++;
        if (y == h - 1 || !ink[(y + 1) * w + x]) boundaryEdges++;
      }
    }

    Arrays.sort(localStrokes, 0, idx);
    int q1 = idx / 4;
    int q3 = Math.max(q1 + 1, (idx * 3) / 4);
    long iqrSum = 0;
    for (int i = q1; i < q3; i++) {
      iqrSum += localStrokes[i];
    }
    float iqrStroke = iqrSum / (float) Math.max(1, q3 - q1);
    float isoStroke = boundaryEdges > 0 ? (2f * inkPixels) / boundaryEdges : iqrStroke;
    float combinedStroke = 0.65f * isoStroke + 0.35f * iqrStroke;

    float activeInkDensity = inkPixels / (float) (activeCols * tightH);
    float tightFillDensity = inkPixels / (float) (tightW * tightH);

    return new LinePixelMetrics(
        true,
        inkPixels,
        activeCols,
        tightH,
        combinedStroke,
        isoStroke,
        iqrStroke,
        activeInkDensity,
        tightFillDensity,
        suppressedRows);
  }

  private static int findBandEdge(int[] rowCounts, int startY, int step, int noiseFloor) {
    int y = startY;
    int lastActive = startY;
    int emptyRun = 0;
    while (y + step >= 0 && y + step < rowCounts.length) {
      y += step;
      if (rowCounts[y] >= noiseFloor) {
        lastActive = y;
        emptyRun = 0;
      } else {
        emptyRun++;
        if (emptyRun > 2) break;
      }
    }
    return lastActive;
  }

  /**
   * Clears horizontal ruled underlines / table box borders (continuous dark run >= 78% of ROI
   * width) and edge vertical border columns so table frames do not distort ink metrics.
   */
  private static int suppressBorderLines(boolean[] ink, int w, int h) {
    int suppressedRows = 0;
    int hThreshold = Math.max(20, Math.round(w * 0.78f));
    for (int y = 0; y < h; y++) {
      int off = y * w;
      int maxRun = 0;
      int curRun = 0;
      int rowDark = 0;
      for (int x = 0; x < w; x++) {
        if (ink[off + x]) {
          curRun++;
          rowDark++;
          if (curRun > maxRun) maxRun = curRun;
        } else {
          curRun = 0;
        }
      }
      if (maxRun >= hThreshold || (w >= 24 && rowDark >= Math.round(w * 0.85f))) {
        for (int x = 0; x < w; x++) {
          ink[off + x] = false;
        }
        suppressedRows++;
      }
    }

    int edgeMargin = Math.min(8, w / 8);
    int vThreshold = Math.max(12, Math.round(h * 0.84f));
    for (int x = 0; x < w; x++) {
      if (x >= edgeMargin && x < w - edgeMargin) continue;
      int maxRun = 0;
      int curRun = 0;
      for (int y = 0; y < h; y++) {
        if (ink[y * w + x]) {
          curRun++;
          if (curRun > maxRun) maxRun = curRun;
        } else {
          curRun = 0;
        }
      }
      if (maxRun >= vThreshold) {
        for (int y = 0; y < h; y++) {
          ink[y * w + x] = false;
        }
      }
    }
    return suppressedRows;
  }

  /**
   * Primary Shipping block locator used by {@link BosOcrDocumentParser} to feed bitmap ROI
   * sampling.
   */
  @NonNull
  public static ShippingBlock locateShippingBlock(@NonNull List<WordBox> unitBoxes) {
    List<BosOcrDocumentParser.VisualLine> lines =
        BosOcrDocumentParser.groupBoxesIntoLines(unitBoxes);
    if (lines.isEmpty()) {
      return new ShippingBlock(
          false, false, null, 0f, 1f, 0f, 0f, 0f, 1f, Collections.emptyList(), "No OCR lines");
    }

    int anchorIdx = -1;
    boolean fuzzyMatch = false;
    float anchorLeft = 0f;
    float anchorRight = 1f;
    float anchorTop = 0f;
    float anchorBottom = 0f;
    float anchorHeight = 0.02f;

    // Pass 1: Prioritize explicit "Shipping Details" / "Shipping Address" / "Delivery Address"
    for (int pass = 0; pass < 4 && anchorIdx < 0; pass++) {
      boolean primaryOnly = (pass == 0 || pass == 2);
      boolean fuzzy = (pass >= 2);
      for (int i = 0; i < lines.size(); i++) {
        BosOcrDocumentParser.VisualLine line = lines.get(i);
        String candidateText = line.text.toLowerCase(Locale.ROOT);
        if (fuzzy) {
          candidateText = BosOcrDocumentParser.normalizeOcrLookalikesForAnchor(candidateText);
        }
        boolean matched =
            primaryOnly
                ? BosOcrDocumentParser.hasPrimaryShippingAnchor(candidateText)
                : (BosOcrDocumentParser.indexOfShippingAnchor(candidateText) >= 0);
        if (matched) {
          anchorIdx = i;
          fuzzyMatch = fuzzy;
          anchorTop = line.top;
          anchorBottom = line.bottom;
          anchorHeight = Math.max(0.01f, line.bottom - line.top);
          float[] span = BosOcrDocumentParser.findAnchorHorizontalSpan(line);
          anchorLeft = span[0];
          anchorRight = span[1];
          break;
        }
      }
    }

    if (anchorIdx < 0) {
      return new ShippingBlock(
          false, false, null, 0f, 1f, 0f, 0f, 0f, 1f, Collections.emptyList(), "Anchor not found");
    }

    // Minimal tolerance around anchor X and Y for slight camera scan skew
    final float epsX = 0.016f;
    final float epsY = 0.004f;
    float minX = Math.max(0f, anchorLeft - epsX);
    float minWordCenterY = anchorBottom - epsY;
    float maxX = 1.0f;

    BosOcrDocumentParser.VisualLine anchorLine = lines.get(anchorIdx);
    for (WordBox w : anchorLine.words) {
      if (w.left > anchorRight + 0.08f) {
        float midRight = (anchorRight + w.left) * 0.5f;
        maxX = Math.min(maxX, midRight);
      }
    }

    if (maxX >= 0.99f && anchorLeft < 0.35f) {
      for (int i = Math.max(0, anchorIdx - 1);
          i <= Math.min(lines.size() - 1, anchorIdx + 2);
          i++) {
        List<WordBox> rowWords = lines.get(i).words;
        float prevRight = -1f;
        for (WordBox w : rowWords) {
          if (w.text == null || w.left < minX) continue;
          if (prevRight >= 0f
              && w.left > Math.max(0.45f, anchorRight + 0.08f)
              && (w.left - prevRight) >= 0.06f) {
            maxX = Math.min(maxX, (prevRight + w.left) * 0.5f);
            break;
          }
          prevRight = Math.max(prevRight, w.right);
        }
      }
    }

    List<CandidateLine> candidates = new ArrayList<>();
    float prevBottom = anchorBottom;
    float bodyLineHeight = 0f;
    String stopReason = "End of document";

    for (int i = anchorIdx + 1; i < lines.size(); i++) {
      BosOcrDocumentParser.VisualLine line = lines.get(i);
      if (line.bottom <= minWordCenterY) continue;

      CandidateLine slice = sliceCandidateLine(line, minX, maxX, minWordCenterY);
      if (slice == null) continue;

      if (!candidates.isEmpty()) {
        float refHeight = Math.max(0.006f, bodyLineHeight > 0f ? bodyLineHeight : anchorHeight);
        float gapLimit = BosOcrDocumentParser.containsSixDigitPincode(slice.text) ? 2.4f : 1.75f;
        if ((line.top - prevBottom) > refHeight * gapLimit) {
          stopReason =
              String.format(
                  Locale.ROOT,
                  "Vertical gap (%.2fx line height > %.2fx) before \"%s\"",
                  (line.top - prevBottom) / refHeight,
                  gapLimit,
                  slice.text);
          break;
        }
      }

      String cleaned = BosOcrDocumentParser.cleanLeadingPunctuation(slice.text);
      if (!cleaned.isEmpty()
          && (!candidates.isEmpty() || !BosOcrDocumentParser.isIgnorablePrefixToken(cleaned))) {
        BosOcrDocumentParser.AddressLineDecision decision =
            BosOcrDocumentParser.evaluateAddressLine(cleaned, !candidates.isEmpty());
        if (decision.stopBeforeLine) {
          stopReason = "Stopped at keyword/GSTIN: \"" + cleaned + "\"";
          break;
        }
        if (!decision.text.isEmpty()) {
          CandidateLine accepted =
              decision.text.equals(slice.text)
                  ? slice
                  : new CandidateLine(
                      decision.text,
                      slice.leftUnit,
                      slice.topUnit,
                      slice.rightUnit,
                      slice.bottomUnit,
                      slice.wordHeightsPx);
          candidates.add(accepted);
          if (bodyLineHeight <= 0f) {
            bodyLineHeight = Math.max(0.006f, slice.bottomUnit - slice.topUnit);
          }
        }
        if (decision.stopAfterLine) {
          stopReason = "Stopped at pincode/GSTIN boundary: \"" + decision.text + "\"";
          break;
        }
      }
      prevBottom = line.bottom;
      if (candidates.size() >= 8) {
        stopReason = "Reached max 8 content lines";
        break;
      }
    }

    return new ShippingBlock(
        true,
        fuzzyMatch,
        anchorLine.text,
        anchorLeft,
        anchorRight,
        anchorTop,
        anchorBottom,
        minX,
        maxX,
        candidates,
        stopReason);
  }

  @Nullable
  private static CandidateLine sliceCandidateLine(
      BosOcrDocumentParser.VisualLine line, float minX, float maxX, float minWordCenterY) {
    StringBuilder sb = new StringBuilder();
    float minL = Float.MAX_VALUE;
    float minT = Float.MAX_VALUE;
    float maxR = -Float.MAX_VALUE;
    float maxB = -Float.MAX_VALUE;
    List<Integer> wordHeights = new ArrayList<>();

    for (WordBox w : line.words) {
      if (w.text == null || w.text.trim().isEmpty()) continue;
      if (w.left >= minX && w.centerX() <= maxX && w.centerY() >= minWordCenterY) {
        if (sb.length() > 0) sb.append(' ');
        sb.append(w.text.trim());
        minL = Math.min(minL, w.left);
        minT = Math.min(minT, w.top);
        maxR = Math.max(maxR, w.right);
        maxB = Math.max(maxB, w.bottom);
        wordHeights.add(Math.max(1, Math.round(w.bottom - w.top)));
      }
    }
    String text = sb.toString().trim();
    if (text.isEmpty() || maxR <= minL || maxB <= minT) {
      return null;
    }
    return new CandidateLine(text, minL, minT, maxR, maxB, wordHeights);
  }

  private static float clamp01(float v) {
    return Math.max(0f, Math.min(1f, v));
  }

  private static int clampInt(int v, int min, int max) {
    return Math.max(min, Math.min(max, v));
  }
}
