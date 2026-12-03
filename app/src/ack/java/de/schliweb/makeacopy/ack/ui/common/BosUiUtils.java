/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.common;

import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Shared UI helpers ensuring BOS edge-to-edge screens never overlap system status or nav bars. */
public final class BosUiUtils {

  private BosUiUtils() {}

  /**
   * Applies top system bar padding to {@code topBar} (when present) and bottom system-bar / IME
   * clearance to {@code bottomPaddingTarget} (and optional bottom margin clearance to {@code
   * bottomMarginTarget}, e.g., a floating action button).
   */
  public static void applySystemBarInsets(
      @NonNull View root,
      @Nullable View topBar,
      @Nullable View bottomPaddingTarget,
      @Nullable View bottomMarginTarget) {
    final int topPadLeft = topBar != null ? topBar.getPaddingLeft() : 0;
    final int topPadTop = topBar != null ? topBar.getPaddingTop() : 0;
    final int topPadRight = topBar != null ? topBar.getPaddingRight() : 0;
    final int topPadBottom = topBar != null ? topBar.getPaddingBottom() : 0;

    final int botPadLeft = bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingLeft() : 0;
    final int botPadTop = bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingTop() : 0;
    final int botPadRight = bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingRight() : 0;
    final int botPadBottom =
        bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingBottom() : 0;

    final int baseBottomMargin;
    if (bottomMarginTarget != null
        && bottomMarginTarget.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
      baseBottomMargin =
          ((ViewGroup.MarginLayoutParams) bottomMarginTarget.getLayoutParams()).bottomMargin;
    } else {
      baseBottomMargin = 0;
    }

    ViewCompat.setOnApplyWindowInsetsListener(
        root,
        (v, insets) -> {
          Insets sys =
              insets.getInsets(
                  WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
          if (topBar != null) {
            topBar.setPadding(topPadLeft, topPadTop + sys.top, topPadRight, topPadBottom);
          }
          if (bottomPaddingTarget != null) {
            bottomPaddingTarget.setPadding(
                botPadLeft, botPadTop, botPadRight, botPadBottom + sys.bottom);
          }
          if (bottomMarginTarget != null
              && bottomMarginTarget.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp =
                (ViewGroup.MarginLayoutParams) bottomMarginTarget.getLayoutParams();
            lp.bottomMargin = baseBottomMargin + sys.bottom;
            bottomMarginTarget.setLayoutParams(lp);
          }
          return insets;
        });
    ViewCompat.requestApplyInsets(root);
  }
}
