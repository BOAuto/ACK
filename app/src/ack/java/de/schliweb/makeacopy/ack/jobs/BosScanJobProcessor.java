/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.jobs;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.exifinterface.media.ExifInterface;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.scanner.BosScanImagePolisher;
import de.schliweb.makeacopy.ack.scanner.BosWhitePaperQuadSolver;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser;
import de.schliweb.makeacopy.ack.utils.BosShippingStrokeAnalyzer;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.ml.docquad.DocQuadRunner;
import de.schliweb.makeacopy.utils.export.PageFormat;
import de.schliweb.makeacopy.utils.export.PdfCreator;
import de.schliweb.makeacopy.utils.image.DocumentCleanupMode;
import de.schliweb.makeacopy.utils.ocr.OCRHelper;
import de.schliweb.makeacopy.utils.ocr.RecognizedWord;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Durable background scan processor for 1-tap captured single- and multi-page documents. Solves
 * white-paper corners (including 3-corner folded/stapled top edges and finger-bridging), trims 1 mm
 * inward, polishes to scanner-white, builds A4 PDF / OCR output, updates the BOS store + Drive
 * queue, and automatically removes all local raw temporary captures.
 */
public class BosScanJobProcessor {

  public static final String MODE_DRIVER_ACK = "DRIVER_ACK";
  public static final String MODE_COURIER_ACK = "COURIER_ACK";
  public static final String MODE_COURIER_DOCKET = "COURIER_DOCKET";
  public static final String MODE_WAREHOUSE_INV = "WAREHOUSE_INV";
  public static final String MODE_WAREHOUSE_DC = "WAREHOUSE_DC";

  private static final String ACK_DATA_DIR = "ack_data";
  private static final String CAPTURE_QUEUE_DIR = "capture_queue";
  private static final String JOBS_FILE = "pending_scan_jobs.json";
  private static final String PROCESSED_SUBDIR = "scans/bos_processed";

  public static class ScanJob {
    public String jobId;
    public String mode;
    @Nullable public String taskId;
    @Nullable public String actorPhone;
    @Nullable public String actorName;
    public List<String> rawImagePaths = new ArrayList<>();
    public long createdAtEpochMs;
  }

  public static final class ScanJobStatus {
    public static final String STATE_IDLE = "IDLE";
    public static final String STATE_PROCESSING = "PROCESSING";
    public static final String STATE_COMPLETED = "COMPLETED";
    public static final String STATE_FAILED_NEEDS_MANUAL = "FAILED_NEEDS_MANUAL";

    public final String state;
    @Nullable public final String mode;
    @Nullable public final String taskId;
    @NonNull public final String message;
    public final int pendingCount;

    public ScanJobStatus(
        @NonNull String state,
        @Nullable String mode,
        @Nullable String taskId,
        @NonNull String message,
        int pendingCount) {
      this.state = state;
      this.mode = mode;
      this.taskId = taskId;
      this.message = message;
      this.pendingCount = pendingCount;
    }
  }

  private final Context appContext;
  private final BosStoreRepository storeRepository;
  private final AckSessionManager sessionManager;
  private final DocQuadRunner docQuadRunner;
  private final File queueFile;
  private final Object lock = new Object();
  private final ExecutorService executor = Executors.newSingleThreadExecutor();
  private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
  private final MutableLiveData<ScanJobStatus> statusLiveData =
      new MutableLiveData<>(new ScanJobStatus(ScanJobStatus.STATE_IDLE, null, null, "", 0));
  private final MutableLiveData<Long> warehouseScanResultTick = new MutableLiveData<>(0L);

  public BosScanJobProcessor(
      @NonNull Context appContext,
      @NonNull BosStoreRepository storeRepository,
      @NonNull AckSessionManager sessionManager,
      @NonNull DocQuadRunner docQuadRunner) {
    this.appContext = appContext.getApplicationContext();
    this.storeRepository = storeRepository;
    this.sessionManager = sessionManager;
    this.docQuadRunner = docQuadRunner;
    this.queueFile = new File(new File(this.appContext.getFilesDir(), ACK_DATA_DIR), JOBS_FILE);
    executor.execute(this::cleanupOrphansAndDrain);
  }

