/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.superuser;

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
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.databinding.FragmentSuperuserBinding;
import javax.inject.Inject;

/** SuperUser dashboard with Users, Segments, and Roles tabs plus global Warehouse config. */
@AndroidEntryPoint
public class SuperUserFragment extends Fragment {

  @Inject AckSessionManager sessionManager;
  @Inject BosStoreRepository storeRepository;

  private FragmentSuperuserBinding binding;
  private int currentTabIndex = SuperUserListTabFragment.TAB_USERS;
  private boolean updatingSwitchFromStore;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentSuperuserBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(
        view, binding.topAppBar, binding.superuserTabContainer, binding.fabAdd);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));
    binding.switchManualEntry.setOnCheckedChangeListener(
        (buttonView, isChecked) -> {
          if (!updatingSwitchFromStore) {
            storeRepository.setManualEntryEnabled(isChecked);
          }
        });
    binding.switchSegmentSelector.setOnCheckedChangeListener(
        (buttonView, isChecked) -> {
          if (!updatingSwitchFromStore) {
            storeRepository.setShowSegmentSelector(isChecked);
          }
        });
    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store != null && binding != null) {
                updatingSwitchFromStore = true;
                binding.switchManualEntry.setChecked(store.manualEntryEnabled);
                binding.switchSegmentSelector.setChecked(store.showSegmentSelector);
                updatingSwitchFromStore = false;
              }
            });

    binding.fabAdd.setOnClickListener(
        v -> {
          Fragment current =
              getChildFragmentManager().findFragmentById(R.id.superuser_tab_container);
          if (current instanceof SuperUserListTabFragment) {
            ((SuperUserListTabFragment) current).openCreateDialog();
          }
        });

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
      showTab(SuperUserListTabFragment.TAB_USERS);
    }
  }

  private void showTab(int index) {
    currentTabIndex = index;
    getChildFragmentManager()
        .beginTransaction()
        .replace(
            R.id.superuser_tab_container, SuperUserListTabFragment.newInstance(currentTabIndex))
        .commit();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
