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
import de.schliweb.makeacopy.ack.data.ScannerSavedRecord;
import de.schliweb.makeacopy.ack.scanner.BosScanImagePolisher;
import de.schliweb.makeacopy.ack.scanner.BosWhitePaperQuadSolver;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser;
import de.schliweb.makeacopy.ack.utils.BosShippingStrokeAnalyzer;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.ack.utils.ScannerDocumentClassifier;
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
import java.util.UUID;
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
  public static final String MODE_SCANNER_INV = "SCANNER_INV";
  public static final String MODE_SCANNER_DC = "SCANNER_DC";

  public static final String JOB_STATUS_QUEUED = "QUEUED";
  public static final String JOB_STATUS_PROCESSING = "PROCESSING";
  public static final String JOB_STATUS_FAILED = "FAILED";

  private static final String ACK_DATA_DIR = "ack_data";
  private static final String CAPTURE_QUEUE_DIR = "capture_queue";
  private static final String JOBS_FILE = "pending_scan_jobs.json";
  private static final String REVIEW_FILE = "pending_review_assignments.json";
  private static final String SCANNER_SAVED_FILE = "scanner_saved_records.json";
  private static final String PROCESSED_SUBDIR = "scans/bos_processed";

  public static class AutoAssignMetadata {
    public boolean enabled;
    public String fulfillmentType;
    @Nullable public String driverPhone;
    @Nullable public String driverName;
    @Nullable public String warehouseSegment;
    @Nullable public String fallbackTargetSegment;
    @Nullable public String receiverName;
    @Nullable public String receiverPhone;
    @Nullable public String courierPartnerId;
    @Nullable public String courierParty;
    @Nullable public String awbNumber;
    @Nullable public String docketCopyUri;
    @Nullable public String createdByPhone;
    public List<String> secondaryRawImagePaths = new ArrayList<>();
    @Nullable public String secondaryMode;
  }

  public static class PendingReviewAssignment {
    public String jobId;
    public AutoAssignMetadata autoAssign;
    @Nullable public BosOcrDocumentParser.ParsedOcrDocument invParsed;
    @Nullable public BosOcrDocumentParser.ParsedOcrDocument dcParsed;
    @NonNull public String reason = "";
    public long createdAtEpochMs;
  }

  public static class ScanJob {
    public String jobId;
    public String mode;
    @Nullable public String taskId;
    @Nullable public String actorPhone;
    @Nullable public String actorName;
    @Nullable public AutoAssignMetadata autoAssign;
    public List<String> rawImagePaths = new ArrayList<>();
    public long createdAtEpochMs;
    @NonNull public String queueState = JOB_STATUS_QUEUED;
    @NonNull public String stageMessage = "";
    public int attempts;

    @NonNull
    public ScanJob copy() {
      ScanJob c = new ScanJob();
      c.jobId = jobId;
      c.mode = mode;
      c.taskId = taskId;
      c.actorPhone = actorPhone;
      c.actorName = actorName;
      c.autoAssign = autoAssign;
      c.rawImagePaths = rawImagePaths != null ? new ArrayList<>(rawImagePaths) : new ArrayList<>();
      c.createdAtEpochMs = createdAtEpochMs;
      c.queueState = queueState != null ? queueState : JOB_STATUS_QUEUED;
      c.stageMessage = stageMessage != null ? stageMessage : "";
      c.attempts = attempts;
      return c;
    }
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
  private final File reviewFile;
  private final File scannerSavedFile;
  private final Object lock = new Object();
  private final Object docQuadLock = new Object();
  private final Object ocrLock = new Object();
  private final Object ocrLifecycleLock = new Object();
  private final int workerThreadCount;
  private final ExecutorService executor;
  @Nullable private OCRHelper sharedOcrHelper;
  private int activeOcrUsers;
  private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
  private final MutableLiveData<ScanJobStatus> statusLiveData =
      new MutableLiveData<>(new ScanJobStatus(ScanJobStatus.STATE_IDLE, null, null, "", 0));
  private final MutableLiveData<Long> warehouseScanResultTick = new MutableLiveData<>(0L);
  private final MutableLiveData<List<ScanJob>> pendingAutoAssignLiveData =
      new MutableLiveData<>(Collections.emptyList());
  private final MutableLiveData<List<PendingReviewAssignment>> pendingReviewLiveData =
      new MutableLiveData<>(Collections.emptyList());
  private final MutableLiveData<List<ScanJob>> scannerQueueLiveData =
      new MutableLiveData<>(Collections.emptyList());
  private final MutableLiveData<List<ScannerSavedRecord>> scannerSavedLiveData =
      new MutableLiveData<>(Collections.emptyList());

  public BosScanJobProcessor(
      @NonNull Context appContext,
      @NonNull BosStoreRepository storeRepository,
      @NonNull AckSessionManager sessionManager,
      @NonNull DocQuadRunner docQuadRunner) {
    this.appContext = appContext.getApplicationContext();
    this.storeRepository = storeRepository;
    this.sessionManager = sessionManager;
    this.docQuadRunner = docQuadRunner;
    this.workerThreadCount =
        ScannerDocumentClassifier.computeWorkerThreadCount(
            Runtime.getRuntime().availableProcessors(), Runtime.getRuntime().maxMemory());
    this.executor = Executors.newFixedThreadPool(this.workerThreadCount);
    File ackDir = new File(this.appContext.getFilesDir(), ACK_DATA_DIR);
    this.queueFile = new File(ackDir, JOBS_FILE);
    this.reviewFile = new File(ackDir, REVIEW_FILE);
    this.scannerSavedFile = new File(ackDir, SCANNER_SAVED_FILE);
    synchronized (lock) {
      List<ScanJob> initialJobs = readJobsLocked();
      boolean recovered = false;
      for (ScanJob j : initialJobs) {
        if (j.queueState == null
            || j.queueState.isEmpty()
            || JOB_STATUS_PROCESSING.equals(j.queueState)) {
          j.queueState = JOB_STATUS_QUEUED;
          j.stageMessage = "Waiting in queue...";
          recovered = true;
        }
      }
      if (recovered) {
        writeJobsLocked(initialJobs);
      }
      publishQueueLiveDataLocked(initialJobs);
      pendingReviewLiveData.postValue(readReviewsLocked());
      scannerSavedLiveData.postValue(readScannerSavedLocked());
    }
    executor.execute(this::cleanupOrphansAndDrain);
  }

  public int getWorkerThreadCount() {
    return workerThreadCount;
  }

  public static boolean isScannerMode(@Nullable String mode) {
    return MODE_SCANNER_INV.equals(mode) || MODE_SCANNER_DC.equals(mode);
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

  @NonNull
  public LiveData<List<ScanJob>> observePendingAutoAssignJobs() {
    return pendingAutoAssignLiveData;
  }

  @NonNull
  public LiveData<List<PendingReviewAssignment>> observePendingReviewAssignments() {
    return pendingReviewLiveData;
  }

  @NonNull
  public LiveData<List<ScanJob>> observeScannerQueueJobs() {
    return scannerQueueLiveData;
  }

  @NonNull
  public LiveData<List<ScannerSavedRecord>> observeScannerSavedRecords() {
    return scannerSavedLiveData;
  }

  public void removePendingReviewAssignment(@NonNull String jobId) {
    dismissPendingReviewAssignment(jobId, false);
  }

  /**
   * Removes a pending review item; when {@code deleteOrphanedPdfs} is {@code true} (user dismissed
   * it instead of loading onto Assign form), any local processed PDFs not referenced by a committed
   * task are deleted cleanly.
   */
  public void dismissPendingReviewAssignment(@NonNull String jobId, boolean deleteOrphanedPdfs) {
    List<String> candidateUris = new ArrayList<>();
    synchronized (lock) {
      List<PendingReviewAssignment> list = readReviewsLocked();
      boolean changed = false;
      for (int i = list.size() - 1; i >= 0; i--) {
        PendingReviewAssignment item = list.get(i);
        if (jobId.equals(item.jobId)) {
          if (deleteOrphanedPdfs) {
            if (item.invParsed != null && item.invParsed.processedImageUri != null) {
              candidateUris.add(item.invParsed.processedImageUri);
            }
            if (item.dcParsed != null && item.dcParsed.processedImageUri != null) {
              candidateUris.add(item.dcParsed.processedImageUri);
            }
          }
          list.remove(i);
          changed = true;
        }
      }
      if (changed) {
        writeJsonListLocked(reviewFile, list);
        pendingReviewLiveData.postValue(new ArrayList<>(list));
      }
    }
    if (deleteOrphanedPdfs) {
      for (String uriStr : candidateUris) {
        deleteOrphanedProcessedUriIfUnused(uriStr);
      }
    }
  }

  public void dismissAllPendingReviewAssignments() {
    List<String> candidateUris = new ArrayList<>();
    synchronized (lock) {
      List<PendingReviewAssignment> list = readReviewsLocked();
      if (list.isEmpty()) return;
      for (PendingReviewAssignment item : list) {
        if (item.invParsed != null && item.invParsed.processedImageUri != null) {
          candidateUris.add(item.invParsed.processedImageUri);
        }
        if (item.dcParsed != null && item.dcParsed.processedImageUri != null) {
          candidateUris.add(item.dcParsed.processedImageUri);
        }
      }
      list.clear();
      writeJsonListLocked(reviewFile, list);
      pendingReviewLiveData.postValue(Collections.emptyList());
    }
    for (String uriStr : candidateUris) {
      deleteOrphanedProcessedUriIfUnused(uriStr);
    }
  }

  /** Deletes a local {@code scans/bos_processed} PDF/image if no task or review references it. */
  public void deleteOrphanedProcessedUriIfUnused(@Nullable String uriStr) {
    if (uriStr == null || uriStr.trim().isEmpty()) return;
    BosStore snapshot = storeRepository.getSnapshot();
    for (DeliveryTask t : snapshot.tasks) {
      if (uriStr.equals(t.scannedInvImageUri)
          || uriStr.equals(t.scannedDcImageUri)
          || uriStr.equals(t.docketCopyUri)
          || uriStr.equals(t.attachedDocumentUri)) {
        return;
      }
    }
    synchronized (lock) {
      for (PendingReviewAssignment r : readReviewsLocked()) {
        if (r.invParsed != null && uriStr.equals(r.invParsed.processedImageUri)) return;
        if (r.dcParsed != null && uriStr.equals(r.dcParsed.processedImageUri)) return;
      }
    }
    try {
      String lastSeg = Uri.parse(uriStr).getLastPathSegment();
      if (lastSeg == null || lastSeg.trim().isEmpty()) return;
      String fileName = new File(lastSeg).getName();
      File outDir = new File(appContext.getFilesDir(), PROCESSED_SUBDIR);
      File target = new File(outDir, fileName);
      if (target.isFile()) {
        target.delete();
      }
    } catch (RuntimeException ignored) {
      // Best-effort cleanup of local temp scan PDF
    }
  }

  public void retryScannerJob(@NonNull String jobId) {
    int dispatchCount = 0;
    synchronized (lock) {
      List<ScanJob> jobs = readJobsLocked();
      for (ScanJob j : jobs) {
        if (jobId.equals(j.jobId) && isScannerMode(j.mode)) {
          j.queueState = JOB_STATUS_QUEUED;
          j.stageMessage = "Waiting in queue...";
          writeJobsLocked(jobs);
          publishQueueLiveDataLocked(jobs);
          dispatchCount = countQueuedJobsLocked(jobs);
          break;
        }
      }
    }
    dispatchWorkers(dispatchCount);
  }

  public void dismissScannerJob(@NonNull String jobId) {
    ScanJob removed = null;
    synchronized (lock) {
      List<ScanJob> jobs = readJobsLocked();
      for (int i = jobs.size() - 1; i >= 0; i--) {
        if (jobId.equals(jobs.get(i).jobId)) {
          removed = jobs.remove(i);
          break;
        }
      }
      if (removed != null) {
        writeJobsLocked(jobs);
        publishQueueLiveDataLocked(jobs);
      }
    }
    if (removed != null) {
      cleanupJobRawFiles(removed);
    }
  }

  public void removeSavedScannerRecord(@NonNull String recordId) {
    synchronized (lock) {
      List<ScannerSavedRecord> records = readScannerSavedLocked();
      boolean changed = false;
      for (int i = records.size() - 1; i >= 0; i--) {
        if (recordId.equals(records.get(i).id)) {
          records.remove(i);
          changed = true;
        }
      }
      if (changed) {
        writeJsonListLocked(scannerSavedFile, records);
        scannerSavedLiveData.postValue(copyScannerSavedRecords(records));
      }
    }
  }

  private void appendPendingReviewLocked(@NonNull PendingReviewAssignment review) {
    List<PendingReviewAssignment> list = readReviewsLocked();
    list.add(review);
    writeJsonListLocked(reviewFile, list);
    pendingReviewLiveData.postValue(new ArrayList<>(list));
  }

  private void publishQueueLiveDataLocked(@NonNull List<ScanJob> jobs) {
    List<ScanJob> autoJobs = new ArrayList<>();
    List<ScanJob> scannerJobs = new ArrayList<>();
    for (ScanJob j : jobs) {
      if (j.autoAssign != null && j.autoAssign.enabled) {
        autoJobs.add(j.copy());
      }
      if (isScannerMode(j.mode)) {
        scannerJobs.add(j.copy());
      }
    }
    pendingAutoAssignLiveData.postValue(autoJobs);
    scannerQueueLiveData.postValue(scannerJobs);
  }

  public void enqueueJob(@NonNull ScanJob job) {
    if (job.rawImagePaths == null || job.rawImagePaths.isEmpty()) return;
    int totalPending;
    int queuedCount;
    synchronized (lock) {
      job.queueState = JOB_STATUS_QUEUED;
      int pageTotal =
          job.rawImagePaths.size()
              + (job.autoAssign != null && job.autoAssign.secondaryRawImagePaths != null
                  ? job.autoAssign.secondaryRawImagePaths.size()
                  : 0);
      job.stageMessage = "Queued (" + pageTotal + " page(s))";
      List<ScanJob> jobs = readJobsLocked();
      jobs.add(job);
      writeJobsLocked(jobs);
      publishQueueLiveDataLocked(jobs);
      totalPending = jobs.size();
      queuedCount = countQueuedJobsLocked(jobs);
    }
    int pageTotal =
        job.rawImagePaths.size()
            + (job.autoAssign != null && job.autoAssign.secondaryRawImagePaths != null
                ? job.autoAssign.secondaryRawImagePaths.size()
                : 0);
    statusLiveData.postValue(
        new ScanJobStatus(
            ScanJobStatus.STATE_PROCESSING,
            job.mode,
            job.taskId,
            "Processing " + pageTotal + " captured page(s) in background...",
            totalPending));
    dispatchWorkers(queuedCount);
  }

  private int countQueuedJobsLocked(@NonNull List<ScanJob> jobs) {
    int count = 0;
    for (ScanJob j : jobs) {
      if (JOB_STATUS_QUEUED.equals(j.queueState)) {
        count++;
      }
    }
    return count;
  }

  private void dispatchWorkers(int queuedCount) {
    if (queuedCount <= 0) return;
    int toLaunch = Math.min(workerThreadCount, queuedCount);
    for (int i = 0; i < toLaunch; i++) {
      executor.execute(this::workerLoop);
    }
  }

  private void cleanupOrphansAndDrain() {
    Set<String> activeIds = new HashSet<>();
    int queuedCount;
    synchronized (lock) {
      List<ScanJob> jobs = readJobsLocked();
      for (ScanJob j : jobs) {
        if (j.jobId != null) activeIds.add(j.jobId);
      }
      queuedCount = countQueuedJobsLocked(jobs);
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
    dispatchWorkers(queuedCount);
  }

  @Nullable
  private ScanJob claimNextQueuedJob(int[] remainingOut) {
    synchronized (lock) {
      List<ScanJob> jobs = readJobsLocked();
      ScanJob claimed = null;
      for (ScanJob j : jobs) {
        if (JOB_STATUS_QUEUED.equals(j.queueState)) {
          j.queueState = JOB_STATUS_PROCESSING;
          j.attempts++;
          j.stageMessage = "Starting (" + j.rawImagePaths.size() + " page(s))...";
          claimed = j.copy();
          break;
        }
      }
      if (claimed != null) {
        writeJobsLocked(jobs);
        publishQueueLiveDataLocked(jobs);
      }
      remainingOut[0] = jobs.size();
      return claimed;
    }
  }

  private void updateJobStage(@NonNull String jobId, @NonNull String stageMessage) {
    synchronized (lock) {
      List<ScanJob> jobs = readJobsLocked();
      boolean changed = false;
      for (ScanJob j : jobs) {
        if (jobId.equals(j.jobId) && !stageMessage.equals(j.stageMessage)) {
          j.stageMessage = stageMessage;
          changed = true;
          break;
        }
      }
      if (changed) {
        writeJobsLocked(jobs);
        publishQueueLiveDataLocked(jobs);
      }
    }
  }

  private void workerLoop() {
    int[] remainingHolder = new int[1];
    while (true) {
      ScanJob head = claimNextQueuedJob(remainingHolder);
      if (head == null) {
        return;
      }
      int remaining = remainingHolder[0];

      statusLiveData.postValue(
          new ScanJobStatus(
              ScanJobStatus.STATE_PROCESSING,
              head.mode,
              head.taskId,
              "Processing " + head.rawImagePaths.size() + " page(s)...",
              remaining));

      boolean keepRawForRetry = false;
      try {
        String customCompletion = processSingleJob(head);
        if (customCompletion != null && customCompletion.startsWith("NEEDS_REVIEW:")) {
          statusLiveData.postValue(
              new ScanJobStatus(
                  ScanJobStatus.STATE_FAILED_NEEDS_MANUAL,
                  head.mode,
                  head.taskId,
                  customCompletion.substring("NEEDS_REVIEW:".length()),
                  Math.max(0, remaining - 1)));
        } else {
          statusLiveData.postValue(
              new ScanJobStatus(
                  ScanJobStatus.STATE_COMPLETED,
                  head.mode,
                  head.taskId,
                  customCompletion != null ? customCompletion : buildCompletionMessage(head),
                  Math.max(0, remaining - 1)));
        }
      } catch (Exception ex) {
        String msg =
            ex.getMessage() != null && !ex.getMessage().isEmpty()
                ? ex.getMessage()
                : "Auto-crop uncertain — tap Manual Crop Scan";
        if (isScannerMode(head.mode)) {
          keepRawForRetry = true;
          synchronized (lock) {
            List<ScanJob> jobs = readJobsLocked();
            for (ScanJob j : jobs) {
              if (head.jobId.equals(j.jobId)) {
                j.queueState = JOB_STATUS_FAILED;
                j.stageMessage = msg;
                break;
              }
            }
            writeJobsLocked(jobs);
            publishQueueLiveDataLocked(jobs);
          }
        } else if (head.autoAssign != null && head.autoAssign.enabled) {
          synchronized (lock) {
            PendingReviewAssignment review = new PendingReviewAssignment();
            review.jobId = head.jobId;
            review.autoAssign = head.autoAssign;
            review.reason = msg;
            review.createdAtEpochMs = System.currentTimeMillis();
            appendPendingReviewLocked(review);
          }
        }
        statusLiveData.postValue(
            new ScanJobStatus(
                ScanJobStatus.STATE_FAILED_NEEDS_MANUAL,
                head.mode,
                head.taskId,
                msg,
                Math.max(0, remaining - 1)));
      } finally {
        if (!keepRawForRetry) {
          cleanupJobRawFiles(head);
          synchronized (lock) {
            List<ScanJob> jobs = readJobsLocked();
            for (int i = jobs.size() - 1; i >= 0; i--) {
              if (head.jobId.equals(jobs.get(i).jobId)) {
                jobs.remove(i);
                break;
              }
            }
            writeJobsLocked(jobs);
            publishQueueLiveDataLocked(jobs);
          }
        }
      }
    }
  }

  @Nullable
  private String processSingleJob(@NonNull ScanJob job) throws IOException {
    File outDir = new File(appContext.getFilesDir(), PROCESSED_SUBDIR);
    if (!outDir.isDirectory() && !outDir.mkdirs()) {
      throw new IOException("Cannot create processed output folder");
    }

    if (isScannerMode(job.mode)) {
      return finalizeScannerJob(job, outDir);
    }

    if ((MODE_WAREHOUSE_INV.equals(job.mode) || MODE_WAREHOUSE_DC.equals(job.mode))
        && job.autoAssign != null
        && job.autoAssign.enabled) {
      return finalizeWarehouseAutoAssignJob(job, outDir);
    }

    List<File> pageFiles = new ArrayList<>();
    try {
      solveAndPolishPages(job.rawImagePaths, outDir, job.jobId + "_page_", pageFiles, false, null);
      if (MODE_DRIVER_ACK.equals(job.mode) || MODE_COURIER_ACK.equals(job.mode)) {
        finalizeAckPdfJob(job, outDir, pageFiles);
      } else if (MODE_COURIER_DOCKET.equals(job.mode)) {
        finalizeDocketJob(job, outDir, pageFiles);
      } else if (MODE_WAREHOUSE_INV.equals(job.mode) || MODE_WAREHOUSE_DC.equals(job.mode)) {
        finalizeWarehouseOcrJob(job, outDir, pageFiles);
      }
      return null;
    } finally {
      deleteFiles(pageFiles);
    }
  }

  private void solveAndPolishPages(
      @NonNull List<String> rawPaths,
      @NonNull File outDir,
      @NonNull String pagePrefix,
      @NonNull List<File> outPageFiles)
      throws IOException {
    solveAndPolishPages(rawPaths, outDir, pagePrefix, outPageFiles, false, null);
  }

  private void solveAndPolishPages(
      @NonNull List<String> rawPaths,
      @NonNull File outDir,
      @NonNull String pagePrefix,
      @NonNull List<File> outPageFiles,
      boolean bestEffortQuad,
      @Nullable String progressJobId)
      throws IOException {
    for (int i = 0; i < rawPaths.size(); i++) {
      if (progressJobId != null) {
        updateJobStage(progressJobId, "Cropping page " + (i + 1) + "/" + rawPaths.size() + "...");
      }
      Bitmap upright = decodeUprightBounded(rawPaths.get(i), 2400);
      if (upright == null) {
        throw new IOException("Unable to read captured image page " + (i + 1));
      }

      Bitmap polished = null;
      try {
        BosWhitePaperQuadSolver.SolveResult solved =
            bestEffortQuad
                ? BosWhitePaperQuadSolver.solveBestEffort(
                    appContext, upright, docQuadRunner, docQuadLock)
                : BosWhitePaperQuadSolver.solve(appContext, upright, docQuadRunner, docQuadLock);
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

      File pageOut = new File(outDir, pagePrefix + i + ".jpg");
      try (FileOutputStream fos = new FileOutputStream(pageOut)) {
        polished.compress(Bitmap.CompressFormat.JPEG, 88, fos);
        fos.flush();
      } finally {
        if (!polished.isRecycled()) {
          polished.recycle();
        }
      }
      outPageFiles.add(pageOut);
    }
  }

  private static void deleteFiles(@Nullable List<File> files) {
    if (files == null) return;
    for (File pf : files) {
      if (pf != null && pf.exists()) {
        pf.delete();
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
    BosOcrDocumentParser.ParsedOcrDocument merged =
        runOcrAndBuildPdfFromPageFiles(outDir, pageFiles, scanType, job.jobId);
    sessionManager.setPendingWarehouseOcrResultJson(gson.toJson(merged));
    sessionManager.setPendingWarehouseScanType(null);
    long prev =
        warehouseScanResultTick.getValue() != null ? warehouseScanResultTick.getValue() : 0L;
    warehouseScanResultTick.postValue(prev + 1L);
  }

  @NonNull
  private OCRHelper acquireSharedOcr() {
    synchronized (ocrLifecycleLock) {
      if (sharedOcrHelper == null) {
        sharedOcrHelper = new OCRHelper(appContext);
        sharedOcrHelper.setLanguage("latin");
        sharedOcrHelper.setPaddleHighQualityDetectionEnabled(true);
      }
      activeOcrUsers++;
      return sharedOcrHelper;
    }
  }

  private void releaseSharedOcr() {
    OCRHelper toClose = null;
    synchronized (ocrLifecycleLock) {
      activeOcrUsers = Math.max(0, activeOcrUsers - 1);
      if (activeOcrUsers == 0 && sharedOcrHelper != null) {
        toClose = sharedOcrHelper;
        sharedOcrHelper = null;
      }
    }
    if (toClose != null) {
      synchronized (ocrLock) {
        try {
          toClose.close();
        } catch (RuntimeException ignored) {
          // Best-effort cleanup
        }
      }
    }
  }

  @NonNull
  private OCRHelper.OcrResultWords runSafeOcrWithWords(@NonNull Bitmap pageBmp) {
    OCRHelper ocr = acquireSharedOcr();
    try {
      synchronized (ocrLock) {
        return ocr.runOcrWithWords(pageBmp);
      }
    } finally {
      releaseSharedOcr();
    }
  }

  @NonNull
  private String finalizeScannerJob(@NonNull ScanJob job, @NonNull File outDir) throws IOException {
    String docType =
        MODE_SCANNER_DC.equals(job.mode)
            ? BosOcrDocumentParser.DOC_TYPE_DC
            : BosOcrDocumentParser.DOC_TYPE_INV;
    BosStore snapshot = storeRepository.getSnapshot();
    List<File> pageFiles = new ArrayList<>();
    File tmpPdf = new File(outDir, "scanner_tmp_" + job.jobId + ".pdf");
    try {
      solveAndPolishPages(
          job.rawImagePaths, outDir, job.jobId + "_scan_", pageFiles, true, job.jobId);

      List<String> perPageRawRefs = new ArrayList<>(pageFiles.size());
      List<List<RecognizedWord>> wordsPerPage = new ArrayList<>(pageFiles.size());

      for (int i = 0; i < pageFiles.size(); i++) {
        updateJobStage(job.jobId, "Running OCR page " + (i + 1) + "/" + pageFiles.size() + "...");
        Bitmap pageBmp = BitmapFactory.decodeFile(pageFiles.get(i).getAbsolutePath());
        if (pageBmp == null) {
          throw new IOException("Failed loading scanned page " + (i + 1));
        }
        try {
          OCRHelper.OcrResultWords result = runSafeOcrWithWords(pageBmp);
          wordsPerPage.add(result.words != null ? result.words : Collections.emptyList());
          BosShippingStrokeAnalyzer.LineRoiSampler sampler =
              BosShippingStrokeAnalyzer.createBitmapSampler(pageBmp, 0);
          BosOcrDocumentParser.ParsedOcrDocument parsedPage =
              BosOcrDocumentParser.parse(
                  result.text,
                  result.words,
                  snapshot.segments,
                  docType,
                  pageBmp.getWidth(),
                  pageBmp.getHeight(),
                  sampler);
          perPageRawRefs.add(parsedPage.documentNumber);
        } finally {
          if (!pageBmp.isRecycled()) {
            pageBmp.recycle();
          }
        }
      }

      updateJobStage(job.jobId, "Classifying & building A4 PDF...");
      ScannerDocumentClassifier.ClassificationResult cls =
          ScannerDocumentClassifier.classify(
              perPageRawRefs, snapshot.segments, docType, job.createdAtEpochMs);

      writeOrderedPdf(tmpPdf, pageFiles, wordsPerPage);

      String treeUri = sessionManager.getScannerOutputTreeUri();
      ScannerDocumentStorage.WriteResult written =
          ScannerDocumentStorage.savePdfToTargetDirectory(
              appContext, treeUri, cls.subdir, cls.fileBaseName, tmpPdf);

      ScannerSavedRecord record = new ScannerSavedRecord();
      record.id = job.jobId != null ? job.jobId : UUID.randomUUID().toString();
      record.docType = docType;
      record.category = cls.category;
      record.fileName = written.fileName;
      record.savedUri = written.uriString;
      record.folderSubdir = cls.subdir;
      record.resolvedDocRef = cls.chosenDocRef;
      record.derivedSegment = cls.derivedSegment;
      record.pageCount = pageFiles.size();
      record.perPageDocRefs = new ArrayList<>(cls.normalizedPageRefs);
      record.mismatchedPages = new ArrayList<>(cls.mismatchedPages);
      record.note =
          written.savedToChosenTree
              ? cls.note
              : cls.note + " • Saved to app storage (select dedicated folder)";
      record.createdAtEpochMs = System.currentTimeMillis();
      record.actorPhone = job.actorPhone;
      record.actorName = job.actorName;
      record.savedToChosenTree = written.savedToChosenTree;

      synchronized (lock) {
        List<ScannerSavedRecord> records = readScannerSavedLocked();
        records.add(0, record);
        writeJsonListLocked(scannerSavedFile, records);
        scannerSavedLiveData.postValue(copyScannerSavedRecords(records));
      }

      if (ScannerDocumentClassifier.CATEGORY_MATCHED.equals(cls.category)) {
        return "Saved " + written.fileName;
      }
      if (ScannerDocumentClassifier.CATEGORY_CROSS_CHECK.equals(cls.category)) {
        return "Saved to cross check: " + written.fileName;
      }
      return "Saved to unidentified: " + written.fileName;
    } finally {
      if (tmpPdf.exists()) tmpPdf.delete();
      deleteFiles(pageFiles);
    }
  }

  @NonNull
  private BosOcrDocumentParser.ParsedOcrDocument runOcrAndBuildPdfFromPageFiles(
      @NonNull File outDir,
      @NonNull List<File> pageFiles,
      @NonNull String scanType,
      @NonNull String jobTag)
      throws IOException {
    BosStore snapshot = storeRepository.getSnapshot();
    List<BosOcrDocumentParser.ParsedOcrDocument> perPageParsed = new ArrayList<>();
    List<List<RecognizedWord>> wordsPerPage = new ArrayList<>();

    for (int i = 0; i < pageFiles.size(); i++) {
      Bitmap pageBmp = BitmapFactory.decodeFile(pageFiles.get(i).getAbsolutePath());
      if (pageBmp == null) {
        throw new IOException("Failed loading polished page " + (i + 1));
      }
      try {
        OCRHelper.OcrResultWords result = runSafeOcrWithWords(pageBmp);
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

    BosOcrDocumentParser.ParsedOcrDocument merged =
        BosOcrDocumentParser.mergeMultiPageResults(perPageParsed, scanType);

    String fallbackPrefix =
        (BosOcrDocumentParser.DOC_TYPE_INV.equals(scanType) ? "inv_" : "dc_") + jobTag;
    String baseName = BosValidation.toSafeFileBaseName(merged.documentNumber, fallbackPrefix);
    File pdfOut = new File(outDir, baseName + ".pdf");
    writeOrderedPdf(pdfOut, pageFiles, wordsPerPage);
    pruneOldPreviews(outDir, "inv_", 24);
    pruneOldPreviews(outDir, "dc_", 24);

    Uri pdfUri =
        FileProvider.getUriForFile(
            appContext, appContext.getPackageName() + ".fileprovider", pdfOut);
    merged.processedImageUri = pdfUri.toString();
    return merged;
  }

  @NonNull
  private String finalizeWarehouseAutoAssignJob(@NonNull ScanJob job, @NonNull File outDir)
      throws IOException {
    AutoAssignMetadata meta = job.autoAssign;
    if (meta == null) {
      throw new IOException("Missing assignment metadata");
    }

    String primaryScanType =
        MODE_WAREHOUSE_INV.equals(job.mode)
            ? BosOcrDocumentParser.DOC_TYPE_INV
            : BosOcrDocumentParser.DOC_TYPE_DC;
    BosOcrDocumentParser.ParsedOcrDocument primaryParsed;
    List<File> primaryPages = new ArrayList<>();
    try {
      solveAndPolishPages(job.rawImagePaths, outDir, job.jobId + "_p_", primaryPages);
      primaryParsed =
          runOcrAndBuildPdfFromPageFiles(outDir, primaryPages, primaryScanType, job.jobId + "_p");
    } finally {
      deleteFiles(primaryPages);
    }

    BosOcrDocumentParser.ParsedOcrDocument secondaryParsed = null;
    if (meta.secondaryRawImagePaths != null && !meta.secondaryRawImagePaths.isEmpty()) {
      String secondaryScanType =
          MODE_WAREHOUSE_INV.equals(meta.secondaryMode)
              ? BosOcrDocumentParser.DOC_TYPE_INV
              : BosOcrDocumentParser.DOC_TYPE_DC;
      List<File> secondaryPages = new ArrayList<>();
      try {
        solveAndPolishPages(meta.secondaryRawImagePaths, outDir, job.jobId + "_s_", secondaryPages);
        secondaryParsed =
            runOcrAndBuildPdfFromPageFiles(
                outDir, secondaryPages, secondaryScanType, job.jobId + "_s");
      } finally {
        deleteFiles(secondaryPages);
      }
    }

    BosOcrDocumentParser.ParsedOcrDocument invParsed =
        BosOcrDocumentParser.DOC_TYPE_INV.equals(primaryScanType) ? primaryParsed : secondaryParsed;
    BosOcrDocumentParser.ParsedOcrDocument dcParsed =
        BosOcrDocumentParser.DOC_TYPE_DC.equals(primaryScanType) ? primaryParsed : secondaryParsed;

    BosStore snapshot = storeRepository.getSnapshot();
    BosValidation.ParsedDocRef invRef =
        invParsed != null && invParsed.documentNumber != null
            ? BosValidation.parseStrictDocRef(invParsed.documentNumber, snapshot.segments, "INV")
            : null;
    BosValidation.ParsedDocRef dcRef =
        dcParsed != null && dcParsed.documentNumber != null
            ? BosValidation.parseStrictDocRef(dcParsed.documentNumber, snapshot.segments, "DC")
            : null;

    if (invRef == null && dcRef == null) {
      String reason = "OCR ready, Doc Ref not detected — tap review banner to assign";
      PendingReviewAssignment review = new PendingReviewAssignment();
      review.jobId = job.jobId;
      review.autoAssign = meta;
      review.invParsed = invParsed;
      review.dcParsed = dcParsed;
      review.reason = reason;
      review.createdAtEpochMs = System.currentTimeMillis();
      synchronized (lock) {
        appendPendingReviewLocked(review);
      }
      return "NEEDS_REVIEW:" + reason;
    }

    List<String> existingRefs = new ArrayList<>(storeRepository.getExistingDocRefs());
    String finalInvNum = null;
    if (invRef != null) {
      finalInvNum =
          existingRefs.contains(invRef.normalizedRef)
                  || BosValidation.hasBaseDocRefCollision(invRef.normalizedRef, existingRefs)
              ? BosValidation.nextAvailableDocRef(invRef.normalizedRef, existingRefs)
              : invRef.normalizedRef;
      existingRefs.add(finalInvNum);
    }
    String finalDcNum = null;
    if (dcRef != null) {
      finalDcNum =
          existingRefs.contains(dcRef.normalizedRef)
                  || BosValidation.hasBaseDocRefCollision(dcRef.normalizedRef, existingRefs)
              ? BosValidation.nextAvailableDocRef(dcRef.normalizedRef, existingRefs)
              : dcRef.normalizedRef;
      existingRefs.add(finalDcNum);
    }

    DeliveryTask task = new DeliveryTask();
    task.targetSegment =
        invRef != null
            ? invRef.segmentName
            : (dcRef != null
                ? dcRef.segmentName
                : (meta.fallbackTargetSegment != null
                    ? meta.fallbackTargetSegment
                    : meta.warehouseSegment));
    task.warehouseSegment = meta.warehouseSegment;
    task.financialYear = invRef != null ? invRef.financialYear : dcRef.financialYear;
    task.primaryDocType = finalInvNum != null ? "INV" : "DC";
    task.invoiceNumber = finalInvNum;
    task.challanNumber = finalDcNum;
    task.createdByPhone = meta.createdByPhone;

    String invCompany =
        invParsed != null && invParsed.customerCompany != null
            ? invParsed.customerCompany.trim()
            : "";
    String dcCompany =
        dcParsed != null && dcParsed.customerCompany != null ? dcParsed.customerCompany.trim() : "";
    String company = !invCompany.isEmpty() ? invCompany : dcCompany;
    task.customerCompany = company.isEmpty() ? null : company;

    String invAddr =
        invParsed != null && invParsed.shippingAddress != null
            ? invParsed.shippingAddress.trim()
            : "";
    String dcAddr =
        dcParsed != null && dcParsed.shippingAddress != null ? dcParsed.shippingAddress.trim() : "";
    String addr = !invAddr.isEmpty() ? invAddr : dcAddr;
    task.shippingAddress = addr.isEmpty() ? null : addr;

    if (invParsed != null && invParsed.processedImageUri != null) {
      task.scannedInvImageUri =
          finalInvNum != null
              ? renameProcessedFileToDocRef(
                  appContext, invParsed.processedImageUri, finalInvNum, null)
              : invParsed.processedImageUri;
    }
    if (dcParsed != null && dcParsed.processedImageUri != null) {
      task.scannedDcImageUri =
          finalDcNum != null
              ? renameProcessedFileToDocRef(
                  appContext, dcParsed.processedImageUri, finalDcNum, null)
              : dcParsed.processedImageUri;
    }

    if (DeliveryTask.FULFILLMENT_COURIER.equals(meta.fulfillmentType)) {
      task.fulfillmentType = DeliveryTask.FULFILLMENT_COURIER;
      task.courierPartnerId = meta.courierPartnerId;
      task.courierParty = meta.courierParty;
      task.awbNumber = meta.awbNumber;
      String primaryRef = finalInvNum != null ? finalInvNum : finalDcNum;
      task.docketCopyUri =
          (meta.docketCopyUri != null && primaryRef != null)
              ? renameProcessedFileToDocRef(appContext, meta.docketCopyUri, primaryRef, "_docket")
              : meta.docketCopyUri;
    } else {
      task.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
      task.driverPhone = meta.driverPhone;
      task.driverName = meta.driverName;
      task.receiverName = meta.receiverName;
      task.receiverPhone = meta.receiverPhone;
    }

    storeRepository.assignDeliveryTask(task);
    String primaryRef = finalInvNum != null ? finalInvNum : finalDcNum;
    String assigneeLabel =
        DeliveryTask.FULFILLMENT_COURIER.equals(task.fulfillmentType)
            ? (task.courierParty != null ? task.courierParty : "Courier")
            : (task.driverName != null ? task.driverName : "Driver");
    return "Task " + primaryRef + " created & assigned to " + assigneeLabel;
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
    deleteRawPathList(job.rawImagePaths);
    if (job.autoAssign != null) {
      deleteRawPathList(job.autoAssign.secondaryRawImagePaths);
    }
    if (job.jobId != null && !job.jobId.trim().isEmpty()) {
      File dir =
          new File(
              new File(new File(appContext.getFilesDir(), ACK_DATA_DIR), CAPTURE_QUEUE_DIR),
              job.jobId);
      deleteRecursively(dir);
    }
  }

  private static void deleteRawPathList(@Nullable List<String> paths) {
    if (paths == null) return;
    for (String p : paths) {
      if (p != null) {
        File f = new File(p);
        if (f.exists()) f.delete();
      }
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
    Type t = new TypeToken<List<ScanJob>>() {}.getType();
    return readJsonListLocked(queueFile, t);
  }

  private List<PendingReviewAssignment> readReviewsLocked() {
    Type t = new TypeToken<List<PendingReviewAssignment>>() {}.getType();
    return readJsonListLocked(reviewFile, t);
  }

  private List<ScannerSavedRecord> readScannerSavedLocked() {
    Type t = new TypeToken<List<ScannerSavedRecord>>() {}.getType();
    return readJsonListLocked(scannerSavedFile, t);
  }

  @NonNull
  private static List<ScannerSavedRecord> copyScannerSavedRecords(
      @NonNull List<ScannerSavedRecord> src) {
    List<ScannerSavedRecord> copy = new ArrayList<>(src.size());
    for (ScannerSavedRecord r : src) {
      copy.add(r.copy());
    }
    return copy;
  }

  private <T> List<T> readJsonListLocked(@NonNull File file, @NonNull Type listType) {
    if (!file.isFile() || file.length() == 0) {
      return new ArrayList<>();
    }
    try (FileInputStream fis = new FileInputStream(file);
        InputStreamReader reader = new InputStreamReader(fis, StandardCharsets.UTF_8)) {
      List<T> list = gson.fromJson(reader, listType);
      return list != null ? new ArrayList<>(list) : new ArrayList<>();
    } catch (IOException | RuntimeException ex) {
      return new ArrayList<>();
    }
  }

  private void writeJobsLocked(@NonNull List<ScanJob> jobs) {
    writeJsonListLocked(queueFile, jobs);
  }

  private <T> void writeJsonListLocked(@NonNull File targetFile, @NonNull List<T> items) {
    File parent = targetFile.getParentFile();
    if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
      return;
    }
    File tmp = new File(targetFile.getParentFile(), targetFile.getName() + ".tmp");
    try (FileOutputStream fos = new FileOutputStream(tmp);
        OutputStreamWriter writer = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
      gson.toJson(items, writer);
      writer.flush();
      if (targetFile.exists() && !targetFile.delete()) {
        return;
      }
      tmp.renameTo(targetFile);
    } catch (IOException ignored) {
      // Best-effort durable job persistence
    }
  }
}
