/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.scanner;

import android.content.Context;
import android.graphics.Bitmap;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.schliweb.makeacopy.ml.corners.CornerDetector;
import de.schliweb.makeacopy.ml.corners.CornerDetectorFactory;
import de.schliweb.makeacopy.ml.corners.DetectionResult;
import de.schliweb.makeacopy.ml.corners.EdgeSnapCornerRefiner;
import de.schliweb.makeacopy.ml.docquad.DocQuadRunner;
import de.schliweb.makeacopy.utils.geom.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Multi-hypothesis white-paper corner detector tailored for delivery documents and stapled packets
 * where top corners or edges may be folded, occluded by fingers, or merged with pages underneath.
 *
 * <p>Combines four spatial hypotheses ("scanning maps") in normalized working resolution:
 *
 * <ol>
 *   <li>DocQuadNet neural prediction + high-res gradient snap
 *   <li>Clockwise white-paper trace starting from BR &amp; TR (outermost straight-line edge fit)
 *   <li>Anti-clockwise white-paper trace starting from BL &amp; BR (bottom-anchored edge fit)
 *   <li>3-corner stapled/folded completion (TR, BR, BL -> perspective/parallelogram TL closure)
 * </ol>
 */
public final class BosWhitePaperQuadSolver {

  private static final int WORK_MAX_EDGE = 640;
  private static final double MIN_SHEET_AREA_FRACTION = 0.16;
  private static final double MAX_SHEET_AREA_FRACTION = 0.99;
  private static final double MAP_AGREE_IOU = 0.82;

  private BosWhitePaperQuadSolver() {}

  public static final class SolveResult {
    public final boolean accepted;
    @Nullable public final Point[] cornersFullRes; // [TL, TR, BR, BL]
    public final double confidence;
    @NonNull public final String summary;

    public SolveResult(
        boolean accepted,
        @Nullable Point[] cornersFullRes,
        double confidence,
        @NonNull String summary) {
      this.accepted = accepted;
      this.cornersFullRes = cornersFullRes;
      this.confidence = confidence;
      this.summary = summary;
    }
  }

  /**
   * Solves document corners on a full-resolution Android {@link Bitmap} using DocQuadNet plus the
   * 3-corner/clockwise/anti-clockwise white-paper edge hypotheses.
   */
  @NonNull
  public static SolveResult solve(
      @NonNull Context context, @NonNull Bitmap fullBitmap, @Nullable DocQuadRunner docQuadRunner) {
    return solve(context, fullBitmap, docQuadRunner, null, false);
  }

  /**
   * Thread-safe overload that serializes native {@link DocQuadRunner} calls via {@code docQuadLock}
   * while letting multi-core white-paper edge tracing run concurrently across workers.
   */
  @NonNull
  public static SolveResult solve(
      @NonNull Context context,
      @NonNull Bitmap fullBitmap,
      @Nullable DocQuadRunner docQuadRunner,
      @Nullable Object docQuadLock) {
    return solve(context, fullBitmap, docQuadRunner, docQuadLock, false);
  }

  /**
   * Best-effort variant for unattended Scanner batches: prefers full white-paper quad agreement,
   * falls back to DocQuad prediction or full upright frame instead of rejecting difficult captures.
   */
  @NonNull
  public static SolveResult solveBestEffort(
      @NonNull Context context,
      @NonNull Bitmap fullBitmap,
      @Nullable DocQuadRunner docQuadRunner,
      @Nullable Object docQuadLock) {
    return solve(context, fullBitmap, docQuadRunner, docQuadLock, true);
  }

