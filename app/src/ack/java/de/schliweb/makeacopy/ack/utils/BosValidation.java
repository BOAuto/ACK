/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.utils;

import androidx.annotation.Nullable;
import java.util.Locale;
import java.util.regex.Pattern;

/** Input validation helpers for BOS users, segments, roles, and delivery assignments. */
public final class BosValidation {

  private static final Pattern PHONE_PATTERN = Pattern.compile("^\\d{10}$");
  private static final Pattern PASSCODE_PATTERN = Pattern.compile("^\\d{4}$");
  private static final Pattern PREFIX_PATTERN = Pattern.compile("^[A-Za-z]{4}$");

  private BosValidation() {}

  public static String trimOrEmpty(@Nullable String value) {
    return value == null ? "" : value.trim();
  }

  public static boolean isValidPhone(@Nullable String phone) {
    return phone != null && PHONE_PATTERN.matcher(phone.trim()).matches();
  }

  public static boolean isValidPasscode(@Nullable String passcode) {
    return passcode != null && PASSCODE_PATTERN.matcher(passcode.trim()).matches();
  }

  public static boolean isCustomPasscode(@Nullable String passcode) {
    return isValidPasscode(passcode) && !"0000".equals(passcode.trim());
  }

  public static boolean isValidFourLetterPrefix(@Nullable String prefix) {
    return prefix != null && PREFIX_PATTERN.matcher(prefix.trim()).matches();
  }

  public static String normalizePrefix(@Nullable String prefix) {
    return trimOrEmpty(prefix).toUpperCase(Locale.ROOT);
  }
}
