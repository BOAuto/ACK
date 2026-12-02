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

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.databinding.FragmentWarehouseTasksTabBinding;
import java.util.List;
import javax.inject.Inject;

/** Warehouse tab displaying assigned delivery tasks within the warehouse user's segment scope. */
@AndroidEntryPoint
public class WarehouseTasksTabFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentWarehouseTasksTabBinding binding;
  private DeliveryTaskAdapter adapter;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseTasksTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    String phone = sessionManager.getLoggedInPhone();
    BosUser user = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (user == null) return;

    adapter = new DeliveryTaskAdapter(false, null);
    binding.recyclerTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerTasks.setAdapter(adapter);

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null) return;
              List<DeliveryTask> tasks = storeRepository.getTasksForSegmentScope(user.segment);
              adapter.submitList(tasks);
              binding.textEmptyTasks.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