  @NonNull
  public File createJobCaptureDir(@NonNull String jobId) {
    File base = new File(new File(appContext.getFilesDir(), ACK_DATA_DIR), CAPTURE_QUEUE_DIR);
    File jobDir = new File(base, jobId);
    if (!jobDir.isDirectory()) {
      jobDir.mkdirs();
    }
    return jobDir;
  }

  @NonNull
  public LiveData<ScanJobStatus> observeStatus() {
    return statusLiveData;
  }

  @NonNull
  public LiveData<Long> observeWarehouseScanReadyTick() {
    return warehouseScanResultTick;
  }

  public void enqueueJob(@NonNull ScanJob job) {
    if (job.rawImagePaths == null || job.rawImagePaths.isEmpty()) return;
    int totalPending;
    synchronized (lock) {
      List<ScanJob> jobs = readJobsLocked();
      jobs.add(job);
      writeJobsLocked(jobs);
      totalPending = jobs.size();
    }
    statusLiveData.postValue(
        new ScanJobStatus(
            ScanJobStatus.STATE_PROCESSING,
            job.mode,
            job.taskId,
            "Processing " + job.rawImagePaths.size() + " captured page(s) in background...",
            totalPending));
    executor.execute(this::drainQueue);
  }

  private void cleanupOrphansAndDrain() {
    Set<String> activeIds = new HashSet<>();
    synchronized (lock) {
      for (ScanJob j : readJobsLocked()) {
        if (j.jobId != null) activeIds.add(j.jobId);
      }
    }
    File base = new File(new File(appContext.getFilesDir(), ACK_DATA_DIR), CAPTURE_QUEUE_DIR);
    File[] children = base.listFiles();
    if (children != null) {
      for (File dir : children) {
        if (dir.isDirectory() && !activeIds.contains(dir.getName())) {
          deleteRecursively(dir);
        }
      }
    }
    drainQueue();
  }

  private void drainQueue() {
    while (true) {
      ScanJob head;
      int remaining;
      synchronized (lock) {
        List<ScanJob> jobs = readJobsLocked();
        if (jobs.isEmpty()) {
          return;
        }
        head = jobs.get(0);
        remaining = jobs.size();
      }

      statusLiveData.postValue(
          new ScanJobStatus(
              ScanJobStatus.STATE_PROCESSING,
              head.mode,
              head.taskId,
              "Processing " + head.rawImagePaths.size() + " page(s)...",
              remaining));

      try {
        processSingleJob(head);
        statusLiveData.postValue(
            new ScanJobStatus(
                ScanJobStatus.STATE_COMPLETED,
                head.mode,
                head.taskId,
                buildCompletionMessage(head),
                Math.max(0, remaining - 1)));
      } catch (Exception ex) {
        String msg =
            ex.getMessage() != null && !ex.getMessage().isEmpty()
                ? ex.getMessage()
                : "Auto-crop uncertain — tap Manual Crop Scan";
        statusLiveData.postValue(
            new ScanJobStatus(
                ScanJobStatus.STATE_FAILED_NEEDS_MANUAL,
                head.mode,
                head.taskId,
                msg,
                Math.max(0, remaining - 1)));
      } finally {
        // Always remove raw camera captures after job execution (or permanent failure)
        cleanupJobRawFiles(head);
        synchronized (lock) {
          List<ScanJob> jobs = readJobsLocked();
          if (!jobs.isEmpty() && head.jobId.equals(jobs.get(0).jobId)) {
            jobs.remove(0);
            writeJobsLocked(jobs);
          }
        }
      }
    }
  }

