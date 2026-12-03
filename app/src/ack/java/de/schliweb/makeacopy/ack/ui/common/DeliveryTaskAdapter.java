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

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.databinding.ItemDeliveryTaskBinding;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shared RecyclerView adapter for {@link DeliveryTask} cards used by Warehouse/Courier/Invoice
 * (always expanded with segment/party details) and Driver (collapsible cards without segment/driver
 * clutter, featuring direct Call icon and clickable Inv/DC actions).
 */
public class DeliveryTaskAdapter extends RecyclerView.Adapter<DeliveryTaskAdapter.TaskHolder> {

  public interface DriverInteractionListener {
    void onTaskClick(@NonNull DeliveryTask task);

    default void onDocumentClick(@NonNull DeliveryTask task, @NonNull String docRef) {
      onTaskClick(task);
    }

    default void onCallReceiverClick(@NonNull DeliveryTask task) {}
  }

  private final List<DeliveryTask> tasks = new ArrayList<>();
  private final Set<String> expandedIds = new HashSet<>();
  private final boolean driverCollapsibleMode;
  private boolean readOnlyActions;
  @Nullable private final DriverInteractionListener listener;

  public DeliveryTaskAdapter(
      boolean driverCollapsibleMode, @Nullable DriverInteractionListener listener) {
    this.driverCollapsibleMode = driverCollapsibleMode;
    this.listener = listener;
  }

  public void setReadOnlyActions(boolean readOnlyActions) {
    this.readOnlyActions = readOnlyActions;
    notifyDataSetChanged();
  }

  public void submitList(@NonNull List<DeliveryTask> newTasks) {
    tasks.clear();
    tasks.addAll(newTasks);
    notifyDataSetChanged();
  }

  @NonNull
  @Override
  public TaskHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemDeliveryTaskBinding binding =
        ItemDeliveryTaskBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
    return new TaskHolder(binding);
  }

  @Override
  public void onBindViewHolder(@NonNull TaskHolder holder, int position) {
    DeliveryTask t = tasks.get(position);

    String companyTitle =
        (t.customerCompany != null && !t.customerCompany.trim().isEmpty())
            ? t.customerCompany.trim()
            : formatDocLineFallback(t);
    holder.binding.textTaskCompany.setText(companyTitle);

    boolean hasReceiverPhone = t.receiverPhone != null && !t.receiverPhone.trim().isEmpty();
    if (hasReceiverPhone && listener != null) {
      holder.binding.buttonCallIcon.setVisibility(View.VISIBLE);
      holder.binding.buttonCallIcon.setOnClickListener(v -> listener.onCallReceiverClick(t));
    } else {
      holder.binding.buttonCallIcon.setVisibility(View.GONE);
      holder.binding.buttonCallIcon.setOnClickListener(null);
    }

    boolean isExpanded = !driverCollapsibleMode || expandedIds.contains(t.id);
    if (driverCollapsibleMode) {
      holder.binding.buttonExpandToggle.setVisibility(View.VISIBLE);
      holder.binding.buttonExpandToggle.setImageResource(
          isExpanded ? R.drawable.ic_arrow_drop_up : R.drawable.ic_arrow_drop_down);

      View.OnClickListener toggleClick =
          v -> {
            if (expandedIds.contains(t.id)) {
              expandedIds.remove(t.id);
            } else {
              expandedIds.add(t.id);
            }
            int adapterPos = holder.getBindingAdapterPosition();
            if (adapterPos != RecyclerView.NO_POSITION) {
              notifyItemChanged(adapterPos);
            }
          };
      holder.binding.buttonExpandToggle.setOnClickListener(toggleClick);
      holder.binding.headerRow.setOnClickListener(toggleClick);
    } else {
      holder.binding.buttonExpandToggle.setVisibility(View.GONE);
      holder.binding.buttonExpandToggle.setOnClickListener(null);
      holder.binding.headerRow.setOnClickListener(null);
    }

    holder.binding.containerCardDetails.setVisibility(isExpanded ? View.VISIBLE : View.GONE);

    if (t.shippingAddress != null && !t.shippingAddress.trim().isEmpty()) {
      holder.binding.textTaskAddress.setVisibility(View.VISIBLE);
      holder.binding.textTaskAddress.setText(t.shippingAddress.trim());
    } else {
      holder.binding.textTaskAddress.setVisibility(View.GONE);
    }

    boolean hasDc = t.challanNumber != null && !t.challanNumber.trim().isEmpty();
    boolean hasInv = t.invoiceNumber != null && !t.invoiceNumber.trim().isEmpty();
    holder.binding.docChipsContainer.setVisibility((hasDc || hasInv) ? View.VISIBLE : View.GONE);

    if (hasInv) {
      String invLabel = "INV: " + t.invoiceNumber.trim();
      holder.binding.chipInvoice.setVisibility(View.VISIBLE);
      holder.binding.chipInvoice.setText(invLabel);
      if (listener != null && !readOnlyActions) {
        holder.binding.chipInvoice.setEnabled(true);
        holder.binding.chipInvoice.setOnClickListener(v -> listener.onDocumentClick(t, invLabel));
      } else {
        holder.binding.chipInvoice.setOnClickListener(null);
      }
    } else {
      holder.binding.chipInvoice.setVisibility(View.GONE);
      holder.binding.chipInvoice.setOnClickListener(null);
    }

    if (hasDc) {
      String dcLabel = "DC: " + t.challanNumber.trim();
      holder.binding.chipChallan.setVisibility(View.VISIBLE);
      holder.binding.chipChallan.setText(dcLabel);
      if (listener != null && !readOnlyActions) {
        holder.binding.chipChallan.setEnabled(true);
        holder.binding.chipChallan.setOnClickListener(v -> listener.onDocumentClick(t, dcLabel));
      } else {
        holder.binding.chipChallan.setOnClickListener(null);
      }
    } else {
      holder.binding.chipChallan.setVisibility(View.GONE);
      holder.binding.chipChallan.setOnClickListener(null);
    }

    String details = driverCollapsibleMode ? formatDriverNoteLine(t) : formatDetailsLine(t);
    if (!details.isEmpty()) {
      holder.binding.textTaskDetails.setVisibility(View.VISIBLE);
      holder.binding.textTaskDetails.setText(details);
    } else {
      holder.binding.textTaskDetails.setVisibility(View.GONE);
    }

    holder.binding.textTaskStatus.setText(formatStatus(t));

    if (!driverCollapsibleMode && listener != null && !readOnlyActions) {
      holder.binding.getRoot().setOnClickListener(v -> listener.onTaskClick(t));
    } else if (driverCollapsibleMode && listener != null && !readOnlyActions) {
      holder.binding.containerCardDetails.setOnClickListener(v -> listener.onTaskClick(t));
    } else {
      holder.binding.getRoot().setOnClickListener(null);
      holder.binding.containerCardDetails.setOnClickListener(null);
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

  private static String formatDriverNoteLine(DeliveryTask t) {
    StringBuilder sb = new StringBuilder();
    if (t.attachedDocumentTitle != null && !t.attachedDocumentTitle.isEmpty()) {
      sb.append("Ack Doc: ").append(t.attachedDocumentTitle);
    } else if (t.note != null && !t.note.isEmpty()) {
      sb.append("Reason: ").append(t.note);
    }
    return sb.toString();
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
    if (t.handoverStage != null && !t.handoverStage.isEmpty()) {
      return base + " • Handover Submitted";
    }
    return base;
  }

  static final class TaskHolder extends RecyclerView.ViewHolder {
    final ItemDeliveryTaskBinding binding;

    TaskHolder(ItemDeliveryTaskBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
