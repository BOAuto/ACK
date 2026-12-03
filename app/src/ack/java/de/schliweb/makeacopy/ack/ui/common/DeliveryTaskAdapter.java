/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.common;

import android.annotation.SuppressLint;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.databinding.ItemDeliveryTaskBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Shared RecyclerView adapter for {@link DeliveryTask} cards used by both Warehouse (read-only) and
 * Driver (drag-reorderable + interactive actions).
 */
public class DeliveryTaskAdapter extends RecyclerView.Adapter<DeliveryTaskAdapter.TaskHolder> {

  public interface DriverInteractionListener {
    void onTaskClick(@NonNull DeliveryTask task);

    default void onDocumentClick(@NonNull DeliveryTask task, @NonNull String docRef) {
      onTaskClick(task);
    }

    default void onCallReceiverClick(@NonNull DeliveryTask task) {}

    default void onStartDrag(@NonNull RecyclerView.ViewHolder viewHolder) {}

    default void onMoveUp(int position) {}

    default void onMoveDown(int position) {}
  }

  private final List<DeliveryTask> tasks = new ArrayList<>();
  private final boolean reorderEnabled;
  @Nullable private final DriverInteractionListener listener;

  public DeliveryTaskAdapter(boolean reorderEnabled, @Nullable DriverInteractionListener listener) {
    this.reorderEnabled = reorderEnabled;
    this.listener = listener;
  }

  public void submitList(@NonNull List<DeliveryTask> newTasks) {
    tasks.clear();
    tasks.addAll(newTasks);
    notifyDataSetChanged();
  }

  public void moveItem(int fromPosition, int toPosition) {
    if (fromPosition < 0
        || toPosition < 0
        || fromPosition >= tasks.size()
        || toPosition >= tasks.size()) {
      return;
    }
    Collections.swap(tasks, fromPosition, toPosition);
    notifyItemMoved(fromPosition, toPosition);
  }

  @NonNull
  public List<String> getOrderedIds() {
    List<String> ids = new ArrayList<>(tasks.size());
    for (DeliveryTask t : tasks) {
      ids.add(t.id);
    }
    return ids;
  }

