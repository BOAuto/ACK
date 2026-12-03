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

    void onStartDrag(@NonNull RecyclerView.ViewHolder viewHolder);

    void onMoveUp(int position);

    void onMoveDown(int position);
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
    holder.binding.textTaskDocs.setText(formatDocLine(t));
    holder.binding.textTaskDetails.setText(formatDetailsLine(t));
    holder.binding.textTaskStatus.setText(formatStatus(t));

    holder.binding.dragHandle.setVisibility(reorderEnabled ? View.VISIBLE : View.GONE);
    holder.binding.reorderButtons.setVisibility(reorderEnabled ? View.VISIBLE : View.GONE);

    if (reorderEnabled && listener != null) {
      holder.binding.getRoot().setOnClickListener(v -> listener.onTaskClick(t));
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
      holder.binding.getRoot().setOnClickListener(null);
      holder.binding.dragHandle.setOnTouchListener(null);
    }
  }

  @Override
  public int getItemCount() {
    return tasks.size();
  }

  private static String formatDocLine(DeliveryTask t) {
    List<String> docs = new ArrayList<>();
    if (t.challanNumber != null && !t.challanNumber.isEmpty()) {
      docs.add("DC: " + t.challanNumber);
    }
    if (t.invoiceNumber != null && !t.invoiceNumber.isEmpty()) {
      docs.add("INV: " + t.invoiceNumber);
    }
    return docs.isEmpty() ? ("Task " + t.id) : String.join(" | ", docs);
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
    }
    if (t.customerCompany != null && !t.customerCompany.isEmpty()) {
      sb.append("\nCompany: ").append(t.customerCompany);
    }
    if (t.shippingAddress != null && !t.shippingAddress.isEmpty()) {
      sb.append("\nShip To: ").append(t.shippingAddress);
    }
    if (t.attachedDocumentTitle != null && !t.attachedDocumentTitle.isEmpty()) {
      sb.append("\nDoc: ").append(t.attachedDocumentTitle);
    } else if (t.note != null && !t.note.isEmpty()) {
      sb.append("\nNote: ").append(t.note);
    }
    return sb.toString();
  }

  private static String formatStatus(DeliveryTask t) {
    if (DeliveryTask.STATUS_DELIVERED_WITH_ACK.equals(t.status)) return "Delivered (Ack Uploaded)";
    if (DeliveryTask.STATUS_DELIVERED_WITHOUT_ACK.equals(t.status)) return "Delivered w/o Ack";
    if (DeliveryTask.STATUS_UNDELIVERED.equals(t.status)) return "Undelivered";
    return "Assigned";
  }

  public static final class TaskHolder extends RecyclerView.ViewHolder {
    final ItemDeliveryTaskBinding binding;

    TaskHolder(ItemDeliveryTaskBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
