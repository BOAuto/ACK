/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.di;

import android.content.Context;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import com.google.gson.Gson;
import dagger.Module;
import dagger.Provides;
import dagger.hilt.InstallIn;
import dagger.hilt.android.qualifiers.ApplicationContext;
import dagger.hilt.components.SingletonComponent;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser;
import de.schliweb.makeacopy.utils.export.ExportCompletionHook;
import de.schliweb.makeacopy.utils.ocr.OcrCompletionHook;
import javax.inject.Singleton;

/** Hilt DI module wiring BOS repositories, session persistence, and MakeACopy OCR/export hooks. */
@Module
@InstallIn(SingletonComponent.class)
public class AckModule {

  @Provides
  @Singleton
  BosStoreRepository provideBosStoreRepository(@ApplicationContext Context context) {
    return new LocalJsonBosStoreRepository(context);
  }

  @Provides
  @Singleton
  AckSessionManager provideAckSessionManager(@ApplicationContext Context context) {
    return new AckSessionManager(context);
  }

  @Provides
  @Singleton
  ExportCompletionHook provideExportCompletionHook(
      BosStoreRepository storeRepository, AckSessionManager sessionManager) {
    return (fragment, title, pageCount, exportUri, ocrText) -> {
      String pendingTaskId = sessionManager.getPendingUploadTaskId();
      if (pendingTaskId == null || pendingTaskId.isEmpty()) {
        return;
      }
      storeRepository.markTaskDeliveredWithAck(
          pendingTaskId, exportUri != null ? exportUri.toString() : null, title, ocrText);
      sessionManager.setPendingUploadTaskId(null);
      if (fragment.isAdded()) {
        fragment
            .requireActivity()
            .runOnUiThread(
                () -> {
                  try {
                    NavController navController = NavHostFragment.findNavController(fragment);
                    navController.popBackStack(R.id.ack_driver, false);
                  } catch (IllegalStateException ignored) {
                    // Host might not have ack_driver in backstack
                  }
                });
      }
    };
  }

  @Provides
  @Singleton
  OcrCompletionHook provideOcrCompletionHook(
      BosStoreRepository storeRepository, AckSessionManager sessionManager) {
    final Gson gson = new Gson();
    return (fragment, ocrText, words) -> {
      String scanType = sessionManager.getPendingWarehouseScanType();
      if (scanType == null || scanType.isEmpty()) {
        return false;
      }
      BosStore snapshot = storeRepository.getSnapshot();
      BosOcrDocumentParser.ParsedOcrDocument parsed =
          BosOcrDocumentParser.parse(ocrText, words, snapshot.segments, scanType);
      sessionManager.setPendingWarehouseOcrResultJson(gson.toJson(parsed));
      sessionManager.setPendingWarehouseScanType(null);

      if (fragment.isAdded()) {
        try {
          NavController navController = NavHostFragment.findNavController(fragment);
          navController.popBackStack(R.id.ack_warehouse, false);
        } catch (IllegalStateException ignored) {
          // Ignore if ack_warehouse is not on backstack
        }
      }
      return true;
    };
  }
}