  @NonNull
  private static SolveResult solve(
      @NonNull Context context,
      @NonNull Bitmap fullBitmap,
      @Nullable DocQuadRunner docQuadRunner,
      @Nullable Object docQuadLock,
      boolean allowBestEffortFallback) {
    int fullW = fullBitmap.getWidth();
    int fullH = fullBitmap.getHeight();
    if (fullW < 64 || fullH < 64) {
      return new SolveResult(false, null, 0.0, "Image too small");
    }

    double scale = Math.min(1.0, WORK_MAX_EDGE / (double) Math.max(fullW, fullH));
    int workW = Math.max(16, (int) Math.round(fullW * scale));
    int workH = Math.max(16, (int) Math.round(fullH * scale));
    Bitmap work =
        scale < 1.0 ? Bitmap.createScaledBitmap(fullBitmap, workW, workH, true) : fullBitmap;
    if (work.getConfig() == Bitmap.Config.HARDWARE) {
      Bitmap soft = work.copy(Bitmap.Config.ARGB_8888, false);
      if (work != fullBitmap) work.recycle();
      work = soft;
    }

    double[][] docQuadWork =
        detectDocQuadWork(context, fullBitmap, work, scale, docQuadRunner, docQuadLock);

    int[] argb = new int[workW * workH];
    work.getPixels(argb, 0, workW, 0, 0, workW, workH);
    if (work != fullBitmap) {
      work.recycle();
    }

    SolveResult workResult = solveFromArgb(argb, workW, workH, docQuadWork);
    if (!workResult.accepted || workResult.cornersFullRes == null) {
      if (!allowBestEffortFallback) {
        return workResult;
      }
      Point[] fallbackPts = new Point[4];
      if (docQuadWork != null) {
        double[][] snapped = new double[4][2];
        for (int i = 0; i < 4; i++) {
          snapped[i][0] = clamp(docQuadWork[i][0] / scale, 0.0, fullW - 1.0);
          snapped[i][1] = clamp(docQuadWork[i][1] / scale, 0.0, fullH - 1.0);
        }
        double[][] refined = EdgeSnapCornerRefiner.refine(fullBitmap, snapped);
        for (int i = 0; i < 4; i++) {
          fallbackPts[i] =
              new Point(
                  clamp(refined[i][0], 0.0, fullW - 1.0), clamp(refined[i][1], 0.0, fullH - 1.0));
        }
        return new SolveResult(true, fallbackPts, 0.5, "DocQuad fallback");
      }
      fallbackPts[0] = new Point(0, 0);
      fallbackPts[1] = new Point(fullW - 1.0, 0);
      fallbackPts[2] = new Point(fullW - 1.0, fullH - 1.0);
      fallbackPts[3] = new Point(0, fullH - 1.0);
      return new SolveResult(true, fallbackPts, 0.25, "Full-frame fallback");
    }

    double[][] scaledFull = new double[4][2];
    for (int i = 0; i < 4; i++) {
      scaledFull[i][0] = clamp(workResult.cornersFullRes[i].x / scale, 0.0, fullW - 1.0);
      scaledFull[i][1] = clamp(workResult.cornersFullRes[i].y / scale, 0.0, fullH - 1.0);
    }

    // Final subpixel snap in full/high resolution using EdgeSnapCornerRefiner
    double[][] snappedFull = EdgeSnapCornerRefiner.refine(fullBitmap, scaledFull);
    Point[] finalPts = new Point[4];
    for (int i = 0; i < 4; i++) {
      finalPts[i] =
          new Point(
              clamp(snappedFull[i][0], 0.0, fullW - 1.0),
              clamp(snappedFull[i][1], 0.0, fullH - 1.0));
    }
    return new SolveResult(true, finalPts, workResult.confidence, workResult.summary);
  }

  @Nullable
  private static double[][] detectDocQuadWork(
      @NonNull Context context,
      @NonNull Bitmap fullBitmap,
      @NonNull Bitmap work,
      double scale,
      @Nullable DocQuadRunner docQuadRunner,
      @Nullable Object docQuadLock) {
    if (docQuadRunner == null) return null;
    DetectionResult res = null;
    try {
      if (docQuadLock != null) {
        synchronized (docQuadLock) {
          CornerDetector detector = CornerDetectorFactory.docQuadForCrop(docQuadRunner);
          res = detector.detect(fullBitmap, context);
        }
      } else {
        CornerDetector detector = CornerDetectorFactory.docQuadForCrop(docQuadRunner);
        res = detector.detect(fullBitmap, context);
      }
      if (res != null
          && res.success
          && res.cornersOriginalTLTRBRBL != null
          && res.cornersOriginalTLTRBRBL.length == 4) {
        double[][] docQuadWork = new double[4][2];
        for (int i = 0; i < 4; i++) {
          docQuadWork[i][0] = res.cornersOriginalTLTRBRBL[i][0] * scale;
          docQuadWork[i][1] = res.cornersOriginalTLTRBRBL[i][1] * scale;
        }
        return EdgeSnapCornerRefiner.refine(work, docQuadWork);
      }
    } catch (Throwable ignored) {
      return null;
    }
    return null;
  }

