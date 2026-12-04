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

import android.graphics.Bitmap;
import androidx.annotation.NonNull;
import de.schliweb.makeacopy.utils.export.PageFormat;
import de.schliweb.makeacopy.utils.geom.Point;
import de.schliweb.makeacopy.utils.image.ImageOps;

/**
 * Post-warp scanner polish: applies MakeACopy's perspective correction, clips an ~1 mm inward
 * margin ({@code 1%}) to remove extreme edge noise, brightens white paper via {@link
 * ImageOps#enhance}, and whitens residual non-white outer border pixels.
 */
public final class BosScanImagePolisher {

  private static final float INWARD_CLIP_FRACTION = 0.01f;
  private static final float OUTER_RIM_WHITEN_FRACTION = 0.015f;

  private BosScanImagePolisher() {}

  /**
   * Computes pixel trim counts {@code [trimX, trimY]} for a warped page of size {@code width x
   * height} corresponding to roughly 1 mm on A4.
   */
  @NonNull
  public static int[] computeInwardClipPx(int width, int height) {
    if (width < 120 || height < 120) {
      return new int[] {0, 0};
    }
    int tx = Math.max(2, Math.round(width * INWARD_CLIP_FRACTION));
    int ty = Math.max(2, Math.round(height * INWARD_CLIP_FRACTION));
    if (width - 2 * tx < 100 || height - 2 * ty < 100) {
      return new int[] {0, 0};
    }
    return new int[] {tx, ty};
  }

  /** Whitens dark outer border pixels in an ARGB buffer while leaving interior ink untouched. */
  public static void whitenNonWhiteOuterRim(@NonNull int[] argb, int w, int h) {
    if (w < 64 || h < 64 || argb.length < w * h) return;
    int rimX = Math.max(2, Math.round(w * OUTER_RIM_WHITEN_FRACTION));
    int rimY = Math.max(2, Math.round(h * OUTER_RIM_WHITEN_FRACTION));
    for (int y = 0; y < h; y++) {
      boolean nearVerticalEdge = y < rimY || y >= h - rimY;
      int rowOff = y * w;
      for (int x = 0; x < w; x++) {
        boolean nearHorizontalEdge = x < rimX || x >= w - rimX;
        if (!nearVerticalEdge && !nearHorizontalEdge) continue;
        int px = argb[rowOff + x];
        int r = (px >>> 16) & 0xFF;
        int g = (px >>> 8) & 0xFF;
        int b = px & 0xFF;
        int luma = (r * 77 + g * 150 + b * 29) >>> 8;
        int chroma = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
        // Only suppress border slivers / colored edge noise, not sharp near-black printed
        // characters
        if (luma < 175 && (luma > 55 || chroma > 28)) {
          argb[rowOff + x] = 0xFFFFFFFF;
        }
      }
    }
  }

  /**
   * Applies MakeACopy perspective correction, 1 mm inward trim, white-paper scanner polish, and
   * outer-rim noise whitening. Caller owns the returned {@link Bitmap}.
   */
  @NonNull
  public static Bitmap warpTrimAndPolish(
      @NonNull Bitmap rawFullBitmap, @NonNull Point[] cornersFullRes) {
    Bitmap warped =
        ImageOps.applyPerspectiveCorrection(
            rawFullBitmap,
            cornersFullRes,
            ImageOps.WarpMode.AUTO_PROJECTIVE,
            PageFormat.A4.shortOverLong);

    Bitmap trimmed = warped;
    int[] trim = computeInwardClipPx(warped.getWidth(), warped.getHeight());
    if (trim[0] > 0 && trim[1] > 0) {
      Bitmap cropped =
          Bitmap.createBitmap(
              warped,
              trim[0],
              trim[1],
              warped.getWidth() - 2 * trim[0],
              warped.getHeight() - 2 * trim[1]);
      if (warped != rawFullBitmap && cropped != warped) {
        warped.recycle();
      }
      trimmed = cropped;
    }

    Bitmap enhanced = ImageOps.enhance(trimmed, true);
    if (enhanced == null) {
      enhanced = trimmed;
    } else if (trimmed != rawFullBitmap && enhanced != trimmed) {
      trimmed.recycle();
    }

    int w = enhanced.getWidth();
    int h = enhanced.getHeight();
    Bitmap mutable = enhanced.isMutable() ? enhanced : enhanced.copy(Bitmap.Config.ARGB_8888, true);
    if (enhanced != rawFullBitmap && mutable != enhanced) {
      enhanced.recycle();
    }
    int[] argb = new int[w * h];
    mutable.getPixels(argb, 0, w, 0, 0, w, h);
    whitenNonWhiteOuterRim(argb, w, h);
    mutable.setPixels(argb, 0, w, 0, 0, w, h);
    return mutable;
  }
}
