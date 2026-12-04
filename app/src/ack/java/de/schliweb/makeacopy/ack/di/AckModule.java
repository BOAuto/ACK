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
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.net.Uri;
import androidx.core.content.FileProvider;
import androidx.lifecycle.ViewModelProvider;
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
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.sync.DriveSyncConfig;
import de.schliweb.makeacopy.ack.sync.SyncedBosStoreRepository;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser;
import de.schliweb.makeacopy.ack.utils.BosShippingStrokeAnalyzer;
import de.schliweb.makeacopy.ml.docquad.DocQuadRunner;
import de.schliweb.makeacopy.ui.crop.CropViewModel;
import de.schliweb.makeacopy.ui.ocr.OCRViewModel;
import de.schliweb.makeacopy.utils.export.ExportCompletionHook;
import de.schliweb.makeacopy.utils.ocr.OcrCompletionHook;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;
import javax.inject.Singleton;

/** Hilt DI module wiring BOS repositories, session persistence, and MakeACopy OCR/export hooks. */
@Module
@InstallIn(SingletonComponent.class)
public class AckModule {

  private static final String PROCESSED_DIR_NAME = "scans/bos_processed";

  @Provides
  @Singleton
  DriveSyncConfig provideDriveSyncConfig(@ApplicationContext Context context) {
    return new DriveSyncConfig(context);
  }

  @Provides
  @Singleton
  LocalJsonBosStoreRepository provideLocalStoreRepository(@ApplicationContext Context context) {
    return new LocalJsonBosStoreRepository(context);
  }

  @Provides
  @Singleton
  SyncedBosStoreRepository provideSyncedBosStoreRepository(
      @ApplicationContext Context context,
      LocalJsonBosStoreRepository localDelegate,
      DriveSyncConfig driveSyncConfig,
      AckSessionManager sessionManager) {
    return new SyncedBosStoreRepository(context, localDelegate, driveSyncConfig, sessionManager);
  }

  @Provides
  @Singleton
  BosStoreRepository provideBosStoreRepository(SyncedBosStoreRepository syncedRepository) {
    return syncedRepository;
  }

  @Provides
  @Singleton
  BosScanJobProcessor provideBosScanJobProcessor(
      @ApplicationContext Context context,
      BosStoreRepository storeRepository,
      AckSessionManager sessionManager,
      DocQuadRunner docQuadRunner) {
    return new BosScanJobProcessor(context, storeRepository, sessionManager, docQuadRunner);
  }

  @Provides
  @Singleton
  AckSessionManager provideAckSessionManager(@ApplicationContext Context context) {
    return new AckSessionManager(context);
  }

  @Provides
  @Singleton
  ExportCompletionHook provideExportCompletionHook(
      @ApplicationContext Context context,
      BosStoreRepository storeRepository,
      AckSessionManager sessionManager) {
    return (fragment, title, pageCount, exportUri, ocrText) -> {
      String pendingTaskId = sessionManager.getPendingUploadTaskId();
      if (pendingTaskId == null || pendingTaskId.isEmpty()) {
        return;
      }
      DeliveryTask task = storeRepository.findTaskById(pendingTaskId);
      boolean isCourier =
          task != null && DeliveryTask.FULFILLMENT_COURIER.equals(task.fulfillmentType);
      String uriStr = exportUri != null ? exportUri.toString() : null;
      String effectiveTitle = title;
      if (task != null) {
        String docRef =
            (task.invoiceNumber != null && !task.invoiceNumber.trim().isEmpty())
                ? task.invoiceNumber.trim()
                : task.challanNumber;
        if (docRef != null && !docRef.trim().isEmpty()) {
          String renamed =
              BosScanJobProcessor.renameProcessedFileToDocRef(context, uriStr, docRef, "_ack");
          if (renamed != null) {
            uriStr = renamed;
          }
          effectiveTitle =
              de.schliweb.makeacopy.ack.sync.DriveSyncModels.resolveDriveFileName(
                      task, false, "pdf")
                  + " ("
                  + Math.max(1, pageCount)
                  + "p)";
        }
      }
      if (isCourier) {
        String actorPhone = sessionManager.getLoggedInPhone();
        BosUser actor = actorPhone != null ? storeRepository.findUserByPhone(actorPhone) : null;
        storeRepository.markCourierAckReceived(
            pendingTaskId,
            uriStr,
            effectiveTitle,
            ocrText,
            actorPhone,
            actor != null ? actor.name : null);
      } else {
        storeRepository.markTaskDeliveredWithAck(pendingTaskId, uriStr, effectiveTitle, ocrText);
      }
      sessionManager.setPendingUploadTaskId(null);

      if (fragment.isAdded()) {
        fragment
            .requireActivity()
            .runOnUiThread(
                () -> {
                  try {
                    NavController navController = NavHostFragment.findNavController(fragment);
                    if (isCourier) {
                      if (!navController.popBackStack(R.id.ack_invoice, false)) {
                        if (!navController.popBackStack(R.id.ack_courier, false)) {
                          navController.popBackStack(R.id.ack_warehouse, false);
                        }
                      }
                    } else {
                      navController.popBackStack(R.id.ack_driver, false);
                    }
                  } catch (IllegalStateException ignored) {
                    // Host might not have target in backstack
                  }
                });
      }
    };
  }

