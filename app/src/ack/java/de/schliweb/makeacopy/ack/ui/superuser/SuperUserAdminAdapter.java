/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.superuser;

import android.view.LayoutInflater;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import de.schliweb.makeacopy.databinding.ItemBosAdminRowBinding;
import java.util.ArrayList;
import java.util.List;

/** Reusable adapter for displaying editable/deletable SuperUser items (Users, Segments, Roles). */
public class SuperUserAdminAdapter extends RecyclerView.Adapter<SuperUserAdminAdapter.RowHolder> {

  public static final class RowItem {
    public final String key;
    public final String title;
    public final String subtitle;

    public RowItem(String key, String title, String subtitle) {
      this.key = key;
      this.title = title;
      this.subtitle = subtitle;
    }
  }

  public interface Listener {
    void onEdit(@NonNull String key);

    void onDelete(@NonNull String key);
  }

  private final List<RowItem> items = new ArrayList<>();
  private final Listener listener;

  public SuperUserAdminAdapter(@NonNull Listener listener) {
    this.listener = listener;
  }

  public void submitList(@NonNull List<RowItem> newItems) {
    items.clear();
    items.addAll(newItems);
    notifyDataSetChanged();
  }

  @NonNull
  @Override
  public RowHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    ItemBosAdminRowBinding binding =
        ItemBosAdminRowBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
    return new RowHolder(binding);
  }

  @Override
  public void onBindViewHolder(@NonNull RowHolder holder, int position) {
    RowItem item = items.get(position);
    holder.binding.textTitle.setText(item.title);
    holder.binding.textSubtitle.setText(item.subtitle);
    holder.binding.buttonEdit.setOnClickListener(v -> listener.onEdit(item.key));
    holder.binding.buttonDelete.setOnClickListener(v -> listener.onDelete(item.key));
  }

  @Override
  public int getItemCount() {
    return items.size();
  }

  static final class RowHolder extends RecyclerView.ViewHolder {
    final ItemBosAdminRowBinding binding;

    RowHolder(ItemBosAdminRowBinding binding) {
      super(binding.getRoot());
      this.binding = binding;
    }
  }
}
