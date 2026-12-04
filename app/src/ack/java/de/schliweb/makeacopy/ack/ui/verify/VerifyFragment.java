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

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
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
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/**
 * Verifier role dashboard hosting 4 tabs: Accept HandOver, Verify, Submit for Invoice, and Needs
 * Attention (handover to Order role).
 */
@AndroidEntryPoint
public class VerifyFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  static final int TAB_ACCEPT_HANDOVER = 0;
  static final int TAB_VERIFY = 1;
  static final int TAB_SUBMIT_INVOICE = 2;
  static final int TAB_NEEDS_ATTENTION = 3;

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentVerifyBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser verifierUser;
  private int currentTab = TAB_ACCEPT_HANDOVER;
  private List<DeliveryTask> allVerifyTasks = new ArrayList<>();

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
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, view, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    verifierUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (verifierUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(verifierUser.name + " • Verify");

    adapter = new DeliveryTaskAdapter(false, this);
    binding.recyclerVerifyTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerVerifyTasks.setAdapter(adapter);

    binding.tabLayout.addOnTabSelectedListener(
        new TabLayout.OnTabSelectedListener() {
          @Override
          public void onTabSelected(TabLayout.Tab tab) {
            currentTab = tab.getPosition();
            renderTab();
          }

          @Override
          public void onTabUnselected(TabLayout.Tab tab) {}

          @Override
          public void onTabReselected(TabLayout.Tab tab) {}
        });

    binding.checkboxSelectAll.setOnCheckedChangeListener(
        (btn, checked) -> adapter.setAllEligibleSelected(checked));

    binding.buttonVerifyPrimaryAction.setOnClickListener(v -> handleBottomBatchAction());

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || verifierUser == null) return;
              allVerifyTasks =
                  storeRepository.getVerifyTasksForUser(verifierUser.phone, verifierUser.segment);
              renderTab();
            });
  }

  private void renderTab() {
    if (binding == null) return;
    List<DeliveryTask> filtered = filterForTab(allVerifyTasks, currentTab);

    boolean selectionTab =
        currentTab == TAB_ACCEPT_HANDOVER
            || currentTab == TAB_SUBMIT_INVOICE
            || currentTab == TAB_NEEDS_ATTENTION;
    if (currentTab == TAB_ACCEPT_HANDOVER) {
      adapter.setHandoverSelectionEligibility(
          t -> DeliveryTask.HANDOVER_PENDING_VERIFY.equals(t.handoverStage));
    } else if (currentTab == TAB_SUBMIT_INVOICE) {
      adapter.setHandoverSelectionEligibility(
          t -> DeliveryTask.HANDOVER_VERIFIED.equals(t.handoverStage));
    } else if (currentTab == TAB_NEEDS_ATTENTION) {
      adapter.setHandoverSelectionEligibility(
          t -> DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(t.handoverStage));
    }
    adapter.setHandoverSelectionEnabled(selectionTab);
    adapter.submitList(filtered);
    binding.textEmptyVerify.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);

    onHandoverSelectionChanged(
        adapter.getSelectedHandoverIds().size(), adapter.getEligibleHandoverCount());
  }

  @NonNull
  static List<DeliveryTask> filterForTab(@NonNull List<DeliveryTask> tasks, int tabIndex) {
    List<DeliveryTask> out = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      String stage = t.handoverStage;
      if (tabIndex == TAB_ACCEPT_HANDOVER) {
        if (DeliveryTask.HANDOVER_PENDING_VERIFY.equals(stage)) out.add(t);
      } else if (tabIndex == TAB_VERIFY) {
        if (DeliveryTask.HANDOVER_VERIFIER_ACCEPTED.equals(stage)) out.add(t);
      } else if (tabIndex == TAB_SUBMIT_INVOICE) {
        if (DeliveryTask.HANDOVER_VERIFIED.equals(stage)
            || DeliveryTask.INVOICE_PENDING_ACCEPT.equals(stage)) {
          out.add(t);
        }
      } else if (tabIndex == TAB_NEEDS_ATTENTION) {
        if (DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(stage)
            || DeliveryTask.ORDER_PENDING_ACCEPT.equals(stage)) {
          out.add(t);
        }
      }
    }
    return out;
  }

  @Override
  public void onHandoverSelectionChanged(int selectedCount, int eligibleCount) {
    if (binding == null) return;
    boolean showControls =
        (currentTab == TAB_ACCEPT_HANDOVER
                || currentTab == TAB_SUBMIT_INVOICE
                || currentTab == TAB_NEEDS_ATTENTION)
            && eligibleCount > 0;
    binding.containerSelectAll.setVisibility(showControls ? View.VISIBLE : View.GONE);
    binding.buttonVerifyPrimaryAction.setVisibility(showControls ? View.VISIBLE : View.GONE);
    if (!showControls) return;

    binding.checkboxSelectAll.setText(getString(R.string.bos_verify_select_all, eligibleCount));
    binding.checkboxSelectAll.setOnCheckedChangeListener(null);
    binding.checkboxSelectAll.setChecked(selectedCount > 0 && selectedCount == eligibleCount);
    binding.checkboxSelectAll.setOnCheckedChangeListener(
        (btn, checked) -> adapter.setAllEligibleSelected(checked));

    if (currentTab == TAB_ACCEPT_HANDOVER) {
      binding.buttonVerifyPrimaryAction.setText(
          getString(R.string.bos_verify_accept_selected, selectedCount));
    } else if (currentTab == TAB_SUBMIT_INVOICE) {
      binding.buttonVerifyPrimaryAction.setText(
          getString(R.string.bos_verify_submit_invoice, selectedCount));
    } else {
      binding.buttonVerifyPrimaryAction.setText(
          getString(R.string.bos_verify_submit_order, selectedCount));
    }
  }

  private void handleBottomBatchAction() {
    List<String> selectedIds = adapter.getSelectedHandoverIds();
    if (selectedIds.isEmpty()) {
      Toast.makeText(requireContext(), "Select at least one item", Toast.LENGTH_SHORT).show();
      return;
    }
    if (currentTab == TAB_ACCEPT_HANDOVER) {
      confirmAcceptHandover(selectedIds);
    } else if (currentTab == TAB_SUBMIT_INVOICE) {
      initiateSubmitToInvoice(selectedIds);
    } else if (currentTab == TAB_NEEDS_ATTENTION) {
      initiateHandoverToOrder(selectedIds);
    }
  }

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (currentTab == TAB_ACCEPT_HANDOVER) {
      options.add(getString(R.string.bos_verify_accept_one));
      actions.add(() -> confirmAcceptHandover(Collections.singletonList(task.id)));
    } else if (currentTab == TAB_VERIFY) {
      options.add(getString(R.string.bos_verify_action_approve));
      actions.add(
          () -> {
            storeRepository.markVerifyApproved(
                task.id,
                verifierUser != null ? verifierUser.phone : null,
                verifierUser != null ? verifierUser.name : null);
            Toast.makeText(requireContext(), "Verified • Ready for Invoice tab", Toast.LENGTH_SHORT)
                .show();
          });
      options.add(getString(R.string.bos_verify_action_attention));
      actions.add(() -> promptNeedsAttentionReason(task));
    } else if (currentTab == TAB_SUBMIT_INVOICE
        && DeliveryTask.HANDOVER_VERIFIED.equals(task.handoverStage)) {
      options.add("Submit for Invoice");
      actions.add(() -> initiateSubmitToInvoice(Collections.singletonList(task.id)));
    } else if (currentTab == TAB_NEEDS_ATTENTION
        && DeliveryTask.HANDOVER_NEEDS_ATTENTION.equals(task.handoverStage)) {
      options.add("Hand Over to Order");
      actions.add(() -> initiateHandoverToOrder(Collections.singletonList(task.id)));
    }

    if (DeliveryTaskAdapter.hasAckDocument(task)) {
      options.add(getString(R.string.bos_verify_action_view_doc));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, false));
    }

    if (options.isEmpty()) return;

    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : (task.invoiceNumber != null ? task.invoiceNumber : "Verify Task");
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(title)
        .setCancelable(false)
        .setItems(
            options.toArray(new String[0]),
            (d, which) -> {
              if (which >= 0 && which < actions.size()) actions.get(which).run();
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void confirmAcceptHandover(@NonNull List<String> taskIds) {
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_verify_confirm_title)
        .setMessage(getString(R.string.bos_verify_confirm_msg, taskIds.size()))
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.acceptVerifyHandovers(
                  taskIds,
                  verifierUser != null ? verifierUser.phone : null,
                  verifierUser != null ? verifierUser.name : null);
              Toast.makeText(
                      requireContext(), R.string.bos_verify_received_done, Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void promptNeedsAttentionReason(@NonNull DeliveryTask task) {
    EditText input = new EditText(requireContext());
    input.setHint(R.string.bos_verify_attention_reason_hint);
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    input.setPadding(pad, pad, pad, pad);
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_verify_attention_reason_title)
        .setView(input)
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_save,
            (d, w) -> {
              String reason = input.getText() != null ? input.getText().toString().trim() : null;
              storeRepository.markVerifyNeedsAttention(
                  task.id,
                  reason,
                  verifierUser != null ? verifierUser.phone : null,
                  verifierUser != null ? verifierUser.name : null);
              Toast.makeText(requireContext(), "Moved to Needs Attention tab", Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void initiateSubmitToInvoice(@NonNull List<String> taskIds) {
    if (verifierUser == null || taskIds.isEmpty()) return;
    String seg = verifierUser.segment != null ? verifierUser.segment : "BLR";
    List<BosUser> invoiceUsers = storeRepository.getInvoiceUsersForSegment(seg);
    BosUiUtils.pickAssigneeAndConfirmHandover(
        requireContext(),
        invoiceUsers,
        getString(R.string.bos_verify_no_invoice_found),
        getString(R.string.bos_verify_pick_invoice_title),
        getString(R.string.bos_verify_invoice_confirm_title),
        getString(R.string.bos_verify_invoice_confirm_msg),
        taskIds.size(),
        target -> {
          storeRepository.submitVerifyToInvoice(
              taskIds, target.phone, target.name, verifierUser.phone, verifierUser.name);
          Toast.makeText(
                  requireContext(),
                  "Submitted " + taskIds.size() + " item(s) to " + target.name,
                  Toast.LENGTH_SHORT)
              .show();
        });
  }

  private void initiateHandoverToOrder(@NonNull List<String> taskIds) {
    if (verifierUser == null || taskIds.isEmpty()) return;
    String seg = verifierUser.segment != null ? verifierUser.segment : "BLR";
    List<BosUser> orderUsers = storeRepository.getOrderUsersForSegment(seg);
    BosUiUtils.pickAssigneeAndConfirmHandover(
        requireContext(),
        orderUsers,
        getString(R.string.bos_verify_no_order_found),
        getString(R.string.bos_verify_pick_order_title),
        getString(R.string.bos_verify_order_confirm_title),
        getString(R.string.bos_verify_order_confirm_msg),
        taskIds.size(),
        target -> {
          storeRepository.submitVerifyToOrder(
              taskIds, target.phone, target.name, verifierUser.phone, verifierUser.name);
          Toast.makeText(
                  requireContext(),
                  "Handed over " + taskIds.size() + " item(s) to Order (" + target.name + ")",
                  Toast.LENGTH_SHORT)
              .show();
        });
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
