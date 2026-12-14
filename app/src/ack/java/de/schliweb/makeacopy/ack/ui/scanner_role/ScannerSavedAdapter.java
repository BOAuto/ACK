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
import de.schliweb.makeacopy.ack.data.ScannerSavedRecord;
import de.schliweb.makeacopy.ack.utils.ScannerDocumentClassifier;
import de.schliweb.makeacopy.databinding.ItemScannerSavedRecordBinding;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** RecyclerView adapter rendering processed Scanner PDFs (root, cross check, unidentified). */
public class ScannerSavedAdapter extends RecyclerView.Adapter<ScannerSavedAdapter.ViewHolder> {

  public interface Listener {
    void onViewPdf(@NonNull ScannerSavedRecord record);

    void onOpenExternal(@NonNull ScannerSavedRecord record);

    void onRemove(@NonNull ScannerSavedRecord record);
  }

  private final List<ScannerSavedRecord> items = new ArrayList<>();
  private final Listener listener;
  private final SimpleDateFormat timeFmt = new SimpleDateFormat("dd MMM, HH:mm", Locale.US);

  public ScannerSavedAdapter(@NonNull Listener listener) {
    this.listener = listener;
  }

  public void submitList(@NonNull List<ScannerSavedRecord> records) {
    items.clear();
    items.addAll(records);
    notifyDataSetChanged();
  }

  @NonNull
  @Override
  public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemScannerSavedRecordBinding b =
        ItemScannerSavedRecordBinding.inflate(
            LayoutInflater.from(parent.getContext()), parent, false);
    return new ViewHolder(b);
  }

  @Override
  public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
    ScannerSavedRecord record = items.get(position);
    holder.binding.textSavedFilename.setText(record.fileName);

    String catLabel;
    if (ScannerDocumentClassifier.CATEGORY_MATCHED.equals(record.category)) {
      catLabel = "Matched";
    } else if (ScannerDocumentClassifier.CATEGORY_CROSS_CHECK.equals(record.category)) {
      catLabel = "Cross Check";
    } else {
      catLabel = "Unidentified";
    }
    holder.binding.textSavedCategory.setText(catLabel);

    String folderLabel =
        record.folderSubdir == null || record.folderSubdir.isEmpty()
            ? "Root folder"
            : ("Subfolder: " + record.folderSubdir);
    String segLabel =
        record.derivedSegment != null && !record.derivedSegment.isEmpty()
            ? (" • " + record.derivedSegment)
            : "";
    String time = timeFmt.format(new Date(record.createdAtEpochMs));
    holder.binding.textSavedMeta.setText(
        record.docType
            + " • "
            + record.pageCount
            + "p"
            + segLabel
            + " • "
            + folderLabel
            + " • "
            + time);

    StringBuilder breakdown = new StringBuilder();
    if (record.perPageDocRefs != null && !record.perPageDocRefs.isEmpty()) {
      for (int i = 0; i < record.perPageDocRefs.size(); i++) {
        if (i > 0) breakdown.append("  |  ");
        String ref = record.perPageDocRefs.get(i);
        breakdown
            .append("P")
            .append(i + 1)
            .append(": ")
            .append(ref != null && !ref.isEmpty() ? ref : "None");
      }
    }
    if (record.note != null && !record.note.isEmpty()) {
      if (breakdown.length() > 0) breakdown.append("\n");
      breakdown.append(record.note);
    }
    if (breakdown.length() > 0) {
      holder.binding.textSavedPagesBreakdown.setVisibility(View.VISIBLE);
      holder.binding.textSavedPagesBreakdown.setText(breakdown.toString());
    } else {
      holder.binding.textSavedPagesBreakdown.setVisibility(View.GONE);
    }

    holder.binding.buttonSavedView.setOnClickListener(v -> listener.onViewPdf(record));
    holder.binding.buttonSavedOpenExt.setOnClickListener(v -> listener.onOpenExternal(record));
    holder.binding.buttonSavedRemove.setOnClickListener(v -> listener.onRemove(record));
  }

  @Override
  public int getItemCount() {
    return items.size();
  }

  static final class ViewHolder extends RecyclerView.ViewHolder {
    final ItemScannerSavedRecordBinding binding;

    ViewHolder(ItemScannerSavedRecordBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
