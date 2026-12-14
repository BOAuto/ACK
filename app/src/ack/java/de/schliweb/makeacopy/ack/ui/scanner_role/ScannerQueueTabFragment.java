/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.scanner_role;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.databinding.FragmentScannerQueueTabBinding;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/** Scanner "Queue" tab showing multi-threaded background OCR jobs with Retry / Dismiss controls. */
@AndroidEntryPoint
public class ScannerQueueTabFragment extends Fragment {

  @Inject BosScanJobProcessor scanJobProcessor;

  private FragmentScannerQueueTabBinding binding;
  private ScannerQueueAdapter adapter;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentScannerQueueTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);

    adapter =
        new ScannerQueueAdapter(
            new ScannerQueueAdapter.Listener() {
              @Override
              public void onRetry(@NonNull BosScanJobProcessor.ScanJob job) {
                if (job.jobId != null) {
                  scanJobProcessor.retryScannerJob(job.jobId);
                }
              }

              @Override
              public void onDismiss(@NonNull BosScanJobProcessor.ScanJob job) {
                if (job.jobId != null) {
                  scanJobProcessor.dismissScannerJob(job.jobId);
                }
              }
            });

    binding.recyclerQueue.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerQueue.setAdapter(adapter);

    scanJobProcessor
        .observeScannerQueueJobs()
        .observe(
            getViewLifecycleOwner(),
            jobs -> {
              if (binding == null) return;
              List<BosScanJobProcessor.ScanJob> list =
                  jobs != null ? jobs : Collections.emptyList();
              adapter.submitList(list);

              int active = 0;
              int failed = 0;
              for (BosScanJobProcessor.ScanJob j : list) {
                if (BosScanJobProcessor.JOB_STATUS_FAILED.equals(j.queueState)) {
                  failed++;
                } else {
                  active++;
                }
              }
              binding.textQueueHeader.setText(
                  getString(
                      R.string.bos_scanner_queue_header,
                      scanJobProcessor.getWorkerThreadCount(),
                      active,
                      failed));
              binding.textEmptyQueue.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
