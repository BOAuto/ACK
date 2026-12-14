/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.common;

import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.navigation.NavController;
import androidx.navigation.NavOptions;
import androidx.navigation.fragment.NavHostFragment;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosUser;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.ack.settings.AckSessionManager;

/** Central navigation helper for routing authenticated BOS users by role and handling logout. */
public final class BosNavigator {

  private BosNavigator() {}

  @IdRes
  public static int destinationForRole(@NonNull String role) {
    if (LocalJsonBosStoreRepository.ROLE_SUPER_USER.equalsIgnoreCase(role)) {
      return R.id.ack_superuser;
    }
    if (LocalJsonBosStoreRepository.ROLE_WAREHOUSE.equalsIgnoreCase(role)) {
      return R.id.ack_warehouse;
    }
    if (LocalJsonBosStoreRepository.ROLE_DRIVER.equalsIgnoreCase(role)) {
      return R.id.ack_driver;
    }
    if (LocalJsonBosStoreRepository.ROLE_COURIER.equalsIgnoreCase(role)) {
      return R.id.ack_courier;
    }
    if (LocalJsonBosStoreRepository.ROLE_INVOICE.equalsIgnoreCase(role)) {
      return R.id.ack_invoice;
    }
    if (LocalJsonBosStoreRepository.ROLE_VERIFY.equalsIgnoreCase(role)) {
      return R.id.ack_verify;
    }
    if (LocalJsonBosStoreRepository.ROLE_ORDER.equalsIgnoreCase(role)) {
      return R.id.ack_order;
    }
    if (LocalJsonBosStoreRepository.ROLE_SCANNER.equalsIgnoreCase(role)) {
      return R.id.ack_scanner;
    }
    return R.id.ack_role_placeholder;
  }

  public static void navigateToRoleHome(@NonNull Fragment fromFragment, @NonNull BosUser user) {
    NavController navController = NavHostFragment.findNavController(fromFragment);
    int targetId = destinationForRole(user.role != null ? user.role : "");
    NavOptions options = new NavOptions.Builder().setPopUpTo(R.id.ack_login, true).build();
    navController.navigate(targetId, null, options);
  }

  public static void logout(
      @NonNull Fragment fromFragment, @NonNull AckSessionManager sessionManager) {
    sessionManager.clearSession();
    NavController navController = NavHostFragment.findNavController(fromFragment);
    NavOptions options = new NavOptions.Builder().setPopUpTo(R.id.ack_navigation, true).build();
    navController.navigate(R.id.ack_login, null, options);
  }
}
