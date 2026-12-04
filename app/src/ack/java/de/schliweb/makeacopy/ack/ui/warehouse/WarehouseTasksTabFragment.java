/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.warehouse;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.databinding.FragmentWarehouseTasksTabBinding;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.inject.Inject;

/**
 * Warehouse tab displaying assigned driver delivery tasks within the warehouse user's segment
 * scope, filterable by driver or searchable across all tasks/documents for live custody lookup.
 */
@AndroidEntryPoint
public class WarehouseTasksTabFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;
  @Inject BosScanJobProcessor scanJobProcessor;

  private FragmentWarehouseTasksTabBinding binding;
  private DeliveryTaskAdapter adapter;
  private final List<String> filterDriverPhones = new ArrayList<>();
  private List<DeliveryTask> allScopedTasks = new ArrayList<>();
  @Nullable private String selectedDriverPhone;
  @NonNull private String searchQuery = "";
  private boolean updatingSpinner;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseTasksTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    String phone = sessionManager.getLoggedInPhone();
    BosUser user = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (user == null) return;

    adapter = new DeliveryTaskAdapter(false, this::showTaskDocumentsSheet);
    binding.recyclerTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerTasks.setAdapter(adapter);

    binding.spinnerFilterDriver.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
            if (updatingSpinner) return;
            if (position >= 0 && position < filterDriverPhones.size()) {
              selectedDriverPhone = filterDriverPhones.get(position);
              applyDriverFilter();
            }
          }

          @Override
          public void onNothingSelected(AdapterView<?> parent) {}
        });

    binding.editSearchDoc.addTextChangedListener(
        new TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {
            searchQuery = s != null ? s.toString().trim() : "";
            applyDriverFilter();
          }

          @Override
          public void afterTextChanged(Editable s) {}
        });

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null) return;
              allScopedTasks = storeRepository.getTasksForSegmentScope(user.segment);
              refreshFilterOptions(user.segment);
              applyDriverFilter();
            });

    scanJobProcessor
        .observePendingAutoAssignJobs()
        .observe(
            getViewLifecycleOwner(),
            jobs -> {
              if (binding == null) return;
              int count = jobs != null ? jobs.size() : 0;
              if (count > 0) {
                binding.textTasksBgAssignStatus.setText(
                    getString(R.string.bos_bg_assign_running_banner, count));
                binding.textTasksBgAssignStatus.setVisibility(View.VISIBLE);
              } else {
                binding.textTasksBgAssignStatus.setVisibility(View.GONE);
              }
            });
  }

  private void refreshFilterOptions(@NonNull String segmentScope) {
    if (binding == null) return;
    Map<String, String> driverMap = new LinkedHashMap<>();
    for (BosUser d : storeRepository.getDriversForSegment(segmentScope)) {
      if (d.phone != null && !d.phone.trim().isEmpty()) {
        String label =
            (d.name != null && !d.name.trim().isEmpty() ? d.name.trim() : d.phone)
                + " ("
                + d.phone
                + ")";
        driverMap.put(d.phone, label);
      }
    }
    for (DeliveryTask t : allScopedTasks) {
      if (t.driverPhone != null
          && !t.driverPhone.trim().isEmpty()
          && !driverMap.containsKey(t.driverPhone)) {
        String label =
            (t.driverName != null && !t.driverName.trim().isEmpty()
                    ? t.driverName.trim()
                    : t.driverPhone)
                + " ("
                + t.driverPhone
                + ")";
        driverMap.put(t.driverPhone, label);
      }
    }

    filterDriverPhones.clear();
    List<String> labels = new ArrayList<>();
    filterDriverPhones.add(null);
    labels.add(getString(R.string.bos_filter_all_drivers));

    List<Map.Entry<String, String>> entries = new ArrayList<>(driverMap.entrySet());
    entries.sort(
        (a, b) ->
            a.getValue().toLowerCase(Locale.ROOT).compareTo(b.getValue().toLowerCase(Locale.ROOT)));
    for (Map.Entry<String, String> e : entries) {
      filterDriverPhones.add(e.getKey());
      labels.add(e.getValue());
    }

    updatingSpinner = true;
    ArrayAdapter<String> spinnerAdapter =
        new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels);
    binding.spinnerFilterDriver.setAdapter(spinnerAdapter);
    int selIdx = selectedDriverPhone != null ? filterDriverPhones.indexOf(selectedDriverPhone) : 0;
    if (selIdx < 0) {
      selIdx = 0;
      selectedDriverPhone = null;
    }
    binding.spinnerFilterDriver.setSelection(selIdx);
    updatingSpinner = false;
  }

  private void applyDriverFilter() {
    if (binding == null) return;
    List<DeliveryTask> filtered =
        !searchQuery.isEmpty()
            ? storeRepository.findTasksByBaseDocRef(searchQuery)
            : filterTasksByDriver(allScopedTasks, selectedDriverPhone);
    adapter.submitList(filtered);
    binding.textEmptyTasks.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    binding.textTaskCount.setText(String.valueOf(filtered.size()));
  }

  @NonNull
  static List<DeliveryTask> filterTasksByDriver(
      @NonNull List<DeliveryTask> tasks, @Nullable String driverPhone) {
    if (driverPhone == null || driverPhone.trim().isEmpty()) {
      return new ArrayList<>(tasks);
    }
    List<DeliveryTask> filtered = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      if (driverPhone.equals(t.driverPhone)) {
        filtered.add(t);
      }
    }
    return filtered;
  }

  private void showTaskDocumentsSheet(@NonNull DeliveryTask task) {
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (DeliveryTaskAdapter.hasAckDocument(task)) {
      options.add(getString(R.string.bos_view_uploaded_ack_action));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, false));
    }
    if ((task.docketCopyUri != null && !task.docketCopyUri.trim().isEmpty())
        || (task.docketDriveFileId != null && !task.docketDriveFileId.trim().isEmpty())) {
      options.add(getString(R.string.bos_courier_view_docket));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, true));
    }
    BosUiUtils.appendScannedOriginDocActions(this, storeRepository, task, options, actions);

    if (options.isEmpty()) {
      Toast.makeText(requireContext(), "No processed document attached yet", Toast.LENGTH_SHORT)
          .show();
      return;
    }
    if (options.size() == 1) {
      actions.get(0).run();
      return;
    }
    String title =
        (task.customerCompany != null && !task.customerCompany.trim().isEmpty())
            ? task.customerCompany.trim()
            : (task.invoiceNumber != null
                ? task.invoiceNumber
                : (task.challanNumber != null ? task.challanNumber : "Task Documents"));
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .setItems(
            options.toArray(new String[0]),
            (d, which) -> {
              if (which >= 0 && which < actions.size()) {
                actions.get(which).run();
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
