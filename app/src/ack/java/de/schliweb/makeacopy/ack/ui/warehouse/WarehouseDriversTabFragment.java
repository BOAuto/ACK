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
import android.widget.ArrayAdapter;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.databinding.FragmentWarehouseDriversTabBinding;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;

/**
 * Warehouse Drivers tab: allows creating Driver users in the warehouse user's segment and resetting
 * any driver's passcode to 0000.
 */
@AndroidEntryPoint
public class WarehouseDriversTabFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentWarehouseDriversTabBinding binding;
  private WarehouseDriversAdapter adapter;
  private BosUser warehouseUser;
  private final List<String> segmentChoices = new ArrayList<>();

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseDriversTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    String phone = sessionManager.getLoggedInPhone();
    warehouseUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (warehouseUser == null) return;

    adapter =
        new WarehouseDriversAdapter(
            driver -> {
              storeRepository.resetDriverPasscode(driver.phone);
              Toast.makeText(
                      requireContext(),
                      driver.name + ": " + getString(R.string.bos_passcode_reset_done),
                      Toast.LENGTH_SHORT)
                  .show();
            });
    binding.recyclerDrivers.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerDrivers.setAdapter(adapter);

    boolean isPanIndia =
        LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(warehouseUser.segment);
    binding.spinnerDriverSegmentPanindia.setVisibility(isPanIndia ? View.VISIBLE : View.GONE);
    binding.textDriverSegmentHeader.setText(
        "Create Driver (" + warehouseUser.segment + ", Passcode 0000)");

    binding.buttonCreateDriver.setOnClickListener(v -> createDriver());

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null) return;
              if (isPanIndia) {
                segmentChoices.clear();
                for (BosSegment s : store.segments) segmentChoices.add(s.name);
                binding.spinnerDriverSegmentPanindia.setAdapter(
                    new ArrayAdapter<>(
                        requireContext(),
                        android.R.layout.simple_spinner_dropdown_item,
                        segmentChoices));
              }
              List<BosUser> drivers = storeRepository.getDriversForSegment(warehouseUser.segment);
              adapter.submitList(drivers);
              binding.textEmptyDrivers.setVisibility(drivers.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  private void createDriver() {
    if (binding == null || warehouseUser == null) return;
    String name =
        BosValidation.trimOrEmpty(
            binding.editDriverName.getText() != null
                ? binding.editDriverName.getText().toString()
                : null);
    String phone =
        BosValidation.trimOrEmpty(
            binding.editDriverPhone.getText() != null
                ? binding.editDriverPhone.getText().toString()
                : null);

    String seg = warehouseUser.segment;
    if (LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(seg)
        && binding.spinnerDriverSegmentPanindia.getSelectedItem() != null) {
      seg = binding.spinnerDriverSegmentPanindia.getSelectedItem().toString();
    }

    try {
      storeRepository.upsertUser(
          new BosUser(
              phone,
              name,
              seg,
              LocalJsonBosStoreRepository.ROLE_DRIVER,
              LocalJsonBosStoreRepository.DEFAULT_RESET_PASSCODE),
          null);
      binding.editDriverName.setText("");
      binding.editDriverPhone.setText("");
      Toast.makeText(requireContext(), "Driver created (passcode 0000)", Toast.LENGTH_SHORT).show();
    } catch (RuntimeException ex) {
      Toast.makeText(requireContext(), ex.getMessage(), Toast.LENGTH_SHORT).show();
    }
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
