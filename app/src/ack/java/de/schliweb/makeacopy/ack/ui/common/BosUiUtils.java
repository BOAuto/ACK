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
    android.content.Context ctx = fragment.requireContext();
    String localUri = isDocket ? task.docketCopyUri : task.attachedDocumentUri;
    if (localUri != null && !localUri.trim().isEmpty() && isUriLocallyReadable(ctx, localUri)) {
      if (isDocket) {
        showDocketPreviewDialog(ctx, localUri);
      } else {
        openDocumentViewer(ctx, localUri);
      }
      return;
    }

    String driveId = isDocket ? task.docketDriveFileId : task.ackDriveFileId;
    if (driveId != null
        && !driveId.trim().isEmpty()
        && storeRepository
            instanceof de.schliweb.makeacopy.ack.sync.SyncedBosStoreRepository synced) {
      android.widget.Toast.makeText(
              ctx, "Fetching document from Drive...", android.widget.Toast.LENGTH_SHORT)
          .show();
      synced.fetchDocumentToLocalCacheAsync(
          task,
          isDocket,
          uri -> {
            if (!fragment.isAdded()) return;
            fragment
                .requireActivity()
                .runOnUiThread(
                    () -> {
                      if (isDocket) {
                        showDocketPreviewDialog(fragment.requireContext(), uri.toString());
                      } else {
                        openDocumentViewer(fragment.requireContext(), uri.toString());
                      }
                    });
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

    if (isDocket) {
      showDocketPreviewDialog(ctx, localUri);
    } else {
      openDocumentViewer(ctx, localUri);
    }
  }

  private static boolean isUriLocallyReadable(
      @NonNull android.content.Context context, @NonNull String uriString) {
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
    if (uriStr == null || uriStr.trim().isEmpty()) {
      android.widget.Toast.makeText(
              context, "Docket copy image unavailable", android.widget.Toast.LENGTH_SHORT)
          .show();
      return;
    }
    android.net.Uri uri = android.net.Uri.parse(uriStr);
    android.graphics.Bitmap bmp = null;
    if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
      bmp = android.graphics.BitmapFactory.decodeFile(uri.getPath());
    } else {
      try (java.io.InputStream is = context.getContentResolver().openInputStream(uri)) {
        if (is != null) {
          bmp = android.graphics.BitmapFactory.decodeStream(is);
        }
      } catch (Exception ignored) {
        // Handled cleanly below
      }
    }
    if (bmp == null) {
      android.widget.Toast.makeText(
              context, "Docket copy image unavailable", android.widget.Toast.LENGTH_SHORT)
          .show();
      return;
    }
    android.widget.ImageView iv = new android.widget.ImageView(context);
    iv.setAdjustViewBounds(true);
    iv.setImageBitmap(bmp);
    int pad = (int) (12 * context.getResources().getDisplayMetrics().density);
    iv.setPadding(pad, pad, pad, pad);
    new com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
        .setTitle(de.schliweb.makeacopy.R.string.bos_courier_view_docket)
        .setView(iv)
        .setCancelable(false)
        .setPositiveButton(de.schliweb.makeacopy.R.string.bos_confirm, null)
        .show();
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
