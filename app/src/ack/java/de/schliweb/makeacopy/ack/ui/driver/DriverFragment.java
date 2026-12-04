/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.driver;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.ack.ui.scanner.BosQuickCaptureFragment;
import de.schliweb.makeacopy.databinding.FragmentDriverBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/**
 * Driver dashboard with 3 tabs (Tasks, Completed, Handover) and collapsible delivery cards.
 * Completed tasks with uploaded documents can be selectively checked (with Select All) and handed
 * over to a Verifier user after confirmation.
 */
@AndroidEntryPoint
public class DriverFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  static final int TAB_TASKS = 0;
  static final int TAB_COMPLETED = 1;
  static final int TAB_HANDOVER = 2;

  private static final String[] DELIVERED_WO_ACK_REASONS =
      new String[] {
        "Replacement",
        "Person Not Available",
        "Security / Gate Drop",
        "Stamp / Sign Refused",
        "Goods Left at Reception"
      };

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;
  @Inject BosScanJobProcessor scanJobProcessor;

  private FragmentDriverBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser driverUser;
  private int currentTab = TAB_TASKS;
  private List<DeliveryTask> allDriverTasks = new ArrayList<>();
  private List<DeliveryTask> visibleTabTasks = new ArrayList<>();
  private boolean sawBackgroundProcessing;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentDriverBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, view, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    driverUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (driverUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(driverUser.name);

    adapter = new DeliveryTaskAdapter(true, this);
    binding.recyclerDriverTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerDriverTasks.setAdapter(adapter);

    binding.tabLayout.addOnTabSelectedListener(
        new TabLayout.OnTabSelectedListener() {
          @Override
          public void onTabSelected(TabLayout.Tab tab) {
            currentTab = tab.getPosition();
            renderTabTasks();
          }

          @Override
          public void onTabUnselected(TabLayout.Tab tab) {}

          @Override
          public void onTabReselected(TabLayout.Tab tab) {}
        });

    binding.checkboxSelectAll.setOnCheckedChangeListener(
        (btn, isChecked) -> adapter.setAllEligibleSelected(isChecked));

    binding.buttonInitiateHandover.setOnClickListener(
        v -> {
          if (currentTab != TAB_COMPLETED) return;
          List<String> selectedIds = adapter.getSelectedHandoverIds();
          if (selectedIds.isEmpty()) {
            Toast.makeText(
                    requireContext(), R.string.bos_driver_no_uploaded_selected, Toast.LENGTH_SHORT)
                .show();
            return;
          }
          startVerifierSelectionAndHandover(selectedIds);
        });

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || driverUser == null) return;
              allDriverTasks = storeRepository.getTasksForDriver(driverUser.phone);
              renderTabTasks();
            });

    scanJobProcessor
        .observeStatus()
        .observe(
            getViewLifecycleOwner(),
            status -> {
              if (status == null || binding == null) return;
              if (BosScanJobProcessor.ScanJobStatus.STATE_PROCESSING.equals(status.state)) {
                sawBackgroundProcessing = true;
              } else if (sawBackgroundProcessing
                  && (BosScanJobProcessor.ScanJobStatus.STATE_COMPLETED.equals(status.state)
                      || BosScanJobProcessor.ScanJobStatus.STATE_FAILED_NEEDS_MANUAL.equals(
                          status.state))) {
                sawBackgroundProcessing = false;
                Toast.makeText(requireContext(), status.message, Toast.LENGTH_LONG).show();
              }
            });
  }

  private void renderTabTasks() {
    if (binding == null) return;
    visibleTabTasks = filterTasksForTab(allDriverTasks, currentTab);
    adapter.setReadOnlyActions(currentTab == TAB_HANDOVER);
    adapter.setHandoverSelectionEnabled(currentTab == TAB_COMPLETED);
    adapter.submitList(visibleTabTasks);

    if (visibleTabTasks.isEmpty()) {
      binding.textEmptyDriver.setVisibility(View.VISIBLE);
      if (currentTab == TAB_COMPLETED) {
        binding.textEmptyDriver.setText(R.string.bos_driver_empty_completed);
      } else if (currentTab == TAB_HANDOVER) {
        binding.textEmptyDriver.setText(R.string.bos_driver_empty_handover);
      } else {
        binding.textEmptyDriver.setText(R.string.bos_driver_empty);
      }
    } else {
      binding.textEmptyDriver.setVisibility(View.GONE);
    }

    onHandoverSelectionChanged(
        adapter.getSelectedHandoverIds().size(), adapter.getEligibleHandoverCount());
  }

  @Override
  public void onHandoverSelectionChanged(int selectedCount, int eligibleCount) {
    if (binding == null) return;
    boolean showControls = currentTab == TAB_COMPLETED && eligibleCount > 0;
    binding.containerSelectAll.setVisibility(showControls ? View.VISIBLE : View.GONE);
    binding.buttonInitiateHandover.setVisibility(showControls ? View.VISIBLE : View.GONE);
    if (showControls) {
      binding.checkboxSelectAll.setText(
          getString(R.string.bos_driver_select_all_uploaded, eligibleCount));
      binding.checkboxSelectAll.setOnCheckedChangeListener(null);
      binding.checkboxSelectAll.setChecked(selectedCount > 0 && selectedCount == eligibleCount);
      binding.checkboxSelectAll.setOnCheckedChangeListener(
          (btn, isChecked) -> adapter.setAllEligibleSelected(isChecked));

      binding.buttonInitiateHandover.setText(
          getString(R.string.bos_driver_initiate_handover, selectedCount));
    }
  }

  @NonNull
  static List<DeliveryTask> filterTasksForTab(@NonNull List<DeliveryTask> tasks, int tabIndex) {
    List<DeliveryTask> filtered = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      if (DeliveryTask.HANDOVER_RECEIVED.equals(t.handoverStage)) {
        continue;
      }
      boolean isHandoverPending =
          DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage)
              || (t.handoverStage != null && !t.handoverStage.trim().isEmpty());
      boolean isPending = t.status == null || DeliveryTask.STATUS_ASSIGNED.equals(t.status);
      if (tabIndex == TAB_HANDOVER) {
        if (isHandoverPending) filtered.add(t);
      } else if (tabIndex == TAB_COMPLETED) {
        if (!isPending && !isHandoverPending) filtered.add(t);
      } else {
        if (isPending && !isHandoverPending) filtered.add(t);
      }
    }
    return filtered;
  }

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
    if (currentTab == TAB_HANDOVER) return;
    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : (task.challanNumber != null
                ? task.challanNumber
                : (task.invoiceNumber != null ? task.invoiceNumber : "Delivery Task"));
    showTaskActionSheet(task, title);
  }

  @Override
  public void onDocumentClick(@NonNull DeliveryTask task, @NonNull String docRef) {
    if (currentTab == TAB_HANDOVER) return;
    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? docRef + " • " + task.customerCompany
            : docRef;
    showTaskActionSheet(task, title);
  }

  @Override
  public void onCallReceiverClick(@NonNull DeliveryTask task) {
    dialReceiver(task);
  }

  private void dialReceiver(@NonNull DeliveryTask task) {
    if (task.receiverPhone == null || task.receiverPhone.trim().isEmpty()) return;
    Intent dialIntent =
        new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", task.receiverPhone.trim(), null));
    try {
      startActivity(dialIntent);
    } catch (ActivityNotFoundException ex) {
      Toast.makeText(requireContext(), R.string.bos_no_dialer_app, Toast.LENGTH_SHORT).show();
    }
  }

  private void showTaskActionSheet(@NonNull DeliveryTask task, @NonNull String title) {
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    options.add(getString(R.string.bos_action_upload_document));
    actions.add(() -> startQuickAutoUpload(task));

    options.add(getString(R.string.bos_quick_capture_manual));
    actions.add(() -> startMakeACopyUpload(task));

    options.add(getString(R.string.bos_action_delivered_without_ack));
    actions.add(() -> promptDeliveredWithoutAckReason(task));

    options.add(getString(R.string.bos_action_undelivered));
    actions.add(() -> promptUndeliveredNote(task));

    if (DeliveryTaskAdapter.hasAckDocument(task)) {
      options.add(getString(R.string.bos_view_uploaded_ack_action));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, false));
    }
    BosUiUtils.appendScannedOriginDocActions(this, storeRepository, task, options, actions);

    if (currentTab == TAB_COMPLETED && DeliveryTaskAdapter.hasUploadedDocument(task)) {
      options.add(getString(R.string.bos_driver_action_handover_one));
      actions.add(() -> startVerifierSelectionAndHandover(Collections.singletonList(task.id)));
    }

    boolean hasReceiverPhone = task.receiverPhone != null && !task.receiverPhone.trim().isEmpty();
    if (hasReceiverPhone) {
      String label =
          (task.receiverName != null && !task.receiverName.trim().isEmpty())
              ? getString(R.string.bos_call_receiver)
                  + ": "
                  + task.receiverName.trim()
                  + " ("
                  + task.receiverPhone.trim()
                  + ")"
              : getString(R.string.bos_call_receiver) + " (" + task.receiverPhone.trim() + ")";
      options.add(label);
      actions.add(() -> dialReceiver(task));
    }

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .setCancelable(false)
        .setItems(
            options.toArray(new String[0]),
            (dialog, which) -> {
              if (which >= 0 && which < actions.size()) {
                actions.get(which).run();
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void startVerifierSelectionAndHandover(@NonNull List<String> taskIds) {
    if (taskIds.isEmpty() || driverUser == null) return;
    String seg = driverUser.segment != null ? driverUser.segment : "BLR";
    List<BosUser> verifiers = storeRepository.getVerifiersForSegment(seg);
    if (verifiers.isEmpty()) {
      Toast.makeText(requireContext(), R.string.bos_driver_no_verifier_found, Toast.LENGTH_LONG)
          .show();
      return;
    }
    if (verifiers.size() == 1) {
      confirmAndInitiateHandover(taskIds, verifiers.get(0));
      return;
    }

    String[] labels = new String[verifiers.size()];
    for (int i = 0; i < verifiers.size(); i++) {
      BosUser v = verifiers.get(i);
      labels[i] = v.name + " (" + v.phone + ")";
    }
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_driver_pick_verifier_title)
        .setCancelable(false)
        .setItems(
            labels,
            (dialog, which) -> {
              if (which >= 0 && which < verifiers.size()) {
                confirmAndInitiateHandover(taskIds, verifiers.get(which));
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void confirmAndInitiateHandover(
      @NonNull List<String> taskIds, @NonNull BosUser verifier) {
    if (taskIds.isEmpty()) return;
    String verifierLabel = verifier.name + " (" + verifier.phone + ")";
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_driver_handover_confirm_title)
        .setMessage(
            getString(R.string.bos_driver_handover_confirm_msg, taskIds.size(), verifierLabel))
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.submitDriverHandover(taskIds, verifier.phone, verifier.name);
              Toast.makeText(
                      requireContext(),
                      getString(R.string.bos_driver_handover_done, taskIds.size(), verifier.name),
                      Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void startQuickAutoUpload(@NonNull DeliveryTask task) {
    Bundle args = new Bundle();
    args.putString(BosQuickCaptureFragment.ARG_MODE, BosScanJobProcessor.MODE_DRIVER_ACK);
    args.putString(BosQuickCaptureFragment.ARG_TASK_ID, task.id);
    args.putBoolean(BosQuickCaptureFragment.ARG_MULTI_PAGE, true);
    NavHostFragment.findNavController(this).navigate(R.id.ack_quick_capture, args);
  }

  private void startMakeACopyUpload(@NonNull DeliveryTask task) {
    sessionManager.prepareDriverScanPrefs();
    sessionManager.setPendingUploadTaskId(task.id);
    NavHostFragment.findNavController(this).navigate(R.id.mobile_navigation);
  }

  private void promptDeliveredWithoutAckReason(@NonNull DeliveryTask task) {
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_delivered_wo_ack_title)
        .setCancelable(false)
        .setItems(
            DELIVERED_WO_ACK_REASONS,
            (dialog, which) -> {
              String reason = DELIVERED_WO_ACK_REASONS[which];
              storeRepository.markTaskDeliveredWithoutAck(task.id, reason);
              Toast.makeText(requireContext(), "Delivered w/o Ack: " + reason, Toast.LENGTH_SHORT)
                  .show();
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void promptUndeliveredNote(@NonNull DeliveryTask task) {
    EditText noteInput = new EditText(requireContext());
    noteInput.setHint(R.string.bos_task_note_hint);
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    noteInput.setPadding(pad, pad, pad, pad);

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_action_undelivered)
        .setView(noteInput)
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_save,
            (d, w) -> {
              String note =
                  noteInput.getText() != null ? noteInput.getText().toString().trim() : "";
              storeRepository.markTaskUndelivered(task.id, note.isEmpty() ? null : note);
              Toast.makeText(requireContext(), "Task status updated", Toast.LENGTH_SHORT).show();
            })
        .show();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