  @NonNull
  @Override
  public TaskHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemDeliveryTaskBinding binding =
        ItemDeliveryTaskBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
    return new TaskHolder(binding);
  }

  @SuppressLint("ClickableViewAccessibility")
  @Override
  public void onBindViewHolder(@NonNull TaskHolder holder, int position) {
    DeliveryTask t = tasks.get(position);

    String companyTitle =
        (t.customerCompany != null && !t.customerCompany.trim().isEmpty())
            ? t.customerCompany.trim()
            : formatDocLineFallback(t);
    holder.binding.textTaskCompany.setText(companyTitle);

    if (t.shippingAddress != null && !t.shippingAddress.trim().isEmpty()) {
      holder.binding.textTaskAddress.setVisibility(View.VISIBLE);
      holder.binding.textTaskAddress.setText(t.shippingAddress.trim());
    } else {
      holder.binding.textTaskAddress.setVisibility(View.GONE);
    }

    boolean hasDc = t.challanNumber != null && !t.challanNumber.trim().isEmpty();
    boolean hasInv = t.invoiceNumber != null && !t.invoiceNumber.trim().isEmpty();
    holder.binding.docChipsContainer.setVisibility((hasDc || hasInv) ? View.VISIBLE : View.GONE);

    if (hasDc) {
      String dcLabel = "DC: " + t.challanNumber.trim();
      holder.binding.chipChallan.setVisibility(View.VISIBLE);
      holder.binding.chipChallan.setText(dcLabel);
      if (listener != null) {
        holder.binding.chipChallan.setOnClickListener(v -> listener.onDocumentClick(t, dcLabel));
      } else {
        holder.binding.chipChallan.setOnClickListener(null);
      }
    } else {
      holder.binding.chipChallan.setVisibility(View.GONE);
      holder.binding.chipChallan.setOnClickListener(null);
    }

    if (hasInv) {
      String invLabel = "INV: " + t.invoiceNumber.trim();
      holder.binding.chipInvoice.setVisibility(View.VISIBLE);
      holder.binding.chipInvoice.setText(invLabel);
      if (listener != null) {
        holder.binding.chipInvoice.setOnClickListener(v -> listener.onDocumentClick(t, invLabel));
      } else {
        holder.binding.chipInvoice.setOnClickListener(null);
      }
    } else {
      holder.binding.chipInvoice.setVisibility(View.GONE);
      holder.binding.chipInvoice.setOnClickListener(null);
    }

    holder.binding.textTaskDetails.setText(formatDetailsLine(t));
    holder.binding.textTaskStatus.setText(formatStatus(t));

    boolean hasReceiverPhone = t.receiverPhone != null && !t.receiverPhone.trim().isEmpty();
    if (hasReceiverPhone && reorderEnabled && listener != null) {
      String recLabel =
          (t.receiverName != null && !t.receiverName.trim().isEmpty())
              ? "Call " + t.receiverName.trim() + " (" + t.receiverPhone.trim() + ")"
              : "Call " + t.receiverPhone.trim();
      holder.binding.buttonCallReceiver.setVisibility(View.VISIBLE);
      holder.binding.buttonCallReceiver.setText(recLabel);
      holder.binding.buttonCallReceiver.setOnClickListener(v -> listener.onCallReceiverClick(t));
    } else {
      holder.binding.buttonCallReceiver.setVisibility(View.GONE);
      holder.binding.buttonCallReceiver.setOnClickListener(null);
    }

    boolean allowDrag = reorderEnabled && listener != null;
    holder.binding.dragHandle.setVisibility(allowDrag ? View.VISIBLE : View.GONE);
    holder.binding.reorderButtons.setVisibility(allowDrag ? View.VISIBLE : View.GONE);

    if (listener != null) {
      holder.binding.getRoot().setOnClickListener(v -> listener.onTaskClick(t));
    } else {
      holder.binding.getRoot().setOnClickListener(null);
    }

    if (allowDrag) {
      holder.binding.dragHandle.setOnTouchListener(
          (v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
              listener.onStartDrag(holder);
            }
            return false;
          });
      holder.binding.buttonMoveUp.setEnabled(position > 0);
      holder.binding.buttonMoveDown.setEnabled(position < tasks.size() - 1);
      holder.binding.buttonMoveUp.setOnClickListener(
          v -> listener.onMoveUp(holder.getBindingAdapterPosition()));
      holder.binding.buttonMoveDown.setOnClickListener(
          v -> listener.onMoveDown(holder.getBindingAdapterPosition()));
    } else {
      holder.binding.dragHandle.setOnTouchListener(null);
    }
  }

  @Override
  public int getItemCount() {
    return tasks.size();
  }

  private static String formatDocLineFallback(DeliveryTask t) {
    if (t.courierParty != null && !t.courierParty.trim().isEmpty()) {
      return t.courierParty.trim();
    }
    return "Task " + t.id;
  }

  private static String formatDetailsLine(DeliveryTask t) {
    StringBuilder sb = new StringBuilder();
    sb.append("Segment: ").append(t.targetSegment);
    if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)) {
      sb.append(" • Driver: ").append(t.driverName != null ? t.driverName : t.driverPhone);
    } else {
      sb.append(" • Courier: ")
          .append(t.courierParty != null ? t.courierParty : "")
          .append(" (AWB: ")
          .append(t.awbNumber != null ? t.awbNumber : "")
          .append(")");
      if (t.docketCopyUri != null && !t.docketCopyUri.isEmpty()) {
        sb.append("\nDocket Copy: Attached");
      }
    }
    if ((t.receiverName != null && !t.receiverName.trim().isEmpty())
        || (t.receiverPhone != null && !t.receiverPhone.trim().isEmpty())) {
      sb.append("\nReceiver: ");
      if (t.receiverName != null && !t.receiverName.trim().isEmpty()) {
        sb.append(t.receiverName.trim()).append(" ");
      }
      if (t.receiverPhone != null && !t.receiverPhone.trim().isEmpty()) {
        sb.append("(").append(t.receiverPhone.trim()).append(")");
      }
    }
    if (t.attachedDocumentTitle != null && !t.attachedDocumentTitle.isEmpty()) {
      sb.append("\nAck Doc: ").append(t.attachedDocumentTitle);
    } else if (t.note != null && !t.note.isEmpty()) {
      sb.append("\nReason: ").append(t.note);
    }
    return sb.toString();
  }

  private static String formatStatus(DeliveryTask t) {
    String base;
    if (DeliveryTask.STATUS_DELIVERED_WITH_ACK.equals(t.status)) {
      base = "Delivered (Ack Uploaded)";
    } else if (DeliveryTask.STATUS_DELIVERED_WITHOUT_ACK.equals(t.status)) {
      base = "Delivered w/o Ack";
    } else if (DeliveryTask.STATUS_UNDELIVERED.equals(t.status)) {
      base = "Undelivered";
    } else if (DeliveryTask.STATUS_COURIER_DISPATCHED.equals(t.status)) {
      base = "Courier Dispatched";
    } else if (DeliveryTask.STATUS_COURIER_DELIVERED.equals(t.status)) {
      base = "Delivered (Courier)";
    } else if (DeliveryTask.STATUS_COURIER_MAILED.equals(t.status)) {
      base = "Mailed";
    } else if (DeliveryTask.STATUS_COURIER_ACK_RECEIVED.equals(t.status)) {
      base = "Ack Received";
    } else {
      base = "Assigned";
    }
    if (DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage)) {
      return base + " • Pending Verify";
    }
    return base;
  }

  public static final class TaskHolder extends RecyclerView.ViewHolder {
    final ItemDeliveryTaskBinding binding;

    TaskHolder(ItemDeliveryTaskBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
