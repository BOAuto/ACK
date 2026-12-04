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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Shared RecyclerView adapter for {@link DeliveryTask} cards used by Warehouse/Courier/Invoice/
 * Verify (always expanded with party details) and Driver (collapsible cards without segment/driver
 * clutter, direct Call icon, clickable Inv/DC actions, and handover selection checkboxes on
 * uploaded documents).
 */
public class DeliveryTaskAdapter extends RecyclerView.Adapter<DeliveryTaskAdapter.TaskHolder> {

  public interface DriverInteractionListener {
    void onTaskClick(@NonNull DeliveryTask task);

    default void onDocumentClick(@NonNull DeliveryTask task, @NonNull String docRef) {
      onTaskClick(task);
    }

    default void onCallReceiverClick(@NonNull DeliveryTask task) {}

    default void onHandoverSelectionChanged(int selectedCount, int eligibleCount) {}
  }

  private final List<DeliveryTask> tasks = new ArrayList<>();
  private final Set<String> expandedIds = new HashSet<>();
  private final Set<String> selectedHandoverIds = new LinkedHashSet<>();
  private final boolean driverCollapsibleMode;
  private boolean readOnlyActions;
  private boolean handoverSelectionEnabled;

  @NonNull
  private java.util.function.Predicate<DeliveryTask> selectionEligibilityPredicate =
      DeliveryTaskAdapter::hasUploadedDocument;

  @Nullable private final DriverInteractionListener listener;

  public DeliveryTaskAdapter(
      boolean driverCollapsibleMode, @Nullable DriverInteractionListener listener) {
    this.driverCollapsibleMode = driverCollapsibleMode;
    this.listener = listener;
  }

  public static boolean hasAckDocument(@Nullable DeliveryTask t) {
    if (t == null) return false;
    boolean hasLocal = t.attachedDocumentUri != null && !t.attachedDocumentUri.trim().isEmpty();
    boolean hasDrive = t.ackDriveFileId != null && !t.ackDriveFileId.trim().isEmpty();
    return t.ackPresent || hasLocal || hasDrive;
  }

  public static boolean hasUploadedDocument(@Nullable DeliveryTask t) {
    return t != null
        && DeliveryTask.STATUS_DELIVERED_WITH_ACK.equals(t.status)
        && hasAckDocument(t);
  }

  public void setReadOnlyActions(boolean readOnlyActions) {
    this.readOnlyActions = readOnlyActions;
    notifyDataSetChanged();
  }

  public void setHandoverSelectionEnabled(boolean enabled) {
    this.handoverSelectionEnabled = enabled;
    if (!enabled) {
      selectedHandoverIds.clear();
    }
    notifyDataSetChanged();
  }

  public void setHandoverSelectionEligibility(
      @NonNull java.util.function.Predicate<DeliveryTask> eligibilityPredicate) {
    this.selectionEligibilityPredicate = eligibilityPredicate;
    notifyDataSetChanged();
  }

  private boolean isEligibleForSelection(@Nullable DeliveryTask t) {
    return t != null && selectionEligibilityPredicate.test(t);
  }

  public void setAllEligibleSelected(boolean selectAll) {
    selectedHandoverIds.clear();
    if (selectAll && handoverSelectionEnabled) {
      for (DeliveryTask t : tasks) {
        if (isEligibleForSelection(t)) {
          selectedHandoverIds.add(t.id);
        }
      }
    }
    notifyDataSetChanged();
    notifySelectionChanged();
  }