  private void processSingleJob(@NonNull ScanJob job) throws IOException {
    File outDir = new File(appContext.getFilesDir(), PROCESSED_SUBDIR);
    if (!outDir.isDirectory() && !outDir.mkdirs()) {
      throw new IOException("Cannot create processed output folder");
    }

    List<File> pageFiles = new ArrayList<>();
    try {
      for (int i = 0; i < job.rawImagePaths.size(); i++) {
        Bitmap upright = decodeUprightBounded(job.rawImagePaths.get(i), 2400);
        if (upright == null) {
          throw new IOException("Unable to read captured image page " + (i + 1));
        }

        Bitmap polished = null;
        try {
          BosWhitePaperQuadSolver.SolveResult solved =
              BosWhitePaperQuadSolver.solve(appContext, upright, docQuadRunner);
          if (!solved.accepted || solved.cornersFullRes == null) {
            throw new IOException(
                "Could not lock white paper edges cleanly on page "
                    + (i + 1)
                    + " — please use Manual Crop Scan");
          }
          polished = BosScanImagePolisher.warpTrimAndPolish(upright, solved.cornersFullRes);
        } finally {
          if (polished != upright && !upright.isRecycled()) {
            upright.recycle();
          }
        }

        File pageOut = new File(outDir, job.jobId + "_page_" + i + ".jpg");
        try (FileOutputStream fos = new FileOutputStream(pageOut)) {
          polished.compress(Bitmap.CompressFormat.JPEG, 88, fos);
          fos.flush();
        } finally {
          if (!polished.isRecycled()) {
            polished.recycle();
          }
        }
        pageFiles.add(pageOut);
      }

      if (MODE_DRIVER_ACK.equals(job.mode) || MODE_COURIER_ACK.equals(job.mode)) {
        finalizeAckPdfJob(job, outDir, pageFiles);
      } else if (MODE_COURIER_DOCKET.equals(job.mode)) {
        finalizeDocketJob(job, outDir, pageFiles);
      } else if (MODE_WAREHOUSE_INV.equals(job.mode) || MODE_WAREHOUSE_DC.equals(job.mode)) {
        finalizeWarehouseOcrJob(job, outDir, pageFiles);
      }
    } finally {
      for (File pf : pageFiles) {
        if (pf.exists()) {
          pf.delete();
        }
      }
    }
  }

  private void finalizeAckPdfJob(
      @NonNull ScanJob job, @NonNull File outDir, @NonNull List<File> pageFiles)
      throws IOException {
    if (job.taskId == null || job.taskId.trim().isEmpty()) {
      throw new IOException("Missing taskId for ACK job");
    }
    DeliveryTask task = storeRepository.findTaskById(job.taskId);
    String docRef = resolveTaskDocRef(task);
    String baseName =
        docRef != null
            ? BosValidation.toSafeFileBaseName(docRef, "ack_" + job.jobId) + "_ack"
            : "ack_" + job.jobId;
    File pdfFile = new File(outDir, baseName + ".pdf");
    writeOrderedPdf(pdfFile, pageFiles, null);

    Uri providerUri =
        FileProvider.getUriForFile(
            appContext, appContext.getPackageName() + ".fileprovider", pdfFile);
    String title = pdfFile.getName() + " (" + pageFiles.size() + "p)";
    if (MODE_COURIER_ACK.equals(job.mode)) {
      String actorPhone = job.actorPhone;
      String actorName = job.actorName;
      if (actorPhone == null) {
        actorPhone = sessionManager.getLoggedInPhone();
      }
      if (actorName == null && actorPhone != null) {
        BosUser u = storeRepository.findUserByPhone(actorPhone);
        if (u != null) actorName = u.name;
      }
      storeRepository.markCourierAckReceived(
          job.taskId, providerUri.toString(), title, null, actorPhone, actorName);
    } else {
      storeRepository.markTaskDeliveredWithAck(job.taskId, providerUri.toString(), title, null);
    }
  }

  private void writeOrderedPdf(
      @NonNull File pdfFile,
      @NonNull List<File> pageFiles,
      @Nullable List<List<RecognizedWord>> wordsPerPage)
      throws IOException {
    if (pdfFile.exists() && !pdfFile.delete()) {
      // Fall back cleanly by overwriting or creating timestamped sibling
      pdfFile = new File(pdfFile.getParentFile(), "tmp_" + pdfFile.getName());
    }
    PdfCreator.PageSource source =
        new PdfCreator.PageSource() {
          @Override
          public int getPageCount() {
            return pageFiles.size();
          }

          @Override
          public Bitmap loadBitmap(int index) {
            return BitmapFactory.decodeFile(pageFiles.get(index).getAbsolutePath());
          }

          @Override
          public List<RecognizedWord> loadWords(int index) {
            if (wordsPerPage != null && index >= 0 && index < wordsPerPage.size()) {
              List<RecognizedWord> list = wordsPerPage.get(index);
              return list != null ? list : Collections.emptyList();
            }
            return Collections.emptyList();
          }

          @Override
          public void releasePage(int index, Bitmap page) {
            if (page != null && !page.isRecycled()) {
              page.recycle();
            }
          }
        };

    Uri written =
        PdfCreator.createSearchablePdf(
            appContext,
            source,
            Uri.fromFile(pdfFile),
            84,
            false,
            false,
            200,
            null,
            PageFormat.A4,
            DocumentCleanupMode.ORIGINAL);
    if (written == null || !pdfFile.isFile() || pdfFile.length() == 0) {
      throw new IOException("Failed building A4 PDF");
    }
  }

