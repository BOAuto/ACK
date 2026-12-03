/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.utils.ocr;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import java.util.List;

/**
 * Optional extension seam invoked when {@code OCRFragment} finishes OCR and the user proceeds.
 * Upstream builds bind a no-op returning {@code false}; flavor overlays (such as {@code ack}) can
 * intercept OCR text/words for form auto-fill without launching export or saving any file.
 */
public interface OcrCompletionHook {

  /**
   * @return {@code true} if the hook handled navigation/consumption and {@code ExportFragment}
   *     should NOT be opened.
   */
  boolean onOcrCompleted(
      @NonNull Fragment fragment, @Nullable String ocrText, @Nullable List<RecognizedWord> words);
}
