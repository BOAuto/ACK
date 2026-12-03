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
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser.VisualLine;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser.WordBox;
import de.schliweb.makeacopy.utils.ocr.RecognizedWord;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Temporary diagnostic builder reporting exact OCR coordinates, heights, and vertical gaps around
 * "Shipping Details" right after scanning. Isolated for clean removal once tuning is finalized.
 */
public final class BosOcrDebugReportBuilder {

  private BosOcrDebugReportBuilder() {}

  @NonNull
  public static String build(
      @Nullable String ocrText, @Nullable List<RecognizedWord> words, int pageW, int pageH) {
    return build(ocrText, words, pageW, pageH, null);
  }

  @NonNull
  public static String build(
      @Nullable String ocrText,
      @Nullable List<RecognizedWord> words,
      int pageW,
      int pageH,
      @Nullable BosShippingStrokeAnalyzer.LineRoiSampler sampler) {
    return buildFromBoxes(ocrText, BosOcrDocumentParser.toWordBoxes(words), pageW, pageH, sampler);
  }

  @NonNull
  static String buildFromBoxes(
      @Nullable String ocrText, @Nullable List<WordBox> boxes, int pageW, int pageH) {
    return buildFromBoxes(ocrText, boxes, pageW, pageH, null);
  }

  @NonNull
  static String buildFromBoxes(
      @Nullable String ocrText,
      @Nullable List<WordBox> boxes,
      int pageW,
      int pageH,
      @Nullable BosShippingStrokeAnalyzer.LineRoiSampler sampler) {
    StringBuilder sb = new StringBuilder();
    if (boxes == null || boxes.isEmpty() || !BosOcrDocumentParser.hasNonZeroGeometry(boxes)) {
      sb.append("Page: ").append(pageW).append(" x ").append(pageH).append(" px\n");
      sb.append("Detected word boxes: 0 (no geometry emitted)\n");
      if (ocrText != null && !ocrText.trim().isEmpty()) {
        sb.append("\nRaw OCR Text:\n").append(ocrText.trim());
      }
      return sb.toString();
    }

    float textMinL = Float.MAX_VALUE;
    float textMinT = Float.MAX_VALUE;
    float textMaxR = -Float.MAX_VALUE;
    float textMaxB = -Float.MAX_VALUE;
    String rightmostWord = "";

    for (WordBox b : boxes) {
      textMinL = Math.min(textMinL, b.left);
      textMinT = Math.min(textMinT, b.top);
      if (b.right > textMaxR) {
        textMaxR = b.right;
        rightmostWord = b.text != null ? b.text.trim() : "";
      }
      textMaxB = Math.max(textMaxB, b.bottom);
    }

    boolean pageKnown = pageW > 0 && pageH > 0;
    float effW = pageKnown ? pageW : Math.max(1f, textMaxR);
    float effH = pageKnown ? pageH : Math.max(1f, textMaxB);

    sb.append("=== OCR GEOMETRY DEBUG ===\n");
    sb.append("Page Size: ")
        .append(Math.round(effW))
        .append(" x ")
        .append(Math.round(effH))
        .append(" px")
        .append(pageKnown ? "" : " (inferred from max word)")
        .append("\n");
    sb.append("Word Count: ").append(boxes.size()).append("\n");
    sb.append("Overall Text Bounds: X=")
        .append(fmtPxPct(textMinL, effW))
        .append(" .. ")
        .append(fmtPxPct(textMaxR, effW))
        .append(", Y=")
        .append(fmtPxPct(textMinT, effH))
        .append(" .. ")
        .append(fmtPxPct(textMaxB, effH))
        .append("\n");
    sb.append("Rightmost Text From Left: ")
        .append(fmtPxPct(textMaxR, effW))
        .append(" (\"")
        .append(rightmostWord)
        .append("\")\n\n");

    List<VisualLine> lines = BosOcrDocumentParser.groupBoxesIntoLines(boxes);
    int anchorIdx = -1;
    boolean fuzzyMatch = false;
    for (int i = 0; i < lines.size(); i++) {
      String lower = lines.get(i).text.toLowerCase(Locale.ROOT);
      if (BosOcrDocumentParser.indexOfShippingAnchor(lower) >= 0) {
        anchorIdx = i;
        break;
      }
    }
    if (anchorIdx < 0) {
      for (int i = 0; i < lines.size(); i++) {
        String norm = normalizeAnchorLookalikes(lines.get(i).text.toLowerCase(Locale.ROOT));
        if (BosOcrDocumentParser.indexOfShippingAnchor(norm) >= 0) {
          anchorIdx = i;
          fuzzyMatch = true;
          break;
        }
      }
    }

    if (anchorIdx < 0) {
      sb.append("Shipping Details Anchor: NOT FOUND\n");
      sb.append("Showing first ").append(Math.min(25, lines.size())).append(" OCR lines:\n");
      for (int i = 0; i < Math.min(25, lines.size()); i++) {
        VisualLine l = lines.get(i);
        float maxR = lineMaxRight(l);
        sb.append("[")
            .append(i)
            .append("] X=")
            .append(Math.round(l.left))
            .append("..")
            .append(Math.round(maxR))
            .append(" Y=")
            .append(Math.round(l.top))
            .append("..")
            .append(Math.round(l.bottom))
            .append(" H=")
            .append(Math.round(l.bottom - l.top))
            .append("px: ")
            .append(l.text)
            .append("\n");
      }
      return sb.toString().trim();
    }

    VisualLine anchorLine = lines.get(anchorIdx);
    float[] anchorSpan = findAnchorSpanPixels(anchorLine);
    float anchorLeft = anchorSpan[0];
    float anchorRight = anchorSpan[1];
    float anchorTop = anchorSpan[2];
    float anchorBottom = anchorSpan[3];
    float anchorH = Math.max(1f, anchorBottom - anchorTop);

    sb.append("Shipping Details Anchor")
        .append(fuzzyMatch ? " (FUZZY MATCH)" : "")
        .append(": \"")
        .append(anchorLine.text)
        .append("\"\n");
    sb.append("• From Page Left: ").append(fmtPxPct(anchorLeft, effW)).append("\n");
    sb.append("• Anchor Right Edge: ").append(fmtPxPct(anchorRight, effW)).append("\n");
    sb.append("• Depth From Top: ")
        .append(fmtPxPct(anchorTop, effH))
        .append(" .. ")
        .append(fmtPxPct(anchorBottom, effH))
        .append("\n");
    sb.append("• Shipping Details Height: ")
        .append(Math.round(anchorH))
        .append(" px (")
        .append(fmtPct(anchorH, effH))
        .append(")\n");
    sb.append("• Doc Rightmost Text From Left: ").append(fmtPxPct(textMaxR, effW)).append("\n\n");

    float scanMinX = Math.max(0f, anchorLeft - effW * 0.03f);
    float scanMaxX = Math.max(effW, textMaxR);

    sb.append("--- Lines From Anchor Left (")
        .append(Math.round(scanMinX))
        .append("px) Up To Rightmost Text (")
        .append(Math.round(scanMaxX))
        .append("px) ---\n");

    String firstDepthLine = null;
    List<String> addrLines = new ArrayList<>();
    Set<Integer> distinctHeights = new LinkedHashSet<>();
    float prevBottom = anchorBottom;
    float refHeight = 0f;
    String stopNote = "End of document";

    for (int i = anchorIdx + 1; i < lines.size(); i++) {
      VisualLine line = lines.get(i);
      if (line.top < anchorBottom - anchorH * 0.15f) continue;

      ColumnSlice slice = sliceWithMetrics(line, scanMinX, scanMaxX);
      if (slice.text.isEmpty()) continue;

      if (firstDepthLine != null) {
        float gapPx = line.top - prevBottom;
        float gapBase = Math.max(1f, refHeight > 0f ? refHeight : anchorH);
        float gapRatio = gapPx / gapBase;
        if (gapRatio > 1.75f) {
          stopNote =
              String.format(
                  Locale.ROOT,
                  "Gap %.0fpx (%.2fx line height > 1.75x) before next line: \"%s\"",
                  gapPx,
                  gapRatio,
                  slice.text);
          break;
        }
        if (BosOcrDocumentParser.isStopLine(slice.text)) {
          stopNote = "Stop keyword hit: \"" + slice.text + "\"";
          break;
        }
      }

      if (firstDepthLine == null) {
        String cleaned = BosOcrDocumentParser.cleanLeadingPunctuation(slice.text);
        if (BosOcrDocumentParser.isIgnorablePrefixToken(cleaned)) {
          prevBottom = line.bottom;
          continue;
        }
        firstDepthLine = cleaned;
        refHeight = slice.height;
        distinctHeights.addAll(slice.wordHeights);
        float gapFromHeader = line.top - anchorBottom;

        sb.append("[Depth 1 / Company] \"")
            .append(firstDepthLine)
            .append("\"\n")
            .append("  Coords: X=")
            .append(Math.round(slice.left))
            .append("..")
            .append(Math.round(slice.right))
            .append(" Y=")
            .append(Math.round(slice.top))
            .append("..")
            .append(Math.round(slice.bottom))
            .append(" (gap from anchor=")
            .append(Math.round(gapFromHeader))
            .append("px)\n")
            .append("  Height: ")
            .append(Math.round(slice.height))
            .append("px")
            .append(formatWordHeightsIfMultiple(slice.wordHeights))
            .append(" | Box Width: ")
            .append(Math.round(slice.right - slice.left))
            .append("px | Char Len: ")
            .append(firstDepthLine.length())
            .append("\n");
      } else {
        float gapPx = line.top - prevBottom;
        float gapRatio = gapPx / Math.max(1f, refHeight);
        String cleaned = BosOcrDocumentParser.cleanLeadingPunctuation(slice.text);
        addrLines.add(cleaned);
        distinctHeights.addAll(slice.wordHeights);

        sb.append("[Addr ")
            .append(addrLines.size())
            .append("] \"")
            .append(cleaned)
            .append("\"\n")
            .append("  Coords: X=")
            .append(Math.round(slice.left))
            .append("..")
            .append(Math.round(slice.right))
            .append(" Y=")
            .append(Math.round(slice.top))
            .append("..")
            .append(Math.round(slice.bottom))
            .append(" | Gap=")
            .append(Math.round(gapPx))
            .append("px (")
            .append(String.format(Locale.ROOT, "%.2fx", gapRatio))
            .append(")\n")
            .append("  Height: ")
            .append(Math.round(slice.height))
            .append("px")
            .append(formatWordHeightsIfMultiple(slice.wordHeights))
            .append(" | Width: ")
            .append(Math.round(slice.right - slice.left))
            .append("px | Char Len: ")
            .append(cleaned.length())
            .append("\n");
      }

      prevBottom = line.bottom;
      if (addrLines.size() >= 8) {
        stopNote = "Reached max 8 address lines";
        break;
      }
    }

    sb.append("\nStopped: ").append(stopNote).append("\n");
    sb.append("Combined Address: ")
        .append(addrLines.isEmpty() ? "(none)" : String.join(", ", addrLines))
        .append("\n");
    sb.append("Text Heights Observed: ")
        .append(distinctHeights.size() > 1 ? "Multiple heights -> " : "Single height -> ")
        .append(distinctHeights)
        .append(" px");

    if (sampler != null) {
      appendBitmapStrokeReport(sb, boxes, pageW, pageH, sampler);
    }
    return sb.toString().trim();
  }

