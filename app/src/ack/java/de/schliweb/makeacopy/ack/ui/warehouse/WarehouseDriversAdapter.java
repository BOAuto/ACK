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
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.databinding.ItemWarehouseDriverBinding;
import java.util.ArrayList;
import java.util.List;

/** RecyclerView adapter for segment drivers with one-tap passcode reset to 0000. */
public class WarehouseDriversAdapter
    extends RecyclerView.Adapter<WarehouseDriversAdapter.DriverHolder> {

  public interface ResetListener {
    void onResetPasscode(@NonNull BosUser driver);
  }

  private final List<BosUser> drivers = new ArrayList<>();
  private final ResetListener listener;

  public WarehouseDriversAdapter(@NonNull ResetListener listener) {
    this.listener = listener;
  }

  public void submitList(@NonNull List<BosUser> list) {
    drivers.clear();
    drivers.addAll(list);
    notifyDataSetChanged();
  }

  @NonNull
  @Override
  public DriverHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemWarehouseDriverBinding binding =
        ItemWarehouseDriverBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
    return new DriverHolder(binding);
  }

  @Override
  public void onBindViewHolder(@NonNull DriverHolder holder, int position) {
    BosUser d = drivers.get(position);
    holder.binding.textDriverName.setText(d.name);
    holder.binding.textDriverMeta.setText("Phone ID: " + d.phone + " • Segment: " + d.segment);
    holder.binding.buttonResetPasscode.setOnClickListener(v -> listener.onResetPasscode(d));
  }

  @Override
  public int getItemCount() {
    return drivers.size();
  }

  static final class DriverHolder extends RecyclerView.ViewHolder {
    final ItemWarehouseDriverBinding binding;

    DriverHolder(ItemWarehouseDriverBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
