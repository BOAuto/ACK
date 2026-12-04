/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.order;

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
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.ack.ui.superuser.SuperUserAdminAdapter;
import de.schliweb.makeacopy.databinding.FragmentOrderBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/**
 * Order role dashboard: accepts Needs Attention handovers from Verify, resolves & returns tasks to
 * Verify or submits directly to Invoice, and lets Order users create Courier Partners.
 */
@AndroidEntryPoint
public class OrderFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  static final int TAB_ACCEPT = 0;
  static final int TAB_ATTENTION = 1;
  static final int TAB_PARTNERS = 2;

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentOrderBinding binding;
  private DeliveryTaskAdapter taskAdapter;
  private SuperUserAdminAdapter partnerAdapter;
  private BosUser orderUser;
  private int currentTab = TAB_ACCEPT;
  private List<DeliveryTask> allOrderTasks = new ArrayList<>();
  private List<CourierPartner> partners = new ArrayList<>();

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentOrderBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, view, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    orderUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (orderUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(orderUser.name + " • Order");

    taskAdapter = new DeliveryTaskAdapter(false, this);
    partnerAdapter =
        new SuperUserAdminAdapter(
            new SuperUserAdminAdapter.Listener() {
              @Override
              public void onEdit(@NonNull String key) {
                for (CourierPartner p : partners) {
                  if (key.equals(p.id)) {
                    BosUiUtils.showCourierPartnerNameDialog(
                        requireContext(), storeRepository, p, null);
                    return;
                  }
                }
              }

              @Override
              public void onDelete(@NonNull String key) {
                storeRepository.deleteCourierPartner(key);
              }
            });

    binding.recyclerOrderTasks.setLayoutManager(new LinearLayoutManager(requireContext()));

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
        (btn, checked) -> taskAdapter.setAllEligibleSelected(checked));

    binding.buttonOrderPrimaryAction.setOnClickListener(
        v -> {
          if (currentTab == TAB_PARTNERS) {
            BosUiUtils.showCourierPartnerNameDialog(requireContext(), storeRepository, null, null);
          } else if (currentTab == TAB_ACCEPT) {
            List<String> selected = taskAdapter.getSelectedHandoverIds();
            if (selected.isEmpty()) {
              Toast.makeText(requireContext(), "Select at least one item", Toast.LENGTH_SHORT)
                  .show();
              return;
            }
            confirmAccept(selected);
          }
        });

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || orderUser == null) return;
              allOrderTasks =
                  storeRepository.getOrderTasksForUser(orderUser.phone, orderUser.segment);
              partners = storeRepository.getCourierPartners();
              renderTab();
            });
  }

  private void renderTab() {
    if (binding == null) return;
    if (currentTab == TAB_PARTNERS) {
      binding.containerSelectAll.setVisibility(View.GONE);
      binding.recyclerOrderTasks.setAdapter(partnerAdapter);
      List<SuperUserAdminAdapter.RowItem> rows = new ArrayList<>();
      for (CourierPartner p : partners) {
        String sub =
            p.isTrackingConfigured()
                ? ("Tracking configured • "
                    + (p.inputTagDescription != null ? p.inputTagDescription : p.inputSelector))
                : "Provider registered (Tracking URL pending in Courier)";
        rows.add(new SuperUserAdminAdapter.RowItem(p.id, p.name, sub));
      }
      partnerAdapter.submitList(rows);
      binding.textEmptyOrder.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
      binding.buttonOrderPrimaryAction.setVisibility(View.VISIBLE);
      binding.buttonOrderPrimaryAction.setText(R.string.bos_add_courier_partner);
      return;
    }

    binding.recyclerOrderTasks.setAdapter(taskAdapter);
    List<DeliveryTask> filtered = new ArrayList<>();
    for (DeliveryTask t : allOrderTasks) {
      if (currentTab == TAB_ACCEPT && DeliveryTask.ORDER_PENDING_ACCEPT.equals(t.handoverStage)) {
        filtered.add(t);
      } else if (currentTab == TAB_ATTENTION
          && DeliveryTask.ORDER_ACCEPTED.equals(t.handoverStage)) {
        filtered.add(t);
      }
    }
    taskAdapter.setHandoverSelectionEligibility(
        t -> DeliveryTask.ORDER_PENDING_ACCEPT.equals(t.handoverStage));
    taskAdapter.setHandoverSelectionEnabled(currentTab == TAB_ACCEPT);
    taskAdapter.submitList(filtered);
    binding.textEmptyOrder.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);

    onHandoverSelectionChanged(
        taskAdapter.getSelectedHandoverIds().size(), taskAdapter.getEligibleHandoverCount());
  }

  @Override
  public void onHandoverSelectionChanged(int selectedCount, int eligibleCount) {
    if (binding == null || currentTab == TAB_PARTNERS) return;
    boolean showControls = currentTab == TAB_ACCEPT && eligibleCount > 0;
    binding.containerSelectAll.setVisibility(showControls ? View.VISIBLE : View.GONE);
    binding.buttonOrderPrimaryAction.setVisibility(showControls ? View.VISIBLE : View.GONE);
    if (showControls) {
      binding.checkboxSelectAll.setText(getString(R.string.bos_verify_select_all, eligibleCount));
      binding.checkboxSelectAll.setOnCheckedChangeListener(null);
      binding.checkboxSelectAll.setChecked(selectedCount > 0 && selectedCount == eligibleCount);
      binding.checkboxSelectAll.setOnCheckedChangeListener(
          (btn, checked) -> taskAdapter.setAllEligibleSelected(checked));
      binding.buttonOrderPrimaryAction.setText(
          getString(R.string.bos_order_accept_selected, selectedCount));
    }
  }

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (currentTab == TAB_ACCEPT && DeliveryTask.ORDER_PENDING_ACCEPT.equals(task.handoverStage)) {
      options.add("Accept Needs Attention");
      actions.add(() -> confirmAccept(Collections.singletonList(task.id)));
    } else if (currentTab == TAB_ATTENTION) {
      options.add(getString(R.string.bos_order_return_verify));
      actions.add(() -> promptReturnToVerify(task));
      options.add(getString(R.string.bos_order_submit_invoice));
      actions.add(() -> promptSubmitDirectToInvoice(task));
    }

    if (DeliveryTaskAdapter.hasAckDocument(task)) {
      options.add(getString(R.string.bos_verify_action_view_doc));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, false));
    }

    if (options.isEmpty()) return;
    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : (task.invoiceNumber != null ? task.invoiceNumber : "Needs Attention Task");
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

  private void confirmAccept(@NonNull List<String> taskIds) {
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_order_accept_confirm_title)
        .setMessage(getString(R.string.bos_order_accept_confirm_msg, taskIds.size()))
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.acceptOrderHandovers(
                  taskIds,
                  orderUser != null ? orderUser.phone : null,
                  orderUser != null ? orderUser.name : null);
              Toast.makeText(
                      requireContext(), "Accepted into Order Needs Attention", Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void promptReturnToVerify(@NonNull DeliveryTask task) {
    EditText input = new EditText(requireContext());
    input.setHint(R.string.bos_order_resolution_note_hint);
    int pad = (int) (16 * getResources().getDisplayMetrics().density);
    input.setPadding(pad, pad, pad, pad);
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_order_return_verify)
        .setView(input)
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              String note = input.getText() != null ? input.getText().toString().trim() : null;
              storeRepository.returnOrderTaskToVerify(
                  task.id,
                  note,
                  orderUser != null ? orderUser.phone : null,
                  orderUser != null ? orderUser.name : null);
              Toast.makeText(requireContext(), "Returned to Verify", Toast.LENGTH_SHORT).show();
            })
        .show();
  }

  private void promptSubmitDirectToInvoice(@NonNull DeliveryTask task) {
    if (orderUser == null) return;
    String seg = orderUser.segment != null ? orderUser.segment : "BLR";
    List<BosUser> invoiceUsers = storeRepository.getInvoiceUsersForSegment(seg);
    BosUiUtils.pickAssigneeAndConfirmHandover(
        requireContext(),
        invoiceUsers,
        getString(R.string.bos_verify_no_invoice_found),
        getString(R.string.bos_verify_pick_invoice_title),
        getString(R.string.bos_verify_invoice_confirm_title),
        getString(R.string.bos_verify_invoice_confirm_msg),
        1,
        target -> {
          storeRepository.submitOrderTaskToInvoice(
              task.id,
              target.phone,
              target.name,
              "Resolved by Order",
              orderUser.phone,
              orderUser.name);
          Toast.makeText(
                  requireContext(),
                  "Submitted to Invoice (" + target.name + ")",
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