  private static void appendBitmapStrokeReport(
      StringBuilder sb,
      List<WordBox> rawBoxes,
      int pageW,
      int pageH,
      BosShippingStrokeAnalyzer.LineRoiSampler sampler) {
    List<WordBox> unitBoxes = BosOcrDocumentParser.normalizeToUnitSpace(rawBoxes, pageW, pageH);
    BosShippingStrokeAnalyzer.ShippingBlock block =
        BosShippingStrokeAnalyzer.locateShippingBlock(unitBoxes);
    BosShippingStrokeAnalyzer.ShippingAnalysisResult analysis =
        BosShippingStrokeAnalyzer.analyzeAndClassify(block, sampler);

    sb.append("\n\n=== BITMAP STROKE & INK ANALYSIS ===\n");
    sb.append("Otsu Threshold: ")
        .append(analysis.otsuThreshold >= 0 ? analysis.otsuThreshold + " / 255" : "N/A")
        .append("\n");
    sb.append("Decision: ").append(analysis.decisionSummary).append("\n");
    for (int i = 0; i < analysis.analyzedLines.size(); i++) {
      BosShippingStrokeAnalyzer.AnalyzedLine al = analysis.analyzedLines.get(i);
      BosShippingStrokeAnalyzer.LinePixelMetrics m = al.metrics;
      sb.append(
              String.format(
                  Locale.ROOT,
                  "[%d %s%s] \"%s\"\n",
                  i + 1,
                  al.markedBold ? "BOLD" : "NORMAL",
                  " -> " + al.role,
                  al.line.text))
          .append(
              m.valid
                  ? String.format(
                      Locale.ROOT,
                      "  stroke=%.2fpx (iso=%.2f, iqr=%.2f) | inkDensity=%.1f%% | tightH=%dpx |"
                          + " boldRatio=%.2fx | borderRowsCut=%d\n",
                      m.strokeThicknessPx,
                      m.isoStrokePx,
                      m.iqrStrokePx,
                      m.activeInkDensity * 100f,
                      m.tightHeightPx,
                      al.boldnessRatio,
                      m.suppressedBorderRows)
                  : "  (insufficient ink / invalid ROI)\n");
    }
    sb.append("Final Company: ")
        .append(analysis.companyName != null ? analysis.companyName : "(none)")
        .append("\n");
    sb.append("Final Address: ")
        .append(analysis.shippingAddress != null ? analysis.shippingAddress : "(none)");
  }

