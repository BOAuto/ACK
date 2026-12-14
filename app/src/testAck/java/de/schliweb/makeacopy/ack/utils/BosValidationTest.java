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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.makeacopy.ack.data.BosSegment;
import java.util.Arrays;
import java.util.List;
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

  @Test
  public void strictDocRefParsingAndDuplicateSuffixing() {
    List<BosSegment> segments =
        Arrays.asList(
            new BosSegment("BLR", "BOSI", "BODC"),
            new BosSegment("MUM", "MUSI", "MUDC"),
            new BosSegment("PanIndia", "", ""));

    BosValidation.ParsedDocRef inv =
        BosValidation.parseStrictDocRef(" bosi/00123/25-26 ", segments, "INV");
    assertNotNull(inv);
    assertEquals("BOSI/00123/25-26", inv.normalizedRef);
    assertEquals("BOSI/00123/25-26", inv.baseRef);
    assertEquals("25-26", inv.financialYear);
    assertEquals("BLR", inv.segmentName);
    assertEquals("INV", inv.docType);
    assertEquals(0, inv.suffixIndex);

    BosValidation.ParsedDocRef ocrConfused =
        BosValidation.parseStrictDocRef("B051/00456/26-27_2", segments, "INV");
    assertNotNull(ocrConfused);
    assertEquals("BOSI/00456/26-27_2", ocrConfused.normalizedRef);
    assertEquals("BOSI/00456/26-27", ocrConfused.baseRef);
    assertEquals(2, ocrConfused.suffixIndex);

    BosValidation.ParsedDocRef boslConfused =
        BosValidation.parseStrictDocRef("\u00A0 BOSL / 00888 / 26 - 27 \u200B", segments, "INV");
    assertNotNull(boslConfused);
    assertEquals("BOSI/00888/26-27", boslConfused.normalizedRef);
    assertEquals("BLR", boslConfused.segmentName);
    assertEquals(
        "BOSI_00888_26-27", BosValidation.toSafeFileBaseName("  BOSI/00888/26-27  ", "doc"));

    // Wrong doc type or unregistered prefix or wrong digit count must fail
    assertNull(BosValidation.parseStrictDocRef("BOSI/00123/25-26", segments, "DC"));
    assertNull(BosValidation.parseStrictDocRef("XXXX/00123/25-26", segments, null));
    assertNull(BosValidation.parseStrictDocRef("BOSI/1234/25-26", segments, null));
    assertNull(BosValidation.parseStrictDocRef("BOSI/00123/2025", segments, null));

    assertEquals("25-26", BosValidation.extractFinancialYear("MUDC/09876/25-26_3"));
    assertEquals("MUDC/09876/25-26", BosValidation.stripDuplicateSuffix("mudc/09876/25-26_3"));

    List<String> existing =
        Arrays.asList("BOSI/00123/25-26", "BOSI/00123/25-26_1", "MUDC/00001/25-26");
    assertTrue(BosValidation.hasBaseDocRefCollision("BOSI/00123/25-26", existing));
    assertFalse(BosValidation.hasBaseDocRefCollision("BOSI/00999/25-26", existing));
    assertEquals(
        "BOSI/00123/25-26_2", BosValidation.nextAvailableDocRef("BOSI/00123/25-26", existing));
    assertEquals(
        "BOSI/00999/25-26", BosValidation.nextAvailableDocRef("BOSI/00999/25-26", existing));
  }
}
