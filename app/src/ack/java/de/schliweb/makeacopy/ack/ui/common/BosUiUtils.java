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

import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Shared UI helpers ensuring BOS edge-to-edge screens never overlap system status or nav bars. */
public final class BosUiUtils {

  private BosUiUtils() {}

  /**
   * Applies top system bar padding to {@code topBar} (when present) and bottom system-bar / IME
   * clearance to {@code bottomPaddingTarget} (and optional bottom margin clearance to {@code
   * bottomMarginTarget}, e.g., a floating action button).
   */
  public static void applySystemBarInsets(
      @NonNull View root,
      @Nullable View topBar,
      @Nullable View bottomPaddingTarget,
      @Nullable View bottomMarginTarget) {
    final int topPadLeft = topBar != null ? topBar.getPaddingLeft() : 0;
    final int topPadTop = topBar != null ? topBar.getPaddingTop() : 0;
    final int topPadRight = topBar != null ? topBar.getPaddingRight() : 0;
    final int topPadBottom = topBar != null ? topBar.getPaddingBottom() : 0;

    final int botPadLeft = bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingLeft() : 0;
    final int botPadTop = bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingTop() : 0;
    final int botPadRight = bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingRight() : 0;
    final int botPadBottom =
        bottomPaddingTarget != null ? bottomPaddingTarget.getPaddingBottom() : 0;

    final int baseBottomMargin;
    if (bottomMarginTarget != null
        && bottomMarginTarget.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
      baseBottomMargin =
          ((ViewGroup.MarginLayoutParams) bottomMarginTarget.getLayoutParams()).bottomMargin;
    } else {
      baseBottomMargin = 0;
    }

    ViewCompat.setOnApplyWindowInsetsListener(
        root,
        (v, insets) -> {
          Insets sys =
              insets.getInsets(
                  WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
          if (topBar != null) {
            topBar.setPadding(topPadLeft, topPadTop + sys.top, topPadRight, topPadBottom);
          }
          if (bottomPaddingTarget != null) {
            bottomPaddingTarget.setPadding(
                botPadLeft, botPadTop, botPadRight, botPadBottom + sys.bottom);
          }
          if (bottomMarginTarget != null
              && bottomMarginTarget.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp =
                (ViewGroup.MarginLayoutParams) bottomMarginTarget.getLayoutParams();
            lp.bottomMargin = baseBottomMargin + sys.bottom;
            bottomMarginTarget.setLayoutParams(lp);
          }
          return insets;
        });
    ViewCompat.requestApplyInsets(root);
  }

  /** Prompts for a Courier Provider name and creates or renames a {@link CourierPartner}. */
  public static void showCourierPartnerNameDialog(
      @NonNull android.content.Context context,
      @NonNull de.schliweb.makeacopy.ack.data.BosStoreRepository storeRepository,
      @Nullable de.schliweb.makeacopy.ack.data.CourierPartner existing,
      @Nullable
          java.util.function.Consumer<de.schliweb.makeacopy.ack.data.CourierPartner> onSaved) {
    android.widget.EditText input = new android.widget.EditText(context);
    input.setHint(de.schliweb.makeacopy.R.string.bos_courier_partner_name_hint);
    input.setSingleLine(true);
    if (existing != null) {
      input.setText(existing.name);
    }
    int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
    input.setPadding(pad, pad, pad, pad);

    androidx.appcompat.app.AlertDialog dialog =
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle(
                existing == null
                    ? de.schliweb.makeacopy.R.string.bos_add_courier_partner
                    : de.schliweb.makeacopy.R.string.bos_edit_courier_partner)
            .setView(input)
            .setCancelable(false)
            .setNegativeButton(de.schliweb.makeacopy.R.string.bos_cancel, null)
            .setPositiveButton(de.schliweb.makeacopy.R.string.bos_save, null)
            .create();
    dialog.setCanceledOnTouchOutside(false);
    dialog.show();
    dialog
        .getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              try {
                String name = input.getText() != null ? input.getText().toString().trim() : "";
                de.schliweb.makeacopy.ack.data.CourierPartner saved =
                    storeRepository.upsertCourierPartner(
                        name, existing != null ? existing.id : null);
                dialog.dismiss();
                if (onSaved != null) onSaved.accept(saved);
              } catch (RuntimeException ex) {
                android.widget.Toast.makeText(
                        context, ex.getMessage(), android.widget.Toast.LENGTH_SHORT)
                    .show();
              }
            });
  }

  /** Opens system dialer for the given phone number. */
  public static void dialPhone(@NonNull android.content.Context context, @Nullable String phone) {
    if (phone == null || phone.trim().isEmpty()) return;
    try {
      android.content.Intent dialIntent =
          new android.content.Intent(
              android.content.Intent.ACTION_DIAL,
              android.net.Uri.fromParts("tel", phone.trim(), null));
      context.startActivity(dialIntent);
    } catch (android.content.ActivityNotFoundException ex) {
      android.widget.Toast.makeText(
              context,
              de.schliweb.makeacopy.R.string.bos_no_dialer_app,
              android.widget.Toast.LENGTH_SHORT)
          .show();
    }
  }

  /** Opens a persisted exported document URI with the device viewer. */
  public static void openDocumentViewer(
      @NonNull android.content.Context context, @Nullable String uriString) {
    if (uriString == null || uriString.trim().isEmpty()) {
      android.widget.Toast.makeText(
              context, "No document uploaded", android.widget.Toast.LENGTH_SHORT)
          .show();
      return;
    }
    try {
      android.net.Uri uri = android.net.Uri.parse(uriString);
      String mime = context.getContentResolver().getType(uri);
      if (mime == null) {
        String lower = uriString.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".pdf")) {
          mime = "application/pdf";
        } else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")) {
          mime = "image/*";
        }
      }
      android.content.Intent viewIntent =
          new android.content.Intent(android.content.Intent.ACTION_VIEW);
      if (mime != null) {
        viewIntent.setDataAndType(uri, mime);
      } else {
        viewIntent.setData(uri);
      }
      viewIntent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
      context.startActivity(viewIntent);
    } catch (RuntimeException ex) {
      android.widget.Toast.makeText(
              context, "Unable to open uploaded document", android.widget.Toast.LENGTH_SHORT)
          .show();
    }
  }

  /** Opens a task document locally if readable, or downloads it privately from Google Drive. */
  public static void openOrDownloadTaskDocument(
      @NonNull androidx.fragment.app.Fragment fragment,
      @NonNull de.schliweb.makeacopy.ack.data.BosStoreRepository storeRepository,
      @NonNull de.schliweb.makeacopy.ack.data.DeliveryTask task,
      boolean isDocket) {
    openOrDownloadDocumentByRole(
        fragment,
        storeRepository,
        task,
        isDocket
            ? de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET
            : de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp.DOC_ROLE_ACK);
  }

  /**
   * Opens any task-linked document role ({@code ACK}, {@code DOCKET}, {@code ORIGIN_INV}, or {@code
   * ORIGIN_DC}) locally or fetches it on demand from Google Drive.
   */
  public static void openOrDownloadDocumentByRole(
      @NonNull androidx.fragment.app.Fragment fragment,
      @NonNull de.schliweb.makeacopy.ack.data.BosStoreRepository storeRepository,
      @NonNull de.schliweb.makeacopy.ack.data.DeliveryTask task,
      @NonNull String docRole) {
    android.content.Context ctx = fragment.requireContext();
    String title;
    String localUri;
    String driveId;
    if (de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp.DOC_ROLE_DOCKET.equals(
        docRole)) {
      title = ctx.getString(de.schliweb.makeacopy.R.string.bos_view_docket_scan_title);
      localUri = task.docketCopyUri;
      driveId = task.docketDriveFileId;
    } else if (de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_INV
        .equals(docRole)) {
      title = ctx.getString(de.schliweb.makeacopy.R.string.bos_view_inv_scan_title);
      localUri = task.scannedInvImageUri;
      driveId = task.scannedInvDriveFileId;
    } else if (de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_DC
        .equals(docRole)) {
      title = ctx.getString(de.schliweb.makeacopy.R.string.bos_view_dc_scan_title);
      localUri = task.scannedDcImageUri;
      driveId = task.scannedDcDriveFileId;
    } else {
      title = ctx.getString(de.schliweb.makeacopy.R.string.bos_view_final_ack_title);
      localUri = task.attachedDocumentUri;
      driveId = task.ackDriveFileId;
    }

    if (localUri != null && !localUri.trim().isEmpty() && isUriLocallyReadable(ctx, localUri)) {
      showProcessedDocumentDialog(ctx, localUri, title);
      return;
    }

    if (driveId != null
        && !driveId.trim().isEmpty()
        && storeRepository
            instanceof de.schliweb.makeacopy.ack.sync.SyncedBosStoreRepository synced) {
      android.widget.Toast.makeText(
              ctx, "Fetching document from Drive...", android.widget.Toast.LENGTH_SHORT)
          .show();
      synced.fetchDocumentToLocalCacheAsync(
          task,
          docRole,
          uri -> {
            if (!fragment.isAdded()) return;
            fragment
                .requireActivity()
                .runOnUiThread(
                    () ->
                        showProcessedDocumentDialog(
                            fragment.requireContext(), uri.toString(), title));
          },
          err -> {
            if (!fragment.isAdded()) return;
            fragment
                .requireActivity()
                .runOnUiThread(
                    () ->
                        android.widget.Toast.makeText(
                                fragment.requireContext(), err, android.widget.Toast.LENGTH_LONG)
                            .show());
          });
      return;
    }

    showProcessedDocumentDialog(ctx, localUri, title);
  }

  public static boolean isUriLocallyReadable(
      @NonNull android.content.Context context, @Nullable String uriString) {
    if (uriString == null || uriString.trim().isEmpty()) return false;
    try {
      android.net.Uri uri = android.net.Uri.parse(uriString);
      if ("file".equalsIgnoreCase(uri.getScheme())) {
        String p = uri.getPath();
        return p != null && new java.io.File(p).isFile();
      }
      try (java.io.InputStream is = context.getContentResolver().openInputStream(uri)) {
        return is != null;
      }
    } catch (Exception ex) {
      return false;
    }
  }

  /** Displays a scanned Docket Copy JPEG image inside an AlertDialog. */
  public static void showDocketPreviewDialog(
      @NonNull android.content.Context context, @Nullable String uriStr) {
    showProcessedDocumentDialog(
        context, uriStr, context.getString(de.schliweb.makeacopy.R.string.bos_courier_view_docket));
  }

  /**
   * Displays the final MakeACopy-processed document (cropped/enhanced JPEG image or multi-page A4
   * PDF) directly inside the app with resolution/page info and an External Viewer option.
   */
  public static void showProcessedDocumentDialog(
      @NonNull android.content.Context context,
      @Nullable String uriStr,
      @Nullable String dialogTitle) {
    if (uriStr == null || uriStr.trim().isEmpty()) {
      android.widget.Toast.makeText(
              context, "Processed document unavailable", android.widget.Toast.LENGTH_SHORT)
          .show();
      return;
    }
    String title =
        (dialogTitle != null && !dialogTitle.trim().isEmpty())
            ? dialogTitle
            : context.getString(de.schliweb.makeacopy.R.string.bos_view_final_doc_default_title);
    if (isPdfUri(context, uriStr)) {
      if (showPdfRendererDialog(context, uriStr, title)) {
        return;
      }
      openDocumentViewer(context, toShareableUriString(context, uriStr));
      return;
    }

    android.graphics.Bitmap bmp = decodeBitmapFromUri(context, uriStr);
    if (bmp == null) {
      android.widget.Toast.makeText(
              context, "Processed document unavailable", android.widget.Toast.LENGTH_SHORT)
          .show();
      return;
    }

    float density = context.getResources().getDisplayMetrics().density;
    int pad = (int) (12 * density);

    android.widget.LinearLayout container = new android.widget.LinearLayout(context);
    container.setOrientation(android.widget.LinearLayout.VERTICAL);
    container.setPadding(pad, pad / 2, pad, pad / 2);

    android.widget.TextView meta = new android.widget.TextView(context);
    meta.setText(
        String.format(
            java.util.Locale.ROOT,
            "MakeACopy final cropped & enhanced output • %d × %d px",
            bmp.getWidth(),
            bmp.getHeight()));
    meta.setTextSize(12f);
    meta.setPadding(0, 0, 0, (int) (8 * density));
    container.addView(meta);

    android.widget.ScrollView scroll = new android.widget.ScrollView(context);
    android.widget.ImageView iv = new android.widget.ImageView(context);
    iv.setAdjustViewBounds(true);
    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
    iv.setImageBitmap(bmp);
    scroll.addView(iv);
    container.addView(scroll);

    androidx.appcompat.app.AlertDialog imgDlg =
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(container)
            .setCancelable(true)
            .setNeutralButton(
                de.schliweb.makeacopy.R.string.bos_open_external_viewer,
                (d, w) -> openDocumentViewer(context, toShareableUriString(context, uriStr)))
            .setPositiveButton(de.schliweb.makeacopy.R.string.bos_close, null)
            .create();
    imgDlg.setOnDismissListener(
        d -> {
          iv.setImageDrawable(null);
          if (!bmp.isRecycled()) {
            bmp.recycle();
          }
        });
    imgDlg.show();
  }

  /**
   * Appends View Final Scan actions for any locally retained or Drive-backed cropped Invoice or
   * Challan documents on a {@link de.schliweb.makeacopy.ack.data.DeliveryTask}.
   */
  public static void appendScannedOriginDocActions(
      @NonNull androidx.fragment.app.Fragment fragment,
      @NonNull de.schliweb.makeacopy.ack.data.BosStoreRepository storeRepository,
      @NonNull de.schliweb.makeacopy.ack.data.DeliveryTask task,
      @NonNull java.util.List<String> options,
      @NonNull java.util.List<Runnable> actions) {
    android.content.Context context = fragment.requireContext();
    boolean hasInv =
        isUriLocallyReadable(context, task.scannedInvImageUri)
            || (task.scannedInvDriveFileId != null && !task.scannedInvDriveFileId.trim().isEmpty());
    if (hasInv) {
      options.add(context.getString(de.schliweb.makeacopy.R.string.bos_view_scanned_inv_action));
      actions.add(
          () ->
              openOrDownloadDocumentByRole(
                  fragment,
                  storeRepository,
                  task,
                  de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp
                      .DOC_ROLE_ORIGIN_INV));
    }
    boolean hasDc =
        isUriLocallyReadable(context, task.scannedDcImageUri)
            || (task.scannedDcDriveFileId != null && !task.scannedDcDriveFileId.trim().isEmpty());
    if (hasDc) {
      options.add(context.getString(de.schliweb.makeacopy.R.string.bos_view_scanned_dc_action));
      actions.add(
          () ->
              openOrDownloadDocumentByRole(
                  fragment,
                  storeRepository,
                  task,
                  de.schliweb.makeacopy.ack.sync.DriveSyncModels.PendingSyncOp.DOC_ROLE_ORIGIN_DC));
    }
  }

  /** Local-only overload retained for callers without repository context. */
  public static void appendScannedOriginDocActions(
      @NonNull android.content.Context context,
      @NonNull de.schliweb.makeacopy.ack.data.DeliveryTask task,
      @NonNull java.util.List<String> options,
      @NonNull java.util.List<Runnable> actions) {
    if (isUriLocallyReadable(context, task.scannedInvImageUri)) {
      options.add(context.getString(de.schliweb.makeacopy.R.string.bos_view_scanned_inv_action));
      actions.add(
          () ->
              showProcessedDocumentDialog(
                  context,
                  task.scannedInvImageUri,
                  context.getString(de.schliweb.makeacopy.R.string.bos_view_inv_scan_title)));
    }
    if (isUriLocallyReadable(context, task.scannedDcImageUri)) {
      options.add(context.getString(de.schliweb.makeacopy.R.string.bos_view_scanned_dc_action));
      actions.add(
          () ->
              showProcessedDocumentDialog(
                  context,
                  task.scannedDcImageUri,
                  context.getString(de.schliweb.makeacopy.R.string.bos_view_dc_scan_title)));
    }
  }

  private static boolean isPdfUri(
      @NonNull android.content.Context context, @NonNull String uriStr) {
    String lower = uriStr.toLowerCase(java.util.Locale.ROOT);
    if (lower.endsWith(".pdf")) return true;
    try {
      android.net.Uri uri = android.net.Uri.parse(uriStr);
      String mime = context.getContentResolver().getType(uri);
      if ("application/pdf".equalsIgnoreCase(mime)) return true;
      try (java.io.InputStream is = openUriStream(context, uri)) {
        if (is != null) {
          byte[] head = new byte[4];
          int n = is.read(head);
          return n == 4 && head[0] == '%' && head[1] == 'P' && head[2] == 'D' && head[3] == 'F';
        }
      }
    } catch (Exception ignored) {
      // Fallback to image decoder
    }
    return false;
  }

  @Nullable
  private static java.io.InputStream openUriStream(
      @NonNull android.content.Context context, @NonNull android.net.Uri uri) throws Exception {
    if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
      return new java.io.FileInputStream(uri.getPath());
    }
    return context.getContentResolver().openInputStream(uri);
  }

  @Nullable
  private static android.graphics.Bitmap decodeBitmapFromUri(
      @NonNull android.content.Context context, @NonNull String uriStr) {
    try {
      android.net.Uri uri = android.net.Uri.parse(uriStr);
      if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
        return android.graphics.BitmapFactory.decodeFile(uri.getPath());
      }
      try (java.io.InputStream is = context.getContentResolver().openInputStream(uri)) {
        return is != null ? android.graphics.BitmapFactory.decodeStream(is) : null;
      }
    } catch (Exception ex) {
      return null;
    }
  }

  private static String toShareableUriString(
      @NonNull android.content.Context context, @NonNull String uriStr) {
    try {
      android.net.Uri uri = android.net.Uri.parse(uriStr);
      if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
        android.net.Uri contentUri =
            androidx.core.content.FileProvider.getUriForFile(
                context,
                context.getPackageName() + ".fileprovider",
                new java.io.File(uri.getPath()));
        return contentUri.toString();
      }
    } catch (Exception ignored) {
      // Keep original URI string
    }
    return uriStr;
  }

  private static boolean showPdfRendererDialog(
      @NonNull android.content.Context context, @NonNull String uriStr, @NonNull String title) {
    android.os.ParcelFileDescriptor pfd = null;
    android.graphics.pdf.PdfRenderer renderer = null;
    try {
      android.net.Uri uri = android.net.Uri.parse(uriStr);
      if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
        pfd =
            android.os.ParcelFileDescriptor.open(
                new java.io.File(uri.getPath()), android.os.ParcelFileDescriptor.MODE_READ_ONLY);
      } else {
        pfd = context.getContentResolver().openFileDescriptor(uri, "r");
      }
      if (pfd == null) return false;
      renderer = new android.graphics.pdf.PdfRenderer(pfd);
      int pageCount = renderer.getPageCount();
      if (pageCount <= 0) {
        renderer.close();
        pfd.close();
        return false;
      }

      float density = context.getResources().getDisplayMetrics().density;
      int pad = (int) (12 * density);

      android.widget.LinearLayout root = new android.widget.LinearLayout(context);
      root.setOrientation(android.widget.LinearLayout.VERTICAL);
      root.setPadding(pad, pad / 2, pad, pad / 2);

      android.widget.LinearLayout navRow = new android.widget.LinearLayout(context);
      navRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
      navRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
      navRow.setPadding(0, 0, 0, (int) (8 * density));

      com.google.android.material.button.MaterialButton btnPrev =
          new com.google.android.material.button.MaterialButton(
              context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      btnPrev.setText(de.schliweb.makeacopy.R.string.bos_pdf_prev_page);

      android.widget.TextView pageLabel = new android.widget.TextView(context);
      pageLabel.setGravity(android.view.Gravity.CENTER);
      pageLabel.setLayoutParams(
          new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

      com.google.android.material.button.MaterialButton btnNext =
          new com.google.android.material.button.MaterialButton(
              context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
      btnNext.setText(de.schliweb.makeacopy.R.string.bos_pdf_next_page);

      navRow.addView(btnPrev);
      navRow.addView(pageLabel);
      navRow.addView(btnNext);
      if (pageCount == 1) {
        btnPrev.setVisibility(View.GONE);
        btnNext.setVisibility(View.GONE);
      }
      root.addView(navRow);

      android.widget.ScrollView scroll = new android.widget.ScrollView(context);
      android.widget.ImageView iv = new android.widget.ImageView(context);
      iv.setAdjustViewBounds(true);
      iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
      scroll.addView(iv);
      root.addView(scroll);

      final android.graphics.pdf.PdfRenderer finalRenderer = renderer;
      final android.os.ParcelFileDescriptor finalPfd = pfd;
      final int[] currentIdx = new int[] {0};
      final android.graphics.Bitmap[] currentBmp = new android.graphics.Bitmap[] {null};

      final Runnable renderPage =
          () -> {
            int idx = currentIdx[0];
            pageLabel.setText(
                String.format(java.util.Locale.ROOT, "Page %d of %d", idx + 1, pageCount));
            btnPrev.setEnabled(idx > 0);
            btnNext.setEnabled(idx < pageCount - 1);
            try (android.graphics.pdf.PdfRenderer.Page page = finalRenderer.openPage(idx)) {
              int targetW = Math.max(800, Math.min(1400, page.getWidth() * 2));
              int targetH =
                  Math.max(100, Math.round(targetW * (page.getHeight() / (float) page.getWidth())));
              android.graphics.Bitmap rendered =
                  android.graphics.Bitmap.createBitmap(
                      targetW, targetH, android.graphics.Bitmap.Config.ARGB_8888);
              rendered.eraseColor(android.graphics.Color.WHITE);
              page.render(
                  rendered,
                  null,
                  null,
                  android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
              iv.setImageBitmap(rendered);
              if (currentBmp[0] != null && !currentBmp[0].isRecycled()) {
                currentBmp[0].recycle();
              }
              currentBmp[0] = rendered;
            } catch (RuntimeException ignored) {
              // Ignore page render error
            }
          };

      btnPrev.setOnClickListener(
          v -> {
            if (currentIdx[0] > 0) {
              currentIdx[0]--;
              renderPage.run();
            }
          });
      btnNext.setOnClickListener(
          v -> {
            if (currentIdx[0] < pageCount - 1) {
              currentIdx[0]++;
              renderPage.run();
            }
          });

      renderPage.run();

      androidx.appcompat.app.AlertDialog dlg =
          new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
              .setTitle(title)
              .setView(root)
              .setCancelable(true)
              .setNeutralButton(
                  de.schliweb.makeacopy.R.string.bos_open_external_viewer,
                  (d, w) -> openDocumentViewer(context, toShareableUriString(context, uriStr)))
              .setPositiveButton(de.schliweb.makeacopy.R.string.bos_close, null)
              .create();
      dlg.setOnDismissListener(
          d -> {
            if (currentBmp[0] != null && !currentBmp[0].isRecycled()) {
              currentBmp[0].recycle();
              currentBmp[0] = null;
            }
            try {
              finalRenderer.close();
            } catch (RuntimeException ignored) {
              // Ignore close exception
            }
            try {
              finalPfd.close();
            } catch (java.io.IOException ignored) {
              // Ignore close exception
            }
          });
      dlg.show();
      return true;
    } catch (Exception ex) {
      if (renderer != null) {
        try {
          renderer.close();
        } catch (RuntimeException ignored) {
          // Ignore
        }
      }
      if (pfd != null) {
        try {
          pfd.close();
        } catch (java.io.IOException ignored) {
          // Ignore
        }
      }
      return false;
    }
  }

  /**
   * Reusable handover target picker (auto-selecting when a single candidate exists, prompting when
   * multiple exist) followed by confirmation before committing the handover.
   */
  public static void pickAssigneeAndConfirmHandover(
      @NonNull android.content.Context context,
      @NonNull java.util.List<de.schliweb.makeacopy.ack.data.BosUser> candidates,
      @NonNull String emptyRoleMessage,
      @NonNull String pickerTitle,
      @NonNull String confirmTitle,
      @NonNull String confirmMessageTemplate,
      int taskCount,
      @NonNull java.util.function.Consumer<de.schliweb.makeacopy.ack.data.BosUser> onConfirmed) {
    if (candidates.isEmpty()) {
      android.widget.Toast.makeText(context, emptyRoleMessage, android.widget.Toast.LENGTH_LONG)
          .show();
      return;
    }
    if (candidates.size() == 1) {
      confirmAssignee(
          context, candidates.get(0), confirmTitle, confirmMessageTemplate, taskCount, onConfirmed);
      return;
    }
    String[] labels = new String[candidates.size()];
    for (int i = 0; i < candidates.size(); i++) {
      de.schliweb.makeacopy.ack.data.BosUser u = candidates.get(i);
      labels[i] = u.name + " (" + u.phone + ")";
    }
    new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
        .setTitle(pickerTitle)
        .setCancelable(false)
        .setItems(
            labels,
            (dialog, which) -> {
              if (which >= 0 && which < candidates.size()) {
                confirmAssignee(
                    context,
                    candidates.get(which),
                    confirmTitle,
                    confirmMessageTemplate,
                    taskCount,
                    onConfirmed);
              }
            })
        .setNegativeButton(de.schliweb.makeacopy.R.string.bos_cancel, null)
        .show();
  }

  private static void confirmAssignee(
      @NonNull android.content.Context context,
      @NonNull de.schliweb.makeacopy.ack.data.BosUser target,
      @NonNull String confirmTitle,
      @NonNull String confirmMessageTemplate,
      int taskCount,
      @NonNull java.util.function.Consumer<de.schliweb.makeacopy.ack.data.BosUser> onConfirmed) {
    String label = target.name + " (" + target.phone + ")";
    String msg = String.format(java.util.Locale.ROOT, confirmMessageTemplate, taskCount, label);
    new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
        .setTitle(confirmTitle)
        .setMessage(msg)
        .setCancelable(false)
        .setNegativeButton(de.schliweb.makeacopy.R.string.bos_cancel, null)
        .setPositiveButton(
            de.schliweb.makeacopy.R.string.bos_confirm, (d, w) -> onConfirmed.accept(target))
        .show();
  }
}