  private static String formatWordHeightsIfMultiple(Set<Integer> heights) {
    if (heights.size() <= 1) return "";
    return " (word heights: " + heights + "px)";
  }

  private static final class ColumnSlice {
    final String text;
    final float left;
    final float top;
    final float right;
    final float bottom;
    final float height;
    final Set<Integer> wordHeights;

    ColumnSlice(
        String text,
        float left,
        float top,
        float right,
        float bottom,
        float height,
        Set<Integer> wordHeights) {
      this.text = text;
      this.left = left;
      this.top = top;
      this.right = right;
      this.bottom = bottom;
      this.height = height;
      this.wordHeights = wordHeights;
    }
  }

  private static ColumnSlice sliceWithMetrics(VisualLine line, float minX, float maxX) {
    StringBuilder text = new StringBuilder();
    float minL = Float.MAX_VALUE;
    float minT = Float.MAX_VALUE;
    float maxR = -Float.MAX_VALUE;
    float maxB = -Float.MAX_VALUE;
    Set<Integer> heights = new LinkedHashSet<>();

    for (WordBox w : line.words) {
      if (w.text == null || w.text.trim().isEmpty()) continue;
      if (w.left >= minX && w.centerX() <= maxX) {
        if (text.length() > 0) text.append(' ');
        text.append(w.text.trim());
        minL = Math.min(minL, w.left);
        minT = Math.min(minT, w.top);
        maxR = Math.max(maxR, w.right);
        maxB = Math.max(maxB, w.bottom);
        heights.add(Math.max(1, Math.round(w.bottom - w.top)));
      }
    }
    if (text.length() == 0) {
      return new ColumnSlice("", 0, 0, 0, 0, 0, heights);
    }
    return new ColumnSlice(
        text.toString().trim(), minL, minT, maxR, maxB, Math.max(1f, maxB - minT), heights);
  }

