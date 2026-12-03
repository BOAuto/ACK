/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.courier;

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
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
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
import de.schliweb.makeacopy.databinding.FragmentCourierBinding;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;

/**
 * Courier role dashboard: lists Courier dispatches within the user's segment scope and allows
 * updating status to Delivered, Mailed, or scanning Acknowledgement Received (which hands over to
 * Verify / Invoice).
 */
@AndroidEntryPoint
public class CourierFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentCourierBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser courierUser;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentCourierBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, binding.recyclerCourierTasks, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    courierUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (courierUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(courierUser.name + " • " + courierUser.segment);

    adapter = new DeliveryTaskAdapter(false, this::showCourierActions);
    binding.recyclerCourierTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerCourierTasks.setAdapter(adapter);

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || courierUser == null) return;
              List<DeliveryTask> tasks =
                  storeRepository.getCourierTasksForSegmentScope(courierUser.segment);
              adapter.submitList(tasks);
              binding.textEmptyCourier.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  private void showCourierActions(@NonNull DeliveryTask task) {
    List<String> options = new ArrayList<>();
    options.add(getString(R.string.bos_courier_action_delivered));
    options.add(getString(R.string.bos_courier_action_mailed));
    options.add(getString(R.string.bos_courier_action_ack_received));
    boolean hasDocket = task.docketCopyUri != null && !task.docketCopyUri.isEmpty();
    if (hasDocket) {
      options.add(getString(R.string.bos_courier_view_docket));
    }

    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : (task.courierParty != null ? task.courierParty : "Courier Dispatch");

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .setCancelable(false)
        .setItems(
            options.toArray(new String[0]),
            (dialog, which) -> {
              if (which == 0) {
                storeRepository.updateCourierTaskStatus(
                    task.id, DeliveryTask.STATUS_COURIER_DELIVERED);
                Toast.makeText(
                        requireContext(), R.string.bos_courier_status_updated, Toast.LENGTH_SHORT)
                    .show();
              } else if (which == 1) {
                storeRepository.updateCourierTaskStatus(
                    task.id, DeliveryTask.STATUS_COURIER_MAILED);
                Toast.makeText(
                        requireContext(), R.string.bos_courier_status_updated, Toast.LENGTH_SHORT)
                    .show();
              } else if (which == 2) {
                startAckScanHandover(task);
              } else if (which == 3 && hasDocket) {
                showDocketPreview(task.docketCopyUri);
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void startAckScanHandover(@NonNull DeliveryTask task) {
    sessionManager.setPendingUploadTaskId(task.id);
    NavHostFragment.findNavController(this).navigate(R.id.mobile_navigation);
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
