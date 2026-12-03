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

import de.schliweb.makeacopy.ack.data.BosSegment;
import de.schliweb.makeacopy.ack.data.LocalJsonBosStoreRepository;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class BosShippingStrokeAnalyzerTest {

  private final List<BosSegment> segments =
      LocalJsonBosStoreRepository.createDefaultSeedStore().segments;

  @Test
  public void separatesSameHeightBoldCompanyFromNormalAddressUsingBitmapStrokes() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();

    // Same 28px box height across anchor, bold company, and normal address
    page.drawLineWithBoxes(boxes, "Shipping Details", 500, 300, 28, 3, false);
    page.drawLineWithBoxes(boxes, "Apex Robotics Pvt Ltd", 500, 345, 28, 5, false);
    page.drawLineWithBoxes(boxes, "Plot 18, Whitefield", 500, 390, 28, 2, false);
    page.drawLineWithBoxes(boxes, "Bengaluru 560066", 500, 435, 28, 2, false);
    page.drawLineWithBoxes(boxes, "SlNo Description Qty", 80, 620, 28, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parseWithBoxes(
            "BOSI/00512/26-27",
            boxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV,
            page.width,
            page.height,
            page.sampler());

    assertEquals("BOSI/00512/26-27", parsed.documentNumber);
    assertEquals("Apex Robotics Pvt Ltd", parsed.customerCompany);
    assertEquals("Plot 18, Whitefield, Bengaluru 560066", parsed.shippingAddress);
  }

  @Test
  public void groupsWrappedTwoLineBoldCompanyBeforeNormalAddress() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();

    page.drawLineWithBoxes(boxes, "Shipping Details", 100, 250, 28, 2, false);
    page.drawLineWithBoxes(boxes, "Deccan Precision Engineering", 100, 300, 28, 5, false);
    page.drawLineWithBoxes(boxes, "Solutions Private Limited", 100, 342, 28, 5, false);
    page.drawLineWithBoxes(boxes, "Survey 44, Peenya Stage II", 100, 386, 28, 2, false);
    page.drawLineWithBoxes(boxes, "Bengaluru 560058", 100, 428, 28, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument parsed =
        BosOcrDocumentParser.parseWithBoxes(
            "BODC/00881/26-27",
            boxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_DC,
            page.width,
            page.height,
            page.sampler());

    assertEquals("Deccan Precision Engineering Solutions Private Limited", parsed.customerCompany);
    assertEquals("Survey 44, Peenya Stage II, Bengaluru 560058", parsed.shippingAddress);
  }

  @Test
  public void suppressesHorizontalUnderlineAndTableBordersWithoutFalseBold() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();

    page.drawLineWithBoxes(boxes, "Shipping Details", 480, 280, 28, 4, true);
    page.drawLineWithBoxes(boxes, "Orion Traders LLP", 480, 330, 28, 5, false);
    // Horizontal table divider right along the bottom edge of Address line 1
    page.drawLineWithBoxes(boxes, "12 MG Road", 480, 376, 28, 2, true);
    page.drawLineWithBoxes(boxes, "Pune 411001", 480, 422, 28, 2, false);

    List<BosOcrDocumentParser.WordBox> unitBoxes =
        BosOcrDocumentParser.normalizeToUnitSpace(boxes, page.width, page.height);
    BosShippingStrokeAnalyzer.ShippingBlock block =
        BosShippingStrokeAnalyzer.locateShippingBlock(unitBoxes);
    BosShippingStrokeAnalyzer.ShippingAnalysisResult analysis =
        BosShippingStrokeAnalyzer.analyzeAndClassify(block, page.sampler());

    assertTrue(analysis.usedBitmapBoldness);
    assertEquals("Orion Traders LLP", analysis.companyName);
    assertEquals("12 MG Road, Pune 411001", analysis.shippingAddress);
    assertTrue(analysis.analyzedLines.get(1).metrics.suppressedBorderRows >= 1);
  }

  @Test
  public void fallsBackCleanlyWhenAllLinesHaveUniformStrokeWeight() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();

    page.drawLineWithBoxes(boxes, "Shipping Details", 120, 300, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Standard Line Co", 120, 345, 26, 2, false);
    page.drawLineWithBoxes(boxes, "88 Industrial Estate", 120, 385, 26, 2, false);

    List<BosOcrDocumentParser.WordBox> unitBoxes =
        BosOcrDocumentParser.normalizeToUnitSpace(boxes, page.width, page.height);
    BosShippingStrokeAnalyzer.ShippingBlock block =
        BosShippingStrokeAnalyzer.locateShippingBlock(unitBoxes);
    BosShippingStrokeAnalyzer.ShippingAnalysisResult analysis =
        BosShippingStrokeAnalyzer.analyzeAndClassify(block, page.sampler());

    assertFalse(analysis.usedBitmapBoldness);
    assertEquals("Standard Line Co", analysis.companyName);
    assertEquals("88 Industrial Estate", analysis.shippingAddress);
  }

  @Test
  public void stopsSpatialAddressAtSixDigitPincodeOrGstin() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> pinBoxes = new ArrayList<>();
    page.drawLineWithBoxes(pinBoxes, "Shipping Details", 120, 200, 26, 2, false);
    page.drawLineWithBoxes(pinBoxes, "Nova Industrial Co", 120, 240, 26, 5, false);
    page.drawLineWithBoxes(pinBoxes, "Sector 5, Koramangala", 120, 280, 26, 2, false);
    page.drawLineWithBoxes(pinBoxes, "Bengaluru 560034 Phone 99999", 120, 320, 26, 2, false);
    page.drawLineWithBoxes(pinBoxes, "Extra Footer Line", 120, 360, 26, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument pinRes =
        BosOcrDocumentParser.parseWithBoxes(
            "",
            pinBoxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV,
            page.width,
            page.height,
            page.sampler());
    assertEquals("Nova Industrial Co", pinRes.customerCompany);
    assertEquals("Sector 5, Koramangala, Bengaluru 560034", pinRes.shippingAddress);

    SyntheticPage gstPage = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> gstBoxes = new ArrayList<>();
    gstPage.drawLineWithBoxes(gstBoxes, "Shipping Details", 120, 200, 26, 2, false);
    gstPage.drawLineWithBoxes(gstBoxes, "Nova Industrial Co", 120, 240, 26, 5, false);
    gstPage.drawLineWithBoxes(gstBoxes, "Chakan MIDC Phase II", 120, 280, 26, 2, false);
    gstPage.drawLineWithBoxes(gstBoxes, "GSTIN 27ABCDE1234F1Z5", 120, 320, 26, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument gstRes =
        BosOcrDocumentParser.parseWithBoxes(
            "",
            gstBoxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_DC,
            gstPage.width,
            gstPage.height,
            gstPage.sampler());
    assertEquals("Nova Industrial Co", gstRes.customerCompany);
    assertEquals("Chakan MIDC Phase II", gstRes.shippingAddress);
  }

  @Test
  public void handlesCompanyWithTableWordAndStringBasedStopWhenNoPincode() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();
    // Shaded light-gray header region around the bold company line
    page.fillRect(90, 235, 650, 275, 195);
    page.drawLineWithBoxes(boxes, "Shipping Details", 120, 195, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Total Packaging Systems", 120, 240, 26, 4, false);
    page.drawLineWithBoxes(boxes, "Plot 9, Bommasandra Phase I", 120, 282, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Ph: 080-99887766", 120, 322, 26, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument res =
        BosOcrDocumentParser.parseWithBoxes(
            "BOSI/00912/26-27",
            boxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV,
            page.width,
            page.height,
            page.sampler());
    assertEquals("Total Packaging Systems", res.customerCompany);
    assertEquals("Plot 9, Bommasandra Phase I", res.shippingAddress);
  }

  @Test
  public void routesPunctuatedAnchorHeadingThroughBitmapStrokeAnalyzer() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();
    page.drawLineWithBoxes(boxes, "Shipping: Details", 120, 200, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Kaveri Components Ltd", 120, 245, 26, 5, false);
    page.drawLineWithBoxes(boxes, "No 42, Peenya Industrial Area", 120, 286, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Bengaluru 560058", 120, 326, 26, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument res =
        BosOcrDocumentParser.parseWithBoxes(
            "BOSI/00950/26-27",
            boxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV,
            page.width,
            page.height,
            page.sampler());
    assertEquals("Kaveri Components Ltd", res.customerCompany);
    assertEquals("No 42, Peenya Industrial Area, Bengaluru 560058", res.shippingAddress);
  }

  @Test
  public void ignoresCompanyNameAndSecondaryLabelsMuchAboveShippingDetails() {
    SyntheticPage page = new SyntheticPage(1000, 1400);
    List<BosOcrDocumentParser.WordBox> boxes = new ArrayList<>();
    // Seller header and an earlier Consignee label much above "Shipping Details"
    page.drawLineWithBoxes(boxes, "APEX SELLER MANUFACTURING CORP", 100, 70, 32, 6, false);
    page.drawLineWithBoxes(boxes, "Consignee:", 100, 140, 24, 3, false);
    page.drawLineWithBoxes(boxes, "Wrong Header Co", 100, 175, 26, 4, false);
    // Actual Shipping Details region lower down
    page.drawLineWithBoxes(boxes, "Shipping Details", 120, 420, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Target Buyer Industries Ltd", 120, 465, 28, 5, false);
    page.drawLineWithBoxes(boxes, "Plot 19, Hosur Road", 120, 505, 26, 2, false);
    page.drawLineWithBoxes(boxes, "Bengaluru 560100", 120, 545, 26, 2, false);

    BosOcrDocumentParser.ParsedOcrDocument res =
        BosOcrDocumentParser.parseWithBoxes(
            "BOSI/00975/26-27",
            boxes,
            segments,
            BosOcrDocumentParser.DOC_TYPE_INV,
            page.width,
            page.height,
            page.sampler());
    assertEquals("Target Buyer Industries Ltd", res.customerCompany);
    assertEquals("Plot 19, Hosur Road, Bengaluru 560100", res.shippingAddress);
  }

  /**
   * Minimal grayscale document rasterizer generating synthetic printed stems, crossbars, loops,
   * paper shadows, and optional underline borders inside OCR word bounds.
   */
  private static final class SyntheticPage {
    final int width;
    final int height;
    final byte[] pixels;

    SyntheticPage(int width, int height) {
      this.width = width;
      this.height = height;
      this.pixels = new byte[width * height];
      for (int y = 0; y < height; y++) {
        int shade = 232 - ((y * 22) / height);
        Arrays.fill(pixels, y * width, (y + 1) * width, (byte) shade);
      }
    }

    BosShippingStrokeAnalyzer.LineRoiSampler sampler() {
      return (uL, uT, uR, uB) -> {
        int x0 = Math.max(0, (int) Math.floor(uL * width));
        int y0 = Math.max(0, (int) Math.floor(uT * height));
        int x1 = Math.min(width, (int) Math.ceil(uR * width));
        int y1 = Math.min(height, (int) Math.ceil(uB * height));
        int rw = x1 - x0;
        int rh = y1 - y0;
        if (rw <= 0 || rh <= 0) return null;
        byte[] out = new byte[rw * rh];
        for (int r = 0; r < rh; r++) {
          System.arraycopy(pixels, (y0 + r) * width + x0, out, r * rw, rw);
        }
        return new BosShippingStrokeAnalyzer.GrayRoi(rw, rh, out);
      };
    }

    void drawLineWithBoxes(
        List<BosOcrDocumentParser.WordBox> boxes,
        String line,
        int startX,
        int topY,
        int boxH,
        int strokeW,
        boolean horizontalBorder) {
      String[] words = line.split(" ");
      int cursorX = startX;
      for (String w : words) {
        int wordW = Math.max(24, w.length() * 14);
        drawGlyphSequence(cursorX + 2, topY + 2, wordW - 4, boxH - 4, w.length(), strokeW);
        boxes.add(new BosOcrDocumentParser.WordBox(w, cursorX, topY, cursorX + wordW, topY + boxH));
        cursorX += wordW + 10;
      }
      if (horizontalBorder) {
        fillRect(startX - 10, topY + boxH - 2, cursorX + 10, topY + boxH, 30);
      }
    }

    private void drawGlyphSequence(
        int x, int y, int totalW, int glyphH, int charCount, int strokeW) {
      int step = Math.max(10, totalW / Math.max(1, charCount));
      for (int c = 0; c < charCount; c++) {
        int gx = x + c * step;
        int gw = Math.max(6, step - 4);
        if (gx + gw >= width) break;
        // Draw crisp blocky H/E/O-like glyph strokes of exact stroke thickness `strokeW`
        fillRect(gx, y, gx + strokeW, y + glyphH, 28);
        fillRect(gx + gw - strokeW, y, gx + gw, y + glyphH, 28);
        if (c % 2 == 0) {
          fillRect(gx, y + (glyphH - strokeW) / 2, gx + gw, y + (glyphH + strokeW) / 2, 28);
        } else {
          fillRect(gx, y, gx + gw, y + strokeW, 28);
          fillRect(gx, y + glyphH - strokeW, gx + gw, y + glyphH, 28);
        }
      }
    }

    private void fillRect(int x0, int y0, int x1, int y1, int luma) {
      int lx0 = Math.max(0, x0);
      int ly0 = Math.max(0, y0);
      int lx1 = Math.min(width, x1);
      int ly1 = Math.min(height, y1);
      for (int py = ly0; py < ly1; py++) {
        for (int px = lx0; px < lx1; px++) {
          pixels[py * width + px] = (byte) luma;
        }
      }
    }
  }
}