  private static float[] findAnchorSpanPixels(VisualLine line) {
    float left = Float.MAX_VALUE;
    float right = -Float.MAX_VALUE;
    float top = Float.MAX_VALUE;
    float bottom = -Float.MAX_VALUE;
    boolean foundShip = false;

    for (WordBox w : line.words) {
      if (w.text == null) continue;
      String lw = normalizeAnchorLookalikes(w.text.toLowerCase(Locale.ROOT));
      if (!foundShip && (lw.contains("ship") || lw.contains("consign") || lw.contains("deliver"))) {
        left = w.left;
        right = w.right;
        top = w.top;
        bottom = w.bottom;
        foundShip = true;
      } else if (foundShip) {
        right = Math.max(right, w.right);
        top = Math.min(top, w.top);
        bottom = Math.max(bottom, w.bottom);
        if (lw.contains("detail")
            || lw.contains("address")
            || lw.equals("to")
            || lw.equals("to:")) {
          break;
        }
      }
    }
    if (!foundShip) {
      return new float[] {line.left, lineMaxRight(line), line.top, line.bottom};
    }
    return new float[] {left, right, top, bottom};
  }

  private static float lineMaxRight(VisualLine line) {
    float maxR = line.left;
    for (WordBox w : line.words) {
      maxR = Math.max(maxR, w.right);
    }
    return maxR;
  }

  private static String normalizeAnchorLookalikes(String s) {
    return s.replace('0', 'o')
        .replace('1', 'i')
        .replace('5', 's')
        .replace('8', 'b')
        .replaceAll("\\s+", " ");
  }

  private static String fmtPxPct(float px, float total) {
    return String.format(Locale.ROOT, "%.0fpx (%s)", px, fmtPct(px, total));
  }

  private static String fmtPct(float part, float total) {
    if (total <= 0f) return "0%";
    return String.format(Locale.ROOT, "%.1f%%", (part * 100f) / total);
  }
}
