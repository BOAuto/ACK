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
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import com.google.android.material.tabs.TabLayout;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.databinding.FragmentWarehouseBinding;
import javax.inject.Inject;

/**
 * Warehouse dashboard hosting 3 tabs: Assign (default), Drivers (create & reset passcodes), and
 * Tasks (Driver deliveries only).
 */
@AndroidEntryPoint
public class WarehouseFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentWarehouseBinding binding;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, binding.warehouseTabContainer, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    BosUser user = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (user == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(getString(R.string.bos_warehouse_title) + " • " + user.segment);

    binding.tabLayout.addOnTabSelectedListener(
        new TabLayout.OnTabSelectedListener() {
          @Override
          public void onTabSelected(TabLayout.Tab tab) {
            showTab(tab.getPosition());
          }

          @Override
          public void onTabUnselected(TabLayout.Tab tab) {}

          @Override
          public void onTabReselected(TabLayout.Tab tab) {}
        });

    if (savedInstanceState == null) {
      showTab(0);
    }
  }

  private void showTab(int position) {
    Fragment target;
    if (position == 1) {
      target = new WarehouseDriversTabFragment();
    } else if (position == 2) {
      target = new WarehouseTasksTabFragment();
    } else {
      target = new WarehouseAssignTabFragment();
    }
    getChildFragmentManager()
        .beginTransaction()
        .replace(R.id.warehouse_tab_container, target)
        .commit();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