  @Provides
  @Singleton
  OcrCompletionHook provideOcrCompletionHook(
      @ApplicationContext Context context,
      BosStoreRepository storeRepository,
      AckSessionManager sessionManager) {
    final Gson gson = new Gson();
    return (fragment, ocrText, words) -> {
      String scanType = sessionManager.getPendingWarehouseScanType();
      if (scanType == null || scanType.isEmpty()) {
        return false;
      }
      int pageW = 0;
      int pageH = 0;
      int resolvedTotalRot = 0;
      BosShippingStrokeAnalyzer.LineRoiSampler roiSampler = null;
      boolean isDocket = BosOcrDocumentParser.DOC_TYPE_DOCKET.equals(scanType);
      if (fragment.isAdded()) {
        try {
          OCRViewModel ocrVm =
              new ViewModelProvider(fragment.requireActivity()).get(OCRViewModel.class);
          OCRViewModel.OcrUiState uiState = ocrVm.getState().getValue();
          OCRViewModel.OcrTransform tx = uiState != null ? uiState.transform() : null;
          CropViewModel cropVm =
              new ViewModelProvider(fragment.requireActivity()).get(CropViewModel.class);
          Bitmap bmp = cropVm.getImageBitmap().getValue();
          Integer ur = cropVm.getUserRotationDegrees().getValue();
          Integer br = cropVm.getBestOcrRotationDegrees().getValue();
          int totalRot = (((ur != null ? ur : 0) + (br != null ? br : 0)) % 360 + 360) % 360;
          resolvedTotalRot = totalRot;

          if (tx != null && tx.dstW() > 0 && tx.dstH() > 0) {
            pageW = tx.dstW();
            pageH = tx.dstH();
          } else if (bmp != null && !bmp.isRecycled()) {
            pageW = (totalRot % 180 == 90) ? bmp.getHeight() : bmp.getWidth();
            pageH = (totalRot % 180 == 90) ? bmp.getWidth() : bmp.getHeight();
          }
          if (!isDocket && bmp != null && !bmp.isRecycled()) {
            roiSampler = BosShippingStrokeAnalyzer.createBitmapSampler(bmp, totalRot);
          }
        } catch (RuntimeException ignored) {
          // Best-effort page dimension & ROI pixel sampling
        }
      }

      BosStore snapshot = storeRepository.getSnapshot();
      BosOcrDocumentParser.ParsedOcrDocument parsed =
          BosOcrDocumentParser.parse(
              ocrText, words, snapshot.segments, scanType, pageW, pageH, roiSampler);

      if (fragment.isAdded()) {
        String fallbackPrefix =
            isDocket
                ? "docket_" + UUID.randomUUID()
                : (BosOcrDocumentParser.DOC_TYPE_INV.equals(scanType) ? "inv_" : "dc_")
                    + UUID.randomUUID();
        String nameBase =
            !isDocket && parsed.documentNumber != null && !parsed.documentNumber.isEmpty()
                ? de.schliweb.makeacopy.ack.utils.BosValidation.toSafeFileBaseName(
                    parsed.documentNumber, fallbackPrefix)
                : fallbackPrefix;
        String processedUri =
            saveFinalProcessedBitmap(context, fragment, nameBase, resolvedTotalRot);
        parsed.processedImageUri = processedUri;
        parsed.pageCount = 1;
        if (isDocket) {
          parsed.docketCopyUri = processedUri;
        }
      }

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

  private static String saveFinalProcessedBitmap(
      Context context,
      androidx.fragment.app.Fragment fragment,
      String prefix,
      int rotationDegrees) {
    try {
      CropViewModel cropVm =
          new ViewModelProvider(fragment.requireActivity()).get(CropViewModel.class);
      Bitmap bmp = cropVm.getImageBitmap().getValue();
      if (bmp == null || bmp.isRecycled()) return null;

      Bitmap toSave = bmp;
      if (rotationDegrees != 0) {
        Matrix m = new Matrix();
        m.postRotate(rotationDegrees);
        toSave = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
      }

      File dir = new File(context.getFilesDir(), PROCESSED_DIR_NAME);
      if (!dir.isDirectory() && !dir.mkdirs()) {
        if (toSave != bmp && !toSave.isRecycled()) toSave.recycle();
        return null;
      }
      File out = new File(dir, prefix + ".jpg");
      try (FileOutputStream fos = new FileOutputStream(out)) {
        toSave.compress(Bitmap.CompressFormat.JPEG, 88, fos);
        fos.flush();
      } finally {
        if (toSave != bmp && !toSave.isRecycled()) {
          toSave.recycle();
        }
      }
      Uri contentUri =
          FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", out);
      return contentUri.toString();
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }
}
