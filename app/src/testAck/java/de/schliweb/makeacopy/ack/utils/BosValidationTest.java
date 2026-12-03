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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BosValidationTest {

  @Test
  public void validAndInvalidPhones() {
    assertTrue(BosValidation.isValidPhone("9876543210"));
    assertTrue(BosValidation.isValidPhone(" 9999999999 "));
    assertFalse(BosValidation.isValidPhone("123456789"));
    assertFalse(BosValidation.isValidPhone("12345678901"));
    assertFalse(BosValidation.isValidPhone("98765abc10"));
    assertFalse(BosValidation.isValidPhone(null));
  }

  @Test
  public void validAndInvalidPasscodes() {
    assertTrue(BosValidation.isValidPasscode("0000"));
    assertTrue(BosValidation.isValidPasscode("1234"));
    assertFalse(BosValidation.isValidPasscode("123"));
    assertFalse(BosValidation.isValidPasscode("12345"));
    assertFalse(BosValidation.isValidPasscode("ab12"));
    assertFalse(BosValidation.isValidPasscode(null));

    assertFalse(BosValidation.isCustomPasscode("0000"));
    assertFalse(BosValidation.isCustomPasscode(" 0000 "));
    assertFalse(BosValidation.isCustomPasscode("123"));
    assertTrue(BosValidation.isCustomPasscode("4321"));
  }

  @Test
  public void validAndNormalizedPrefixes() {
    assertTrue(BosValidation.isValidFourLetterPrefix("blri"));
    assertTrue(BosValidation.isValidFourLetterPrefix("MUMD"));
    assertFalse(BosValidation.isValidFourLetterPrefix("BLR"));
    assertFalse(BosValidation.isValidFourLetterPrefix("BLR1"));
    assertFalse(BosValidation.isValidFourLetterPrefix("BLRII"));
    assertEquals("BLRI", BosValidation.normalizePrefix(" blri "));
  }
}