  @Nullable
  private static String resolveTaskDocRef(@Nullable DeliveryTask task) {
    if (task == null) return null;
    if (task.invoiceNumber != null && !task.invoiceNumber.trim().isEmpty()) {
      return task.invoiceNumber.trim();
    }
    if (task.challanNumber != null && !task.challanNumber.trim().isEmpty()) {
      return task.challanNumber.trim();
    }
    return null;
  }

  private void finalizeDocketJob(
      @NonNull ScanJob job, @NonNull File outDir, @NonNull List<File> pageFiles)
      throws IOException {
    File docketOut = new File(outDir, "docket_" + job.jobId + ".jpg");
    File first = pageFiles.get(0);
    if (!first.renameTo(docketOut)) {
      copyFile(first, docketOut);
    }
    Uri providerUri =
        FileProvider.getUriForFile(
            appContext, appContext.getPackageName() + ".fileprovider", docketOut);
    BosOcrDocumentParser.ParsedOcrDocument parsed = new BosOcrDocumentParser.ParsedOcrDocument();
    parsed.docType = BosOcrDocumentParser.DOC_TYPE_DOCKET;
    parsed.docketCopyUri = providerUri.toString();
    parsed.processedImageUri = providerUri.toString();
    parsed.pageCount = 1;
    sessionManager.setPendingWarehouseOcrResultJson(gson.toJson(parsed));
    sessionManager.setPendingWarehouseScanType(null);
    long prev =
        warehouseScanResultTick.getValue() != null ? warehouseScanResultTick.getValue() : 0L;
    warehouseScanResultTick.postValue(prev + 1L);
  }

  private void finalizeWarehouseOcrJob(
      @NonNull ScanJob job, @NonNull File outDir, @NonNull List<File> pageFiles)
      throws IOException {
    String scanType =
        MODE_WAREHOUSE_INV.equals(job.mode)
            ? BosOcrDocumentParser.DOC_TYPE_INV
            : BosOcrDocumentParser.DOC_TYPE_DC;
    BosStore snapshot = storeRepository.getSnapshot();

    List<BosOcrDocumentParser.ParsedOcrDocument> perPageParsed = new ArrayList<>();
    List<List<RecognizedWord>> wordsPerPage = new ArrayList<>();

    try (OCRHelper ocr = new OCRHelper(appContext)) {
      ocr.setLanguage("latin");
      ocr.setPaddleHighQualityDetectionEnabled(true);
      for (int i = 0; i < pageFiles.size(); i++) {
        Bitmap pageBmp = BitmapFactory.decodeFile(pageFiles.get(i).getAbsolutePath());
        if (pageBmp == null) {
          throw new IOException("Failed loading polished page " + (i + 1));
        }
        try {
          OCRHelper.OcrResultWords result = ocr.runOcrWithWords(pageBmp);
          wordsPerPage.add(result.words != null ? result.words : Collections.emptyList());
          BosShippingStrokeAnalyzer.LineRoiSampler sampler =
              BosShippingStrokeAnalyzer.createBitmapSampler(pageBmp, 0);
          BosOcrDocumentParser.ParsedOcrDocument parsedPage =
              BosOcrDocumentParser.parse(
                  result.text,
                  result.words,
                  snapshot.segments,
                  scanType,
                  pageBmp.getWidth(),
                  pageBmp.getHeight(),
                  sampler);
          perPageParsed.add(parsedPage);
        } finally {
          if (!pageBmp.isRecycled()) {
            pageBmp.recycle();
          }
        }
      }
    }

    BosOcrDocumentParser.ParsedOcrDocument merged =
        BosOcrDocumentParser.mergeMultiPageResults(perPageParsed, scanType);

    String fallbackPrefix =
        (BosOcrDocumentParser.DOC_TYPE_INV.equals(scanType) ? "inv_" : "dc_") + job.jobId;
    String baseName = BosValidation.toSafeFileBaseName(merged.documentNumber, fallbackPrefix);
    File pdfOut = new File(outDir, baseName + ".pdf");
    writeOrderedPdf(pdfOut, pageFiles, wordsPerPage);
    pruneOldPreviews(outDir, "inv_", 24);
    pruneOldPreviews(outDir, "dc_", 24);

    Uri pdfUri =
        FileProvider.getUriForFile(
            appContext, appContext.getPackageName() + ".fileprovider", pdfOut);
    merged.processedImageUri = pdfUri.toString();
    sessionManager.setPendingWarehouseOcrResultJson(gson.toJson(merged));
    sessionManager.setPendingWarehouseScanType(null);
    long prev =
        warehouseScanResultTick.getValue() != null ? warehouseScanResultTick.getValue() : 0L;
    warehouseScanResultTick.postValue(prev + 1L);
  }

