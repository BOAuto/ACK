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
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;
import de.schliweb.makeacopy.ack.ui.common.BosNavigator;
import de.schliweb.makeacopy.ack.utils.BosValidation;
import de.schliweb.makeacopy.databinding.FragmentBosLoginBinding;
import javax.inject.Inject;

/**
 * Fullscreen BOS / BrilliantOffice login fragment. Validates 10-digit phone ID + 4-digit passcode
 * and auto-routes remembered logins on subsequent launches.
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
    binding = FragmentBosLoginBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);

    String rememberedPhone = sessionManager.getLoggedInPhone();
    if (rememberedPhone != null) {
      BosUser existing = storeRepository.findUserByPhone(rememberedPhone);
      if (existing != null) {
        BosNavigator.navigateToRoleHome(this, existing);
        return;
      }
      sessionManager.clearSession();
    }

    binding.buttonLogin.setOnClickListener(v -> attemptLogin());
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

    BosUser authenticated = storeRepository.authenticate(phone, passcode);
    if (authenticated == null) {
      binding.textLoginError.setText(R.string.bos_login_failed);
      binding.textLoginError.setVisibility(View.VISIBLE);
      return;
    }

    sessionManager.setLoggedInPhone(authenticated.phone);
    BosNavigator.navigateToRoleHome(this, authenticated);
  }

  @Override
  public void onDestroyView() {
    super.onDestroyView();
    binding = null;
  }
}
