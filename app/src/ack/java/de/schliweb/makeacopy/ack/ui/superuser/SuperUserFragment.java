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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.sync.DriveSyncConfig;
import de.schliweb.makeacopy.ack.sync.SyncedBosStoreRepository;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.databinding.FragmentSuperuserBinding;
import java.text.DateFormat;
import java.util.Date;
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
    binding.buttonCloudSync.setOnClickListener(v -> showCloudSyncDialog());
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

  private void showCloudSyncDialog() {
    if (!(storeRepository instanceof SyncedBosStoreRepository synced)) {
      Toast.makeText(requireContext(), "Cloud sync repository unavailable.", Toast.LENGTH_SHORT)
          .show();
      return;
    }
    DriveSyncConfig cfg = synced.getSyncConfig();
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    LinearLayout layout = new LinearLayout(requireContext());
    layout.setOrientation(LinearLayout.VERTICAL);
    layout.setPadding(pad, pad / 2, pad, pad / 2);

    TextView statusView = new TextView(requireContext());
    StringBuilder status = new StringBuilder();
    status.append(cfg.isConfigured() ? "Status: Configured" : "Status: Offline / Not configured");
    if (cfg.getLastSyncEpochMs() > 0) {
      status
          .append("\nLast attempt: ")
          .append(DateFormat.getDateTimeInstance().format(new Date(cfg.getLastSyncEpochMs())));
    }
    if (cfg.getLastSyncError() != null && !cfg.getLastSyncError().isEmpty()) {
      status.append("\nLast error: ").append(cfg.getLastSyncError());
    }
    statusView.setText(status.toString());
    layout.addView(statusView);

    EditText urlInput = new EditText(requireContext());
    urlInput.setHint("Apps Script Web App URL (https://script.google.com/macros/s/.../exec)");
    urlInput.setSingleLine(true);
    urlInput.setText(cfg.getSyncUrl());
    layout.addView(urlInput);

    EditText secretInput = new EditText(requireContext());
    secretInput.setHint("BOS_APP_SECRET (>= 16 chars)");
    secretInput.setSingleLine(true);
    secretInput.setText(cfg.getAppSecret());
    layout.addView(secretInput);

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_superuser_sync_config)
        .setView(layout)
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            "Save & Sync Now",
            (d, w) -> {
              String u = urlInput.getText() != null ? urlInput.getText().toString().trim() : "";
              String s =
                  secretInput.getText() != null ? secretInput.getText().toString().trim() : "";
              cfg.saveConfig(u, s);
              Toast.makeText(requireContext(), "Syncing with Google Drive...", Toast.LENGTH_SHORT)
                  .show();
              synced.syncNowAsync(
                  outcome -> {
                    if (!isAdded()) return;
                    requireActivity()
                        .runOnUiThread(
                            () ->
                                Toast.makeText(requireContext(), outcome.message, Toast.LENGTH_LONG)
                                    .show());
                  });
            })
        .show();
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
