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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BosWhitePaperQuadSolverTest {

  private static int[] makeBlankTableCanvas(int w, int h) {
    int[] argb = new int[w * h];
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        // Warm dark wooden desk background with subtle grain
        int grain = ((x * 7 + y * 13) & 15) - 7;
        int r = Math.max(0, Math.min(255, 82 + grain));
        int g = Math.max(0, Math.min(255, 62 + grain));
        int b = Math.max(0, Math.min(255, 48 + grain));
        argb[y * w + x] = (0xFF << 24) | (r << 16) | (g << 8) | b;
      }
    }
    return argb;
  }

  private static void drawWhiteQuadSheet(int[] argb, int w, int h, double[][] quad, int rgbPaper) {
    for (int y = 0; y < h; y++) {
      for (int x = 0; x < w; x++) {
        if (pointInConvexQuad(x + 0.5, y + 0.5, quad)) {
          argb[y * w + x] = rgbPaper;
        }
      }
    }
  }

  private static void drawFilledRect(
      int[] argb, int w, int h, int x0, int y0, int x1, int y1, int rgb) {
    for (int y = Math.max(0, y0); y < Math.min(h, y1); y++) {
      for (int x = Math.max(0, x0); x < Math.min(w, x1); x++) {
        argb[y * w + x] = rgb;
      }
    }
  }

  private static void drawHollowRect(
      int[] argb, int w, int h, int x0, int y0, int x1, int y1, int stroke, int rgb) {
    drawFilledRect(argb, w, h, x0, y0, x1, y0 + stroke, rgb);
    drawFilledRect(argb, w, h, x0, y1 - stroke, x1, y1, rgb);
    drawFilledRect(argb, w, h, x0, y0, x0 + stroke, y1, rgb);
    drawFilledRect(argb, w, h, x1 - stroke, y0, x1, y1, rgb);
  }

  private static boolean pointInConvexQuad(double px, double py, double[][] q) {
    for (int i = 0; i < 4; i++) {
      double[] a = q[i];
      double[] b = q[(i + 1) % 4];
      if ((b[0] - a[0]) * (py - a[1]) - (b[1] - a[1]) * (px - a[0]) < 0.0) {
        return false;
      }
    }
    return true;
  }

  @Test
  public void solvesSkewedWhiteSheetAndIgnoresInnerInvoiceBox() {
    int w = 320;
    int h = 420;
    int[] argb = makeBlankTableCanvas(w, h);
    double[][] trueQuad = {{52, 46}, {268, 56}, {278, 368}, {42, 358}};
    drawWhiteQuadSheet(argb, w, h, trueQuad, 0xFFF2F2EE);
    // Printed inner table border (must NOT shrink quad inside the border)
    drawHollowRect(argb, w, h, 80, 120, 240, 310, 3, 0xFF1A1A1A);

    BosWhitePaperQuadSolver.SolveResult res =
        BosWhitePaperQuadSolver.solveFromArgb(argb, w, h, null);
    assertTrue("Expected quad accepted: " + res.summary, res.accepted);

    double[][] pred = {
      {res.cornersFullRes[0].x, res.cornersFullRes[0].y},
      {res.cornersFullRes[1].x, res.cornersFullRes[1].y},
      {res.cornersFullRes[2].x, res.cornersFullRes[2].y},
      {res.cornersFullRes[3].x, res.cornersFullRes[3].y}
    };
    double iou = BosWhitePaperQuadSolver.computeQuadIoU(pred, trueQuad);
    assertTrue("Expected IoU >= 0.90, got " + iou, iou >= 0.90);
  }

  @Test
  public void bridgesFingerOcclusionInStraightLineAcrossEdge() {
    int w = 320;
    int h = 420;
    int[] argb = makeBlankTableCanvas(w, h);
    double[][] trueQuad = {{48, 42}, {272, 46}, {276, 372}, {44, 368}};
    drawWhiteQuadSheet(argb, w, h, trueQuad, 0xFFF4F4F2);

    // Thumb / finger overlapping middle of right edge (skin tone)
    drawFilledRect(argb, w, h, 218, 175, 290, 245, 0xFFC28E6E);

    BosWhitePaperQuadSolver.SolveResult res =
        BosWhitePaperQuadSolver.solveFromArgb(argb, w, h, null);
    assertTrue("Expected quad accepted despite finger: " + res.summary, res.accepted);

    double[][] pred = {
      {res.cornersFullRes[0].x, res.cornersFullRes[0].y},
      {res.cornersFullRes[1].x, res.cornersFullRes[1].y},
      {res.cornersFullRes[2].x, res.cornersFullRes[2].y},
      {res.cornersFullRes[3].x, res.cornersFullRes[3].y}
    };
    double iou = BosWhitePaperQuadSolver.computeQuadIoU(pred, trueQuad);
    assertTrue("Expected outer line to jump finger with IoU >= 0.88, got " + iou, iou >= 0.88);
  }

  @Test
  public void completesStapledFoldedTopLeftCornerFromThreeCorners() {
    int w = 320;
    int h = 420;
    int[] argb = makeBlankTableCanvas(w, h);
    double[][] fullSheet = {{46, 48}, {270, 52}, {272, 372}, {48, 368}};
    drawWhiteQuadSheet(argb, w, h, fullSheet, 0xFFF5F5F5);

    // Simulate folded/missing top-left region on stapled packet (desk color shows where page
    // curled over)
    for (int y = 40; y < 160; y++) {
      for (int x = 40; x < 160; x++) {
        if ((x - 40) + (y - 40) < 110) {
          argb[y * w + x] = 0xFF523E30;
        }
      }
    }

    BosWhitePaperQuadSolver.SolveResult res =
        BosWhitePaperQuadSolver.solveFromArgb(argb, w, h, null);
    assertTrue("Expected 3-corner folded completion to accept: " + res.summary, res.accepted);

    // Recovered TL should stay near (46, 48) rather than collapsing inward to (150, 150)
    assertTrue("Recovered TL.x=" + res.cornersFullRes[0].x, res.cornersFullRes[0].x < 70.0);
    assertTrue("Recovered TL.y=" + res.cornersFullRes[0].y, res.cornersFullRes[0].y < 75.0);
  }

  @Test
  public void inwardClipAndOuterRimWhiteningBehaveCleanly() {
    int[] trim = BosScanImagePolisher.computeInwardClipPx(1200, 1700);
    assertEquals(12, trim[0]);
    assertEquals(17, trim[1]);

    int w = 100;
    int h = 100;
    int[] argb = new int[w * h];
    for (int i = 0; i < argb.length; i++) argb[i] = 0xFFFFFFFF;
    // Gray/shadow noise pixel right at outer border (x=0, y=0)
    argb[0] = 0xFF707070;
    // Center ink pixel must remain untouched
    argb[50 * w + 50] = 0xFF101010;

    BosScanImagePolisher.whitenNonWhiteOuterRim(argb, w, h);
    assertEquals(0xFFFFFFFF, argb[0]);
    assertEquals(0xFF101010, argb[50 * w + 50]);
  }
}
