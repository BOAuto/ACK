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
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.databinding.FragmentDriverBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/**
 * Driver dashboard with 3 tabs (Tasks, Completed, Submitted) and collapsible delivery cards
 * supporting direct Call, clickable Inv/DC delivery actions, status modification, and handover
 * initiation.
 */
@AndroidEntryPoint
public class DriverFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  static final int TAB_TASKS = 0;
  static final int TAB_COMPLETED = 1;
  static final int TAB_SUBMITTED = 2;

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

  private FragmentDriverBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser driverUser;
  private int currentTab = TAB_TASKS;
  private List<DeliveryTask> allDriverTasks = new ArrayList<>();
  private List<DeliveryTask> visibleTabTasks = new ArrayList<>();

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

    binding.buttonInitiateHandover.setOnClickListener(
        v -> {
          if (currentTab != TAB_COMPLETED || visibleTabTasks.isEmpty()) return;
          List<String> ids = new ArrayList<>(visibleTabTasks.size());
          for (DeliveryTask t : visibleTabTasks) {
            ids.add(t.id);
          }
          confirmAndInitiateHandover(ids);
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
  }

  private void renderTabTasks() {
    if (binding == null) return;
    visibleTabTasks = filterTasksForTab(allDriverTasks, currentTab);
    adapter.setReadOnlyActions(currentTab == TAB_SUBMITTED);
    adapter.submitList(visibleTabTasks);

    if (visibleTabTasks.isEmpty()) {
      binding.textEmptyDriver.setVisibility(View.VISIBLE);
      if (currentTab == TAB_COMPLETED) {
        binding.textEmptyDriver.setText(R.string.bos_driver_empty_completed);
      } else if (currentTab == TAB_SUBMITTED) {
        binding.textEmptyDriver.setText(R.string.bos_driver_empty_submitted);
      } else {
        binding.textEmptyDriver.setText(R.string.bos_driver_empty);
      }
    } else {
      binding.textEmptyDriver.setVisibility(View.GONE);
    }

    if (currentTab == TAB_COMPLETED && !visibleTabTasks.isEmpty()) {
      binding.buttonInitiateHandover.setVisibility(View.VISIBLE);
      binding.buttonInitiateHandover.setText(
          getString(R.string.bos_driver_initiate_handover, visibleTabTasks.size()));
    } else {
      binding.buttonInitiateHandover.setVisibility(View.GONE);
    }
  }

  @NonNull
  static List<DeliveryTask> filterTasksForTab(@NonNull List<DeliveryTask> tasks, int tabIndex) {
    List<DeliveryTask> filtered = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      boolean isSubmitted = t.handoverStage != null && !t.handoverStage.trim().isEmpty();
      boolean isPending = t.status == null || DeliveryTask.STATUS_ASSIGNED.equals(t.status);
      if (tabIndex == TAB_SUBMITTED) {
        if (isSubmitted) filtered.add(t);
      } else if (tabIndex == TAB_COMPLETED) {
        if (!isPending && !isSubmitted) filtered.add(t);
      } else {
        if (isPending && !isSubmitted) filtered.add(t);
      }
    }
    return filtered;
  }

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
    if (currentTab == TAB_SUBMITTED) return;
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
    if (currentTab == TAB_SUBMITTED) return;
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
    actions.add(() -> startMakeACopyUpload(task));

    options.add(getString(R.string.bos_action_delivered_without_ack));
    actions.add(() -> promptDeliveredWithoutAckReason(task));

    options.add(getString(R.string.bos_action_undelivered));
    actions.add(() -> promptUndeliveredNote(task));

    if (currentTab == TAB_COMPLETED) {
      options.add(getString(R.string.bos_driver_action_handover_one));
      actions.add(() -> confirmAndInitiateHandover(Collections.singletonList(task.id)));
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

  private void confirmAndInitiateHandover(@NonNull List<String> taskIds) {
    if (taskIds.isEmpty()) return;
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_driver_handover_confirm_title)
        .setMessage(getString(R.string.bos_driver_handover_confirm_msg, taskIds.size()))
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.submitDriverHandover(taskIds);
              Toast.makeText(
                      requireContext(),
                      getString(R.string.bos_driver_handover_done, taskIds.size()),
                      Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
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