  /**
   * Pure-JVM entry point operating directly on an ARGB pixel array in working resolution. Returns
   * corners in {@code [0..w, 0..h]} coordinate space.
   */
  @NonNull
  public static SolveResult solveFromArgb(
      @NonNull int[] argb, int w, int h, @Nullable double[][] docQuadMap1) {
    if (argb.length < w * h || w < 32 || h < 32) {
      return new SolveResult(false, null, 0.0, "Invalid raster dimensions");
    }

    boolean[] whiteMask = buildWhitePaperMask(argb, w, h, docQuadMap1);
    List<EdgeSample> rawBoundary = extractOuterWhiteBoundarySamples(whiteMask, w, h);

    double[][] map1 = isValidQuad(docQuadMap1, w, h) ? copyQuad(docQuadMap1) : null;
    double[][] map2Clockwise = buildClockwiseTrBrMap(rawBoundary, w, h);
    double[][] map3AntiClockwise = buildAntiClockwiseBlBrMap(rawBoundary, w, h);
    double[][] map4ThreeCorner =
        buildThreeCornerFoldedCompletionMap(rawBoundary, map2Clockwise, map3AntiClockwise, w, h);

    List<double[][]> candidates = new ArrayList<>();
    List<String> labels = new ArrayList<>();
    if (map1 != null) {
      candidates.add(map1);
      labels.add("docquad");
    }
    if (map2Clockwise != null) {
      candidates.add(map2Clockwise);
      labels.add("cw_tr_br");
    }
    if (map3AntiClockwise != null) {
      candidates.add(map3AntiClockwise);
      labels.add("ccw_bl_br");
    }
    if (map4ThreeCorner != null) {
      candidates.add(map4ThreeCorner);
      labels.add("3corner_outer");
    }

    if (candidates.isEmpty()) {
      return new SolveResult(false, null, 0.0, "No white-paper quad detected");
    }

    // Score each candidate against white-sheet interior fill + agreement with other maps
    double bestScore = -1.0;
    int bestIdx = -1;
    int bestAgreeCount = 0;

    for (int i = 0; i < candidates.size(); i++) {
      double[][] q = candidates.get(i);
      double whiteFill = measureWhiteFillRatio(whiteMask, w, h, q);
      double areaFrac = polygonArea(q) / (double) (w * h);
      int agree = 0;
      double iouSum = 0.0;
      for (int j = 0; j < candidates.size(); j++) {
        if (i == j) continue;
        double iou = computeQuadIoU(q, candidates.get(j));
        if (iou >= MAP_AGREE_IOU) {
          agree++;
          iouSum += iou;
        }
      }
      double avgAgreeIou = agree > 0 ? (iouSum / agree) : 0.0;
      // Reward high paper-white fill, mutual multi-map consensus, and outermost area coverage
      double score = whiteFill * 0.50 + avgAgreeIou * 0.35 + Math.min(1.0, areaFrac * 1.15) * 0.15;
      if (agree == 0 && candidates.size() >= 2 && whiteFill < 0.72) {
        score *= 0.6;
      }
      if (score > bestScore) {
        bestScore = score;
        bestIdx = i;
        bestAgreeCount = agree;
      }
    }

    if (bestIdx < 0) {
      return new SolveResult(false, null, 0.0, "No viable quad");
    }

    double[][] chosen = copyQuad(candidates.get(bestIdx));
    // If cw_tr_br and ccw_bl_br both agree strongly, build the outermost combined quad
    if (map2Clockwise != null
        && map3AntiClockwise != null
        && computeQuadIoU(map2Clockwise, map3AntiClockwise) >= MAP_AGREE_IOU) {
      double[][] combinedOuter = combineOuterEnvelope(map2Clockwise, map3AntiClockwise, w, h);
      if (isValidQuad(combinedOuter, w, h)
          && measureWhiteFillRatio(whiteMask, w, h, combinedOuter) >= 0.72) {
        chosen = combinedOuter;
      }
    }

    double finalWhite = measureWhiteFillRatio(whiteMask, w, h, chosen);
    boolean accepted =
        finalWhite >= 0.62
            && (bestAgreeCount >= 1
                || (candidates.size() == 1 && finalWhite >= 0.75)
                || labels.get(bestIdx).equals("3corner_outer"));

    Point[] out = new Point[4];
    for (int i = 0; i < 4; i++) {
      out[i] = new Point(clamp(chosen[i][0], 0.0, w - 1.0), clamp(chosen[i][1], 0.0, h - 1.0));
    }
    return new SolveResult(
        accepted,
        out,
        Math.min(1.0, bestScore),
        labels.get(bestIdx) + " agree=" + bestAgreeCount + " fill=" + Math.round(finalWhite * 100));
  }

