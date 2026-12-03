/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.verify;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.databinding.FragmentVerifyBinding;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;

/**
 * Verifier role dashboard: lists pending handovers addressed to the logged-in verifier and allows
 * viewing uploaded documents and marking handovers Received (completing handover and removing the
 * task from the driver's phone).
 */
@AndroidEntryPoint
public class VerifyFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentVerifyBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser verifierUser;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentVerifyBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, binding.recyclerVerifyTasks, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    verifierUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (verifierUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(verifierUser.name + " • Verify");

    adapter = new DeliveryTaskAdapter(false, this::showVerifierActions);
    binding.recyclerVerifyTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerVerifyTasks.setAdapter(adapter);

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || verifierUser == null) return;
              List<DeliveryTask> tasks =
                  storeRepository.getTasksPendingVerifyForVerifier(
                      verifierUser.phone, verifierUser.segment);
              adapter.submitList(tasks);
              binding.textEmptyVerify.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
            });
  }

  private void showVerifierActions(@NonNull DeliveryTask task) {
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    options.add(getString(R.string.bos_verify_action_received));
    actions.add(() -> confirmMarkReceived(task));

    boolean hasDoc = task.attachedDocumentUri != null && !task.attachedDocumentUri.trim().isEmpty();
    if (hasDoc) {
      options.add(getString(R.string.bos_verify_action_view_doc));
      actions.add(() -> openDocument(task.attachedDocumentUri));
    }

    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : (task.invoiceNumber != null
                ? task.invoiceNumber
                : (task.challanNumber != null ? task.challanNumber : "Pending Handover"));

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .setCancelable(false)
        .setItems(
            options.toArray(new String[0]),
            (dialog, which) -> {
              if (which >= 0 && which < actions.size()) {
                actions.get(which).run();
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void confirmMarkReceived(@NonNull DeliveryTask task) {
    String party =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : "this task";
    String driver =
        (task.driverName != null && !task.driverName.isEmpty())
            ? task.driverName
            : (task.courierParty != null ? task.courierParty : "Driver");

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_verify_confirm_title)
        .setMessage(getString(R.string.bos_verify_confirm_msg, party, driver))
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.markVerifierHandoverReceived(task.id);
              Toast.makeText(
                      requireContext(), R.string.bos_verify_received_done, Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void openDocument(@NonNull String uriString) {
    try {
      Intent viewIntent =
          new Intent(Intent.ACTION_VIEW)
              .setData(Uri.parse(uriString))
              .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      startActivity(viewIntent);
    } catch (RuntimeException ex) {
      Toast.makeText(requireContext(), "Unable to open uploaded document", Toast.LENGTH_SHORT)
          .show();
    }
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
