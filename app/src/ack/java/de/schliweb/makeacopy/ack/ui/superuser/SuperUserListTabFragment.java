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

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosRole;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.BosStore;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.databinding.FragmentSuperuserListTabBinding;
import java.util.ArrayList;
import java.util.List;
import javax.inject.Inject;

/**
 * Tab child fragment inside {@link SuperUserFragment} managing Users, Segments, Roles, or Courier
 * Partners.
 */
@AndroidEntryPoint
public class SuperUserListTabFragment extends Fragment implements SuperUserAdminAdapter.Listener {

  public static final int TAB_USERS = 0;
  public static final int TAB_SEGMENTS = 1;
  public static final int TAB_ROLES = 2;
  public static final int TAB_PARTNERS = 3;

  private static final String ARG_TAB_TYPE = "tab_type";

  @Inject BosStoreRepository storeRepository;

  private FragmentSuperuserListTabBinding binding;
  private SuperUserAdminAdapter adapter;
  private int tabType;

  public static SuperUserListTabFragment newInstance(int tabType) {
    SuperUserListTabFragment f = new SuperUserListTabFragment();
    Bundle args = new Bundle();
    args.putInt(ARG_TAB_TYPE, tabType);
    f.setArguments(args);
    return f;
  }

  @Override
  public void onCreate(@Nullable Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    tabType = getArguments() != null ? getArguments().getInt(ARG_TAB_TYPE, TAB_USERS) : TAB_USERS;
  }

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentSuperuserListTabBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    adapter = new SuperUserAdminAdapter(this);
    binding.recyclerItems.setLayoutManager(new LinearLayoutManager(requireContext()));
    binding.recyclerItems.setAdapter(adapter);