  private static boolean[] buildWhitePaperMask(
      int[] argb, int w, int h, @Nullable double[][] seedQuad) {
    // Estimate paper-white luminance & chroma from interior region (excluding dark text strokes)
    int x0 = (int) (w * 0.25);
    int x1 = (int) (w * 0.75);
    int y0 = (int) (h * 0.30);
    int y1 = (int) (h * 0.75);
    if (seedQuad != null && isValidQuad(seedQuad, w, h)) {
      double cx = (seedQuad[0][0] + seedQuad[1][0] + seedQuad[2][0] + seedQuad[3][0]) * 0.25;
      double cy = (seedQuad[0][1] + seedQuad[1][1] + seedQuad[2][1] + seedQuad[3][1]) * 0.25;
      x0 = (int) clamp(cx - w * 0.18, 0, w - 1);
      x1 = (int) clamp(cx + w * 0.18, x0 + 1, w);
      y0 = (int) clamp(cy - h * 0.18, 0, h - 1);
      y1 = (int) clamp(cy + h * 0.18, y0 + 1, h);
    }

    int[] lumaSamples = new int[512];
    int[] chromaSamples = new int[512];
    int count = 0;
    int stepY = Math.max(1, (y1 - y0) / 22);
    int stepX = Math.max(1, (x1 - x0) / 22);
    for (int y = y0; y < y1 && count < lumaSamples.length; y += stepY) {
      int rowOff = y * w;
      for (int x = x0; x < x1 && count < lumaSamples.length; x += stepX) {
        int px = argb[rowOff + x];
        int r = (px >>> 16) & 0xFF;
        int g = (px >>> 8) & 0xFF;
        int b = px & 0xFF;
        int maxC = Math.max(r, Math.max(g, b));
        int minC = Math.min(r, Math.min(g, b));
        int chroma = maxC - minC;
        int luma = (r * 77 + g * 150 + b * 29) >>> 8;
        if (luma >= 120 && chroma <= 50) {
          lumaSamples[count] = luma;
          chromaSamples[count] = chroma;
          count++;
        }
      }
    }

    int refLuma = 185;
    int refChroma = 18;
    if (count >= 12) {
      Arrays.sort(lumaSamples, 0, count);
      Arrays.sort(chromaSamples, 0, count);
      refLuma = lumaSamples[(int) (count * 0.65)];
      refChroma = chromaSamples[count / 2];
    }

    int minLuma = Math.max(115, refLuma - 48);
    int maxChroma = Math.max(44, refChroma + 24);

    boolean[] mask = new boolean[w * h];
    for (int i = 0; i < w * h; i++) {
      int px = argb[i];
      int r = (px >>> 16) & 0xFF;
      int g = (px >>> 8) & 0xFF;
      int b = px & 0xFF;
      int maxC = Math.max(r, Math.max(g, b));
      int minC = Math.min(r, Math.min(g, b));
      int chroma = maxC - minC;
      int luma = (r * 77 + g * 150 + b * 29) >>> 8;
      // White paper spectrum: bright luminance + low color saturation
      if (luma >= minLuma && chroma <= maxChroma) {
        mask[i] = true;
      }
    }
    return mask;
  }

  private static final class EdgeSample {
    final int side; // 0=TOP, 1=RIGHT, 2=BOTTOM, 3=LEFT
    final double x;
    final double y;

    EdgeSample(int side, double x, double y) {
      this.side = side;
      this.x = x;
      this.y = y;
    }
  }

  /**
   * Walks horizontally and vertically along white-paper spans, bridging small internal printed
   * text/table gaps, and emits outer boundary samples for each of the 4 sides.
   */
  private static List<EdgeSample> extractOuterWhiteBoundarySamples(boolean[] mask, int w, int h) {
    List<EdgeSample> samples = new ArrayList<>();
    int bridgeGapX = Math.max(4, (int) (w * 0.04));
    int bridgeGapY = Math.max(4, (int) (h * 0.04));
    int minRunX = Math.max(12, (int) (w * 0.16));
    int minRunY = Math.max(12, (int) (h * 0.16));

    // Left & Right edge samples from horizontal rows
    int rowStep = Math.max(2, h / 120);
    for (int y = Math.max(2, (int) (h * 0.03));
        y < h - Math.max(2, (int) (h * 0.03));
        y += rowStep) {
      int rowOff = y * w;
      int[] span = findLongestBridgedTrueSpanRow(mask, rowOff, w, bridgeGapX);
      if (span != null && (span[1] - span[0]) >= minRunX) {
        samples.add(new EdgeSample(3, span[0], y));
        samples.add(new EdgeSample(1, span[1], y));
      }
    }

    // Top & Bottom edge samples from vertical columns
    int colStep = Math.max(2, w / 120);
    for (int x = Math.max(2, (int) (w * 0.03));
        x < w - Math.max(2, (int) (w * 0.03));
        x += colStep) {
      int[] span = findLongestBridgedTrueSpanCol(mask, w, h, x, bridgeGapY);
      if (span != null && (span[1] - span[0]) >= minRunY) {
        samples.add(new EdgeSample(0, x, span[0]));
        samples.add(new EdgeSample(2, x, span[1]));
      }
    }
    return samples;
  }

  @Nullable
  private static int[] findLongestBridgedTrueSpanRow(
      boolean[] mask, int rowOff, int w, int maxGap) {
    int bestStart = -1;
    int bestEnd = -1;
    int curStart = -1;
    int lastTrue = -1;

    for (int x = 0; x < w; x++) {
      if (mask[rowOff + x]) {
        if (curStart < 0) {
          curStart = x;
        }
        lastTrue = x;
      } else if (curStart >= 0 && (x - lastTrue) > maxGap) {
        if (lastTrue - curStart > bestEnd - bestStart) {
          bestStart = curStart;
          bestEnd = lastTrue;
        }
        curStart = -1;
      }
    }
    if (curStart >= 0 && (lastTrue - curStart > bestEnd - bestStart)) {
      bestStart = curStart;
      bestEnd = lastTrue;
    }
    return bestStart >= 0 ? new int[] {bestStart, bestEnd} : null;
  }

