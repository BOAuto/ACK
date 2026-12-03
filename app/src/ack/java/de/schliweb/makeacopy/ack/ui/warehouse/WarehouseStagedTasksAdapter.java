/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.warehouse;

import android.view.LayoutInflater;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.databinding.ItemStagedTaskBinding;
import java.util.ArrayList;
import java.util.List;

/** Adapter displaying staged delivery tasks queued for a Driver/Courier batch assignment. */
public class WarehouseStagedTasksAdapter
    extends RecyclerView.Adapter<WarehouseStagedTasksAdapter.Holder> {

  public interface RemoveListener {
    void onRemove(int position);
  }

  private final List<DeliveryTask> items = new ArrayList<>();
  private final RemoveListener removeListener;

  public WarehouseStagedTasksAdapter(@NonNull RemoveListener removeListener) {
    this.removeListener = removeListener;
  }

  public void submitList(@NonNull List<DeliveryTask> tasks) {
    items.clear();
    items.addAll(tasks);
    notifyDataSetChanged();
  }

  @NonNull
  @Override
  public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemStagedTaskBinding binding =
        ItemStagedTaskBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
    return new Holder(binding);
  }

  @Override
  public void onBindViewHolder(@NonNull Holder holder, int position) {
    DeliveryTask t = items.get(position);
    List<String> docs = new ArrayList<>();
    if (t.challanNumber != null && !t.challanNumber.isEmpty()) docs.add("DC: " + t.challanNumber);
    if (t.invoiceNumber != null && !t.invoiceNumber.isEmpty()) docs.add("INV: " + t.invoiceNumber);
    docs.add("Seg: " + t.targetSegment);
    holder.binding.textStagedDocs.setText(String.join(" | ", docs));

    StringBuilder ship = new StringBuilder();
    if (t.customerCompany != null && !t.customerCompany.isEmpty()) {
      ship.append(t.customerCompany);
    }
    if (t.shippingAddress != null && !t.shippingAddress.isEmpty()) {
      if (ship.length() > 0) ship.append(" — ");
      ship.append(t.shippingAddress);
    }
    if ((t.receiverName != null && !t.receiverName.isEmpty())
        || (t.receiverPhone != null && !t.receiverPhone.isEmpty())) {
      if (ship.length() > 0) ship.append("\n");
      ship.append("Receiver: ");
      if (t.receiverName != null && !t.receiverName.isEmpty()) {
        ship.append(t.receiverName).append(" ");
      }
      if (t.receiverPhone != null && !t.receiverPhone.isEmpty()) {
        ship.append(t.receiverPhone);
      }
    }
    holder.binding.textStagedShipping.setText(
        ship.length() > 0 ? ship.toString().trim() : "No shipping details captured");
    holder.binding.buttonRemoveStaged.setOnClickListener(
        v -> removeListener.onRemove(holder.getBindingAdapterPosition()));
  }

  @Override
  public int getItemCount() {
    return items.size();
  }

  static final class Holder extends RecyclerView.ViewHolder {
    final ItemStagedTaskBinding binding;

    Holder(ItemStagedTaskBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
