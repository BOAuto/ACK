/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.di;

import dagger.Module;
import dagger.Provides;
import dagger.hilt.InstallIn;
import dagger.hilt.components.SingletonComponent;
import de.schliweb.makeacopy.utils.export.ExportCompletionHook;
import de.schliweb.makeacopy.utils.ocr.OcrCompletionHook;
import javax.inject.Singleton;

/**
 * Default no-op {@link ExportCompletionHook} and {@link OcrCompletionHook} bindings for the {@code
 * upstream} product flavor.
 */
@Module
@InstallIn(SingletonComponent.class)
public class UpstreamExportHookModule {

  @Provides
  @Singleton
  ExportCompletionHook provideExportCompletionHook() {
    return (fragment, title, pageCount, exportUri, ocrText) -> {};
  }

  @Provides
  @Singleton
  OcrCompletionHook provideOcrCompletionHook() {
    return (fragment, ocrText, words) -> false;
  }
}