  @Nullable
  private static int[] findLongestBridgedTrueSpanCol(
      boolean[] mask, int w, int h, int x, int maxGap) {
    int bestStart = -1;
    int bestEnd = -1;
    int curStart = -1;
    int lastTrue = -1;

    for (int y = 0; y < h; y++) {
      if (mask[y * w + x]) {
        if (curStart < 0) {
          curStart = y;
        }
        lastTrue = y;
      } else if (curStart >= 0 && (y - lastTrue) > maxGap) {
        if (lastTrue - curStart > bestEnd - bestStart) {
          bestStart = curStart;
          bestEnd = lastTrue;
        }
        curStart = -1;
      }
    }
    if (curStart >= 0 && (lastTrue - curStart > bestEnd - bestStart)) {
      bestStart = curStart;
      bestEnd = lastTrue;
    }
    return bestStart >= 0 ? new int[] {bestStart, bestEnd} : null;
  }

  /** Map 2: Walks clockwise starting from bottom-right & top-right along outer collinear lines. */
  @Nullable
  private static double[][] buildClockwiseTrBrMap(List<EdgeSample> samples, int w, int h) {
    // Bias Top line fit toward right side [0.35w .. 0.96w] so folded top-left pages don't pull it
    double[] rightLine =
        fitOuterStraightLine(filterSide(samples, 1, 0, w, 0.12 * h, 0.94 * h), true, true, w, h);
    double[] bottomLine =
        fitOuterStraightLine(filterSide(samples, 2, 0.25 * w, w, 0, h), false, true, w, h);
    double[] topLine =
        fitOuterStraightLine(filterSide(samples, 0, 0.35 * w, w, 0, h), false, false, w, h);
    double[] leftLine =
        fitOuterStraightLine(filterSide(samples, 3, 0, w, 0.15 * h, 0.94 * h), true, false, w, h);
    return quadFromFourLines(topLine, rightLine, bottomLine, leftLine, w, h);
  }

  /** Map 3: Walks anti-clockwise starting from bottom-left & bottom-right anchors. */
  @Nullable
  private static double[][] buildAntiClockwiseBlBrMap(List<EdgeSample> samples, int w, int h) {
    double[] bottomLine =
        fitOuterStraightLine(filterSide(samples, 2, 0.04 * w, 0.96 * w, 0, h), false, true, w, h);
    double[] leftLine =
        fitOuterStraightLine(filterSide(samples, 3, 0, w, 0.28 * h, 0.96 * h), true, false, w, h);
    double[] rightLine =
        fitOuterStraightLine(filterSide(samples, 1, 0, w, 0.20 * h, 0.96 * h), true, true, w, h);
    double[] topLine =
        fitOuterStraightLine(filterSide(samples, 0, 0.06 * w, 0.94 * w, 0, h), false, false, w, h);
    return quadFromFourLines(topLine, rightLine, bottomLine, leftLine, w, h);
  }

  /**
   * Map 4: 3-corner folded/stapled packet solver. Anchors solidly on TR, BR, BL (bottom two corners
   * + top-right) and reconstructs TL both via line intersection and parallelogram closure,
   * selecting the outer straight-line paper hull.
   */
  @Nullable
  private static double[][] buildThreeCornerFoldedCompletionMap(
      List<EdgeSample> samples,
      @Nullable double[][] map2Cw,
      @Nullable double[][] map3Ccw,
      int w,
      int h) {
    double[] rightLine =
        fitOuterStraightLine(filterSide(samples, 1, 0, w, 0.08 * h, 0.95 * h), true, true, w, h);
    double[] bottomLine =
        fitOuterStraightLine(filterSide(samples, 2, 0.05 * w, 0.95 * w, 0, h), false, true, w, h);
    double[] leftLowerLine =
        fitOuterStraightLine(filterSide(samples, 3, 0, w, 0.35 * h, 0.95 * h), true, false, w, h);
    double[] topRightLine =
        fitOuterStraightLine(filterSide(samples, 0, 0.42 * w, 0.95 * w, 0, h), false, false, w, h);

    if (rightLine == null || bottomLine == null || leftLowerLine == null) {
      return null;
    }

    double[] br = intersectLines(rightLine, bottomLine);
    double[] bl = intersectLines(bottomLine, leftLowerLine);
    double[] tr = topRightLine != null ? intersectLines(topRightLine, rightLine) : null;
    if (tr == null && map2Cw != null) {
      tr = map2Cw[1];
    }
    if (br == null || bl == null || tr == null) {
      return null;
    }

    // Completed TL from 3 corners (parallelogram closure when top-left corner/edge is curled away)
    double[] tlParallel = new double[] {tr[0] + bl[0] - br[0], tr[1] + bl[1] - br[1]};
    double[] tlIntersect =
        topRightLine != null ? intersectLines(topRightLine, leftLowerLine) : null;

    double[] chosenTl = tlParallel;
    if (tlIntersect != null) {
      double dist = Math.hypot(tlIntersect[0] - tlParallel[0], tlIntersect[1] - tlParallel[1]);
      if (dist <= Math.hypot(w, h) * 0.14) {
        // Choose whichever lies slightly further outward so stapled margins aren't clipped
        double dPara = Math.hypot(tlParallel[0] - br[0], tlParallel[1] - br[1]);
        double dInter = Math.hypot(tlIntersect[0] - br[0], tlIntersect[1] - br[1]);
        chosenTl = dInter >= dPara ? tlIntersect : tlParallel;
      }
    }

    double[][] q = new double[][] {chosenTl, tr, br, bl};
    if (!isValidQuad(q, w, h)) {
      q = new double[][] {tlParallel, tr, br, bl};
    }
    if (!isValidQuad(q, w, h)) {
      if (map2Cw != null && map3Ccw != null) {
        return combineOuterEnvelope(map2Cw, map3Ccw, w, h);
      }
      return null;
    }
    return q;
  }

