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

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.jobs.ScannerDocumentStorage;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.scanner.BosQuickCaptureFragment;
import de.schliweb.makeacopy.databinding.FragmentScannerScanTabBinding;
import javax.inject.Inject;

/**
 * Scanner "Scan" tab: lets the user choose a dedicated local folder once (defaulted across
 * sessions) and rapidly shoot single- or multi-page Invoices or Delivery Challans into the
 * multi-threaded background OCR queue.
 */
@AndroidEntryPoint
public class ScannerScanTabFragment extends Fragment {

  @Inject AckSessionManager sessionManager;
  @Inject BosScanJobProcessor scanJobProcessor;

  private FragmentScannerScanTabBinding binding;
  @Nullable private String pendingModeAfterFolderPick;
  private int latestQueueCount;
  private int latestSavedCount;

  private final ActivityResultLauncher<android.net.Uri> folderPickerLauncher =
      registerForActivityResult(
          new ActivityResultContracts.OpenDocumentTree(),
          uri -> {
            if (!isAdded()) return;
            if (uri != null) {
              try {
                int flags =
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                requireContext().getContentResolver().takePersistableUriPermission(uri, flags);
              } catch (SecurityException ignored) {
                // Keep best-effort permission grant
              }
              String label =
                  ScannerDocumentStorage.resolveDisplayFolderName(
                      requireContext(), uri.toString(), null);
              sessionManager.setScannerOutputTreeUri(uri.toString());
              sessionManager.setScannerOutputTreeLabel(label);
              refreshFolderStatus();
              if (pendingModeAfterFolderPick != null) {
                String mode = pendingModeAfterFolderPick;
                pendingModeAfterFolderPick = null;
                launchQuickCapture(mode);
              }
            } else {
              pendingModeAfterFolderPick = null;
            }
          });

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentScannerScanTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);

    binding.buttonChooseFolder.setOnClickListener(
        v -> {
          pendingModeAfterFolderPick = null;
          folderPickerLauncher.launch(null);
        });
    binding.buttonScannerInv.setOnClickListener(
        v -> handleScanRequest(BosScanJobProcessor.MODE_SCANNER_INV));
    binding.buttonScannerDc.setOnClickListener(
        v -> handleScanRequest(BosScanJobProcessor.MODE_SCANNER_DC));

    refreshFolderStatus();
    updateSummary();

    scanJobProcessor
        .observeScannerQueueJobs()
        .observe(
            getViewLifecycleOwner(),
            jobs -> {
              latestQueueCount = jobs != null ? jobs.size() : 0;
              updateSummary();
            });
    scanJobProcessor
        .observeScannerSavedRecords()
        .observe(
            getViewLifecycleOwner(),
            records -> {
              latestSavedCount = records != null ? records.size() : 0;
              updateSummary();
            });
  }

  @Override
  public void onResume() {
    super.onResume();
    refreshFolderStatus();
  }

  private void refreshFolderStatus() {
    if (binding == null) return;
    String treeUri = sessionManager.getScannerOutputTreeUri();
    boolean valid = ScannerDocumentStorage.hasValidTreePermission(requireContext(), treeUri);
    if (valid) {
      String label =
          ScannerDocumentStorage.resolveDisplayFolderName(
              requireContext(), treeUri, sessionManager.getScannerOutputTreeLabel());
      binding.textFolderStatus.setText(getString(R.string.bos_scanner_folder_active, label));
      binding.buttonChooseFolder.setText(R.string.bos_scanner_folder_change);
    } else {
      binding.textFolderStatus.setText(R.string.bos_scanner_folder_unset);
      binding.buttonChooseFolder.setText(R.string.bos_scanner_folder_choose);
    }
  }

  private void updateSummary() {
    if (binding == null) return;
    binding.textScannerSummary.setText(
        getString(
            R.string.bos_scanner_summary,
            scanJobProcessor.getWorkerThreadCount(),
            latestQueueCount,
            latestSavedCount));
  }

  private void handleScanRequest(@NonNull String mode) {
    String treeUri = sessionManager.getScannerOutputTreeUri();
    if (!ScannerDocumentStorage.hasValidTreePermission(requireContext(), treeUri)) {
      new MaterialAlertDialogBuilder(requireContext())
          .setTitle(R.string.bos_scanner_folder_prompt_title)
          .setMessage(R.string.bos_scanner_folder_prompt_msg)
          .setPositiveButton(
              R.string.bos_scanner_folder_choose,
              (d, w) -> {
                pendingModeAfterFolderPick = mode;
                folderPickerLauncher.launch(null);
              })
          .setNegativeButton(
              "Scan Anyway",
              (d, w) -> {
                Toast.makeText(
                        requireContext(),
                        "Saving to internal app folder until a folder is selected",
                        Toast.LENGTH_SHORT)
                    .show();
                launchQuickCapture(mode);
              })
          .show();
      return;
    }
    launchQuickCapture(mode);
  }

  private void launchQuickCapture(@NonNull String mode) {
    Fragment navHost = getParentFragment();
    Bundle args = new Bundle();
    args.putString(BosQuickCaptureFragment.ARG_MODE, mode);
    args.putBoolean(BosQuickCaptureFragment.ARG_MULTI_PAGE, true);
    NavHostFragment.findNavController(navHost != null ? navHost : this)
        .navigate(R.id.ack_quick_capture, args);
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
