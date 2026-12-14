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

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.data.DeliveryTask;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.jobs.BosScanJobProcessor;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.ui.scanner.BosQuickCaptureFragment;
import de.schliweb.makeacopy.ack.utils.BosOcrDocumentParser;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.databinding.FragmentWarehouseAssignTabBinding;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import javax.inject.Inject;

/**
 * Default Warehouse tab: Driver-first batch assignment or individual Courier dispatch with Scan Inv
 * / Scan DC / Scan Docket Copy, optional Inv/DC/Both support, optional Receiver Contact picker,
 * segment prefix derivation, and final assignment company cross-check confirmation.
 */
@AndroidEntryPoint
public class WarehouseAssignTabFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;
  @Inject BosScanJobProcessor scanJobProcessor;

  private final Gson gson = new Gson();
  private FragmentWarehouseAssignTabBinding binding;
  private BosUser warehouseUser;
  private String selectedTargetSegment = "BLR";
  private final List<BosUser> availableDrivers = new ArrayList<>();
  private final List<CourierPartner> availablePartners = new ArrayList<>();
  private final List<String> panIndiaSegments = new ArrayList<>();
  private final List<DeliveryTask> stagedTasks = new ArrayList<>();
  private final List<CompanyPair> stagedCompanyPairs = new ArrayList<>();
  private WarehouseStagedTasksAdapter stagedAdapter;
  private String restoredDriverPhone;
  private String restoredPartnerId;
  private String selectedCourierPartnerId;
  private String docketCopyUri;
  private String invProcessedUri;
  private String dcProcessedUri;
  private String invCompany;
  private String dcCompany;
  private boolean manualEntryAllowed;
  private boolean manualEntryExpanded;
  private boolean showSegmentSelector;
  private boolean sawBackgroundProcessing;
  private boolean reviewForceShowDocFields;
  private List<BosScanJobProcessor.PendingReviewAssignment> pendingReviews = new ArrayList<>();

  private final ActivityResultLauncher<Intent> pickContactLauncher =
      registerForActivityResult(
          new ActivityResultContracts.StartActivityForResult(),
          result -> {
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
              Uri contactUri = result.getData().getData();
              if (contactUri != null) {
                populateReceiverFromContactUri(contactUri);
              }
            }
          });

  private static final class CompanyPair {
    String invCompany;
    String dcCompany;

    CompanyPair() {}

    CompanyPair(@Nullable String invCompany, @Nullable String dcCompany) {
      this.invCompany = invCompany;
      this.dcCompany = dcCompany;
    }
  }

  private static final class BatchDraft {
    boolean courierMode;
    boolean manualEntryExpanded;
    String driverPhone;
    String courierPartnerId;
    String courierParty;
    String awbNumber;
    String docketCopyUri;
    String invProcessedUri;
    String dcProcessedUri;
    String targetSegment;
    String challanNumber;
    String invoiceNumber;
    String customerCompany;
    String shippingAddress;
    String receiverName;
    String receiverPhone;
    String invCompany;
    String dcCompany;
    List<DeliveryTask> stagedTasks = new ArrayList<>();
    List<CompanyPair> stagedCompanyPairs = new ArrayList<>();
  }

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentWarehouseAssignTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);

    String phone = sessionManager.getLoggedInPhone();
    warehouseUser = phone != null ? storeRepository.findUserByPhone(phone) : null;
    if (warehouseUser == null) return;

    stagedAdapter =
        new WarehouseStagedTasksAdapter(
            position -> {
              if (position >= 0 && position < stagedTasks.size()) {
                stagedTasks.remove(position);
                if (position < stagedCompanyPairs.size()) {
                  stagedCompanyPairs.remove(position);
                }
                renderStagedBatch();
                saveDraft();
              }
            });
    binding.recyclerStagedTasks.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerStagedTasks.setAdapter(stagedAdapter);

    configureSegmentSelector();
    configureFulfillmentToggle();

    binding.buttonScanInv.setOnClickListener(
        v -> launchWarehouseScan(BosOcrDocumentParser.DOC_TYPE_INV));
    binding.buttonScanInv.setOnLongClickListener(
        v -> {
          launchManualWarehouseScan(BosOcrDocumentParser.DOC_TYPE_INV);
          return true;
        });
    binding.buttonScanDc.setOnClickListener(
        v -> launchWarehouseScan(BosOcrDocumentParser.DOC_TYPE_DC));
    binding.buttonScanDc.setOnLongClickListener(
        v -> {
          launchManualWarehouseScan(BosOcrDocumentParser.DOC_TYPE_DC);
          return true;
        });
    binding.buttonScanDocket.setOnClickListener(
        v -> launchWarehouseScan(BosOcrDocumentParser.DOC_TYPE_DOCKET));
    binding.buttonScanDocket.setOnLongClickListener(
        v -> {
          launchManualWarehouseScan(BosOcrDocumentParser.DOC_TYPE_DOCKET);
          return true;
        });
    binding.buttonViewProcessedScan.setOnClickListener(v -> showProcessedScanPreview());
    binding.buttonDismissLoadedScan.setOnClickListener(v -> confirmDismissCurrentLoadedScan());
    binding.buttonQuickAssignPhotos.setOnClickListener(v -> promptQuickAssignWithPhotos());
    binding.textNeedsReviewBanner.setOnClickListener(v -> showReviewAssignmentsDialog());
    binding.buttonDismissReview.setOnClickListener(v -> confirmDismissReviews());
    binding.buttonViewDocketScan.setOnClickListener(
        v ->
            BosUiUtils.showProcessedDocumentDialog(
                requireContext(), docketCopyUri, getString(R.string.bos_view_docket_scan_title)));
    binding.buttonEnterManually.setOnClickListener(
        v -> {
          if (manualEntryAllowed) {
            manualEntryExpanded = !manualEntryExpanded;
            refreshDocumentFieldsVisibility();
            saveDraft();
          }
        });
    binding.buttonAddCourierPartner.setOnClickListener(
        v ->
            BosUiUtils.showCourierPartnerNameDialog(
                requireContext(), storeRepository, null, saved -> restoredPartnerId = saved.id));
    binding.spinnerCourierPartner.setOnItemSelectedListener(
        new AdapterView.OnItemSelectedListener() {
          @Override
          public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            if (position > 0 && position - 1 < availablePartners.size()) {
              CourierPartner selected = availablePartners.get(position - 1);
              selectedCourierPartnerId = selected.id;
              binding.editCourierParty.setText(selected.name);
              binding.tilCourierParty.setVisibility(View.GONE);
            } else {
              selectedCourierPartnerId = null;
              binding.tilCourierParty.setVisibility(View.VISIBLE);
            }
          }

          @Override
          public void onNothingSelected(AdapterView<?> parent) {}
        });
    binding.buttonPickContact.setOnClickListener(v -> launchContactPicker());
    binding.buttonAddToBatch.setOnClickListener(v -> addCurrentTaskToBatch());
    binding.buttonAssign.setOnClickListener(v -> submitBatchOrSingle());

    restoreDraftIfPresent();

    storeRepository
        .observeStore()
        .observe(
            getViewLifecycleOwner(),
            store -> {
              if (store != null) {
                manualEntryAllowed = store.manualEntryEnabled;
                showSegmentSelector = store.showSegmentSelector;
                if (!manualEntryAllowed) {
                  manualEntryExpanded = false;
                }
                refreshDocumentFieldsVisibility();
                refreshSegmentSelectorVisibility();
                refreshPanIndiaSegments(store);
                updatePrefixHints(store);
                refreshDriverDropdown();
                refreshCourierPartnerDropdown(store);
              }
            });

    scanJobProcessor
        .observeWarehouseScanReadyTick()
        .observe(
            getViewLifecycleOwner(),
            tick -> {
              if (tick != null && tick > 0L) {
                consumePendingOcrResultIfPresent();
              }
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

    scanJobProcessor
        .observePendingAutoAssignJobs()
        .observe(
            getViewLifecycleOwner(),
            jobs -> {
              if (binding == null) return;
              int count = jobs != null ? jobs.size() : 0;
              if (count > 0) {
                binding.textBgAssignStatus.setText(
                    getString(R.string.bos_bg_assign_running_banner, count));
                binding.textBgAssignStatus.setVisibility(View.VISIBLE);
              } else {
                binding.textBgAssignStatus.setVisibility(View.GONE);
              }
            });

    scanJobProcessor
        .observePendingReviewAssignments()
        .observe(
            getViewLifecycleOwner(),
            reviews -> {
              pendingReviews = reviews != null ? new ArrayList<>(reviews) : new ArrayList<>();
              if (binding == null) return;
              if (!pendingReviews.isEmpty()) {
                binding.textNeedsReviewBanner.setText(
                    getString(R.string.bos_bg_assign_review_banner, pendingReviews.size()));
                binding.containerNeedsReview.setVisibility(View.VISIBLE);
              } else {
                binding.containerNeedsReview.setVisibility(View.GONE);
              }
            });
  }

  private void launchContactPicker() {
    saveDraft();
    Intent intent =
        new Intent(Intent.ACTION_PICK).setType(ContactsContract.CommonDataKinds.Phone.CONTENT_TYPE);
    try {
      pickContactLauncher.launch(intent);
    } catch (ActivityNotFoundException ex) {
      Toast.makeText(requireContext(), R.string.bos_no_contacts_app, Toast.LENGTH_SHORT).show();
    }
  }

  private void populateReceiverFromContactUri(@NonNull Uri contactUri) {
    if (binding == null) return;
    String[] projection =
        new String[] {
          ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
          ContactsContract.CommonDataKinds.Phone.NUMBER
        };
    try (Cursor cursor =
        requireContext().getContentResolver().query(contactUri, projection, null, null, null)) {
      if (cursor != null && cursor.moveToFirst()) {
        int nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
        int numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER);
        String name = nameIdx >= 0 ? cursor.getString(nameIdx) : null;
        String phone = numIdx >= 0 ? cursor.getString(numIdx) : null;
        if (name != null && !name.trim().isEmpty()) {
          binding.editReceiverName.setText(name.trim());
        }
        if (phone != null && !phone.trim().isEmpty()) {
          binding.editReceiverPhone.setText(phone.trim());
        }
        saveDraft();
      }
    } catch (RuntimeException ex) {
      Toast.makeText(requireContext(), R.string.bos_no_contacts_app, Toast.LENGTH_SHORT).show();
    }
  }

  @Override
  public void onResume() {
    super.onResume();
    // If the user backed out of Camera/Crop/OCR without completing OCR, clear pending scan mode
    // so Driver's Upload Document flow cannot accidentally trigger warehouse OCR mode later.
    sessionManager.setPendingWarehouseScanType(null);
    consumePendingOcrResultIfPresent();
  }

  private void launchWarehouseScan(String docType) {
    saveDraft();
    sessionManager.setPendingWarehouseOcrResultJson(null);
    String mode;
    if (BosOcrDocumentParser.DOC_TYPE_DOCKET.equals(docType)) {
      mode = BosScanJobProcessor.MODE_COURIER_DOCKET;
    } else if (BosOcrDocumentParser.DOC_TYPE_INV.equals(docType)) {
      mode = BosScanJobProcessor.MODE_WAREHOUSE_INV;
    } else {
      mode = BosScanJobProcessor.MODE_WAREHOUSE_DC;
    }
    boolean multiPage = !BosOcrDocumentParser.DOC_TYPE_DOCKET.equals(docType);
    Bundle args = new Bundle();
    args.putString(BosQuickCaptureFragment.ARG_MODE, mode);
    args.putBoolean(BosQuickCaptureFragment.ARG_MULTI_PAGE, multiPage);
    if (!BosOcrDocumentParser.DOC_TYPE_DOCKET.equals(docType)) {
      BosScanJobProcessor.AutoAssignMetadata meta = buildCurrentAutoAssignMetadata(false);
      if (meta != null) {
        args.putString(BosQuickCaptureFragment.ARG_AUTO_ASSIGN_JSON, gson.toJson(meta));
      }
    }
    NavHostFragment.findNavController(this).navigate(R.id.ack_quick_capture, args);
  }

  private void promptQuickAssignWithPhotos() {
    BosScanJobProcessor.AutoAssignMetadata meta = buildCurrentAutoAssignMetadata(true);
    if (meta == null) return;
    String[] choices =
        new String[] {
          getString(R.string.bos_quick_assign_opt_inv),
          getString(R.string.bos_quick_assign_opt_dc),
          getString(R.string.bos_quick_assign_opt_both)
        };
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_quick_assign_dialog_title)
        .setItems(
            choices,
            (d, which) -> {
              if (which == 0) {
                launchDirectPhotoAssign(BosScanJobProcessor.MODE_WAREHOUSE_INV, false, meta);
              } else if (which == 1) {
                launchDirectPhotoAssign(BosScanJobProcessor.MODE_WAREHOUSE_DC, false, meta);
              } else if (which == 2) {
                launchDirectPhotoAssign(BosScanJobProcessor.MODE_WAREHOUSE_INV, true, meta);
              }
            })
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void launchDirectPhotoAssign(
      @NonNull String mode,
      boolean pairedDcFollowup,
      @NonNull BosScanJobProcessor.AutoAssignMetadata meta) {
    saveDraft();
    sessionManager.setPendingWarehouseOcrResultJson(null);
    Bundle args = new Bundle();
    args.putString(BosQuickCaptureFragment.ARG_MODE, mode);
    args.putBoolean(BosQuickCaptureFragment.ARG_MULTI_PAGE, true);
    args.putBoolean(BosQuickCaptureFragment.ARG_DIRECT_AUTO_ASSIGN, true);
    args.putBoolean(BosQuickCaptureFragment.ARG_PAIRED_DC_FOLLOWUP, pairedDcFollowup);
    args.putString(BosQuickCaptureFragment.ARG_AUTO_ASSIGN_JSON, gson.toJson(meta));
    NavHostFragment.findNavController(this).navigate(R.id.ack_quick_capture, args);
  }

  @Nullable
  private BosScanJobProcessor.AutoAssignMetadata buildCurrentAutoAssignMetadata(
      boolean showErrors) {
    if (binding == null || warehouseUser == null) return null;
    BosScanJobProcessor.AutoAssignMetadata meta = new BosScanJobProcessor.AutoAssignMetadata();
    meta.warehouseSegment = warehouseUser.segment;
    meta.fallbackTargetSegment = selectedTargetSegment;
    meta.createdByPhone = warehouseUser.phone;

    if (binding.radioDriver.isChecked()) {
      int pos = binding.spinnerDriver.getSelectedItemPosition();
      if (availableDrivers.isEmpty() || pos < 0 || pos >= availableDrivers.size()) {
        if (showErrors) {
          Toast.makeText(requireContext(), R.string.bos_no_drivers_in_segment, Toast.LENGTH_SHORT)
              .show();
        }
        return null;
      }
      BosUser driver = availableDrivers.get(pos);
      meta.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
      meta.driverPhone = driver.phone;
      meta.driverName = driver.name;
      String recName = textOf(binding.editReceiverName);
      String recPhone = textOf(binding.editReceiverPhone);
      meta.receiverName = recName.isEmpty() ? null : recName;
      meta.receiverPhone = recPhone.isEmpty() ? null : recPhone;
    } else {
      String courierParty = textOf(binding.editCourierParty);
      String awb = textOf(binding.editAwbNumber);
      if (courierParty.isEmpty() || awb.isEmpty()) {
        if (showErrors) {
          Toast.makeText(
                  requireContext(), "Enter courier party and AWB number.", Toast.LENGTH_SHORT)
              .show();
        }
        return null;
      }
      meta.fulfillmentType = DeliveryTask.FULFILLMENT_COURIER;
      meta.courierPartnerId = selectedCourierPartnerId;
      meta.courierParty = courierParty;
      meta.awbNumber = awb;
      meta.docketCopyUri =
          (docketCopyUri != null && !docketCopyUri.isEmpty()) ? docketCopyUri : null;
    }
    return meta;
  }

  private void showReviewAssignmentsDialog() {
    if (binding == null || pendingReviews.isEmpty()) return;
    if (pendingReviews.size() == 1) {
      showSingleReviewActionDialog(pendingReviews.get(0));
      return;
    }
    String[] labels = new String[pendingReviews.size()];
    for (int i = 0; i < pendingReviews.size(); i++) {
      BosScanJobProcessor.PendingReviewAssignment item = pendingReviews.get(i);
      String who =
          item.autoAssign != null
              ? (DeliveryTask.FULFILLMENT_COURIER.equals(item.autoAssign.fulfillmentType)
                  ? item.autoAssign.courierParty
                  : item.autoAssign.driverName)
              : "Unassigned";
      String docHint = "";
      if (item.invParsed != null && item.invParsed.documentNumber != null) {
        docHint = " • " + item.invParsed.documentNumber;
      } else if (item.dcParsed != null && item.dcParsed.documentNumber != null) {
        docHint = " • " + item.dcParsed.documentNumber;
      }
      labels[i] = (who != null ? who : "Assignee") + docHint + "\n" + item.reason;
    }
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_review_dialog_title)
        .setItems(
            labels,
            (d, which) -> {
              if (which >= 0 && which < pendingReviews.size()) {
                showSingleReviewActionDialog(pendingReviews.get(which));
              }
            })
        .setNeutralButton(R.string.bos_dismiss_all, (d, w) -> confirmDismissReviews())
        .setNegativeButton(R.string.bos_cancel, null)
        .show();
  }

  private void showSingleReviewActionDialog(
      @NonNull BosScanJobProcessor.PendingReviewAssignment review) {
    StringBuilder msg = new StringBuilder();
    if (review.autoAssign != null) {
      String who =
          DeliveryTask.FULFILLMENT_COURIER.equals(review.autoAssign.fulfillmentType)
              ? review.autoAssign.courierParty
              : review.autoAssign.driverName;
      if (who != null && !who.isEmpty()) {
        msg.append("Assignee: ").append(who).append("\n");
      }
    }
    if (review.invParsed != null && review.invParsed.documentNumber != null) {
      msg.append("OCR Inv: ").append(review.invParsed.documentNumber).append("\n");
    }
    if (review.dcParsed != null && review.dcParsed.documentNumber != null) {
      msg.append("OCR DC: ").append(review.dcParsed.documentNumber).append("\n");
    }
    msg.append("Reason: ").append(review.reason);

    String previewUri =
        review.invParsed != null && review.invParsed.processedImageUri != null
            ? review.invParsed.processedImageUri
            : (review.dcParsed != null ? review.dcParsed.processedImageUri : null);

    MaterialAlertDialogBuilder builder =
        new MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.bos_review_item_title)
            .setMessage(msg.toString().trim())
            .setPositiveButton(
                R.string.bos_review_load_action, (d, w) -> applyPendingReviewAssignment(review))
            .setNegativeButton(
                R.string.bos_dismiss,
                (d, w) -> {
                  scanJobProcessor.dismissPendingReviewAssignment(review.jobId, true);
                  Toast.makeText(
                          requireContext(), R.string.bos_review_dismissed, Toast.LENGTH_SHORT)
                      .show();
                });
    if (previewUri != null && BosUiUtils.isUriLocallyReadable(requireContext(), previewUri)) {
      builder.setNeutralButton(
          R.string.bos_view_processed_scan,
          (d, w) ->
              BosUiUtils.showProcessedDocumentDialog(
                  requireContext(),
                  previewUri,
                  getString(R.string.bos_view_final_doc_default_title)));
    } else {
      builder.setNeutralButton(R.string.bos_cancel, null);
    }
    builder.show();
  }

  private void confirmDismissReviews() {
    if (pendingReviews.isEmpty()) return;
    int count = pendingReviews.size();
    String msg =
        count == 1
            ? getString(R.string.bos_dismiss_review_confirm_one)
            : getString(R.string.bos_dismiss_review_confirm_all, count);
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_dismiss)
        .setMessage(msg)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_dismiss,
            (d, w) -> {
              scanJobProcessor.dismissAllPendingReviewAssignments();
              Toast.makeText(requireContext(), R.string.bos_review_dismissed, Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void applyPendingReviewAssignment(
      @NonNull BosScanJobProcessor.PendingReviewAssignment review) {
    if (binding == null) return;
    BosScanJobProcessor.AutoAssignMetadata meta = review.autoAssign;
    if (meta != null) {
      if (DeliveryTask.FULFILLMENT_COURIER.equals(meta.fulfillmentType)) {
        binding.radioCourier.setChecked(true);
        selectedCourierPartnerId = meta.courierPartnerId;
        if (meta.courierPartnerId != null) {
          for (int i = 0; i < availablePartners.size(); i++) {
            if (meta.courierPartnerId.equals(availablePartners.get(i).id)) {
              binding.spinnerCourierPartner.setSelection(i + 1);
              break;
            }
          }
        }
        if (meta.courierParty != null) binding.editCourierParty.setText(meta.courierParty);
        if (meta.awbNumber != null) binding.editAwbNumber.setText(meta.awbNumber);
        docketCopyUri = meta.docketCopyUri;
        updateDocketBadge();
      } else {
        binding.radioDriver.setChecked(true);
        if (meta.driverPhone != null) {
          for (int i = 0; i < availableDrivers.size(); i++) {
            if (meta.driverPhone.equals(availableDrivers.get(i).phone)) {
              binding.spinnerDriver.setSelection(i);
              break;
            }
          }
        }
        if (meta.receiverName != null) binding.editReceiverName.setText(meta.receiverName);
        if (meta.receiverPhone != null) binding.editReceiverPhone.setText(meta.receiverPhone);
      }
    }

    if (review.invParsed != null) {
      if (review.invParsed.processedImageUri != null) {
        invProcessedUri = review.invParsed.processedImageUri;
      }
      if (review.invParsed.documentNumber != null) {
        binding.editInvoiceNumber.setText(review.invParsed.documentNumber);
      }
      if (review.invParsed.customerCompany != null) {
        invCompany = review.invParsed.customerCompany.trim();
        binding.editCustomerCompany.setText(invCompany);
      }
      if (review.invParsed.shippingAddress != null) {
        binding.editShippingAddress.setText(review.invParsed.shippingAddress.trim());
      }
    }
    if (review.dcParsed != null) {
      if (review.dcParsed.processedImageUri != null) {
        dcProcessedUri = review.dcParsed.processedImageUri;
      }
      if (review.dcParsed.documentNumber != null) {
        binding.editChallanNumber.setText(review.dcParsed.documentNumber);
      }
      if (review.dcParsed.customerCompany != null) {
        dcCompany = review.dcParsed.customerCompany.trim();
        if (textOf(binding.editCustomerCompany).isEmpty()) {
          binding.editCustomerCompany.setText(dcCompany);
        }
      }
      if (review.dcParsed.shippingAddress != null
          && textOf(binding.editShippingAddress).isEmpty()) {
        binding.editShippingAddress.setText(review.dcParsed.shippingAddress.trim());
      }
    }

    reviewForceShowDocFields = true;
    binding.textOcrConfirmedBanner.setText(review.reason);
    binding.textOcrConfirmedBanner.setVisibility(View.VISIBLE);
    scanJobProcessor.removePendingReviewAssignment(review.jobId);
    refreshDocumentFieldsVisibility();
    saveDraft();
    Toast.makeText(
            requireContext(),
            "Loaded photo scan — inspect View Final Scan and enter Doc Ref",
            Toast.LENGTH_LONG)
        .show();
  }

  private void launchManualWarehouseScan(String docType) {
    saveDraft();
    sessionManager.prepareWarehouseOcrScanPrefs();
    sessionManager.setPendingWarehouseOcrResultJson(null);
    sessionManager.setPendingWarehouseScanType(docType);
    NavHostFragment.findNavController(this).navigate(R.id.mobile_navigation);
  }

  private void consumePendingOcrResultIfPresent() {
    if (binding == null) return;
    String json = sessionManager.getPendingWarehouseOcrResultJson();
    if (json == null || json.isEmpty()) return;
    sessionManager.setPendingWarehouseOcrResultJson(null);

    BosOcrDocumentParser.ParsedOcrDocument parsed;
    try {
      parsed = gson.fromJson(json, BosOcrDocumentParser.ParsedOcrDocument.class);
    } catch (RuntimeException ex) {
      return;
    }
    if (parsed == null) return;

    if (BosOcrDocumentParser.DOC_TYPE_DOCKET.equals(parsed.docType)) {
      if (parsed.docketCopyUri != null && !parsed.docketCopyUri.isEmpty()) {
        docketCopyUri = parsed.docketCopyUri;
        updateDocketBadge();
        saveDraft();
        Toast.makeText(requireContext(), R.string.bos_docket_attached, Toast.LENGTH_SHORT).show();
      }
      return;
    }

    if (parsed.derivedSegment != null && !parsed.derivedSegment.isEmpty()) {
      applyDerivedSegment(parsed.derivedSegment);
    }

    boolean isInv = BosOcrDocumentParser.DOC_TYPE_INV.equals(parsed.docType);
    boolean sameTypeRescan = isInv ? (invCompany != null) : (dcCompany != null);

    if (isInv) {
      if (parsed.documentNumber != null) {
        binding.editInvoiceNumber.setText(parsed.documentNumber);
      }
      if (parsed.customerCompany != null && !parsed.customerCompany.trim().isEmpty()) {
        invCompany = parsed.customerCompany.trim();
      }
      if (parsed.processedImageUri != null && !parsed.processedImageUri.isEmpty()) {
        invProcessedUri = parsed.processedImageUri;
      }
    } else {
      if (parsed.documentNumber != null) {
        binding.editChallanNumber.setText(parsed.documentNumber);
      }
      if (parsed.customerCompany != null && !parsed.customerCompany.trim().isEmpty()) {
        dcCompany = parsed.customerCompany.trim();
      }
      if (parsed.processedImageUri != null && !parsed.processedImageUri.isEmpty()) {
        dcProcessedUri = parsed.processedImageUri;
      }
    }

    if (parsed.customerCompany != null
        && !parsed.customerCompany.trim().isEmpty()
        && (textOf(binding.editCustomerCompany).isEmpty() || sameTypeRescan)) {
      binding.editCustomerCompany.setText(parsed.customerCompany.trim());
    }
    if (parsed.shippingAddress != null
        && !parsed.shippingAddress.trim().isEmpty()
        && (textOf(binding.editShippingAddress).isEmpty() || sameTypeRescan)) {
      binding.editShippingAddress.setText(parsed.shippingAddress.trim());
    }

    String pageTag = parsed.pageCount > 1 ? (" • " + parsed.pageCount + "p") : "";
    String docLabel = (isInv ? "Invoice" : "DC") + pageTag;
    String docNum =
        parsed.documentNumber != null && !parsed.documentNumber.isEmpty()
            ? parsed.documentNumber
            : "not detected";
    String segTag =
        parsed.derivedSegment != null && !parsed.derivedSegment.isEmpty()
            ? " • " + parsed.derivedSegment
            : "";
    String comp =
        parsed.customerCompany != null && !parsed.customerCompany.isEmpty()
            ? " • " + parsed.customerCompany
            : "";
    binding.textOcrConfirmedBanner.setText("OCR (" + docLabel + "): " + docNum + segTag + comp);
    binding.textOcrConfirmedBanner.setVisibility(View.VISIBLE);
    refreshDocumentFieldsVisibility();
    saveDraft();
  }

  private void refreshDocumentFieldsVisibility() {
    if (binding == null) return;
    binding.buttonEnterManually.setVisibility(manualEntryAllowed ? View.VISIBLE : View.GONE);
    boolean showAllManual = (manualEntryAllowed && manualEntryExpanded) || reviewForceShowDocFields;
    boolean allowDocRefEdit = manualEntryAllowed || reviewForceShowDocFields;
    boolean hasDc = !textOf(binding.editChallanNumber).isEmpty();
    boolean hasInv = !textOf(binding.editInvoiceNumber).isEmpty();
    boolean hasCompany = !textOf(binding.editCustomerCompany).isEmpty();
    boolean hasAddr = !textOf(binding.editShippingAddress).isEmpty();
    boolean hasAnyDocOrShipping = showAllManual || hasDc || hasInv || hasCompany || hasAddr;

    binding.tilChallanNumber.setVisibility((showAllManual || hasDc) ? View.VISIBLE : View.GONE);
    binding.tilInvoiceNumber.setVisibility((showAllManual || hasInv) ? View.VISIBLE : View.GONE);
    binding.tilCustomerCompany.setVisibility(hasAnyDocOrShipping ? View.VISIBLE : View.GONE);
    binding.tilShippingAddress.setVisibility(hasAnyDocOrShipping ? View.VISIBLE : View.GONE);

    binding.editChallanNumber.setFocusable(allowDocRefEdit);
    binding.editChallanNumber.setFocusableInTouchMode(allowDocRefEdit);
    binding.editInvoiceNumber.setFocusable(allowDocRefEdit);
    binding.editInvoiceNumber.setFocusableInTouchMode(allowDocRefEdit);
    updateProcessedScanButton();
  }

  private void updateProcessedScanButton() {
    if (binding == null) return;
    boolean hasInvUri =
        invProcessedUri != null
            && !invProcessedUri.isEmpty()
            && BosUiUtils.isUriLocallyReadable(requireContext(), invProcessedUri);
    boolean hasDcUri =
        dcProcessedUri != null
            && !dcProcessedUri.isEmpty()
            && BosUiUtils.isUriLocallyReadable(requireContext(), dcProcessedUri);
    binding.buttonViewProcessedScan.setVisibility(
        (hasInvUri || hasDcUri) ? View.VISIBLE : View.GONE);

    boolean hasLoadedScanState =
        hasInvUri
            || hasDcUri
            || reviewForceShowDocFields
            || binding.textOcrConfirmedBanner.getVisibility() == View.VISIBLE
            || !textOf(binding.editChallanNumber).isEmpty()
            || !textOf(binding.editInvoiceNumber).isEmpty()
            || !textOf(binding.editCustomerCompany).isEmpty()
            || !textOf(binding.editShippingAddress).isEmpty();
    binding.buttonDismissLoadedScan.setVisibility(hasLoadedScanState ? View.VISIBLE : View.GONE);
  }

  private void confirmDismissCurrentLoadedScan() {
    if (binding == null) return;
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_dismiss_loaded_scan_title)
        .setMessage(R.string.bos_dismiss_loaded_scan_msg)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_dismiss,
            (d, w) -> {
              String oldInv = invProcessedUri;
              String oldDc = dcProcessedUri;
              clearDocumentFields();
              saveDraft();
              scanJobProcessor.deleteOrphanedProcessedUriIfUnused(oldInv);
              scanJobProcessor.deleteOrphanedProcessedUriIfUnused(oldDc);
              Toast.makeText(
                      requireContext(), R.string.bos_loaded_scan_dismissed, Toast.LENGTH_SHORT)
                  .show();
            })
        .show();
  }

  private void showProcessedScanPreview() {
    boolean hasInv = BosUiUtils.isUriLocallyReadable(requireContext(), invProcessedUri);
    boolean hasDc = BosUiUtils.isUriLocallyReadable(requireContext(), dcProcessedUri);
    if (hasInv && hasDc) {
      String[] items =
          new String[] {
            getString(R.string.bos_view_scanned_inv_action),
            getString(R.string.bos_view_scanned_dc_action)
          };
      new MaterialAlertDialogBuilder(requireContext())
          .setTitle(R.string.bos_view_final_doc_default_title)
          .setItems(
              items,
              (d, which) -> {
                if (which == 0) {
                  BosUiUtils.showProcessedDocumentDialog(
                      requireContext(),
                      invProcessedUri,
                      getString(R.string.bos_view_inv_scan_title));
                } else if (which == 1) {
                  BosUiUtils.showProcessedDocumentDialog(
                      requireContext(), dcProcessedUri, getString(R.string.bos_view_dc_scan_title));
                }
              })
          .setNegativeButton(R.string.bos_cancel, null)
          .show();
    } else if (hasInv) {
      BosUiUtils.showProcessedDocumentDialog(
          requireContext(), invProcessedUri, getString(R.string.bos_view_inv_scan_title));
    } else if (hasDc) {
      BosUiUtils.showProcessedDocumentDialog(
          requireContext(), dcProcessedUri, getString(R.string.bos_view_dc_scan_title));
    } else {
      Toast.makeText(requireContext(), "No processed scan available yet", Toast.LENGTH_SHORT)
          .show();
    }
  }

  private void updateDocketBadge() {
    if (binding == null) return;
    boolean hasDocket = docketCopyUri != null && !docketCopyUri.isEmpty();
    binding.containerDocketStatus.setVisibility(hasDocket ? View.VISIBLE : View.GONE);
  }

  private void applyDerivedSegment(String segmentName) {
    selectedTargetSegment = segmentName;
    if (binding == null || warehouseUser == null) return;
    if ("MUM".equalsIgnoreCase(warehouseUser.segment)) {
      if ("BLR".equalsIgnoreCase(segmentName)) {
        binding.toggleMumBlr.check(R.id.btn_seg_blr);
      } else if ("MUM".equalsIgnoreCase(segmentName)) {
        binding.toggleMumBlr.check(R.id.btn_seg_mum);
      } else {
        binding.textFixedSegment.setVisibility(View.VISIBLE);
        binding.textFixedSegment.setText(segmentName);
      }
    } else if (LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(
        warehouseUser.segment)) {
      int idx = panIndiaSegments.indexOf(segmentName);
      if (idx >= 0) {
        binding.spinnerPanindiaSegment.setSelection(idx);
      }
    } else {
      binding.textFixedSegment.setVisibility(View.VISIBLE);
      binding.textFixedSegment.setText(segmentName);
    }
    updatePrefixHints(storeRepository.getSnapshot());
  }

  private void configureSegmentSelector() {
    String seg = warehouseUser.segment != null ? warehouseUser.segment : "BLR";
    if ("MUM".equalsIgnoreCase(seg)) {
      selectedTargetSegment = "MUM";
      binding.toggleMumBlr.setVisibility(View.VISIBLE);
      binding.toggleMumBlr.check(R.id.btn_seg_mum);
      binding.toggleMumBlr.addOnButtonCheckedListener(
          (group, checkedId, isChecked) -> {
            if (!isChecked) return;
            selectedTargetSegment = (checkedId == R.id.btn_seg_blr) ? "BLR" : "MUM";
            updatePrefixHints(storeRepository.getSnapshot());
          });
    } else if (LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(seg)) {
      binding.spinnerPanindiaSegment.setVisibility(View.VISIBLE);
      binding.spinnerPanindiaSegment.setOnItemSelectedListener(
          new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
              if (position >= 0 && position < panIndiaSegments.size()) {
                selectedTargetSegment = panIndiaSegments.get(position);
                updatePrefixHints(storeRepository.getSnapshot());
              }
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
          });
    } else {
      selectedTargetSegment = seg;
      binding.textFixedSegment.setVisibility(View.VISIBLE);
      binding.textFixedSegment.setText(seg);
    }
  }

  private void refreshPanIndiaSegments(BosStore store) {
    if (!LocalJsonBosStoreRepository.SEGMENT_PAN_INDIA.equalsIgnoreCase(warehouseUser.segment)) {
      return;
    }
    panIndiaSegments.clear();
    for (BosSegment s : store.segments) {
      if (s.hasSeries()) {
        panIndiaSegments.add(s.name);
      }
    }
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, panIndiaSegments);
    binding.spinnerPanindiaSegment.setAdapter(adapter);
    int idx = panIndiaSegments.indexOf(selectedTargetSegment);
    if (idx >= 0) {
      binding.spinnerPanindiaSegment.setSelection(idx);
    } else if (!panIndiaSegments.isEmpty()) {
      selectedTargetSegment = panIndiaSegments.get(0);
    }
  }

  private void configureFulfillmentToggle() {
    binding.radioFulfillment.setOnCheckedChangeListener(
        (group, checkedId) -> {
          boolean isDriver = checkedId == R.id.radio_driver;
          updateFulfillmentModeUi(isDriver);
        });
    updateFulfillmentModeUi(binding.radioDriver.isChecked());
  }

  private void updateFulfillmentModeUi(boolean isDriver) {
    if (binding == null) return;
    binding.containerDriver.setVisibility(isDriver ? View.VISIBLE : View.GONE);
    binding.containerCourier.setVisibility(isDriver ? View.GONE : View.VISIBLE);
    binding.containerReceiverContact.setVisibility(isDriver ? View.VISIBLE : View.GONE);
    binding.textDocSectionLabel.setText(
        isDriver ? R.string.bos_doc_section_label : R.string.bos_courier_doc_section_label);
    refreshSegmentSelectorVisibility();
    if (isDriver) {
      binding.buttonAddToBatch.setVisibility(View.VISIBLE);
      renderStagedBatch();
    } else {
      binding.buttonAddToBatch.setVisibility(View.GONE);
      binding.textStagedHeader.setVisibility(View.GONE);
      binding.recyclerStagedTasks.setVisibility(View.GONE);
      binding.buttonAssign.setText(R.string.bos_assign_courier_button);
    }
  }

  private void refreshSegmentSelectorVisibility() {
    if (binding == null) return;
    boolean isDriver = binding.radioDriver.isChecked();
    binding.containerSegmentSelector.setVisibility(
        (isDriver && showSegmentSelector) ? View.VISIBLE : View.GONE);
  }

  private void updatePrefixHints(BosStore store) {
    if (binding == null) return;
    BosSegment seg = findSegment(store, selectedTargetSegment);
    String chalPrefix = (seg != null && seg.hasSeries()) ? seg.challanPrefix : "BODC";
    String invPrefix = (seg != null && seg.hasSeries()) ? seg.invoicePrefix : "BOSI";
    binding.tilChallanNumber.setHelperText(
        "Prefix: " + chalPrefix + " (e.g. " + chalPrefix + "/00123/26-27)");
    binding.tilInvoiceNumber.setHelperText(
        "Prefix: " + invPrefix + " (e.g. " + invPrefix + "/00123/26-27)");
  }

  private void refreshDriverDropdown() {
    if (binding == null || warehouseUser == null) return;
    availableDrivers.clear();
    availableDrivers.addAll(storeRepository.getDriversForSegment(warehouseUser.segment));

    List<String> labels = new ArrayList<>();
    for (BosUser d : availableDrivers) {
      labels.add(d.name + " (" + d.phone + ")");
    }
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels);
    binding.spinnerDriver.setAdapter(adapter);

    if (restoredDriverPhone != null) {
      for (int i = 0; i < availableDrivers.size(); i++) {
        if (restoredDriverPhone.equals(availableDrivers.get(i).phone)) {
          binding.spinnerDriver.setSelection(i);
          break;
        }
      }
      restoredDriverPhone = null;
    }

    boolean empty = availableDrivers.isEmpty();
    binding.spinnerDriver.setVisibility(empty ? View.GONE : View.VISIBLE);
    binding.textNoDrivers.setVisibility(empty ? View.VISIBLE : View.GONE);
  }

  private void refreshCourierPartnerDropdown(BosStore store) {
    if (binding == null) return;
    availablePartners.clear();
    if (store.courierPartners != null) {
      availablePartners.addAll(store.courierPartners);
    }
    List<String> labels = new ArrayList<>();
    labels.add("Select / Custom Courier Partner");
    for (CourierPartner p : availablePartners) {
      labels.add(p.isTrackingConfigured() ? p.name + " (Tracking Ready)" : p.name);
    }
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(requireContext(), android.R.layout.simple_spinner_dropdown_item, labels);
    binding.spinnerCourierPartner.setAdapter(adapter);

    String targetId = restoredPartnerId != null ? restoredPartnerId : selectedCourierPartnerId;
    if (targetId != null) {
      for (int i = 0; i < availablePartners.size(); i++) {
        if (targetId.equals(availablePartners.get(i).id)) {
          binding.spinnerCourierPartner.setSelection(i + 1);
          break;
        }
      }
      restoredPartnerId = null;
    }
  }

  @Nullable
  private DeliveryTask buildCurrentFormTask(boolean showErrors) {
    if (binding == null || warehouseUser == null) return null;

    binding.tilChallanNumber.setError(null);
    binding.tilInvoiceNumber.setError(null);

    String rawChallan = textOf(binding.editChallanNumber);
    String rawInvoice = textOf(binding.editInvoiceNumber);
    boolean useChallan = !rawChallan.isEmpty();
    boolean useInvoice = !rawInvoice.isEmpty();
    if (!useChallan && !useInvoice) {
      if (showErrors) {
        Toast.makeText(
                requireContext(),
                manualEntryAllowed
                    ? R.string.bos_missing_docs_scan_or_manual
                    : R.string.bos_missing_docs_scan,
                Toast.LENGTH_SHORT)
            .show();
      }
      return null;
    }

    BosStore snapshot = storeRepository.getSnapshot();
    BosValidation.ParsedDocRef invParsed =
        useInvoice ? BosValidation.parseStrictDocRef(rawInvoice, snapshot.segments, "INV") : null;
    if (useInvoice && invParsed == null) {
      if (showErrors) {
        binding.tilInvoiceNumber.setError(getString(R.string.bos_doc_invalid_pattern));
        Toast.makeText(requireContext(), R.string.bos_doc_invalid_pattern, Toast.LENGTH_SHORT)
            .show();
      }
      return null;
    }

    BosValidation.ParsedDocRef chalParsed =
        useChallan ? BosValidation.parseStrictDocRef(rawChallan, snapshot.segments, "DC") : null;
    if (useChallan && chalParsed == null) {
      if (showErrors) {
        binding.tilChallanNumber.setError(getString(R.string.bos_doc_invalid_pattern));
        Toast.makeText(requireContext(), R.string.bos_doc_invalid_pattern, Toast.LENGTH_SHORT)
            .show();
      }
      return null;
    }

    String resolvedSegment =
        invParsed != null
            ? invParsed.segmentName
            : (chalParsed != null
                ? chalParsed.segmentName
                : resolveSegmentFromInputs(snapshot, rawInvoice, rawChallan));
    String resolvedFy =
        invParsed != null
            ? invParsed.financialYear
            : (chalParsed != null ? chalParsed.financialYear : null);

    DeliveryTask task = new DeliveryTask();
    task.targetSegment = resolvedSegment;
    task.warehouseSegment = warehouseUser.segment;
    task.financialYear = resolvedFy;
    task.primaryDocType = useInvoice ? "INV" : "DC";
    task.createdByPhone = warehouseUser.phone;
    task.challanNumber = chalParsed != null ? chalParsed.normalizedRef : null;
    task.invoiceNumber = invParsed != null ? invParsed.normalizedRef : null;
    task.scannedInvImageUri = invProcessedUri;
    task.scannedDcImageUri = dcProcessedUri;

    String company = textOf(binding.editCustomerCompany);
    String address = textOf(binding.editShippingAddress);
    boolean isDriver = binding.radioDriver.isChecked();
    String recName = isDriver ? textOf(binding.editReceiverName) : "";
    String recPhone = isDriver ? textOf(binding.editReceiverPhone) : "";
    task.customerCompany = company.isEmpty() ? null : company;
    task.shippingAddress = address.isEmpty() ? null : address;
    task.receiverName = recName.isEmpty() ? null : recName;
    task.receiverPhone = recPhone.isEmpty() ? null : recPhone;

    if (!applyFulfillmentToTask(task, showErrors)) {
      return null;
    }
    return task;
  }

  private boolean applyFulfillmentToTask(DeliveryTask task, boolean showErrors) {
    if (binding.radioDriver.isChecked()) {
      int pos = binding.spinnerDriver.getSelectedItemPosition();
      if (availableDrivers.isEmpty() || pos < 0 || pos >= availableDrivers.size()) {
        if (showErrors) {
          Toast.makeText(requireContext(), R.string.bos_no_drivers_in_segment, Toast.LENGTH_SHORT)
              .show();
        }
        return false;
      }
      BosUser driver = availableDrivers.get(pos);
      task.fulfillmentType = DeliveryTask.FULFILLMENT_DRIVER;
      task.driverPhone = driver.phone;
      task.driverName = driver.name;
      task.courierPartnerId = null;
      task.courierParty = null;
      task.awbNumber = null;
      task.docketCopyUri = null;
    } else {
      String courierParty = textOf(binding.editCourierParty);
      String awb = textOf(binding.editAwbNumber);
      if (courierParty.isEmpty() || awb.isEmpty()) {
        if (showErrors) {
          Toast.makeText(
                  requireContext(), "Enter courier party and AWB number.", Toast.LENGTH_SHORT)
              .show();
        }
        return false;
      }
      task.fulfillmentType = DeliveryTask.FULFILLMENT_COURIER;
      task.courierPartnerId = selectedCourierPartnerId;
      task.courierParty = courierParty;
      task.awbNumber = awb;
      task.docketCopyUri =
          (docketCopyUri != null && !docketCopyUri.isEmpty()) ? docketCopyUri : null;
      task.driverPhone = null;
      task.driverName = null;
    }
    return true;
  }

  private void checkDuplicatesAndProceed(@NonNull DeliveryTask task, @NonNull Runnable onReady) {
    List<String> existingRefs = new ArrayList<>(storeRepository.getExistingDocRefs());
    for (DeliveryTask staged : stagedTasks) {
      if (staged.invoiceNumber != null && !staged.invoiceNumber.trim().isEmpty()) {
        existingRefs.add(staged.invoiceNumber.trim());
      }
      if (staged.challanNumber != null && !staged.challanNumber.trim().isEmpty()) {
        existingRefs.add(staged.challanNumber.trim());
      }
    }

    String origInv = task.invoiceNumber;
    String origDc = task.challanNumber;
    boolean invCollides =
        origInv != null && BosValidation.hasBaseDocRefCollision(origInv, existingRefs);
    boolean dcCollides =
        origDc != null && BosValidation.hasBaseDocRefCollision(origDc, existingRefs);

    boolean exactInvUsed = invCollides && containsNormalizedRef(existingRefs, origInv);
    boolean exactDcUsed = dcCollides && containsNormalizedRef(existingRefs, origDc);
    boolean needsInvPrompt = invCollides && (exactInvUsed || !origInv.matches(".*_\\d+$"));
    boolean needsDcPrompt = dcCollides && (exactDcUsed || !origDc.matches(".*_\\d+$"));

    if (!needsInvPrompt && !needsDcPrompt) {
      onReady.run();
      return;
    }

    String nextInv =
        needsInvPrompt ? BosValidation.nextAvailableDocRef(origInv, existingRefs) : origInv;
    String nextDc =
        needsDcPrompt ? BosValidation.nextAvailableDocRef(origDc, existingRefs) : origDc;

    StringBuilder existingLabel = new StringBuilder();
    StringBuilder nextLabel = new StringBuilder();
    if (needsInvPrompt) {
      existingLabel.append(origInv);
      nextLabel.append(nextInv);
    }
    if (needsDcPrompt) {
      if (existingLabel.length() > 0) {
        existingLabel.append(" & ");
        nextLabel.append(" & ");
      }
      existingLabel.append(origDc);
      nextLabel.append(nextDc);
    }

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_doc_duplicate_title)
        .setMessage(
            getString(
                R.string.bos_doc_duplicate_msg, existingLabel.toString(), nextLabel.toString()))
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            getString(R.string.bos_doc_use_suffix, nextLabel.toString()),
            (d, w) -> {
              if (needsInvPrompt) {
                task.invoiceNumber = nextInv;
                if (binding != null) binding.editInvoiceNumber.setText(nextInv);
              }
              if (needsDcPrompt) {
                task.challanNumber = nextDc;
                if (binding != null) binding.editChallanNumber.setText(nextDc);
              }
              onReady.run();
            })
        .show();
  }

  private static boolean containsNormalizedRef(List<String> existingRefs, String ref) {
    String clean = BosValidation.trimOrEmpty(ref).toUpperCase(Locale.ROOT);
    for (String r : existingRefs) {
      if (r != null && r.trim().toUpperCase(Locale.ROOT).equals(clean)) {
        return true;
      }
    }
    return false;
  }

  private void addCurrentTaskToBatch() {
    if (!binding.radioDriver.isChecked()) return;
    DeliveryTask task = buildCurrentFormTask(true);
    if (task == null) return;
    CompanyPair pair = new CompanyPair(invCompany, dcCompany);
    checkDuplicatesAndProceed(
        task,
        () ->
            showTaskConfirmationDialog(
                task,
                pair,
                false,
                () -> {
                  stagedTasks.add(task);
                  stagedCompanyPairs.add(pair);
                  clearDocumentFields();
                  renderStagedBatch();
                  saveDraft();
                  Toast.makeText(
                          requireContext(),
                          "Added to batch (" + stagedTasks.size() + " staged)",
                          Toast.LENGTH_SHORT)
                      .show();
                }));
  }

  private void submitBatchOrSingle() {
    boolean isCourier = binding.radioCourier.isChecked();
    if (isCourier) {
      DeliveryTask current = buildCurrentFormTask(true);
      if (current == null) return;
      checkDuplicatesAndProceed(
          current,
          () ->
              showTaskConfirmationDialog(
                  current,
                  new CompanyPair(invCompany, dcCompany),
                  true,
                  () -> performFinalAssignment(Collections.singletonList(current), true)));
      return;
    }

    List<DeliveryTask> toAssign = new ArrayList<>();
    for (int i = 0; i < stagedTasks.size(); i++) {
      DeliveryTask copy = stagedTasks.get(i).copy();
      if (!applyFulfillmentToTask(copy, true)) return;
      toAssign.add(copy);
    }

    boolean formHasDoc =
        !textOf(binding.editChallanNumber).isEmpty()
            || !textOf(binding.editInvoiceNumber).isEmpty();

    if (toAssign.isEmpty() || formHasDoc) {
      DeliveryTask current = buildCurrentFormTask(true);
      if (current == null) return;
      checkDuplicatesAndProceed(
          current,
          () -> {
            toAssign.add(current);
            performFinalAssignment(toAssign, false);
          });
      return;
    }

    performFinalAssignment(toAssign, false);
  }

  private void showTaskConfirmationDialog(
      @NonNull DeliveryTask t,
      @NonNull CompanyPair pair,
      boolean isCourier,
      @NonNull Runnable onConfirm) {
    StringBuilder sb = new StringBuilder();
    if (isCourier) {
      sb.append("Courier: ")
          .append(t.courierParty)
          .append(" (AWB: ")
          .append(t.awbNumber)
          .append(")\n");
      sb.append("Docket Copy: ")
          .append(t.docketCopyUri != null ? "Attached" : "Not scanned")
          .append("\n\n");
    } else {
      sb.append("Driver: ")
          .append(t.driverName != null ? t.driverName : t.driverPhone)
          .append("\n\n");
    }

    List<String> docs = new ArrayList<>();
    if (t.challanNumber != null) docs.add("DC: " + t.challanNumber);
    if (t.invoiceNumber != null) docs.add("INV: " + t.invoiceNumber);
    sb.append(String.join(" | ", docs)).append(" [").append(t.targetSegment).append("]\n");
    sb.append("Company: ")
        .append(t.customerCompany != null ? t.customerCompany : "Not specified")
        .append("\n");
    if (t.shippingAddress != null) {
      sb.append("Address: ").append(t.shippingAddress).append("\n");
    }
    if ((t.receiverName != null && !t.receiverName.isEmpty())
        || (t.receiverPhone != null && !t.receiverPhone.isEmpty())) {
      sb.append("Receiver: ");
      if (t.receiverName != null && !t.receiverName.isEmpty()) {
        sb.append(t.receiverName).append(" ");
      }
      if (t.receiverPhone != null && !t.receiverPhone.isEmpty()) {
        sb.append("(").append(t.receiverPhone).append(")");
      }
      sb.append("\n");
    }

    boolean hasBothDocs = t.challanNumber != null && t.invoiceNumber != null;
    if (hasBothDocs
        && pair.invCompany != null
        && !pair.invCompany.isEmpty()
        && pair.dcCompany != null
        && !pair.dcCompany.isEmpty()) {
      if (BosOcrDocumentParser.companiesRoughlyMatch(pair.invCompany, pair.dcCompany)) {
        sb.append("✓ ").append(getString(R.string.bos_company_match_ok)).append("\n");
      } else {
        sb.append("⚠ ")
            .append(getString(R.string.bos_company_match_warn, pair.invCompany, pair.dcCompany))
            .append("\n");
      }
    }

    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(
            isCourier ? R.string.bos_final_confirm_title : R.string.bos_confirm_add_to_batch_title)
        .setMessage(sb.toString().trim())
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(R.string.bos_confirm, (d, w) -> onConfirm.run())
        .show();
  }

  private void performFinalAssignment(List<DeliveryTask> toAssign, boolean isCourier) {
    for (DeliveryTask task : toAssign) {
      finalizeTaskDocumentFileNames(task);
    }
    storeRepository.assignDeliveryTasksBatch(toAssign);
    clearDocumentFields();
    if (isCourier) {
      binding.editCourierParty.setText("");
      binding.editAwbNumber.setText("");
      docketCopyUri = null;
      updateDocketBadge();
      saveDraft();
    } else {
      stagedTasks.clear();
      stagedCompanyPairs.clear();
      binding.editCourierParty.setText("");
      binding.editAwbNumber.setText("");
      docketCopyUri = null;
      updateDocketBadge();
      sessionManager.setWarehouseBatchDraftJson(null);
      renderStagedBatch();
    }

    String msg =
        toAssign.size() == 1
            ? getString(R.string.bos_assign_success)
            : getString(R.string.bos_assign_batch_success, toAssign.size());
    Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show();
  }

  private void finalizeTaskDocumentFileNames(@NonNull DeliveryTask task) {
    android.content.Context ctx = requireContext();
    if (task.scannedInvImageUri != null && task.invoiceNumber != null) {
      task.scannedInvImageUri =
          BosScanJobProcessor.renameProcessedFileToDocRef(
              ctx, task.scannedInvImageUri, task.invoiceNumber, null);
    }
    if (task.scannedDcImageUri != null && task.challanNumber != null) {
      task.scannedDcImageUri =
          BosScanJobProcessor.renameProcessedFileToDocRef(
              ctx, task.scannedDcImageUri, task.challanNumber, null);
    }
    String primaryRef =
        (task.invoiceNumber != null && !task.invoiceNumber.trim().isEmpty())
            ? task.invoiceNumber
            : task.challanNumber;
    if (task.docketCopyUri != null && primaryRef != null) {
      task.docketCopyUri =
          BosScanJobProcessor.renameProcessedFileToDocRef(
              ctx, task.docketCopyUri, primaryRef, "_docket");
    }
  }

  private void clearDocumentFields() {
    if (binding == null) return;
    binding.editChallanNumber.setText("");
    binding.editInvoiceNumber.setText("");
    binding.editCustomerCompany.setText("");
    binding.editShippingAddress.setText("");
    binding.editReceiverName.setText("");
    binding.editReceiverPhone.setText("");
    binding.tilChallanNumber.setError(null);
    binding.tilInvoiceNumber.setError(null);
    binding.textOcrConfirmedBanner.setVisibility(View.GONE);
    manualEntryExpanded = false;
    reviewForceShowDocFields = false;
    invCompany = null;
    dcCompany = null;
    invProcessedUri = null;
    dcProcessedUri = null;
    refreshDocumentFieldsVisibility();
  }

  private void renderStagedBatch() {
    if (binding == null) return;
    stagedAdapter.submitList(stagedTasks);
    if (binding.radioCourier.isChecked()) {
      binding.textStagedHeader.setVisibility(View.GONE);
      binding.recyclerStagedTasks.setVisibility(View.GONE);
      binding.buttonAssign.setText(R.string.bos_assign_courier_button);
      return;
    }
    boolean hasStaged = !stagedTasks.isEmpty();
    binding.textStagedHeader.setVisibility(hasStaged ? View.VISIBLE : View.GONE);
    binding.recyclerStagedTasks.setVisibility(hasStaged ? View.VISIBLE : View.GONE);
    if (hasStaged) {
      binding.textStagedHeader.setText(
          getString(R.string.bos_staged_batch_header, stagedTasks.size()));
      binding.buttonAssign.setText(getString(R.string.bos_assign_batch_button, stagedTasks.size()));
    } else {
      binding.buttonAssign.setText(R.string.bos_assign_button);
    }
  }

  private String resolveSegmentFromInputs(BosStore store, String rawInvoice, String rawChallan) {
    String fromInv = matchSegmentByPrefix(store, rawInvoice);
    if (fromInv != null) return fromInv;
    String fromChal = matchSegmentByPrefix(store, rawChallan);
    if (fromChal != null) return fromChal;
    return selectedTargetSegment;
  }

  @Nullable
  private static String matchSegmentByPrefix(BosStore store, String docRef) {
    if (docRef == null || docRef.trim().length() < 4) return null;
    String prefix = docRef.trim().substring(0, 4).toUpperCase(Locale.ROOT);
    for (BosSegment s : store.segments) {
      if (!s.hasSeries()) continue;
      if (prefix.equalsIgnoreCase(s.invoicePrefix) || prefix.equalsIgnoreCase(s.challanPrefix)) {
        return s.name;
      }
    }
    return null;
  }

  private void saveDraft() {
    if (binding == null) return;
    BatchDraft draft = new BatchDraft();
    draft.courierMode = binding.radioCourier.isChecked();
    draft.manualEntryExpanded = manualEntryExpanded;
    int pos = binding.spinnerDriver.getSelectedItemPosition();
    if (pos >= 0 && pos < availableDrivers.size()) {
      draft.driverPhone = availableDrivers.get(pos).phone;
    }
    draft.courierPartnerId = selectedCourierPartnerId;
    draft.courierParty = textOf(binding.editCourierParty);
    draft.awbNumber = textOf(binding.editAwbNumber);
    draft.docketCopyUri = docketCopyUri;
    draft.invProcessedUri = invProcessedUri;
    draft.dcProcessedUri = dcProcessedUri;
    draft.targetSegment = selectedTargetSegment;
    draft.challanNumber = textOf(binding.editChallanNumber);
    draft.invoiceNumber = textOf(binding.editInvoiceNumber);
    draft.customerCompany = textOf(binding.editCustomerCompany);
    draft.shippingAddress = textOf(binding.editShippingAddress);
    draft.receiverName = textOf(binding.editReceiverName);
    draft.receiverPhone = textOf(binding.editReceiverPhone);
    draft.invCompany = invCompany;
    draft.dcCompany = dcCompany;
    draft.stagedTasks.addAll(stagedTasks);
    draft.stagedCompanyPairs.addAll(stagedCompanyPairs);
    sessionManager.setWarehouseBatchDraftJson(gson.toJson(draft));
  }

  private void restoreDraftIfPresent() {
    if (binding == null) return;
    String json = sessionManager.getWarehouseBatchDraftJson();
    if (json == null || json.isEmpty()) {
      renderStagedBatch();
      updateDocketBadge();
      refreshDocumentFieldsVisibility();
      return;
    }
    try {
      BatchDraft draft = gson.fromJson(json, BatchDraft.class);
      if (draft == null) return;
      if (draft.courierMode) {
        binding.radioCourier.setChecked(true);
      } else {
        binding.radioDriver.setChecked(true);
      }
      manualEntryExpanded = draft.manualEntryExpanded;
      restoredDriverPhone = draft.driverPhone;
      restoredPartnerId = draft.courierPartnerId;
      selectedCourierPartnerId = draft.courierPartnerId;
      if (draft.courierParty != null) binding.editCourierParty.setText(draft.courierParty);
      if (draft.awbNumber != null) binding.editAwbNumber.setText(draft.awbNumber);
      docketCopyUri = draft.docketCopyUri;
      invProcessedUri = draft.invProcessedUri;
      dcProcessedUri = draft.dcProcessedUri;
      updateDocketBadge();
      if (draft.targetSegment != null && !draft.targetSegment.isEmpty()) {
        applyDerivedSegment(draft.targetSegment);
      }
      if (draft.challanNumber != null) binding.editChallanNumber.setText(draft.challanNumber);
      if (draft.invoiceNumber != null) binding.editInvoiceNumber.setText(draft.invoiceNumber);
      if (draft.customerCompany != null) binding.editCustomerCompany.setText(draft.customerCompany);
      if (draft.shippingAddress != null) binding.editShippingAddress.setText(draft.shippingAddress);
      if (draft.receiverName != null) binding.editReceiverName.setText(draft.receiverName);
      if (draft.receiverPhone != null) binding.editReceiverPhone.setText(draft.receiverPhone);
      invCompany = draft.invCompany;
      dcCompany = draft.dcCompany;
      stagedTasks.clear();
      if (draft.stagedTasks != null) stagedTasks.addAll(draft.stagedTasks);
      stagedCompanyPairs.clear();
      if (draft.stagedCompanyPairs != null) stagedCompanyPairs.addAll(draft.stagedCompanyPairs);
      updateFulfillmentModeUi(binding.radioDriver.isChecked());
      refreshDocumentFieldsVisibility();
    } catch (RuntimeException ignored) {
      updateFulfillmentModeUi(binding.radioDriver.isChecked());
      refreshDocumentFieldsVisibility();
    }
  }

  private static String textOf(
      @Nullable com.google.android.material.textfield.TextInputEditText edit) {
    if (edit == null || edit.getText() == null) return "";
    return BosValidation.trimOrEmpty(edit.getText().toString());
  }

  @Nullable
  private static BosSegment findSegment(BosStore store, String segName) {
    for (BosSegment s : store.segments) {
      if (s.name.equalsIgnoreCase(segName)) return s;
    }
    return null;
  }

  @Override
  public void onPause() {
    super.onPause();
    saveDraft();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