  private static List<EdgeSample> filterSide(
      List<EdgeSample> all, int side, double minX, double maxX, double minY, double maxY) {
    List<EdgeSample> out = new ArrayList<>();
    for (EdgeSample s : all) {
      if (s.side == side && s.x >= minX && s.x <= maxX && s.y >= minY && s.y <= maxY) {
        out.add(s);
      }
    }
    return out;
  }

  /**
   * Fits an outer straight line {@code {px, py, dx, dy}} through boundary points using
   * deterministic outer-line RANSAC so concave indentations caused by fingers holding an edge are
   * bridged in a straight line.
   */
  @Nullable
  private static double[] fitOuterStraightLine(
      List<EdgeSample> pts, boolean verticalSide, boolean wantMaxCoord, int w, int h) {
    if (pts.size() < 4) return null;
    int n = pts.size();
    double inlierTol = Math.max(2.5, Math.hypot(w, h) * 0.014);
    double outerPenaltyTol = Math.max(3.5, Math.hypot(w, h) * 0.02);

    // Deterministic subsample up to 28 evenly spaced points for pair trials
    int stride = Math.max(1, n / 28);
    List<EdgeSample> anchors = new ArrayList<>();
    for (int i = 0; i < n; i += stride) {
      anchors.add(pts.get(i));
    }

    double bestScore = -1e12;
    double[] bestLine = null;

    for (int i = 0; i < anchors.size(); i++) {
      EdgeSample a = anchors.get(i);
      for (int j = i + 1; j < anchors.size(); j++) {
        EdgeSample b = anchors.get(j);
        double dx = b.x - a.x;
        double dy = b.y - a.y;
        double len = Math.hypot(dx, dy);
        if (len < (verticalSide ? h * 0.12 : w * 0.12)) continue;
        dx /= len;
        dy /= len;

        // Enforce expected edge orientation (~vertical vs ~horizontal within +-28 degrees)
        if (verticalSide && Math.abs(dy) < 0.86) continue;
        if (!verticalSide && Math.abs(dx) < 0.86) continue;

        double nx = -dy;
        double ny = dx;

        int inliers = 0;
        int outerViolations = 0;
        for (int k = 0; k < n; k++) {
          EdgeSample p = pts.get(k);
          double vx = p.x - a.x;
          double vy = p.y - a.y;
          double signedDist = vx * nx + vy * ny;
          double absDist = Math.abs(signedDist);
          if (absDist <= inlierTol) {
            inliers++;
          } else {
            // Penalize lines that sit INSIDE genuine outer paper samples (so line jumps OVER
            // fingers rather than cutting through the page)
            double lineCoordAtP =
                verticalSide
                    ? (a.x + (dy != 0 ? (p.y - a.y) * (dx / dy) : 0))
                    : (a.y + (dx != 0 ? (p.x - a.x) * (dy / dx) : 0));
            double pCoord = verticalSide ? p.x : p.y;
            boolean pFurtherOut =
                wantMaxCoord
                    ? (pCoord > lineCoordAtP + outerPenaltyTol)
                    : (pCoord < lineCoordAtP - outerPenaltyTol);
            if (pFurtherOut) {
              outerViolations++;
            }
          }
        }
        double score = inliers - outerViolations * 1.6;
        if (score > bestScore) {
          bestScore = score;
          bestLine = new double[] {a.x, a.y, dx, dy};
        }
      }
    }

    if (bestLine == null) return null;

    // Refine bestLine via least-squares on its inliers
    double px = bestLine[0];
    double py = bestLine[1];
    double dx = bestLine[2];
    double dy = bestLine[3];
    double nx = -dy;
    double ny = dx;
    List<EdgeSample> inlierPts = new ArrayList<>();
    for (EdgeSample p : pts) {
      double d = Math.abs((p.x - px) * nx + (p.y - py) * ny);
      if (d <= inlierTol) {
        inlierPts.add(p);
      }
    }
    if (inlierPts.size() < 4) return bestLine;
    return fitTotalLeastSquares(inlierPts, verticalSide);
  }

