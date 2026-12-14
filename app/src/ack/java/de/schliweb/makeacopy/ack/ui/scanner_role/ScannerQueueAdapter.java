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

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.databinding.ItemScannerQueueJobBinding;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** RecyclerView adapter rendering active, queued, and failed Scanner OCR jobs. */
public class ScannerQueueAdapter extends RecyclerView.Adapter<ScannerQueueAdapter.ViewHolder> {

  public interface Listener {
    void onRetry(@NonNull BosScanJobProcessor.ScanJob job);

    void onDismiss(@NonNull BosScanJobProcessor.ScanJob job);
  }

  private final List<BosScanJobProcessor.ScanJob> items = new ArrayList<>();
  private final Listener listener;
  private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm:ss", Locale.US);

  public ScannerQueueAdapter(@NonNull Listener listener) {
    this.listener = listener;
  }

  public void submitList(@NonNull List<BosScanJobProcessor.ScanJob> jobs) {
    items.clear();
    items.addAll(jobs);
    notifyDataSetChanged();
  }

  @NonNull
  @Override
  public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemScannerQueueJobBinding b =
        ItemScannerQueueJobBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
    return new ViewHolder(b);
  }

  @Override
  public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
    BosScanJobProcessor.ScanJob job = items.get(position);
    String typeLabel =
        BosScanJobProcessor.MODE_SCANNER_DC.equals(job.mode) ? "Challan (DC)" : "Invoice (INV)";
    int pages = job.rawImagePaths != null ? job.rawImagePaths.size() : 0;
    String time = timeFmt.format(new Date(job.createdAtEpochMs));
    holder.binding.textJobTitle.setText(typeLabel + " • " + pages + " page(s) • " + time);

    holder.binding.textJobState.setText(job.queueState);
    holder.binding.textJobStage.setText(
        job.stageMessage != null && !job.stageMessage.isEmpty()
            ? job.stageMessage
            : "Waiting in queue...");

    boolean isFailed = BosScanJobProcessor.JOB_STATUS_FAILED.equals(job.queueState);
    boolean isQueued = BosScanJobProcessor.JOB_STATUS_QUEUED.equals(job.queueState);
    holder.binding.containerJobActions.setVisibility(
        (isFailed || isQueued) ? View.VISIBLE : View.GONE);
    holder.binding.buttonJobRetry.setVisibility(isFailed ? View.VISIBLE : View.GONE);
    holder.binding.buttonJobRetry.setOnClickListener(v -> listener.onRetry(job));
    holder.binding.buttonJobDismiss.setOnClickListener(v -> listener.onDismiss(job));
  }

  @Override
  public int getItemCount() {
    return items.size();
  }

  static final class ViewHolder extends RecyclerView.ViewHolder {
    final ItemScannerQueueJobBinding binding;

    ViewHolder(ItemScannerQueueJobBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
