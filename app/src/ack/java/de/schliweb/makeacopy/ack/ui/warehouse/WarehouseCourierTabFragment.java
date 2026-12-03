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

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.databinding.FragmentWarehouseCourierTabBinding;
import java.util.List;
import javax.inject.Inject;

/** Warehouse tab displaying individual Courier dispatches within the user's segment scope. */
@AndroidEntryPoint
public class WarehouseCourierTabFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentWarehouseCourierTabBinding binding;
  private DeliveryTaskAdapter adapter;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseCourierTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    String phone = sessionManager.getLoggedInPhone();
    BosUser user = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (user == null) return;

    adapter =
        new DeliveryTaskAdapter(
            false,
            task -> {
              if (task.docketCopyUri != null && !task.docketCopyUri.isEmpty()) {
                showDocketPreview(task.docketCopyUri);
              } else {
                Toast.makeText(
                        requireContext(),
                        "No docket copy scanned for this dispatch",
                        Toast.LENGTH_SHORT)
                    .show();
              }
            });
    binding.recyclerCourier.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerCourier.setAdapter(adapter);

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null) return;
              List<DeliveryTask> tasks =
                  storeRepository.getCourierTasksForSegmentScope(user.segment);
              adapter.submitList(tasks);
              binding.textEmptyCourierTab.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  private void showDocketPreview(@NonNull String uriStr) {
    Uri uri = Uri.parse(uriStr);
    String path = uri.getPath();
    Bitmap bmp = path != null ? BitmapFactory.decodeFile(path) : null;
    if (bmp == null) {
      Toast.makeText(requireContext(), "Docket copy image unavailable", Toast.LENGTH_SHORT).show();
      return;
    }
    ImageView iv = new ImageView(requireContext());
    iv.setAdjustViewBounds(true);
    iv.setImageBitmap(bmp);
    int pad = (int) (12 * getResources().getDisplayMetrics().density);
    iv.setPadding(pad, pad, pad, pad);
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_courier_view_docket)
        .setView(iv)
        .setCancelable(false)
        .setPositiveButton(R.string.bos_confirm, null)
        .show();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
