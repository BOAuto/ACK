/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.scanner;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import com.google.common.util.concurrent.ListenableFuture;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.databinding.FragmentBosQuickCaptureBinding;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import javax.inject.Inject;

/**
 * Rapid 1-tap CameraX multi-page capture screen. Captures raw images temporarily, queues background
 * white-paper corner detection / PDF / OCR processing, and returns immediately to BOS.
 */
@AndroidEntryPoint
public class BosQuickCaptureFragment extends Fragment {

  public static final String ARG_MODE = "mode";
  public static final String ARG_TASK_ID = "task_id";
  public static final String ARG_MULTI_PAGE = "multi_page";

  @Inject BosScanJobProcessor scanJobProcessor;
  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentBosQuickCaptureBinding binding;
  private String mode;
  @Nullable private String taskId;
  private boolean allowMultiPage = true;
  private String jobId;
  private File jobCaptureDir;
  private final List<String> capturedPaths = new ArrayList<>();
  @Nullable private ImageCapture imageCapture;
  @Nullable private Camera boundCamera;
  private boolean flashEnabled;
  private boolean capturing;
  private boolean submitted;

  private final ActivityResultLauncher<String> cameraPermLauncher =
      registerForActivityResult(
          new ActivityResultContracts.RequestPermission(),
          granted -> {
            if (granted) {
              startCamera();
            } else if (isAdded()) {
              Toast.makeText(
                      requireContext(), R.string.msg_camera_permission_required, Toast.LENGTH_LONG)
                  .show();
              NavHostFragment.findNavController(this).popBackStack();
            }
          });

