/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.login;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.sync.SyncedBosStoreRepository;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.databinding.DialogChangePasscodeBinding;
import de.schliweb.makeacopy.databinding.FragmentBosLoginBinding;
import javax.inject.Inject;

/**
 * Fullscreen BOS / BrilliantOffice login fragment. Validates 10-digit phone ID + 4-digit passcode,
 * enforces mandatory passcode change away from 0000 before entry, and auto-routes remembered
 * logins.
 */
@AndroidEntryPoint
public class BosLoginFragment extends Fragment {

  @Inject BosStoreRepository storeRepository;
  @Inject AckSessionManager sessionManager;

  private FragmentBosLoginBinding binding;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
    binding = FragmentBosLoginBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, null, view, null);

    binding.buttonLogin.setOnClickListener(v -> attemptLogin());

    String rememberedPhone = sessionManager.getLoggedInPhone();
    if (rememberedPhone != null) {
      BosUser existing = storeRepository.findUserByPhone(rememberedPhone);
      if (existing != null) {
        if (!LocalJsonBosStoreRepository.DEFAULT_RESET_PASSCODE.equals(existing.passcode)) {
          if (storeRepository instanceof SyncedBosStoreRepository synced) {
            synced.syncNowAsync(outcome -> {});
          }
          BosNavigator.navigateToRoleHome(this, existing);
          return;
        }
        binding.editPhone.setText(existing.phone);
        showMandatoryPasscodeChangeDialog(existing);
        return;
      }
      sessionManager.clearSession();
    }
  }

  private void attemptLogin() {
    if (binding == null) return;
    binding.textLoginError.setVisibility(View.GONE);
    binding.tilPhone.setError(null);
    binding.tilPasscode.setError(null);

    String phone =
        BosValidation.trimOrEmpty(
            binding.editPhone.getText() != null ? binding.editPhone.getText().toString() : null);
    String passcode =
        BosValidation.trimOrEmpty(
            binding.editPasscode.getText() != null
                ? binding.editPasscode.getText().toString()
                : null);

    if (!BosValidation.isValidPhone(phone)) {
      binding.tilPhone.setError(getString(R.string.bos_login_invalid_phone));
      return;
    }
    if (!BosValidation.isValidPasscode(passcode)) {
      binding.tilPasscode.setError(getString(R.string.bos_login_invalid_passcode));
      return;
    }

    if (storeRepository instanceof SyncedBosStoreRepository synced) {
      binding.buttonLogin.setEnabled(false);
      synced.authenticateAsync(
          phone,
          passcode,
          outcome -> {
            if (!isAdded()) return;
            requireActivity()
                .runOnUiThread(
                    () -> {
                      if (binding == null) return;
                      binding.buttonLogin.setEnabled(true);
                      handleAuthResult(outcome.user);
                    });
          });
      return;
    }

    BosUser authenticated = storeRepository.authenticate(phone, passcode);
    handleAuthResult(authenticated);
  }

  private void handleAuthResult(@Nullable BosUser authenticated) {
    if (binding == null) return;
    if (authenticated == null) {
      binding.textLoginError.setText(R.string.bos_login_failed);
      binding.textLoginError.setVisibility(View.VISIBLE);
      return;
    }

    if (LocalJsonBosStoreRepository.DEFAULT_RESET_PASSCODE.equals(authenticated.passcode)) {
      showMandatoryPasscodeChangeDialog(authenticated);
      return;
    }

    sessionManager.setLoggedInPhone(authenticated.phone);
    BosNavigator.navigateToRoleHome(this, authenticated);
  }

  private void showMandatoryPasscodeChangeDialog(@NonNull BosUser user) {
    DialogChangePasscodeBinding dialogBinding =
        DialogChangePasscodeBinding.inflate(LayoutInflater.from(requireContext()));

    AlertDialog dialog =
        new MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.bos_change_passcode_title)
            .setView(dialogBinding.getRoot())
            .setCancelable(false)
            .setNegativeButton(
                R.string.bos_cancel,
                (d, w) -> {
                  sessionManager.clearSession();
                  if (binding != null) {
                    binding.editPasscode.setText("");
                  }
                })
            .setPositiveButton(R.string.bos_change_passcode_save, null)
            .create();

    dialog.setOnShowListener(
        d ->
            dialog
                .getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(
                    v -> {
                      dialogBinding.tilNewPasscode.setError(null);
                      dialogBinding.tilConfirmPasscode.setError(null);

                      String newPass =
                          BosValidation.trimOrEmpty(
                              dialogBinding.editNewPasscode.getText() != null
                                  ? dialogBinding.editNewPasscode.getText().toString()
                                  : null);
                      String confirmPass =
                          BosValidation.trimOrEmpty(
                              dialogBinding.editConfirmPasscode.getText() != null
                                  ? dialogBinding.editConfirmPasscode.getText().toString()
                                  : null);

                      if (!BosValidation.isValidPasscode(newPass)) {
                        dialogBinding.tilNewPasscode.setError(
                            getString(R.string.bos_login_invalid_passcode));
                        return;
                      }
                      if (!BosValidation.isCustomPasscode(newPass)) {
                        dialogBinding.tilNewPasscode.setError(
                            getString(R.string.bos_change_passcode_cannot_be_default));
                        return;
                      }
                      if (!newPass.equals(confirmPass)) {
                        dialogBinding.tilConfirmPasscode.setError(
                            getString(R.string.bos_change_passcode_mismatch));
                        return;
                      }

                      BosUser updated = user.copy();
                      updated.passcode = newPass;
                      storeRepository.upsertUser(updated, updated.phone);
                      sessionManager.setLoggedInPhone(updated.phone);
                      if (binding != null) {
                        binding.editPasscode.setText("");
                      }
                      dialog.dismiss();
                      Toast.makeText(
                              requireContext(),
                              R.string.bos_change_passcode_saved,
                              Toast.LENGTH_SHORT)
                          .show();
                      BosNavigator.navigateToRoleHome(this, updated);
                    }));

    dialog.show();
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
