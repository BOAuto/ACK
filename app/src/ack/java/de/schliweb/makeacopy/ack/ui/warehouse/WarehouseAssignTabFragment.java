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
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.databinding.FragmentWarehouseAssignTabBinding;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;

/**
 * Default Warehouse tab: assigns a Delivery Challan, Invoice, or both to a segment Driver or
 * Courier Partner (with AWB).
 */
@AndroidEntryPoint
public class WarehouseAssignTabFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentWarehouseAssignTabBinding binding;
  private BosUser warehouseUser;
  private String selectedTargetSegment = "BLR";
  private final List<BosUser> availableDrivers = new ArrayList<>();
  private final List<String> panIndiaSegments = new ArrayList<>();

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseAssignTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);

    String phone = sessionManager.getLoggedInPhone();
    warehouseUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (warehouseUser == null) return;

    configureSegmentSelector();
    configureDocumentCheckboxes();
    configureFulfillmentToggle();

    binding.buttonAssign.setOnClickListener(v -> submitAssignment());

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store != null) {
                refreshPanIndiaSegments(store);
                updatePrefixHints(store);
                refreshDriverDropdown();
              }
            });
  }

  private void configureSegmentSelector() {
    String seg = warehouseUser.segment != null ? warehouseUser.segment : "BLR";
    if ("MUM".equalsIgnoreCase(seg)) {
      selectedTargetSegment = "MUM";
      binding.toggleMumBlr.setVisibility(View.VISIBLE);
      binding.toggleMumBlr.check(R.id.btn_seg_mum);
      binding.toggleMumBlr.addOnButtonCheckedListener(
          (group, checkedId, isChecked) -> {
            if (!isChecked) return;
            selectedTargetSegment = (checkedId == R.id.btn_seg_blr) ? "BLR" : "MUM";
            updatePrefixHints(storeRepository.getSnapshot());
            refreshDriverDropdown();
          });
    } else if (LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(seg)) {
      binding.spinnerPanindiaSegment.setVisibility(View.VISIBLE);
      binding.spinnerPanindiaSegment.setOnItemSelectedListener(
          new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
              if (position >= 0 && position < panIndiaSegments.size()) {
                selectedTargetSegment = panIndiaSegments.get(position);
                updatePrefixHints(storeRepository.getSnapshot());
                refreshDriverDropdown();
              }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
          });
    } else {
      selectedTargetSegment = seg;
      binding.textFixedSegment.setVisibility(View.VISIBLE);
      binding.textFixedSegment.setText(seg);
    }
  }

  private void refreshPanIndiaSegments(BosStore store) {
    if (!LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(warehouseUser.segment)) {
      return;
    }
    panIndiaSegments.clear();
    for (BosSegment s : store.segments) {
      if (s.hasSeries()) {
        panIndiaSegments.add(s.name);
      }
    }
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, panIndiaSegments);
    binding.spinnerPanindiaSegment.setAdapter(adapter);
    int idx = panIndiaSegments.indexOf(selectedTargetSegment);
    if (idx >= 0) {
      binding.spinnerPanindiaSegment.setSelection(idx);
    } else if (!panIndiaSegments.isEmpty()) {
      selectedTargetSegment = panIndiaSegments.get(0);
    }
  }

  private void configureDocumentCheckboxes() {
    binding.checkChallan.setOnCheckedChangeListener(
        (btn, checked) ->
            binding.tilChallanNumber.setVisibility(checked ? View.VISIBLE : View.GONE));
    binding.checkInvoice.setOnCheckedChangeListener(
        (btn, checked) ->
            binding.tilInvoiceNumber.setVisibility(checked ? View.VISIBLE : View.GONE));
  }

  private void configureFulfillmentToggle() {
    binding.radioFulfillment.setOnCheckedChangeListener(
        (group, checkedId) -> {
          boolean isDriver = checkedId == R.id.radio_driver;
          binding.containerDriver.setVisibility(isDriver ? View.VISIBLE : View.GONE);
          binding.containerCourier.setVisibility(isDriver ? View.GONE : View.VISIBLE);
        });
  }

  private void updatePrefixHints(BosStore store) {
    if (binding == null) return;
    BosSegment seg = findSegment(store, selectedTargetSegment);
    String chalPrefix = (seg != null && seg.hasSeries()) ? seg.challanPrefix : "DOCD";
    String invPrefix = (seg != null && seg.hasSeries()) ? seg.invoicePrefix : "DOCI";
    binding.tilChallanNumber.setPrefixText(chalPrefix + "-");
    binding.tilInvoiceNumber.setPrefixText(invPrefix + "-");
  }

  private void refreshDriverDropdown() {
    if (binding == null || warehouseUser == null) return;
    availableDrivers.clear();
    availableDrivers.addAll(storeRepository.getDriversForSegment(warehouseUser.segment));

    List<String> labels = new ArrayList<>();
    for (BosUser d : availableDrivers) {
      labels.add(d.name + " (" + d.phone + ")");
    }
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels);
    binding.spinnerDriver.setAdapter(adapter);

    boolean empty = availableDrivers.isEmpty();
    binding.spinnerDriver.setVisibility(empty ? View.GONE : View.VISIBLE);
    binding.textNoDrivers.setVisibility(empty ? View.VISIBLE : View.GONE);
  }

  private void submitAssignment() {
    if (binding == null || warehouseUser == null) return;
    boolean useChallan = binding.checkChallan.isChecked();
    boolean useInvoice = binding.checkInvoice.isChecked();

    if (!useChallan && !useInvoice) {
      Toast.makeText(
              requireContext(),
              "Select Delivery Challan, Invoice, or both.",
              Toast.LENGTH_SHORT)
          .show();
      return;
    }

    BosSegment seg = findSegment(storeRepository.getSnapshot(), selectedTargetSegment);
    String chalPrefix = seg != null ? seg.challanPrefix : "DOCD";
    String invPrefix = seg != null ? seg.invoicePrefix : "DOCI";

    String rawChallan =
        BosValidation.trimOrEmpty(
            binding.editChallanNumber.getText() != null
                ? binding.editChallanNumber.getText().toString()
                : null);
    String rawInvoice =
        BosValidation.trimOrEmpty(
            binding.editInvoiceNumber.getText() != null
                ? binding.editInvoiceNumber.getText().toString()
                : null);

    if (useChallan && rawChallan.isEmpty()) {
      binding.tilChallanNumber.setError("Enter Delivery Challan number");
      return;
    } else {
      binding.tilChallanNumber.setError(null);
    }
    if (useInvoice && rawInvoice.isEmpty()) {
      binding.tilInvoiceNumber.setError("Enter Invoice number");
      return;
    } else {
      binding.tilInvoiceNumber.setError(null);
    }

    DeliveryTask task = new DeliveryTask();
    task.targetSegment = selectedTargetSegment;
    task.warehouseSegment = warehouseUser.segment;
    task.createdByPhone = warehouseUser.phone;
    task.challanNumber = useChallan ? (chalPrefix + "-" + rawChallan) : null;
    task.invoiceNumber = useInvoice ? (invPrefix + "-" + rawInvoice) : null;

    if (binding.radioDriver.isChecked()) {
      int pos = binding.spinnerDriver.getSelectedItemPosition();
      if (availableDrivers.isEmpty() || pos < 0 || pos >= availableDrivers.size()) {
        Toast.makeText(requireContext(), R.string.bos_no_drivers_in_segment, Toast.LENGTH_SHORT)
            .show();
        return;
      }
      BosUser driver = availableDrivers.get(pos);
      task.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
      task.driverPhone = driver.phone;
      task.driverName = driver.name;
    } else {
      String courierParty =
          BosValidation.trimOrEmpty(
              binding.editCourierParty.getText() != null
                  ? binding.editCourierParty.getText().toString()
                  : null);
      String awb =
          BosValidation.trimOrEmpty(
              binding.editAwbNumber.getText() != null
                  ? binding.editAwbNumber.getText().toString()
                  : null);
      if (courierParty.isEmpty() || awb.isEmpty()) {
        Toast.makeText(
                requireContext(), "Enter courier party and AWB number.", Toast.LENGTH_SHORT)
            .show();
        return;
      }
      task.fulfillmentType = DeliveryTask.FULFILLMENT_COURIER;
      task.courierParty = courierParty;
      task.awbNumber = awb;
    }

    storeRepository.assignDeliveryTask(task);
    binding.editChallanNumber.setText("");
    binding.editInvoiceNumber.setText("");
    binding.editCourierParty.setText("");
    binding.editAwbNumber.setText("");
    Toast.makeText(requireContext(), R.string.bos_assign_success, Toast.LENGTH_SHORT).show();
  }

  @Nullable
  private static BosSegment findSegment(BosStore store, String segName) {
    for (BosSegment s : store.segments) {
      if (s.name.equalsIgnoreCase(segName)) return s;
    }
    return null;
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