  @Override
  public void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    Bundle args = getArguments();
    mode =
        args != null
            ? args.getString(ARG_MODE, BosScanJobProcessor.MODE_DRIVER_ACK)
            : BosScanJobProcessor.MODE_DRIVER_ACK;
    taskId = args != null ? args.getString(ARG_TASK_ID) : null;
    allowMultiPage = args == null || args.getBoolean(ARG_MULTI_PAGE, true);
    jobId = UUID.randomUUID().toString();
    jobCaptureDir = scanJobProcessor.createJobCaptureDir(jobId);
  }

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentBosQuickCaptureBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, binding.bottomBar, null);

    binding.topAppBar.setTitle(resolveModeTitle());
    binding.textPageOrder.setVisibility(allowMultiPage ? View.VISIBLE : View.GONE);

    binding.buttonClose.setOnClickListener(
        v -> NavHostFragment.findNavController(this).popBackStack());
    binding.buttonFlash.setOnClickListener(v -> toggleFlash());
    binding.buttonCapture.setOnClickListener(v -> captureNextPage());
    binding.buttonUndo.setOnClickListener(v -> undoLastCapture());
    binding.buttonDone.setOnClickListener(v -> enqueueAndReturn());

    updateUiCounts();
    if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA)
        == PackageManager.PERMISSION_GRANTED) {
      startCamera();
    } else {
      cameraPermLauncher.launch(Manifest.permission.CAMERA);
    }
  }

  private void startCamera() {
    if (binding == null || !isAdded()) return;
    ListenableFuture<ProcessCameraProvider> future =
        ProcessCameraProvider.getInstance(requireContext());
    future.addListener(
        () -> {
          if (binding == null || !isAdded()) return;
          try {
            ProcessCameraProvider provider = future.get();
            Preview preview = new Preview.Builder().build();
            preview.setSurfaceProvider(binding.previewView.getSurfaceProvider());

            android.view.Display display = binding.previewView.getDisplay();
            int targetRotation =
                display != null ? display.getRotation() : android.view.Surface.ROTATION_0;
            ImageCapture capture =
                new ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setTargetRotation(targetRotation)
                    .build();

            provider.unbindAll();
            boundCamera =
                provider.bindToLifecycle(
                    getViewLifecycleOwner(), CameraSelector.DEFAULT_BACK_CAMERA, preview, capture);
            imageCapture = capture;
            if (boundCamera != null && boundCamera.getCameraInfo().hasFlashUnit()) {
              boundCamera.getCameraControl().enableTorch(flashEnabled);
            }
          } catch (ExecutionException | InterruptedException | RuntimeException ex) {
            Toast.makeText(
                    requireContext(),
                    "Unable to start camera: " + ex.getMessage(),
                    Toast.LENGTH_LONG)
                .show();
          }
        },
        ContextCompat.getMainExecutor(requireContext()));
  }

  private void toggleFlash() {
    flashEnabled = !flashEnabled;
    if (boundCamera != null && boundCamera.getCameraInfo().hasFlashUnit()) {
      boundCamera.getCameraControl().enableTorch(flashEnabled);
    }
    if (binding != null) {
      binding.buttonFlash.setText(
          flashEnabled ? "Flash On" : getString(R.string.bos_quick_capture_flash));
    }
  }

  private void captureNextPage() {
    if (binding == null || imageCapture == null || capturing) return;
    capturing = true;
    binding.buttonCapture.setEnabled(false);

    File outFile = new File(jobCaptureDir, "raw_" + capturedPaths.size() + ".jpg");
    ImageCapture.OutputFileOptions outputOptions =
        new ImageCapture.OutputFileOptions.Builder(outFile).build();

    imageCapture.takePicture(
        outputOptions,
        ContextCompat.getMainExecutor(requireContext()),
        new ImageCapture.OnImageSavedCallback() {
          @Override
          public void onImageSaved(@NonNull ImageCapture.OutputFileResults outputFileResults) {
            capturing = false;
            if (binding == null || !isAdded()) return;
            capturedPaths.add(outFile.getAbsolutePath());
            binding.buttonCapture.setEnabled(true);
            updateUiCounts();
            if (!allowMultiPage) {
              enqueueAndReturn();
            }
          }

          @Override
          public void onError(@NonNull ImageCaptureException exception) {
            capturing = false;
            if (binding == null || !isAdded()) return;
            binding.buttonCapture.setEnabled(true);
            Toast.makeText(
                    requireContext(),
                    "Capture failed: " + exception.getMessage(),
                    Toast.LENGTH_SHORT)
                .show();
          }
        });
  }

  private void undoLastCapture() {
    if (capturedPaths.isEmpty()) return;
    String removed = capturedPaths.remove(capturedPaths.size() - 1);
    File f = new File(removed);
    if (f.exists()) {
      f.delete();
    }
    updateUiCounts();
  }

  private void updateUiCounts() {
    if (binding == null) return;
    int count = capturedPaths.size();
    binding.textPageCount.setText(getString(R.string.bos_quick_capture_count, count));
    if (allowMultiPage) {
      if (count == 0) {
        binding.buttonCapture.setText(R.string.bos_quick_capture_shutter);
        binding.textPageOrder.setText(R.string.bos_quick_capture_order_ready);
      } else {
        binding.buttonCapture.setText(getString(R.string.bos_quick_capture_add_page, count + 1));
        binding.textPageOrder.setText(
            getString(
                R.string.bos_quick_capture_order_prefix, buildOrderedPageSequenceText(count)));
      }
    } else {
      binding.buttonCapture.setText(R.string.bos_quick_capture_shutter);
    }
    binding.buttonUndo.setVisibility(count > 0 && allowMultiPage ? View.VISIBLE : View.GONE);
    binding.buttonDone.setVisibility(count > 0 && allowMultiPage ? View.VISIBLE : View.GONE);
    binding.buttonDone.setEnabled(count > 0);
    if (count > 0) {
      binding.buttonDone.setText(getString(R.string.bos_quick_capture_done, count));
    }
  }

  private int resolveModeTitle() {
    if (BosScanJobProcessor.MODE_WAREHOUSE_INV.equals(mode)) {
      return R.string.bos_quick_capture_title_inv;
    }
    if (BosScanJobProcessor.MODE_WAREHOUSE_DC.equals(mode)) {
      return R.string.bos_quick_capture_title_dc;
    }
    if (BosScanJobProcessor.MODE_COURIER_DOCKET.equals(mode)) {
      return R.string.bos_quick_capture_title_docket;
    }
    if (BosScanJobProcessor.MODE_DRIVER_ACK.equals(mode)
        || BosScanJobProcessor.MODE_COURIER_ACK.equals(mode)) {
      return R.string.bos_quick_capture_title_ack;
    }
    return R.string.bos_quick_capture_title;
  }

  private static String buildOrderedPageSequenceText(int count) {
    if (count <= 0) return "";
    if (count <= 5) {
      StringBuilder sb = new StringBuilder();
      for (int i = 1; i <= count; i++) {
        if (i > 1) sb.append(" -> ");
        sb.append("Page ").append(i);
      }
      return sb.toString();
    }
    return "Page 1 -> Page 2 -> ... -> Page " + (count - 1) + " -> Page " + count;
  }

  private void enqueueAndReturn() {
    if (capturedPaths.isEmpty() || submitted) return;
    submitted = true;
    BosScanJobProcessor.ScanJob job = new BosScanJobProcessor.ScanJob();
    job.jobId = jobId;
    job.mode = mode;
    job.taskId = taskId;
    job.createdAtEpochMs = System.currentTimeMillis();
    job.rawImagePaths.addAll(capturedPaths);
    String phone = sessionManager.getLoggedInPhone();
    BosUser actor = phone != null ? storeRepository.findUserByPhone(phone) : null;
    job.actorPhone = phone;
    job.actorName = actor != null ? actor.name : null;

    scanJobProcessor.enqueueJob(job);
    Toast.makeText(
            requireContext(),
            getString(R.string.bos_quick_capture_queued, capturedPaths.size()),
            Toast.LENGTH_SHORT)
        .show();
    NavHostFragment.findNavController(this).popBackStack();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    if (!submitted && jobCaptureDir != null && jobCaptureDir.exists()) {
      File[] files = jobCaptureDir.listFiles();
      if (files != null) {
        for (File f : files) f.delete();
      }
      jobCaptureDir.delete();
    }
    binding = null;
  }
}