  /**
   * Ensures a local processed scan file is saved under the confirmed Document Reference Number
   * (e.g. {@code BOSI_00123_26-27_1.pdf} or {@code BOSI_00123_26-27_docket.jpg}) and returns its
   * shareable {@link FileProvider} URI string.
   */
  @Nullable
  public static String renameProcessedFileToDocRef(
      @NonNull Context context,
      @Nullable String uriStr,
      @Nullable String docRef,
      @Nullable String suffix) {
    if (uriStr == null || uriStr.trim().isEmpty()) return uriStr;
    if (docRef == null || docRef.trim().isEmpty()) return uriStr;
    String safeBase = BosValidation.toSafeFileBaseName(docRef, "");
    if (safeBase.isEmpty()) return uriStr;

    String lower = uriStr.toLowerCase(java.util.Locale.ROOT);
    String ext = lower.endsWith(".pdf") ? ".pdf" : ".jpg";
    String tail = (suffix != null && !suffix.isEmpty()) ? suffix : "";
    String targetName = safeBase + tail + ext;

    File outDir = new File(context.getFilesDir(), PROCESSED_SUBDIR);
    if (!outDir.isDirectory() && !outDir.mkdirs()) return uriStr;
    File dst = new File(outDir, targetName);
    if (uriStr.endsWith("/" + targetName)) {
      return uriStr;
    }

    try {
      Uri srcUri = Uri.parse(uriStr);
      try (java.io.InputStream is =
          "file".equalsIgnoreCase(srcUri.getScheme()) && srcUri.getPath() != null
              ? new FileInputStream(srcUri.getPath())
              : context.getContentResolver().openInputStream(srcUri)) {
        if (is == null) return uriStr;
        if (dst.exists()) dst.delete();
        try (FileOutputStream fos = new FileOutputStream(dst)) {
          byte[] buf = new byte[8192];
          int n;
          while ((n = is.read(buf)) != -1) {
            fos.write(buf, 0, n);
          }
          fos.flush();
        }
      }
      Uri contentUri =
          FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", dst);
      return contentUri.toString();
    } catch (IOException | SecurityException | IllegalArgumentException ex) {
      return uriStr;
    }
  }

  private static void pruneOldPreviews(@NonNull File dir, @NonNull String prefix, int keepCount) {
    File[] matches = dir.listFiles((d, name) -> name != null && name.startsWith(prefix));
    if (matches == null || matches.length <= keepCount) return;
    java.util.Arrays.sort(
        matches, java.util.Comparator.comparingLong(File::lastModified).reversed());
    for (int i = keepCount; i < matches.length; i++) {
      matches[i].delete();
    }
  }