  @Nullable
  private static double[] fitTotalLeastSquares(List<EdgeSample> pts, boolean verticalSide) {
    double mx = 0.0;
    double my = 0.0;
    for (EdgeSample p : pts) {
      mx += p.x;
      my += p.y;
    }
    mx /= pts.size();
    my /= pts.size();

    double sxx = 0.0;
    double syy = 0.0;
    double sxy = 0.0;
    for (EdgeSample p : pts) {
      double vx = p.x - mx;
      double vy = p.y - my;
      sxx += vx * vx;
      syy += vy * vy;
      sxy += vx * vy;
    }
    double theta = 0.5 * Math.atan2(2.0 * sxy, sxx - syy);
    double dx = Math.cos(theta);
    double dy = Math.sin(theta);
    if (verticalSide && dy < 0) {
      dx = -dx;
      dy = -dy;
    } else if (!verticalSide && dx < 0) {
      dx = -dx;
      dy = -dy;
    }
    return new double[] {mx, my, dx, dy};
  }

  @Nullable
  private static double[][] quadFromFourLines(
      @Nullable double[] top,
      @Nullable double[] right,
      @Nullable double[] bottom,
      @Nullable double[] left,
      int w,
      int h) {
    if (top == null || right == null || bottom == null || left == null) return null;
    double[] tl = intersectLines(left, top);
    double[] tr = intersectLines(top, right);
    double[] br = intersectLines(right, bottom);
    double[] bl = intersectLines(bottom, left);
    if (tl == null || tr == null || br == null || bl == null) return null;
    double[][] q = new double[][] {tl, tr, br, bl};
    return isValidQuad(q, w, h) ? q : null;
  }

  @Nullable
  private static double[] intersectLines(double[] a, double[] b) {
    double det = -a[2] * b[3] + a[3] * b[2];
    if (Math.abs(det) < 1e-6) return null;
    double rx = b[0] - a[0];
    double ry = b[1] - a[1];
    double t = (-b[3] * rx + b[2] * ry) / det;
    return new double[] {a[0] + t * a[2], a[1] + t * a[3]};
  }

  private static double[][] combineOuterEnvelope(double[][] a, double[][] b, int w, int h) {
    double cx =
        (a[0][0] + a[1][0] + a[2][0] + a[3][0] + b[0][0] + b[1][0] + b[2][0] + b[3][0]) / 8.0;
    double cy =
        (a[0][1] + a[1][1] + a[2][1] + a[3][1] + b[0][1] + b[1][1] + b[2][1] + b[3][1]) / 8.0;
    double[][] out = new double[4][2];
    for (int i = 0; i < 4; i++) {
      double da = Math.hypot(a[i][0] - cx, a[i][1] - cy);
      double db = Math.hypot(b[i][0] - cx, b[i][1] - cy);
      double[] pick = da >= db ? a[i] : b[i];
      out[i][0] = clamp(pick[0], 0.0, w - 1.0);
      out[i][1] = clamp(pick[1], 0.0, h - 1.0);
    }
    return out;
  }

  private static boolean isValidQuad(@Nullable double[][] q, int w, int h) {
    if (q == null || q.length != 4) return false;
    double marginX = w * 0.12;
    double marginY = h * 0.12;
    for (int i = 0; i < 4; i++) {
      if (q[i] == null || !Double.isFinite(q[i][0]) || !Double.isFinite(q[i][1])) return false;
      if (q[i][0] < -marginX
          || q[i][0] > w + marginX
          || q[i][1] < -marginY
          || q[i][1] > h + marginY) {
        return false;
      }
    }
    if (!isConvexTLTRBRBL(q)) return false;
    double area = polygonArea(q);
    double frac = area / (double) (w * h);
    return frac >= MIN_SHEET_AREA_FRACTION && frac <= MAX_SHEET_AREA_FRACTION;
  }

  private static boolean isConvexTLTRBRBL(double[][] c) {
    double prevSign = 0.0;
    for (int i = 0; i < 4; i++) {
      double[] a = c[i];
      double[] b = c[(i + 1) % 4];
      double[] d = c[(i + 2) % 4];
      double cross = (b[0] - a[0]) * (d[1] - b[1]) - (b[1] - a[1]) * (d[0] - b[0]);
      if (!Double.isFinite(cross) || cross == 0.0) return false;
      double sign = Math.signum(cross);
      if (i == 0) {
        if (sign < 0.0) return false;
        prevSign = sign;
      } else if (sign != prevSign) {
        return false;
      }
    }
    return true;
  }

