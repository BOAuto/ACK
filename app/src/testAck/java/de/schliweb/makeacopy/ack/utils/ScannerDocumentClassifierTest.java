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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class ScannerDocumentClassifierTest {

  private final List<BosSegment> segments =
      LocalJsonBosStoreRepository.createDefaultSeedStore().segments;

  @Test
  public void singleAndMultiPageExactMatchRoutesToRootWithPrefixAndSuffix() {
    ScannerDocumentClassifier.ClassificationResult single =
        ScannerDocumentClassifier.classify(
            Collections.singletonList(" BOSL/00123/26-27 "), segments, "INV", 1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_MATCHED, single.category);
    assertEquals("", single.subdir);
    assertEquals("BOSI_00123_26-27", single.fileBaseName);
    assertEquals("BOSI/00123/26-27", single.chosenDocRef);
    assertEquals("BLR", single.derivedSegment);
    assertFalse(single.usedFirstPageRule);
    assertTrue(single.mismatchedPages.isEmpty());

    ScannerDocumentClassifier.ClassificationResult multi =
        ScannerDocumentClassifier.classify(
            Arrays.asList("MUDC/00456/26-27", " mudc / 00456 / 26-27 "),
            segments,
            "DC",
            1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_MATCHED, multi.category);
    assertEquals("", multi.subdir);
    assertEquals("MUDC_00456_26-27", multi.fileBaseName);
    assertEquals("MUM", multi.derivedSegment);
  }

  @Test
  public void allEmptyDocRefsRouteToUnidentifiedSubdirectory() {
    ScannerDocumentClassifier.ClassificationResult res =
        ScannerDocumentClassifier.classify(
            Arrays.asList(null, "  ", "XXXX/12345/26-27"), segments, "INV", 1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_UNIDENTIFIED, res.category);
    assertEquals(ScannerDocumentClassifier.SUBDIR_UNIDENTIFIED, res.subdir);
    assertTrue(res.fileBaseName.startsWith("unidentified_INV_P3_"));
    assertNull(res.chosenDocRef);
  }

  @Test
  public void twoPageMismatchUsesFirstPageWithF2AndMismatchPrefix() {
    ScannerDocumentClassifier.ClassificationResult mismatch =
        ScannerDocumentClassifier.classify(
            Arrays.asList("BOSI/00123/26-27", "BOSI/00999/26-27"),
            segments,
            "INV",
            1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_CROSS_CHECK, mismatch.category);
    assertEquals(ScannerDocumentClassifier.SUBDIR_CROSS_CHECK, mismatch.subdir);
    assertTrue(mismatch.usedFirstPageRule);
    assertEquals("BOSI/00123/26-27", mismatch.chosenDocRef);
    assertEquals(Collections.singletonList(2), mismatch.mismatchedPages);
    assertEquals("F2_M1_2_BOSI_00123_26-27", mismatch.fileBaseName);

    ScannerDocumentClassifier.ClassificationResult blankSecond =
        ScannerDocumentClassifier.classify(
            Arrays.asList("BODC/00222/26-27", null), segments, "DC", 1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_CROSS_CHECK, blankSecond.category);
    assertTrue(blankSecond.usedFirstPageRule);
    assertEquals("F2_M1_2_BODC_00222_26-27", blankSecond.fileBaseName);
  }

  @Test
  public void moreThanTwoPagesUsesMajorityWinnerOrFirstPageOnTie() {
    // 3 pages: Page 1 wrong, Page 2 & 3 match MUSI/00777/26-27 -> Majority winner without F prefix
    ScannerDocumentClassifier.ClassificationResult majorityWins =
        ScannerDocumentClassifier.classify(
            Arrays.asList("MUSI/00111/26-27", "MUSI/00777/26-27", "MUSI/00777/26-27"),
            segments,
            "INV",
            1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_CROSS_CHECK, majorityWins.category);
    assertFalse(majorityWins.usedFirstPageRule);
    assertEquals("MUSI/00777/26-27", majorityWins.chosenDocRef);
    assertEquals(Collections.singletonList(1), majorityWins.mismatchedPages);
    assertEquals("M1_1_MUSI_00777_26-27", majorityWins.fileBaseName);

    // 4 pages: Equalized 2-vs-2 tie -> falls back to Page 1 with F4_M2_2-4_ prefix
    ScannerDocumentClassifier.ClassificationResult tieBreaksToFirst =
        ScannerDocumentClassifier.classify(
            Arrays.asList(
                "BOSI/00123/26-27", "MUSI/00999/26-27", "BOSI/00123/26-27", "MUSI/00999/26-27"),
            segments,
            "INV",
            1_700_000_000_000L);
    assertEquals(ScannerDocumentClassifier.CATEGORY_CROSS_CHECK, tieBreaksToFirst.category);
    assertTrue(tieBreaksToFirst.usedFirstPageRule);
    assertEquals("BOSI/00123/26-27", tieBreaksToFirst.chosenDocRef);
    assertEquals(Arrays.asList(2, 4), tieBreaksToFirst.mismatchedPages);
    assertEquals("F4_M2_2-4_BOSI_00123_26-27", tieBreaksToFirst.fileBaseName);
  }

  @Test
  public void workerThreadCountScalesSafelyWithCoresAndMemory() {
    assertEquals(1, ScannerDocumentClassifier.computeWorkerThreadCount(8, 128L * 1024 * 1024));
    assertEquals(1, ScannerDocumentClassifier.computeWorkerThreadCount(2, 512L * 1024 * 1024));
    assertEquals(3, ScannerDocumentClassifier.computeWorkerThreadCount(6, 512L * 1024 * 1024));
    assertEquals(4, ScannerDocumentClassifier.computeWorkerThreadCount(12, 1024L * 1024 * 1024));
  }
}