  @Nullable
  private static Bitmap decodeUprightBounded(@NonNull String path, int maxEdgePx) {
    File f = new File(path);
    if (!f.isFile()) return null;

    int rotationDeg = 0;
    boolean flipH = false;
    try {
      ExifInterface exif = new ExifInterface(path);
      int orient =
          exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
      switch (orient) {
        case ExifInterface.ORIENTATION_ROTATE_90 -> rotationDeg = 90;
        case ExifInterface.ORIENTATION_ROTATE_180 -> rotationDeg = 180;
        case ExifInterface.ORIENTATION_ROTATE_270 -> rotationDeg = 270;
        case ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> flipH = true;
        case ExifInterface.ORIENTATION_TRANSPOSE -> {
          rotationDeg = 90;
          flipH = true;
        }
        case ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
          rotationDeg = 180;
          flipH = true;
        }
        case ExifInterface.ORIENTATION_TRANSVERSE -> {
          rotationDeg = 270;
          flipH = true;
        }
        default -> rotationDeg = 0;
      }
    } catch (IOException ignored) {
      rotationDeg = 0;
    }

    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(path, bounds);
    int longEdge = Math.max(bounds.outWidth, bounds.outHeight);
    int sampleSize = 1;
    while (longEdge / sampleSize > maxEdgePx * 2) {
      sampleSize *= 2;
    }

    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inSampleSize = Math.max(1, sampleSize);
    opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
    Bitmap raw = BitmapFactory.decodeFile(path, opts);
    if (raw == null) return null;

    if (rotationDeg == 0 && !flipH) {
      return raw;
    }
    Matrix m = new Matrix();
    if (flipH) {
      m.postScale(-1f, 1f);
    }
    if (rotationDeg != 0) {
      m.postRotate(rotationDeg);
    }
    Bitmap rotated = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
    if (rotated != raw && !raw.isRecycled()) {
      raw.recycle();
    }
    return rotated;
  }

  private void cleanupJobRawFiles(@NonNull ScanJob job) {
    if (job.rawImagePaths != null) {
      for (String p : job.rawImagePaths) {
        if (p != null) {
          File f = new File(p);
          if (f.exists()) f.delete();
        }
      }
    }
    if (job.jobId != null && !job.jobId.trim().isEmpty()) {
      File dir =
          new File(
              new File(new File(appContext.getFilesDir(), ACK_DATA_DIR), CAPTURE_QUEUE_DIR),
              job.jobId);
      deleteRecursively(dir);
    }
  }

  private static void deleteRecursively(@Nullable File file) {
    if (file == null || !file.exists()) return;
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children != null) {
        for (File c : children) deleteRecursively(c);
      }
    }
    file.delete();
  }

  private static void copyFile(@NonNull File src, @NonNull File dst) throws IOException {
    try (FileInputStream fis = new FileInputStream(src);
        FileOutputStream fos = new FileOutputStream(dst)) {
      byte[] buf = new byte[8192];
      int n;
      while ((n = fis.read(buf)) != -1) {
        fos.write(buf, 0, n);
      }
      fos.flush();
    }
  }

  @NonNull
  private static String buildCompletionMessage(@NonNull ScanJob job) {
    if (MODE_WAREHOUSE_INV.equals(job.mode)) {
      return "Invoice OCR ready & temp photos removed";
    }
    if (MODE_WAREHOUSE_DC.equals(job.mode)) {
      return "Challan OCR ready & temp photos removed";
    }
    if (MODE_COURIER_DOCKET.equals(job.mode)) {
      return "Docket copy attached & temp photos removed";
    }
    return "A4 PDF built, task updated & raw photos discarded";
  }

  private List<ScanJob> readJobsLocked() {
    if (!queueFile.isFile() || queueFile.length() == 0) {
      return new ArrayList<>();
    }
    try (FileInputStream fis = new FileInputStream(queueFile);
        InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
      Type t = new TypeToken<List<ScanJob>>() {}.getType();
      List<ScanJob> list = gson.fromJson(reader, t);
      return list != null ? new ArrayList<>(list) : new ArrayList<>();
    } catch (IOException | RuntimeException ex) {
      return new ArrayList<>();
    }
  }

  private void writeJobsLocked(@NonNull List<ScanJob> jobs) {
    File parent = queueFile.getParentFile();
    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
      return;
    }
    File tmp = new File(queueFile.getParentFile(), queueFile.getName() + ".tmp");
    try (FileOutputStream fos = new FileOutputStream(tmp);
        OutputStreamWriter writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
      gson.toJson(jobs, writer);
      writer.flush();
      if (queueFile.exists() && !queueFile.delete()) {
        return;
      }
      tmp.renameTo(queueFile);
    } catch (IOException ignored) {
      // Best-effort durable job persistence
    }
  }
}