  private static double measureWhiteFillRatio(boolean[] mask, int w, int h, double[][] q) {
    int total = 0;
    int white = 0;
    int grid = 14;
    for (int gy = 1; gy < grid; gy++) {
      double v = gy / (double) grid;
      double lx = q[0][0] + (q[3][0] - q[0][0]) * v;
      double ly = q[0][1] + (q[3][1] - q[0][1]) * v;
      double rx = q[1][0] + (q[2][0] - q[1][0]) * v;
      double ry = q[1][1] + (q[2][1] - q[1][1]) * v;
      for (int gx = 1; gx < grid; gx++) {
        double u = gx / (double) grid;
        int x = (int) Math.round(lx + (rx - lx) * u);
        int y = (int) Math.round(ly + (ry - ly) * u);
        if (x >= 0 && x < w && y >= 0 && y < h) {
          total++;
          if (mask[y * w + x]) white++;
        }
      }
    }
    return total > 0 ? (white / (double) total) : 0.0;
  }

  /**
   * Computes intersection-over-union (IoU) of two convex quads using Sutherland-Hodgman clipping.
   */
  static double computeQuadIoU(double[][] a, double[][] b) {
    double areaA = polygonArea(a);
    double areaB = polygonArea(b);
    if (areaA <= 1.0 || areaB <= 1.0) return 0.0;
    List<double[]> poly = new ArrayList<>(Arrays.asList(a[0], a[1], a[2], a[3]));
    for (int e = 0; e < 4; e++) {
      double[] c1 = b[e];
      double[] c2 = b[(e + 1) % 4];
      poly = clipPolygonAgainstEdge(poly, c1, c2);
      if (poly.isEmpty()) return 0.0;
    }
    double inter = polygonArea(poly);
    double union = areaA + areaB - inter;
    return union > 0.0 ? Math.max(0.0, Math.min(1.0, inter / union)) : 0.0;
  }

  private static List<double[]> clipPolygonAgainstEdge(
      List<double[]> subject, double[] c1, double[] c2) {
    List<double[]> out = new ArrayList<>();
    if (subject.isEmpty()) return out;
    double ex = c2[0] - c1[0];
    double ey = c2[1] - c1[1];
    double[] prev = subject.get(subject.size() - 1);
    // In screen coords (x right, y down), clockwise TL->TR->BR->BL has interior on cross >= 0
    boolean prevInside = (ex * (prev[1] - c1[1]) - ey * (prev[0] - c1[0])) >= 0.0;
    for (double[] cur : subject) {
      boolean curInside = (ex * (cur[1] - c1[1]) - ey * (cur[0] - c1[0])) >= 0.0;
      if (curInside) {
        if (!prevInside) {
          double[] inter = intersectSegmentWithInfiniteLine(prev, cur, c1, c2);
          if (inter != null) out.add(inter);
        }
        out.add(cur);
      } else if (prevInside) {
        double[] inter = intersectSegmentWithInfiniteLine(prev, cur, c1, c2);
        if (inter != null) out.add(inter);
      }
      prev = cur;
      prevInside = curInside;
    }
    return out;
  }

  @Nullable
  private static double[] intersectSegmentWithInfiniteLine(
      double[] p1, double[] p2, double[] c1, double[] c2) {
    double x1 = p1[0], y1 = p1[1], x2 = p2[0], y2 = p2[1];
    double x3 = c1[0], y3 = c1[1], x4 = c2[0], y4 = c2[1];
    double denom = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4);
    if (Math.abs(denom) < 1e-9) return null;
    double t = ((x1 - x3) * (y3 - y4) - (y1 - y3) * (x3 - x4)) / denom;
    return new double[] {x1 + t * (x2 - x1), y1 + t * (y2 - y1)};
  }

  private static double polygonArea(double[][] pts) {
    double sum = 0.0;
    for (int i = 0; i < pts.length; i++) {
      double[] a = pts[i];
      double[] b = pts[(i + 1) % pts.length];
      sum += a[0] * b[1] - b[0] * a[1];
    }
    return Math.abs(sum) * 0.5;
  }

  private static double polygonArea(List<double[]> pts) {
    double sum = 0.0;
    for (int i = 0; i < pts.size(); i++) {
      double[] a = pts.get(i);
      double[] b = pts.get((i + 1) % pts.size());
      sum += a[0] * b[1] - b[0] * a[1];
    }
    return Math.abs(sum) * 0.5;
  }

  private static double[][] copyQuad(double[][] q) {
    double[][] out = new double[4][2];
    for (int i = 0; i < 4; i++) {
      out[i][0] = q[i][0];
      out[i][1] = q[i][1];
    }
    return out;
  }

  private static double clamp(double v, double min, double max) {
    return Math.max(min, Math.min(max, v));
  }
}
