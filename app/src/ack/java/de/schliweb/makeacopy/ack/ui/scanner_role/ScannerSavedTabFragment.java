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
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.ScannerSavedRecord;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.utils.ScannerDocumentClassifier;
import de.schliweb.makeacopy.databinding.FragmentScannerSavedTabBinding;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.inject.Inject;

/** Scanner "Saved" tab with category filter chips (Matched, Cross Check, Unidentified) & search. */
@AndroidEntryPoint
public class ScannerSavedTabFragment extends Fragment {

  @Inject BosScanJobProcessor scanJobProcessor;

  private FragmentScannerSavedTabBinding binding;
  private ScannerSavedAdapter adapter;
  private List<ScannerSavedRecord> allRecords = new ArrayList<>();
  @Nullable private String activeCategoryFilter;
  private String searchQuery = "";

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentScannerSavedTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);

    adapter =
        new ScannerSavedAdapter(
            new ScannerSavedAdapter.Listener() {
              @Override
              public void onViewPdf(@NonNull ScannerSavedRecord record) {
                BosUiUtils.showProcessedDocumentDialog(
                    requireContext(), record.savedUri, record.fileName);
              }

              @Override
              public void onOpenExternal(@NonNull ScannerSavedRecord record) {
                BosUiUtils.openDocumentViewer(requireContext(), record.savedUri);
              }

              @Override
              public void onRemove(@NonNull ScannerSavedRecord record) {
                scanJobProcessor.removeSavedScannerRecord(record.id);
              }
            });

    binding.recyclerSaved.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerSaved.setAdapter(adapter);

    binding.chipGroupFilter.setOnCheckedStateChangeListener(
        (group, checkedIds) -> {
          if (checkedIds.isEmpty()) {
            activeCategoryFilter = null;
          } else {
            int id = checkedIds.get(0);
            if (id == R.id.chip_filter_matched) {
              activeCategoryFilter = ScannerDocumentClassifier.CATEGORY_MATCHED;
            } else if (id == R.id.chip_filter_crosscheck) {
              activeCategoryFilter = ScannerDocumentClassifier.CATEGORY_CROSS_CHECK;
            } else if (id == R.id.chip_filter_unidentified) {
              activeCategoryFilter = ScannerDocumentClassifier.CATEGORY_UNIDENTIFIED;
            } else {
              activeCategoryFilter = null;
            }
          }
          applyFilter();
        });

    binding.editSearchSaved.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(Editable s) {
            searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
            applyFilter();
          }
        });

    scanJobProcessor
        .observeScannerSavedRecords()
        .observe(
            getViewLifecycleOwner(),
            records -> {
              allRecords = records != null ? new ArrayList<>(records) : new ArrayList<>();
              applyFilter();
            });
  }

  private void applyFilter() {
    if (binding == null) return;
    List<ScannerSavedRecord> filtered = new ArrayList<>();
    for (ScannerSavedRecord r : allRecords) {
      if (activeCategoryFilter != null && !activeCategoryFilter.equals(r.category)) {
        continue;
      }
      if (!searchQuery.isEmpty() && !matchesQuery(r, searchQuery)) {
        continue;
      }
      filtered.add(r);
    }
    adapter.submitList(filtered);
    binding.textEmptySaved.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
  }

  private static boolean matchesQuery(@NonNull ScannerSavedRecord r, @NonNull String q) {
    if (r.fileName != null && r.fileName.toLowerCase(Locale.ROOT).contains(q)) return true;
    if (r.resolvedDocRef != null && r.resolvedDocRef.toLowerCase(Locale.ROOT).contains(q)) {
      return true;
    }
    if (r.derivedSegment != null && r.derivedSegment.toLowerCase(Locale.ROOT).contains(q)) {
      return true;
    }
    if (r.perPageDocRefs != null) {
      for (String ref : r.perPageDocRefs) {
        if (ref != null && ref.toLowerCase(Locale.ROOT).contains(q)) return true;
      }
    }
    return false;
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