  @NonNull
  public List<String> getSelectedHandoverIds() {
    List<String> valid = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      if (isEligibleForSelection(t) && selectedHandoverIds.contains(t.id)) {
        valid.add(t.id);
      }
    }
    return valid;
  }

  public int getEligibleHandoverCount() {
    int count = 0;
    for (DeliveryTask t : tasks) {
      if (isEligibleForSelection(t)) count++;
    }
    return count;
  }

  private void notifySelectionChanged() {
    if (listener != null) {
      listener.onHandoverSelectionChanged(
          getSelectedHandoverIds().size(), getEligibleHandoverCount());
    }
  }

  public void submitList(@NonNull List<DeliveryTask> newTasks) {
    tasks.clear();
    tasks.addAll(newTasks);
    // Prune selections that are no longer in the visible eligible list
    Set<String> validIds = new HashSet<>();
    for (DeliveryTask t : tasks) {
      if (isEligibleForSelection(t)) {
        validIds.add(t.id);
      }
    }
    selectedHandoverIds.retainAll(validIds);
    notifyDataSetChanged();
    if (handoverSelectionEnabled) {
      notifySelectionChanged();
    }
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

    boolean showCheckBox = handoverSelectionEnabled && isEligibleForSelection(t);
    holder.binding.checkboxHandover.setOnCheckedChangeListener(null);
    if (showCheckBox) {
      holder.binding.checkboxHandover.setVisibility(View.VISIBLE);
      holder.binding.checkboxHandover.setChecked(selectedHandoverIds.contains(t.id));
      holder.binding.checkboxHandover.setOnCheckedChangeListener(
          (btn, checked) -> {
            if (checked) {
              selectedHandoverIds.add(t.id);
            } else {
              selectedHandoverIds.remove(t.id);
            }
            notifySelectionChanged();
          });
    } else {
      holder.binding.checkboxHandover.setVisibility(View.GONE);
      holder.binding.checkboxHandover.setChecked(false);
    }

    String companyTitle =
        (t.customerCompany != null && !t.customerCompany.trim().isEmpty())
            ? t.customerCompany.trim()
            : formatDocLineFallback(t);
    holder.binding.textTaskCompany.setText(companyTitle);

    String holderPhone =
        (t.currentHolder != null
                && t.currentHolder.phone != null
                && !t.currentHolder.phone.trim().isEmpty())
            ? t.currentHolder.phone.trim()
            : null;
    String receiverPhone =
        (t.receiverPhone != null && !t.receiverPhone.trim().isEmpty())
            ? t.receiverPhone.trim()
            : null;
    if (driverCollapsibleMode) {
      if (receiverPhone != null && listener != null) {
        holder.binding.buttonCallIcon.setVisibility(View.VISIBLE);
        holder.binding.buttonCallIcon.setOnClickListener(v -> listener.onCallReceiverClick(t));
      } else {
        holder.binding.buttonCallIcon.setVisibility(View.GONE);
        holder.binding.buttonCallIcon.setOnClickListener(null);
      }
    } else {
      String dialTarget = holderPhone != null ? holderPhone : receiverPhone;
      if (dialTarget != null) {
        holder.binding.buttonCallIcon.setVisibility(View.VISIBLE);
        holder.binding.buttonCallIcon.setOnClickListener(
            v -> BosUiUtils.dialPhone(v.getContext(), dialTarget));
      } else {
        holder.binding.buttonCallIcon.setVisibility(View.GONE);
        holder.binding.buttonCallIcon.setOnClickListener(null);
      }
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
    if (t.financialYear != null && !t.financialYear.trim().isEmpty()) {
      sb.append(" • FY: ").append(t.financialYear.trim());
    }
    if (DeliveryTask.FULFILLMENT_DRIVER.equals(t.fulfillmentType)) {
      sb.append(" • Driver: ").append(t.driverName != null ? t.driverName : t.driverPhone);
    } else {
      sb.append(" • Courier: ")
          .append(t.courierParty != null ? t.courierParty : "")
          .append(" (AWB: ")
          .append(t.awbNumber != null ? t.awbNumber : "")
          .append(")");
      if ((t.docketCopyUri != null && !t.docketCopyUri.isEmpty())
          || (t.docketDriveFileId != null && !t.docketDriveFileId.isEmpty())) {
        sb.append("\nDocket Copy: Attached");
      }
    }
    if (t.currentHolder != null && t.currentHolder.role != null) {
      sb.append("\nHolder: ").append(t.currentHolder.role);
      if (t.currentHolder.name != null && !t.currentHolder.name.trim().isEmpty()) {
        sb.append(" • ").append(t.currentHolder.name.trim());
      }
      if (t.currentHolder.phone != null && !t.currentHolder.phone.trim().isEmpty()) {
        sb.append(" (").append(t.currentHolder.phone.trim()).append(")");
      }
    } else if (DeliveryTask.CUSTODY_UNCLAIMED.equals(t.custodyState)) {
      sb.append("\nHolder: Unclaimed Pool (Courier)");
    }
    if (DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState) && t.pendingTarget != null) {
      sb.append("\nPending Accept: ").append(t.pendingTarget.role);
      if (t.pendingTarget.name != null && !t.pendingTarget.name.trim().isEmpty()) {
        sb.append(" • ").append(t.pendingTarget.name.trim());
      }
    }
    sb.append("\nACK: ").append(hasAckDocument(t) ? "Present" : "Missing");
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
    }
    if (t.attentionReason != null && !t.attentionReason.trim().isEmpty()) {
      sb.append("\nAttention: ").append(t.attentionReason.trim());
    } else if (t.note != null && !t.note.trim().isEmpty()) {
      sb.append("\nNote: ").append(t.note.trim());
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
      base = "New (Dispatched)";
    } else if (DeliveryTask.STATUS_COURIER_DELIVERED.equals(t.status)) {
      base = "Delivered (Courier)";
    } else if (DeliveryTask.STATUS_COURIER_MAILED.equals(t.status)) {
      base = "Mailed";
    } else if (DeliveryTask.STATUS_COURIER_ACK_RECEIVED.equals(t.status)) {
      base = "Acknowledged";
    } else {
      base = "Assigned";
    }
    if (DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState)
        && t.pendingTarget != null
        && "courier".equalsIgnoreCase(t.pendingTarget.role)
        && (t.handoverStage == null || t.handoverStage.isEmpty())) {
      return t.pendingTarget.name != null && !t.pendingTarget.name.trim().isEmpty()
          ? base + " • Pending Courier Accept (" + t.pendingTarget.name.trim() + ")"
          : base + " • Pending Courier Acceptance";
    }
    if (DeliveryTask.HANDOVER_RECEIVED.equals(t.handoverStage)) {
      return t.handoverVerifierName != null && !t.handoverVerifierName.trim().isEmpty()
          ? "Handover Received • By: " + t.handoverVerifierName.trim()
          : "Handover Received";
    }
    if (DeliveryTask.HANDOVER_VERIFIER_ACCEPTED.equals(t.handoverStage)) {
      return "Accepted by Verify • Pending Verification";
    }
    if (DeliveryTask.HANDOVER_VERIFIED.equals(t.handoverStage)) {
      return "Verified • Ready for Invoice";
    }
    if (DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(t.handoverStage)) {
      return "Needs Attention • Ready for Order";
    }
    if (DeliveryTask.ORDER_PENDING_ACCEPT.equals(t.handoverStage)) {
      return t.orderAssigneeName != null && !t.orderAssigneeName.trim().isEmpty()
          ? "Pending Order Acceptance • To: " + t.orderAssigneeName.trim()
          : "Pending Order Acceptance";
    }
    if (DeliveryTask.ORDER_ACCEPTED.equals(t.handoverStage)) {
      return "Order Reviewing (Needs Attention)";
    }
    if (DeliveryTask.INVOICE_PENDING_ACCEPT.equals(t.handoverStage)) {
      return t.invoiceAssigneeName != null && !t.invoiceAssigneeName.trim().isEmpty()
          ? base + " • Pending Invoice Accept (" + t.invoiceAssigneeName.trim() + ")"
          : base + " • Pending Invoice Acceptance";
    }
    if (DeliveryTask.INVOICE_STAGE_NEW.equals(t.handoverStage)) {
      return "Invoice: New";
    }
    if (DeliveryTask.INVOICE_STAGE_MONTHEND.equals(t.handoverStage)) {
      return "Invoice: MonthEnd";
    }
    if (DeliveryTask.INVOICE_STAGE_PO_BASED.equals(t.handoverStage)) {
      return "Invoice: PO Based";
    }
    if (DeliveryTask.INVOICE_STAGE_INVOICED.equals(t.handoverStage)) {
      if (DeliveryTask.INVOICE_ACK_OBTAINED.equals(t.invoiceAckStatus)) {
        return "Invoiced • Ack obtained";
      }
      if (DeliveryTask.INVOICE_ACK_NOT_NEEDED.equals(t.invoiceAckStatus)) {
        return "Invoiced • Ack not needed";
      }
      return "Invoiced";
    }
    if (t.handoverStage != null && !t.handoverStage.isEmpty()) {
      return t.handoverVerifierName != null && !t.handoverVerifierName.trim().isEmpty()
          ? base + " • Handover To: " + t.handoverVerifierName.trim()
          : base + " • Pending Handover";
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