    storeRepository.observeStore().observe(getViewLifecycleOwner(), this::renderStore);
  }

  private void renderStore(@Nullable BosStore store) {
    if (binding == null || store == null) return;
    List<SuperUserAdminAdapter.RowItem> rows = new ArrayList<>();
    if (tabType == TAB_USERS) {
      for (BosUser u : store.users) {
        rows.add(
            new SuperUserAdminAdapter.RowItem(
                u.phone,
                u.name + " (" + u.role + ")",
                "ID: " + u.phone + " • Segment: " + u.segment));
      }
    } else if (tabType == TAB_SEGMENTS) {
      for (BosSegment s : store.segments) {
        String sub =
            s.hasSeries()
                ? ("Invoice: " + s.invoicePrefix + " • Challan: " + s.challanPrefix)
                : "Access to all segments (no own series)";
        rows.add(new SuperUserAdminAdapter.RowItem(s.name, s.name, sub));
      }
    } else if (tabType == TAB_ROLES) {
      for (BosRole r : store.roles) {
        rows.add(new SuperUserAdminAdapter.RowItem(r.name, r.name, "Role"));
      }
    } else {
      if (store.courierPartners != null) {
        for (CourierPartner p : store.courierPartners) {
          String sub =
              p.isTrackingConfigured()
                  ? ("Tracking URL configured • "
                      + (p.inputTagDescription != null ? p.inputTagDescription : p.inputSelector))
                  : "Tracking URL pending (configure in Courier role)";
          rows.add(new SuperUserAdminAdapter.RowItem(p.id, p.name, sub));
        }
      }
    }
    adapter.submitList(rows);
    binding.textEmpty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
  }

  public void openCreateDialog() {
    if (!isAdded()) return;
    if (tabType == TAB_USERS) {
      showUserDialog(null);
    } else if (tabType == TAB_SEGMENTS) {
      showSegmentDialog(null);
    } else if (tabType == TAB_ROLES) {
      showRoleDialog(null);
    } else {
      BosUiUtils.showCourierPartnerNameDialog(requireContext(), storeRepository, null, null);
    }
  }

  @Override
  public void onEdit(@NonNull String key) {
    BosStore snapshot = storeRepository.getSnapshot();
    if (tabType == TAB_USERS) {
      for (BosUser u : snapshot.users) {
        if (key.equals(u.phone)) {
          showUserDialog(u);
          return;
        }
      }
    } else if (tabType == TAB_SEGMENTS) {
      for (BosSegment s : snapshot.segments) {
        if (key.equals(s.name)) {
          showSegmentDialog(s);
          return;
        }
      }
    } else if (tabType == TAB_ROLES) {
      for (BosRole r : snapshot.roles) {
        if (key.equals(r.name)) {
          showRoleDialog(r);
          return;
        }
      }
    } else if (snapshot.courierPartners != null) {
      for (CourierPartner p : snapshot.courierPartners) {
        if (key.equals(p.id)) {
          BosUiUtils.showCourierPartnerNameDialog(requireContext(), storeRepository, p, null);
          return;
        }
      }
    }
  }

  @Override
  public void onDelete(@NonNull String key) {
    new MaterialAlertDialogBuilder(requireContext())
        .setTitle(R.string.bos_delete)
        .setMessage("Delete selected item?")
        .setCancelable(false)
        .setNegativeButton(R.string.bos_cancel, null)
        .setPositiveButton(
            R.string.bos_delete,
            (d, w) -> {
              try {
                if (tabType == TAB_USERS) {
                  storeRepository.deleteUser(key);
                } else if (tabType == TAB_SEGMENTS) {
                  storeRepository.deleteSegment(key);
                } else if (tabType == TAB_ROLES) {
                  storeRepository.deleteRole(key);
                } else {
                  storeRepository.deleteCourierPartner(key);
                }
              } catch (RuntimeException ex) {
                Toast.makeText(requireContext(), ex.getMessage(), Toast.LENGTH_SHORT).show();
              }
            })
        .show();
  }

  private void showUserDialog(@Nullable BosUser existing) {
    View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_bos_user, null);
    TextInputEditText editName = dialogView.findViewById(R.id.edit_user_name);
    TextInputEditText editPhone = dialogView.findViewById(R.id.edit_user_phone);
    TextInputEditText editPasscode = dialogView.findViewById(R.id.edit_user_passcode);
    Spinner spinnerSeg = dialogView.findViewById(R.id.spinner_user_segment);
    Spinner spinnerRole = dialogView.findViewById(R.id.spinner_user_role);

    BosStore snapshot = storeRepository.getSnapshot();
    List<String> segNames = new ArrayList<>();
    for (BosSegment s : snapshot.segments) segNames.add(s.name);
    List<String> roleNames = new ArrayList<>();
    for (BosRole r : snapshot.roles) roleNames.add(r.name);

    spinnerSeg.setAdapter(
        new ArrayAdapter<>(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, segNames));
    spinnerRole.setAdapter(
        new ArrayAdapter<>(
            requireContext(), android.R.layout.simple_spinner_dropdown_item, roleNames));

    if (existing != null) {
      editName.setText(existing.name);
      editPhone.setText(existing.phone);
      editPasscode.setText(existing.passcode);
      int segIdx = segNames.indexOf(existing.segment);
      if (segIdx >= 0) spinnerSeg.setSelection(segIdx);
      int roleIdx = roleNames.indexOf(existing.role);
      if (roleIdx >= 0) spinnerRole.setSelection(roleIdx);
    } else {
      editPasscode.setText(LocalJsonBosStoreRepository.DEFAULT_RESET_PASSCODE);
    }

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(requireContext())
            .setTitle(existing == null ? R.string.bos_add_user : R.string.bos_edit_user)
            .setView(dialogView)
            .setCancelable(false)
            .setNegativeButton(R.string.bos_cancel, null)
            .setPositiveButton(R.string.bos_save, null)
            .create();
    dialog.setCanceledOnTouchOutside(false);
    dialog.show();
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              try {
                String name = getText(editName);
                String phone = getText(editPhone);
                String passcode = getText(editPasscode);
                String seg =
                    spinnerSeg.getSelectedItem() != null
                        ? spinnerSeg.getSelectedItem().toString()
                        : "";
                String role =
                    spinnerRole.getSelectedItem() != null
                        ? spinnerRole.getSelectedItem().toString()
                        : "";
                storeRepository.upsertUser(
                    new BosUser(phone, name, seg, role, passcode),
                    existing != null ? existing.phone : null);
                dialog.dismiss();
              } catch (RuntimeException ex) {
                Toast.makeText(requireContext(), ex.getMessage(), Toast.LENGTH_SHORT).show();
              }
            });
  }

  private void showSegmentDialog(@Nullable BosSegment existing) {
    View dialogView =
        LayoutInflater.from(requireContext()).inflate(R.layout.dialog_bos_segment, null);
    TextInputEditText editName = dialogView.findViewById(R.id.edit_segment_name);
    TextInputEditText editInv = dialogView.findViewById(R.id.edit_invoice_prefix);
    TextInputEditText editChal = dialogView.findViewById(R.id.edit_challan_prefix);

    if (existing != null) {
      editName.setText(existing.name);
      editInv.setText(existing.invoicePrefix);
      editChal.setText(existing.challanPrefix);
    }

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(requireContext())
            .setTitle(existing == null ? R.string.bos_add_segment : R.string.bos_edit_segment)
            .setView(dialogView)
            .setCancelable(false)
            .setNegativeButton(R.string.bos_cancel, null)
            .setPositiveButton(R.string.bos_save, null)
            .create();
    dialog.setCanceledOnTouchOutside(false);
    dialog.show();
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              try {
                storeRepository.upsertSegment(
                    new BosSegment(getText(editName), getText(editInv), getText(editChal)),
                    existing != null ? existing.name : null);
                dialog.dismiss();
              } catch (RuntimeException ex) {
                Toast.makeText(requireContext(), ex.getMessage(), Toast.LENGTH_SHORT).show();
              }
            });
  }

  private void showRoleDialog(@Nullable BosRole existing) {
    View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_bos_role, null);
    TextInputEditText editName = dialogView.findViewById(R.id.edit_role_name);
    if (existing != null) {
      editName.setText(existing.name);
    }

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(requireContext())
            .setTitle(existing == null ? R.string.bos_add_role : R.string.bos_edit_role)
            .setView(dialogView)
            .setCancelable(false)
            .setNegativeButton(R.string.bos_cancel, null)
            .setPositiveButton(R.string.bos_save, null)
            .create();
    dialog.setCanceledOnTouchOutside(false);
    dialog.show();
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              try {
                storeRepository.upsertRole(
                    new BosRole(getText(editName)), existing != null ? existing.name : null);
                dialog.dismiss();
              } catch (RuntimeException ex) {
                Toast.makeText(requireContext(), ex.getMessage(), Toast.LENGTH_SHORT).show();
              }
            });
  }

  private static String getText(TextInputEditText edit) {
    return BosValidation.trimOrEmpty(edit.getText() != null ? edit.getText().toString() : null);
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
