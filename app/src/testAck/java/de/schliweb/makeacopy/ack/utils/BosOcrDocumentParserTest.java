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
import static org.junit.Assert.assertNotNull;

import android.graphics.RectF;
import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import de.schliweb.makeacopy.utils.ocr.RecognizedWord;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class BosOcrDocumentParserTest {

  private final List<BosSegment> segments =
      LocalJsonBosStoreRepository.createDefaultSeedStore().segments;

  @Test
  public void parsesInvoiceReferenceSegmentAndShippingDetailsFromText() {
    String ocr =
        "TAX INVOICE\n"
            + "Invoice No: BOSI / 00123 / 26-27\n"
            + "Shipping Details\n"
            + "Acme Manufacturing Pvt Ltd\n"
            + "Plot 42, Peenya Industrial Area\n"
            + "Bengaluru 560058\n"
            + "Description HSN Qty Rate Amount\n";

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parse(ocr, null, segments, BosOcrDocumentParser.DOC_TYPE_INV);

    assertEquals(BosOcrDocumentParser.DOC_TYPE_INV, parsed.docType);
    assertEquals("BOSI/00123/26-27", parsed.documentNumber);
    assertEquals("BOSI", parsed.matchedPrefix);
    assertEquals("BLR", parsed.derivedSegment);
    assertEquals("Acme Manufacturing Pvt Ltd", parsed.customerCompany);
    assertEquals("Plot 42, Peenya Industrial Area, Bengaluru 560058", parsed.shippingAddress);
  }

  @Test
  public void parsesPuneChallanWithOcrDigitLookalikeCorrection() {
    String ocr =
        "DELIVERY CHALLAN\n"
            + "Challan Ref: PUDC/00456/26-27\n"
            + "Shipping Details:\n"
            + "Sahyadri Traders LLP\n"
            + "Hinjewadi Phase 2, Pune 411057\n"
            + "GSTIN: 27ABCDE1234F1Z5\n";

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parse(ocr, null, segments, BosOcrDocumentParser.DOC_TYPE_DC);

    assertEquals(BosOcrDocumentParser.DOC_TYPE_DC, parsed.docType);
    assertEquals("PUDC/00456/26-27", parsed.documentNumber);
    assertEquals("PUN", parsed.derivedSegment);
    assertEquals("Sahyadri Traders LLP", parsed.customerCompany);
    assertEquals("Hinjewadi Phase 2, Pune 411057", parsed.shippingAddress);

    // Also test O->0 OCR lookalike on B0SI/00999/26-27
    BosOcrDocumentParser.ParsedOcrDocument noisy =
        BosOcrDocumentParser.parse(
            "Doc: B0SI/00999/26-27", null, segments, BosOcrDocumentParser.DOC_TYPE_INV);
    assertEquals("BOSI/00999/26-27", noisy.documentNumber);
    assertEquals("BLR", noisy.derivedSegment);
  }

  @Test
  public void parsesTwoColumnShippingDetailsUsingWordBoundingBoxes() {
    List<RecognizedWord> words =
        Arrays.asList(
            word("Billing", 0.05f, 0.20f, 0.15f, 0.22f),
            word("Details", 0.16f, 0.20f, 0.25f, 0.22f),
            word("Shipping", 0.55f, 0.20f, 0.65f, 0.22f),
            word("Details", 0.66f, 0.20f, 0.76f, 0.22f),
            word("BillCo", 0.05f, 0.24f, 0.18f, 0.26f),
            word("Ltd", 0.19f, 0.24f, 0.25f, 0.26f),
            word("ShipTarget", 0.55f, 0.24f, 0.72f, 0.26f),
            word("Industries", 0.73f, 0.24f, 0.88f, 0.26f),
            word("10", 0.05f, 0.28f, 0.08f, 0.30f),
            word("Old", 0.09f, 0.28f, 0.14f, 0.30f),
            word("Rd", 0.15f, 0.28f, 0.19f, 0.30f),
            word("88", 0.55f, 0.28f, 0.59f, 0.30f),
            word("MIDC", 0.60f, 0.28f, 0.68f, 0.30f),
            word("Pune", 0.69f, 0.28f, 0.78f, 0.30f));

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parse(
            "Invoice PUSI/00012/26-27", words, segments, BosOcrDocumentParser.DOC_TYPE_INV);

    assertNotNull(parsed);
    assertEquals("PUSI/00012/26-27", parsed.documentNumber);
    assertEquals("PUN", parsed.derivedSegment);
    assertEquals("ShipTarget Industries", parsed.customerCompany);
    assertEquals("88 MIDC Pune", parsed.shippingAddress);
  }

  private static RecognizedWord word(String text, float l, float t, float r, float b) {
    return new RecognizedWord(text, new RectF(l, t, r, b), 95f);
  }
}
