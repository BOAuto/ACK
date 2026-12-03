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
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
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
import java.util.List;
import javax.inject.Inject;

/**
 * Driver dashboard: lists delivery tasks assigned to the logged-in driver, supports drag-and-drop /
 * button reordering, and presents 3 delivery actions (Upload Document via MakeACopy, Delivered w/o
 * Ack, Undelivered).
 */
@AndroidEntryPoint
public class DriverFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentDriverBinding binding;
  private DeliveryTaskAdapter adapter;
  private ItemTouchHelper itemTouchHelper;
  private BosUser driverUser;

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
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, binding.recyclerDriverTasks, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    driverUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (driverUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(driverUser.name + " • " + driverUser.segment);

    adapter = new DeliveryTaskAdapter(true, this);
    binding.recyclerDriverTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerDriverTasks.setAdapter(adapter);

    itemTouchHelper =
        new ItemTouchHelper(
            new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
              @Override
              public boolean onMove(
                  @NonNull RecyclerView recyclerView,
                  @NonNull RecyclerView.ViewHolder viewHolder,
                  @NonNull RecyclerView.ViewHolder target) {
                adapter.moveItem(
                    viewHolder.getBindingAdapterPosition(), target.getBindingAdapterPosition());
                return true;
              }

              @Override
              public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {}

              @Override
              public void clearView(
                  @NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                if (driverUser != null) {
                  storeRepository.reorderDriverTasks(driverUser.phone, adapter.getOrderedIds());
                }
              }
            });
    itemTouchHelper.attachToRecyclerView(binding.recyclerDriverTasks);

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || driverUser == null) return;
              List<DeliveryTask> tasks = storeRepository.getTasksForDriver(driverUser.phone);
              adapter.submitList(tasks);
              binding.textEmptyDriver.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  private static final String[] DELIVERED_WO_ACK_REASONS =
      new String[] {
        "Replacement",
        "Person Not Available",
        "Security / Gate Drop",
        "Stamp / Sign Refused",
        "Goods Left at Reception"
      };

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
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
    options.add(getString(R.string.bos_action_upload_document));
    options.add(getString(R.string.bos_action_delivered_without_ack));
    options.add(getString(R.string.bos_action_undelivered));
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
    }

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .setCancelable(false)
        .setItems(
            options.toArray(new String[0]),
            (dialog, which) -> {
              if (which == 0) {
                startMakeACopyUpload(task);
              } else if (which == 1) {
                promptDeliveredWithoutAckReason(task);
              } else if (which == 2) {
                promptUndeliveredNote(task);
              } else if (which == 3 && hasReceiverPhone) {
                dialReceiver(task);
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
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
  public void onStartDrag(@NonNull RecyclerView.ViewHolder viewHolder) {
    if (itemTouchHelper != null) {
      itemTouchHelper.startDrag(viewHolder);
    }
  }

  @Override
  public void onMoveUp(int position) {
    if (position > 0 && driverUser != null) {
      adapter.moveItem(position, position - 1);
      storeRepository.reorderDriverTasks(driverUser.phone, adapter.getOrderedIds());
    }
  }

  @Override
  public void onMoveDown(int position) {
    if (position >= 0 && position < adapter.getItemCount() - 1 && driverUser != null) {
      adapter.moveItem(position, position + 1);
      storeRepository.reorderDriverTasks(driverUser.phone, adapter.getOrderedIds());
    }
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
