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

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.tabs.TabLayout;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.common.DeliveryTaskAdapter;
import de.schliweb.makeacopy.ack.ui.scanner.BosQuickCaptureFragment;
import de.schliweb.makeacopy.databinding.FragmentCourierBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;

/**
 * Courier role dashboard organized into 4 status tabs (New, Delivered, Mailed, Acknowledged), with
 * Courier Partner tracking URL + DOM input setup, 1-tap auto-filled POD WebView tracking, and
 * checkboxed handover from Acknowledged to Invoice.
 */
@AndroidEntryPoint
public class CourierFragment extends Fragment
    implements DeliveryTaskAdapter.DriverInteractionListener {

  static final int TAB_NEW = 0;
  static final int TAB_DELIVERED = 1;
  static final int TAB_MAILED = 2;
  static final int TAB_ACKNOWLEDGED = 3;

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;
  @Inject BosScanJobProcessor scanJobProcessor;

  private FragmentCourierBinding binding;
  private DeliveryTaskAdapter adapter;
  private BosUser courierUser;
  private int currentTab = TAB_NEW;
  private List<DeliveryTask> allCourierTasks = new ArrayList<>();
  private List<CourierPartner> partners = new ArrayList<>();
  private boolean sawBackgroundProcessing;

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
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, view, null);

    binding.buttonLogout.setOnClickListener(v -> BosNavigator.logout(this, sessionManager));
    binding.buttonPartners.setOnClickListener(v -> showPartnersDialog());

    String phone = sessionManager.getLoggedInPhone();
    courierUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (courierUser == null) {
      BosNavigator.logout(this, sessionManager);
      return;
    }
    binding.topAppBar.setTitle(courierUser.name + " • " + courierUser.segment);

    adapter = new DeliveryTaskAdapter(false, this);
    adapter.setHandoverSelectionEligibility(this::isEligibleForInvoiceHandover);
    binding.recyclerCourierTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerCourierTasks.setAdapter(adapter);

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

    binding.buttonAcceptCourierHandover.setOnClickListener(
        v -> {
          List<String> incomingIds = collectIncomingPeerHandoverIds();
          if (!incomingIds.isEmpty()) {
            confirmAcceptPeerHandover(incomingIds);
          }
        });

    binding.buttonHandoverInvoice.setOnClickListener(
        v -> {
          List<String> selectedIds = adapter.getSelectedHandoverIds();
          if (selectedIds.isEmpty()) {
            Toast.makeText(
                    requireContext(),
                    "Select at least one acknowledged dispatch",
                    Toast.LENGTH_SHORT)
                .show();
            return;
          }
          initiateHandoverToInvoice(selectedIds);
        });

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store == null || binding == null || courierUser == null) return;
              allCourierTasks = storeRepository.getCourierTasksForSegmentScope(courierUser.segment);
              partners = storeRepository.getCourierPartners();
              renderTab();
            });

    scanJobProcessor
        .observeStatus()
        .observe(
            getViewLifecycleOwner(),
            status -> {
              if (status == null || binding == null) return;
              if (BosScanJobProcessor.ScanJobStatus.STATE_PROCESSING.equals(status.state)) {
                sawBackgroundProcessing = true;
              } else if (sawBackgroundProcessing
                  && (BosScanJobProcessor.ScanJobStatus.STATE_COMPLETED.equals(status.state)
                      || BosScanJobProcessor.ScanJobStatus.STATE_FAILED_NEEDS_MANUAL.equals(
                          status.state))) {
                sawBackgroundProcessing = false;
                Toast.makeText(requireContext(), status.message, Toast.LENGTH_LONG).show();
              }
            });
  }

  private boolean canEditCourierTask(@Nullable DeliveryTask t) {
    if (t == null || courierUser == null) return false;
    if (DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState)) {
      return false;
    }
    if (DeliveryTask.CUSTODY_HELD.equals(t.custodyState)
        && t.currentHolder != null
        && "courier".equalsIgnoreCase(t.currentHolder.role)
        && t.currentHolder.phone != null
        && !t.currentHolder.phone.trim().isEmpty()) {
      return courierUser.phone.equals(t.currentHolder.phone.trim());
    }
    return true;
  }

  private boolean isPendingPeerHandoverToMe(@Nullable DeliveryTask t) {
    if (t == null || courierUser == null) return false;
    return DeliveryTask.CUSTODY_PENDING_ACCEPT.equals(t.custodyState)
        && t.pendingTarget != null
        && "courier".equalsIgnoreCase(t.pendingTarget.role)
        && (t.pendingTarget.phone == null
            || t.pendingTarget.phone.trim().isEmpty()
            || courierUser.phone.equals(t.pendingTarget.phone.trim()));
  }

  @NonNull
  private List<String> collectIncomingPeerHandoverIds() {
    List<String> ids = new ArrayList<>();
    for (DeliveryTask t : allCourierTasks) {
      if (isPendingPeerHandoverToMe(t)) {
        ids.add(t.id);
      }
    }
    return ids;
  }

  private boolean isEligibleForInvoiceHandover(@Nullable DeliveryTask t) {
    return t != null
        && DeliveryTask.STATUS_COURIER_ACK_RECEIVED.equals(t.status)
        && (t.handoverStage == null || t.handoverStage.trim().isEmpty())
        && DeliveryTaskAdapter.hasAckDocument(t)
        && canEditCourierTask(t);
  }

  private void renderTab() {
    if (binding == null) return;
    List<String> incomingIds = collectIncomingPeerHandoverIds();
    if (!incomingIds.isEmpty()) {
      binding.buttonAcceptCourierHandover.setVisibility(View.VISIBLE);
      binding.buttonAcceptCourierHandover.setText(
          getString(R.string.bos_courier_accept_handover_btn, incomingIds.size()));
    } else {
      binding.buttonAcceptCourierHandover.setVisibility(View.GONE);
    }

    List<DeliveryTask> filtered = filterForTab(allCourierTasks, currentTab);
    adapter.setHandoverSelectionEnabled(currentTab == TAB_ACKNOWLEDGED);
    adapter.submitList(filtered);
    binding.textEmptyCourier.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);

    onHandoverSelectionChanged(
        adapter.getSelectedHandoverIds().size(), adapter.getEligibleHandoverCount());
  }

  @NonNull
  static List<DeliveryTask> filterForTab(@NonNull List<DeliveryTask> tasks, int tabIndex) {
    List<DeliveryTask> out = new ArrayList<>();
    for (DeliveryTask t : tasks) {
      if (tabIndex == TAB_ACKNOWLEDGED) {
        if (DeliveryTask.STATUS_COURIER_ACK_RECEIVED.equals(t.status)) out.add(t);
      } else if (tabIndex == TAB_DELIVERED) {
        if (DeliveryTask.STATUS_COURIER_DELIVERED.equals(t.status)) out.add(t);
      } else if (tabIndex == TAB_MAILED) {
        if (DeliveryTask.STATUS_COURIER_MAILED.equals(t.status)) out.add(t);
      } else {
        if (t.status == null || DeliveryTask.STATUS_COURIER_DISPATCHED.equals(t.status)) {
          out.add(t);
        }
      }
    }
    return out;
  }

  @Override
  public void onHandoverSelectionChanged(int selectedCount, int eligibleCount) {
    if (binding == null) return;
    boolean showControls = currentTab == TAB_ACKNOWLEDGED && eligibleCount > 0;
    binding.containerSelectAll.setVisibility(showControls ? View.VISIBLE : View.GONE);
    binding.buttonHandoverInvoice.setVisibility(showControls ? View.VISIBLE : View.GONE);
    if (!showControls) return;

    binding.checkboxSelectAll.setText(
        getString(R.string.bos_courier_select_all_ack, eligibleCount));
    binding.checkboxSelectAll.setOnCheckedChangeListener(null);
    binding.checkboxSelectAll.setChecked(selectedCount > 0 && selectedCount == eligibleCount);
    binding.checkboxSelectAll.setOnCheckedChangeListener(
        (btn, checked) -> adapter.setAllEligibleSelected(checked));
    binding.buttonHandoverInvoice.setText(
        getString(R.string.bos_courier_handover_invoice, selectedCount));
  }

  private void showPartnersDialog() {
    List<CourierPartner> list = storeRepository.getCourierPartners();
    if (list.isEmpty()) {
      new MaterialAlertDialogBuilder(requireContext())
          .setTitle(R.string.bos_tab_partners)
          .setMessage(
              "No courier partners added yet. SuperUser, Order, or Warehouse can add a Courier"
                  + " Provider name first.")
          .setCancelable(false)
          .setPositiveButton(R.string.bos_confirm, null)
          .show();
      return;
    }

    String[] labels = new String[list.size()];
    for (int i = 0; i < list.size(); i++) {
      CourierPartner p = list.get(i);
      labels[i] =
          p.isTrackingConfigured()
              ? p.name + " • Configured (" + p.inputTagDescription + ")"
              : p.name + " • Tap to configure URL & Docket Input";
    }
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_courier_configure_partner)
        .setCancelable(false)
        .setItems(
            labels,
            (d, which) -> {
              if (which >= 0 && which < list.size()) {
                openTrackerScreen(list.get(which).id, null);
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  @Override
  public void onTaskClick(@NonNull DeliveryTask task) {
    if (courierUser == null) return;
    List<String> options = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();

    if (isPendingPeerHandoverToMe(task)) {
      options.add(getString(R.string.bos_courier_action_accept_peer));
      actions.add(() -> confirmAcceptPeerHandover(Collections.singletonList(task.id)));
    }

    CourierPartner matchedPartner = findPartnerForTask(task);
    boolean hasAwb = task.awbNumber != null && !task.awbNumber.trim().isEmpty();
    if (matchedPartner != null && hasAwb) {
      if (matchedPartner.isTrackingConfigured()) {
        options.add(getString(R.string.bos_courier_action_track, task.awbNumber));
        actions.add(() -> openTrackerScreen(matchedPartner.id, task.awbNumber));
      } else {
        options.add(getString(R.string.bos_courier_configure_partner));
        actions.add(() -> openTrackerScreen(matchedPartner.id, null));
      }
    }

    if (canEditCourierTask(task)) {
      if (task.currentHolder == null
          || task.currentHolder.phone == null
          || DeliveryTask.CUSTODY_UNCLAIMED.equals(task.custodyState)) {
        options.add(getString(R.string.bos_courier_action_claim));
        actions.add(
            () -> {
              String effStatus =
                  task.status != null ? task.status : DeliveryTask.STATUS_COURIER_DISPATCHED;
              if (storeRepository.claimOrUpdateCourierTask(
                  task.id, effStatus, courierUser.phone, courierUser.name)) {
                Toast.makeText(
                        requireContext(), R.string.bos_courier_claimed_msg, Toast.LENGTH_SHORT)
                    .show();
              } else {
                Toast.makeText(requireContext(), "Unable to claim dispatch", Toast.LENGTH_SHORT)
                    .show();
              }
            });
      }

      options.add(getString(R.string.bos_courier_action_delivered));
      actions.add(() -> updateStatusWithClaim(task, DeliveryTask.STATUS_COURIER_DELIVERED));

      options.add(getString(R.string.bos_courier_action_mailed));
      actions.add(() -> updateStatusWithClaim(task, DeliveryTask.STATUS_COURIER_MAILED));

      options.add(getString(R.string.bos_courier_action_ack_received));
      actions.add(() -> startQuickAckScan(task));

      options.add(getString(R.string.bos_quick_capture_manual));
      actions.add(() -> startAckScanHandover(task));

      List<BosUser> peerCouriers = getOtherCouriersInSegment();
      if (!peerCouriers.isEmpty()) {
        options.add(getString(R.string.bos_courier_action_handover_courier));
        actions.add(() -> initiatePeerCourierHandover(Collections.singletonList(task.id)));
      }

      if (isEligibleForInvoiceHandover(task)) {
        options.add("Hand Over to Invoice");
        actions.add(() -> initiateHandoverToInvoice(Collections.singletonList(task.id)));
      }
    } else if (task.currentHolder != null
        && task.currentHolder.phone != null
        && !task.currentHolder.phone.trim().isEmpty()
        && !courierUser.phone.equals(task.currentHolder.phone.trim())) {
      String holderLabel =
          (task.currentHolder.name != null ? task.currentHolder.name : task.currentHolder.phone)
              + " ("
              + task.currentHolder.phone
              + ")";
      options.add("Call Current Holder: " + holderLabel);
      actions.add(() -> BosUiUtils.dialPhone(requireContext(), task.currentHolder.phone));
    }

    boolean hasDocket =
        (task.docketCopyUri != null && !task.docketCopyUri.trim().isEmpty())
            || (task.docketDriveFileId != null && !task.docketDriveFileId.trim().isEmpty());
    if (hasDocket) {
      options.add(getString(R.string.bos_courier_view_docket));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, true));
    }

    if (DeliveryTaskAdapter.hasAckDocument(task)) {
      options.add(getString(R.string.bos_verify_action_view_doc));
      actions.add(() -> BosUiUtils.openOrDownloadTaskDocument(this, storeRepository, task, false));
    }

    if (options.isEmpty()) {
      String holder =
          task.currentHolder != null && task.currentHolder.name != null
              ? task.currentHolder.name
              : "another user";
      Toast.makeText(
              requireContext(),
              getString(R.string.bos_courier_locked_other, holder),
              Toast.LENGTH_SHORT)
          .show();
      return;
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
              if (which >= 0 && which < actions.size()) actions.get(which).run();
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void updateStatusWithClaim(@NonNull DeliveryTask task, @NonNull String newStatus) {
    if (courierUser == null) return;
    boolean ok =
        storeRepository.claimOrUpdateCourierTask(
            task.id, newStatus, courierUser.phone, courierUser.name);
    if (ok) {
      Toast.makeText(requireContext(), R.string.bos_courier_status_updated, Toast.LENGTH_SHORT)
          .show();
    } else {
      String holder =
          task.currentHolder != null && task.currentHolder.name != null
              ? task.currentHolder.name
              : "another courier";
      Toast.makeText(
              requireContext(),
              getString(R.string.bos_courier_locked_other, holder),
              Toast.LENGTH_SHORT)
          .show();
    }
  }

  @NonNull
  private List<BosUser> getOtherCouriersInSegment() {
    if (courierUser == null) return Collections.emptyList();
    String seg = courierUser.segment != null ? courierUser.segment : "BLR";
    List<BosUser> all = storeRepository.getCourierUsersForSegment(seg);
    List<BosUser> peers = new ArrayList<>();
    for (BosUser u : all) {
      if (!courierUser.phone.equals(u.phone)) {
        peers.add(u);
      }
    }
    return peers;
  }

  private void initiatePeerCourierHandover(@NonNull List<String> taskIds) {
    if (courierUser == null || taskIds.isEmpty()) return;
    List<BosUser> peers = getOtherCouriersInSegment();
    BosUiUtils.pickAssigneeAndConfirmHandover(
        requireContext(),
        peers,
        getString(R.string.bos_courier_no_peer_found),
        getString(R.string.bos_courier_pick_peer_title),
        getString(R.string.bos_courier_peer_confirm_title),
        getString(R.string.bos_courier_peer_confirm_msg),
        taskIds.size(),
        target -> {
          storeRepository.submitCourierToCourier(
              taskIds, target.phone, target.name, courierUser.phone, courierUser.name);
          Toast.makeText(
                  requireContext(),
                  "Handover initiated to " + target.name + " (waiting acceptance)",
                  Toast.LENGTH_SHORT)
              .show();
        });
  }

  private void confirmAcceptPeerHandover(@NonNull List<String> taskIds) {
    if (courierUser == null || taskIds.isEmpty()) return;
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_courier_action_accept_peer)
        .setMessage("Accept " + taskIds.size() + " courier assignment(s) into your custody?")
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_confirm,
            (d, w) -> {
              storeRepository.acceptCourierHandovers(taskIds, courierUser.phone, courierUser.name);
              Toast.makeText(requireContext(), "Courier handover accepted", Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  @Nullable
  private CourierPartner findPartnerForTask(@NonNull DeliveryTask task) {
    if (task.courierPartnerId != null && !task.courierPartnerId.isEmpty()) {
      for (CourierPartner p : partners) {
        if (task.courierPartnerId.equals(p.id)) return p;
      }
    }
    if (task.courierParty != null && !task.courierParty.trim().isEmpty()) {
      for (CourierPartner p : partners) {
        if (task.courierParty.trim().equalsIgnoreCase(p.name)) return p;
      }
    }
    return null;
  }

  private void openTrackerScreen(@NonNull String partnerId, @Nullable String awb) {
    Bundle args = new Bundle();
    args.putString(CourierTrackingWebFragment.ARG_PARTNER_ID, partnerId);
    if (awb != null) {
      args.putString(CourierTrackingWebFragment.ARG_TRACK_AWB, awb);
    }
    NavHostFragment.findNavController(this).navigate(R.id.ack_courier_tracker, args);
  }

  private void startQuickAckScan(@NonNull DeliveryTask task) {
    Bundle args = new Bundle();
    args.putString(BosQuickCaptureFragment.ARG_MODE, BosScanJobProcessor.MODE_COURIER_ACK);
    args.putString(BosQuickCaptureFragment.ARG_TASK_ID, task.id);
    args.putBoolean(BosQuickCaptureFragment.ARG_MULTI_PAGE, true);
    NavHostFragment.findNavController(this).navigate(R.id.ack_quick_capture, args);
  }

  private void startAckScanHandover(@NonNull DeliveryTask task) {
    sessionManager.applyBosGeneralSettingsA4IfNeeded();
    sessionManager.setPendingUploadTaskId(task.id);
    NavHostFragment.findNavController(this).navigate(R.id.mobile_navigation);
  }

  private void initiateHandoverToInvoice(@NonNull List<String> taskIds) {
    if (courierUser == null || taskIds.isEmpty()) return;
    String seg = courierUser.segment != null ? courierUser.segment : "BLR";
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
          storeRepository.submitCourierToInvoice(
              taskIds, target.phone, target.name, courierUser.phone, courierUser.name);
          Toast.makeText(
                  requireContext(),
                  "Handed over " + taskIds.size() + " POD(s) to Invoice (" + target.name + ")",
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
