/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.invoice;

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
import de.schliweb.makeacopy.databinding.FragmentInvoiceBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/**
 * Invoice role dashboard organized into 4 tabs: New (with incoming Verify &amp; Courier handover
 * acceptance), MonthEnd, PO Based, and Invoiced (with Ack obtained / Ack not needed sub-statuses).
 */
@AndroidEntryPoint
public class InvoiceFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  static final int TAB_NEW = 0;
  static final int TAB_MONTHEND = 1;
  static final int TAB_PO_BASED = 2;
  static final int TAB_INVOICED = 3;

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentInvoiceBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser invoiceUser;
  private int currentTab = TAB_NEW;
  private List<DeliveryTask> allInvoiceTasks = new ArrayList<>();

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentInvoiceBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, view, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));

    String phone = sessionManager.getLoggedInPhone();
    invoiceUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (invoiceUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(invoiceUser.name + " • Invoice");

    adapter = new DeliveryTaskAdapter(false, this);
    adapter.setHandoverSelectionEligibility(
        t -> DeliveryTask.INVOICE_PENDING_ACCEPT.equals(t.handoverStage));
    binding.recyclerInvoiceTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerInvoiceTasks.setAdapter(adapter);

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

    binding.buttonAcceptInvoice.setOnClickListener(
        v -> {
          List<String> selectedIds = adapter.getSelectedHandoverIds();
          if (selectedIds.isEmpty()) {
            Toast.makeText(
                    requireContext(), "Select incoming handovers to accept", Toast.LENGTH_SHORT)
                .show();
            return;
          }
          confirmAcceptHandovers(selectedIds);
        });

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || invoiceUser == null) return;
              allInvoiceTasks =
                  storeRepository.getInvoiceTasksForUser(invoiceUser.phone, invoiceUser.segment);
              renderTab();
            });
  }

  private void renderTab() {
    if (binding == null) return;
    List<DeliveryTask> filtered = filterForTab(allInvoiceTasks, currentTab);
    adapter.setHandoverSelectionEnabled(currentTab == TAB_NEW);
    adapter.submitList(filtered);
    binding.textEmptyInvoice.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);

    onHandoverSelectionChanged(
        adapter.getSelectedHandoverIds().size(), adapter.getEligibleHandoverCount());
  }

  @NonNull
  static List<DeliveryTask> filterForTab(@NonNull List<DeliveryTask> tasks, int tabIndex) {
    List<DeliveryTask> out = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      String stage = t.handoverStage;
      if (tabIndex == TAB_NEW) {
        if (DeliveryTask.INVOICE_PENDING_ACCEPT.equals(stage)
            || DeliveryTask.INVOICE_STAGE_NEW.equals(stage)) {
          out.add(t);
        }
      } else if (tabIndex == TAB_MONTHEND) {
        if (DeliveryTask.INVOICE_STAGE_MONTHEND.equals(stage)) out.add(t);
      } else if (tabIndex == TAB_PO_BASED) {
        if (DeliveryTask.INVOICE_STAGE_PO_BASED.equals(stage)) out.add(t);
      } else if (tabIndex == TAB_INVOICED) {
        if (DeliveryTask.INVOICE_STAGE_INVOICED.equals(stage)) out.add(t);
      }
    }
    return out;
  }

  @Override
  public void onHandoverSelectionChanged(int selectedCount, int eligibleCount) {
    if (binding == null) return;
    boolean showControls = currentTab == TAB_NEW && eligibleCount > 0;
    binding.containerSelectAll.setVisibility(showControls ? View.VISIBLE : View.GONE);
    binding.buttonAcceptInvoice.setVisibility(showControls ? View.VISIBLE : View.GONE);
    if (!showControls) return;

    binding.checkboxSelectAll.setText(
        getString(R.string.bos_invoice_select_all_pending, eligibleCount));
    binding.checkboxSelectAll.setOnCheckedChangeListener(null);
    binding.checkboxSelectAll.setChecked(selectedCount > 0 && selectedCount == eligibleCount);
    binding.checkboxSelectAll.setOnCheckedChangeListener(
        (btn, checked) -> adapter.setAllEligibleSelected(checked));
    binding.buttonAcceptInvoice.setText(
        getString(R.string.bos_invoice_accept_selected, selectedCount));
  }

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (DeliveryTask.INVOICE_PENDING_ACCEPT.equals(task.handoverStage)) {
      options.add(getString(R.string.bos_invoice_accept_one));
      actions.add(() -> confirmAcceptHandovers(Collections.singletonList(task.id)));
    } else {
      if (!DeliveryTask.INVOICE_STAGE_NEW.equals(task.handoverStage)) {
        options.add(getString(R.string.bos_invoice_move_new));
        actions.add(
            () -> moveToStage(task.id, DeliveryTask.INVOICE_STAGE_NEW, null, "Moved to New"));
      }
      if (!DeliveryTask.INVOICE_STAGE_MONTHEND.equals(task.handoverStage)) {
        options.add(getString(R.string.bos_invoice_move_monthend));
        actions.add(
            () ->
                moveToStage(
                    task.id, DeliveryTask.INVOICE_STAGE_MONTHEND, null, "Moved to MonthEnd"));
      }
      if (!DeliveryTask.INVOICE_STAGE_PO_BASED.equals(task.handoverStage)) {
        options.add(getString(R.string.bos_invoice_move_po_based));
        actions.add(
            () ->
                moveToStage(
                    task.id, DeliveryTask.INVOICE_STAGE_PO_BASED, null, "Moved to PO Based"));
      }
      if (!DeliveryTask.INVOICE_STAGE_INVOICED.equals(task.handoverStage)) {
        options.add(getString(R.string.bos_invoice_move_invoiced));
        actions.add(() -> promptInvoicedAckStatus(task));
      } else {
        options.add(getString(R.string.bos_invoice_ack_obtained));
        actions.add(
            () ->
                moveToStage(
                    task.id,
                    DeliveryTask.INVOICE_STAGE_INVOICED,
                    DeliveryTask.INVOICE_ACK_OBTAINED,
                    "Updated: Ack obtained"));
        options.add(getString(R.string.bos_invoice_ack_not_needed));
        actions.add(
            () ->
                moveToStage(
                    task.id,
                    DeliveryTask.INVOICE_STAGE_INVOICED,
                    DeliveryTask.INVOICE_ACK_NOT_NEEDED,
                    "Updated: Ack not needed"));
      }
    }

    if (DeliveryTaskAdapter.hasAckDocument(task)) {
      options.add(getString(R.string.bos_verify_action_view_doc));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, false));
    }
    boolean hasDocket =
        (task.docketCopyUri != null && !task.docketCopyUri.trim().isEmpty())
            || (task.docketDriveFileId != null && !task.docketDriveFileId.trim().isEmpty());
    if (hasDocket) {
      options.add(getString(R.string.bos_courier_view_docket));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, true));
    }

    String title =
        (task.customerCompany != null && !task.customerCompany.isEmpty())
            ? task.customerCompany
            : (task.invoiceNumber != null ? task.invoiceNumber : "Invoice Task");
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

  private void confirmAcceptHandovers(@NonNull List<String> taskIds) {
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle("Accept Incoming Handover")
        .setMessage("Accept " + taskIds.size() + " handover(s) into Invoice New?")
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.acceptInvoiceHandovers(
                  taskIds,
                  invoiceUser != null ? invoiceUser.phone : null,
                  invoiceUser != null ? invoiceUser.name : null);
              Toast.makeText(
                      requireContext(),
                      "Accepted " + taskIds.size() + " item(s) into New",
                      Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void promptInvoicedAckStatus(@NonNull DeliveryTask task) {
    String[] ackChoices =
        new String[] {
          getString(R.string.bos_invoice_ack_obtained),
          getString(R.string.bos_invoice_ack_not_needed)
        };
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle("Invoiced • Select Ack Status")
        .setCancelable(false)
        .setItems(
            ackChoices,
            (d, which) -> {
              String ack =
                  which == 0
                      ? DeliveryTask.INVOICE_ACK_OBTAINED
                      : DeliveryTask.INVOICE_ACK_NOT_NEEDED;
              moveToStage(task.id, DeliveryTask.INVOICE_STAGE_INVOICED, ack, "Moved to Invoiced");
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void moveToStage(
      @NonNull String taskId,
      @NonNull String targetStage,
      @Nullable String ackStatus,
      @NonNull String toastMsg) {
    storeRepository.moveInvoiceTaskStage(
        taskId,
        targetStage,
        ackStatus,
        invoiceUser != null ? invoiceUser.phone : null,
        invoiceUser != null ? invoiceUser.name : null);
    Toast.makeText(requireContext(), toastMsg, Toast.LENGTH_SHORT).show();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
