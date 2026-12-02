/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.utils.export;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

/**
 * Optional extension seam invoked after {@code ExportFragment} completes a document export.
 * Upstream builds bind a no-op implementation; flavor overlays (such as {@code ack}) can attach
 * exported documents to external workflows without modifying {@code ExportFragment}.
 */
public interface ExportCompletionHook {

  /**
   * Called on the main thread when a document export succeeds and is handed to library indexing.
   *
   * @param fragment the exporting {@link Fragment} (used for navigation context if needed)
   * @param title exported document display title
   * @param pageCount number of exported pages
   * @param exportUri destination {@link Uri} of the exported PDF or image
   * @param ocrText recognized OCR text associated with the exported pages, if any
   */
  void onExportCompleted(
      @NonNull Fragment fragment,
      @Nullable String title,
      int pageCount,
      @Nullable Uri exportUri,
      @Nullable String ocrText);
}
