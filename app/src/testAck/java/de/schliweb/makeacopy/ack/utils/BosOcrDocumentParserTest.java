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
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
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

    BosOcrDocumentParser.ParsedOcrDocument noisy =
        BosOcrDocumentParser.parse(
            "Doc: B0SI/00999/26-27", null, segments, BosOcrDocumentParser.DOC_TYPE_INV);
    assertEquals("BOSI/00999/26-27", noisy.documentNumber);
    assertEquals("BLR", noisy.derivedSegment);

    BosOcrDocumentParser.ParsedOcrDocument boslNoisy =
        BosOcrDocumentParser.parse(
            "  Invoice No:\u00A0  BOSL / 00888 / 26 - 27 _ 1   \u200B",
            null,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV);
    assertEquals("BOSI/00888/26-27_1", boslNoisy.documentNumber);
    assertEquals("BLR", boslNoisy.derivedSegment);
    assertEquals("BOSI", boslNoisy.matchedPrefix);
  }

  @Test
  public void parsesTwoColumnShippingDetailsUsingWordBoxes() {
    List<BosOcrDocumentParser.WordBox> boxes =
        Arrays.asList(
            box("Billing", 0.05f, 0.20f, 0.15f, 0.22f),
            box("Details", 0.16f, 0.20f, 0.25f, 0.22f),
            box("Shipping", 0.55f, 0.20f, 0.65f, 0.22f),
            box("Details", 0.66f, 0.20f, 0.76f, 0.22f),
            box("BillCo", 0.05f, 0.24f, 0.18f, 0.26f),
            box("Ltd", 0.19f, 0.24f, 0.25f, 0.26f),
            box("ShipTarget", 0.55f, 0.24f, 0.72f, 0.26f),
            box("Industries", 0.73f, 0.24f, 0.88f, 0.26f),
            box("10", 0.05f, 0.28f, 0.08f, 0.30f),
            box("Old", 0.09f, 0.28f, 0.14f, 0.30f),
            box("Rd", 0.15f, 0.28f, 0.19f, 0.30f),
            box("88", 0.55f, 0.28f, 0.59f, 0.30f),
            box("MIDC", 0.60f, 0.28f, 0.68f, 0.30f),
            box("Pune", 0.69f, 0.28f, 0.78f, 0.30f));

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parseWithBoxes(
            "Invoice PUSI/00012/26-27", boxes, segments, BosOcrDocumentParser.DOC_TYPE_INV);

    assertNotNull(parsed);
    assertEquals("PUSI/00012/26-27", parsed.documentNumber);
    assertEquals("PUN", parsed.derivedSegment);
    assertEquals("ShipTarget Industries", parsed.customerCompany);
    assertEquals("88 MIDC Pune", parsed.shippingAddress);
  }

  @Test
  public void parsesPixelSpaceBoxesWithAlignedShippingHeaderAndIgnoresDistantLeftText() {
    // Simulates PaddleResultBuilder 2000x2800 pixel-space boxes with Billing/noise on left
    // and Shipping Details at X=1070 with company starting within shallow 3% scan margin (X=1040).
    // A stray middle word at X=850 (11% left of Shipping Details) must NOT distort company name.
    List<BosOcrDocumentParser.WordBox> boxes =
        Arrays.asList(
            box("Billing", 120f, 600f, 340f, 650f),
            box("Details", 360f, 600f, 540f, 650f),
            box("Shipping", 1070f, 600f, 1310f, 650f),
            box("Details", 1330f, 600f, 1550f, 650f),
            box("Biller", 120f, 700f, 320f, 750f),
            box("Pvt", 340f, 700f, 460f, 750f),
            box("Ltd", 480f, 700f, 600f, 750f),
            box("NoiseMid", 850f, 700f, 990f, 750f),
            box("Zenith", 1040f, 700f, 1280f, 750f),
            box("Logistics", 1300f, 700f, 1620f, 750f),
            box("India", 1640f, 700f, 1820f, 750f),
            box("1st", 120f, 780f, 220f, 830f),
            box("Cross", 240f, 780f, 420f, 830f),
            box("Plot", 1040f, 780f, 1180f, 830f),
            box("77,", 1200f, 780f, 1300f, 830f),
            box("Electronic", 1320f, 780f, 1650f, 830f),
            box("City", 1670f, 780f, 1810f, 830f),
            box("Bengaluru", 1040f, 850f, 1380f, 900f),
            box("560100", 1400f, 850f, 1640f, 900f));

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parseWithBoxes(
            "DC: BODC/00321/26-27", boxes, segments, BosOcrDocumentParser.DOC_TYPE_DC, 2000, 2800);

    assertEquals("BODC/00321/26-27", parsed.documentNumber);
    assertEquals("BLR", parsed.derivedSegment);
    assertEquals("Zenith Logistics India", parsed.customerCompany);
    assertEquals("Plot 77, Electronic City, Bengaluru 560100", parsed.shippingAddress);
  }

  @Test
  public void companiesRoughlyMatchAndDocketReturnsCleanResult() {
    assertTrue(
        BosOcrDocumentParser.companiesRoughlyMatch(
            "Acme Manufacturing Pvt. Ltd.", "ACME MANUFACTURING PRIVATE LIMITED"));
    assertTrue(
        BosOcrDocumentParser.companiesRoughlyMatch("Sahyadri Traders", "Sahyadri Traders LLP"));
    assertFalse(BosOcrDocumentParser.companiesRoughlyMatch("Zenith Logistics", "Horizon Foods"));

    BosOcrDocumentParser.ParsedOcrDocument docket =
        BosOcrDocumentParser.parse(
            "BLUEDART AWB 123456789", null, segments, BosOcrDocumentParser.DOC_TYPE_DOCKET);
    assertEquals(BosOcrDocumentParser.DOC_TYPE_DOCKET, docket.docType);
    assertNull(docket.documentNumber);
  }

  @Test
  public void stopsAddressAtBigVerticalGapAndDoesNotClipLongLeftCompanyName() {
    List<BosOcrDocumentParser.WordBox> boxes =
        Arrays.asList(
            box("Shipping", 50f, 300f, 180f, 340f),
            box("Details", 190f, 300f, 300f, 340f),
            box("Brilliant", 50f, 360f, 190f, 395f),
            box("Office", 200f, 360f, 310f, 395f),
            box("Solutions", 320f, 360f, 520f, 395f),
            box("Private", 530f, 360f, 670f, 395f),
            box("Limited", 680f, 360f, 840f, 395f),
            box("42,", 50f, 415f, 100f, 450f),
            box("MG", 110f, 415f, 170f, 450f),
            box("Road", 180f, 415f, 270f, 450f),
            box("Bengaluru", 50f, 470f, 230f, 505f),
            box("560001", 240f, 470f, 360f, 505f),
            // Big vertical gap (> 1.75x line height) followed by table row that must be ignored
            box("Item", 50f, 620f, 140f, 655f),
            box("Name", 150f, 620f, 250f, 655f));

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parseWithBoxes(
            "BOSI/00777/26-27", boxes, segments, BosOcrDocumentParser.DOC_TYPE_INV);

    assertEquals("BOSI/00777/26-27", parsed.documentNumber);
    assertEquals("BLR", parsed.derivedSegment);
    assertEquals("Brilliant Office Solutions Private Limited", parsed.customerCompany);
    assertEquals("42, MG Road, Bengaluru 560001", parsed.shippingAddress);
  }

  @Test
  public void stopsShippingAddressAtSixDigitPincodeAndFallsBackToGstin() {
    String withPincode =
        "Shipping Details\n"
            + "Apex Robotics Pvt Ltd\n"
            + "Plot 18, Whitefield Road\n"
            + "Bengaluru 560066 Ph: 080-22223333\n"
            + "Contact Person: Kiran\n"
            + "GSTIN: 29AABCA1234D1Z5\n";
    BosOcrDocumentParser.ParsedOcrDocument pinParsed =
        BosOcrDocumentParser.parse(withPincode, null, segments, BosOcrDocumentParser.DOC_TYPE_INV);
    assertEquals("Apex Robotics Pvt Ltd", pinParsed.customerCompany);
    assertEquals("Plot 18, Whitefield Road, Bengaluru 560066", pinParsed.shippingAddress);

    String noPincodeWithGstin =
        "Shipping Details\n"
            + "Sahyadri Traders LLP\n"
            + "Hinjewadi Phase 2\n"
            + "Pune, Maharashtra\n"
            + "GSTIN: 27ABCDE1234F1Z5\n"
            + "Phone: 9876543210\n";
    BosOcrDocumentParser.ParsedOcrDocument gstParsed =
        BosOcrDocumentParser.parse(
            noPincodeWithGstin, null, segments, BosOcrDocumentParser.DOC_TYPE_DC);
    assertEquals("Sahyadri Traders LLP", gstParsed.customerCompany);
    assertEquals("Hinjewadi Phase 2, Pune, Maharashtra", gstParsed.shippingAddress);
  }

  @Test
  public void mergesMultiPageOcrInPageOrder() {
    BosOcrDocumentParser.ParsedOcrDocument p1 =
        BosOcrDocumentParser.parse(
            "TAX INVOICE\nInvoice No: BOSI/00777/26-27\nItem 1\n",
            null,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV);
    BosOcrDocumentParser.ParsedOcrDocument p2 =
        BosOcrDocumentParser.parse(
            "Shipping Details\n"
                + "Orbit Logistics Ltd\n"
                + "Electronic City Phase 1\n"
                + "Bengaluru 560100\n"
                + "Total Rs 12000",
            null,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV);

    BosOcrDocumentParser.ParsedOcrDocument merged =
        BosOcrDocumentParser.mergeMultiPageResults(
            Arrays.asList(p1, p2), BosOcrDocumentParser.DOC_TYPE_INV);
    assertEquals(2, merged.pageCount);
    assertEquals("BOSI/00777/26-27", merged.documentNumber);
    assertEquals("BLR", merged.derivedSegment);
    assertEquals("Orbit Logistics Ltd", merged.customerCompany);
    assertEquals("Electronic City Phase 1, Bengaluru 560100", merged.shippingAddress);
    assertNotNull(merged.rawText);
    assertTrue(merged.rawText.indexOf("--- Page 1 ---") < merged.rawText.indexOf("--- Page 2 ---"));
  }

  private static BosOcrDocumentParser.WordBox box(String text, float l, float t, float r, float b) {
    return new BosOcrDocumentParser.WordBox(text, l, t, r, b);
  }
}
