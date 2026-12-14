/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.jobs;

import android.content.Context;
import android.content.UriPermission;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Thread-safe output writer for Scanner role PDFs using the user's persisted SAF tree directory
 * (defaulting once chosen) and creating {@code unidentified} / {@code cross check} subdirectories,
 * with local {@code FileProvider} fallback if SAF permission is absent or revoked.
 */
public final class ScannerDocumentStorage {

  private static final String LOCAL_FALLBACK_SUBDIR = "scans/scanner_local";
  private static final Object STORAGE_LOCK = new Object();

  private ScannerDocumentStorage() {}

  public static final class WriteResult {
    @NonNull public final String uriString;
    @NonNull public final String fileName;
    public final boolean savedToChosenTree;

    WriteResult(@NonNull String uriString, @NonNull String fileName, boolean savedToChosenTree) {
      this.uriString = uriString;
      this.fileName = fileName;
      this.savedToChosenTree = savedToChosenTree;
    }
  }

  /** Checks whether the persisted SAF tree URI is currently readable and writable. */
  public static boolean hasValidTreePermission(
      @NonNull Context context, @Nullable String treeUriStr) {
    if (treeUriStr == null || treeUriStr.trim().isEmpty()) {
      return false;
    }
    try {
      Uri treeUri = Uri.parse(treeUriStr);
      List<UriPermission> perms = context.getContentResolver().getPersistedUriPermissions();
      boolean persistedWrite = false;
      for (UriPermission p : perms) {
        if (treeUri.equals(p.getUri()) && p.isWritePermission()) {
          persistedWrite = true;
          break;
        }
      }
      if (!persistedWrite) {
        return false;
      }
      DocumentFile root = DocumentFile.fromTreeUri(context, treeUri);
      return root != null && root.exists() && root.isDirectory() && root.canWrite();
    } catch (RuntimeException ex) {
      return false;
    }
  }

  @NonNull
  public static String resolveDisplayFolderName(
      @NonNull Context context, @Nullable String treeUriStr, @Nullable String savedLabel) {
    if (treeUriStr != null && !treeUriStr.trim().isEmpty()) {
      try {
        DocumentFile root = DocumentFile.fromTreeUri(context, Uri.parse(treeUriStr));
        if (root != null && root.getName() != null && !root.getName().trim().isEmpty()) {
          return root.getName().trim();
        }
      } catch (RuntimeException ignored) {
        // Fall back to saved label or path segment
      }
    }
    if (savedLabel != null && !savedLabel.trim().isEmpty()) {
      return savedLabel.trim();
    }
    return "Dedicated Folder";
  }

  /**
   * Saves {@code sourcePdf} into the chosen dedicated SAF tree URI (or local fallback if
   * unavailable) inside optional {@code subdir} ({@code ""}, {@code "cross check"}, or {@code
   * "unidentified"}), avoiding collisions via {@code _1}, {@code _2}, ... suffixes.
   */
  @NonNull
  public static WriteResult savePdfToTargetDirectory(
      @NonNull Context context,
      @Nullable String treeUriStr,
      @NonNull String subdir,
      @NonNull String baseFileName,
      @NonNull File sourcePdf)
      throws IOException {
    synchronized (STORAGE_LOCK) {
      if (hasValidTreePermission(context, treeUriStr)) {
        WriteResult safResult =
            tryWriteSaf(context, Uri.parse(treeUriStr), subdir, baseFileName, sourcePdf);
        if (safResult != null) {
          return safResult;
        }
      }
      return writeLocalFallback(context, subdir, baseFileName, sourcePdf);
    }
  }

  @Nullable
  private static WriteResult tryWriteSaf(
      @NonNull Context context,
      @NonNull Uri treeUri,
      @NonNull String subdir,
      @NonNull String baseFileName,
      @NonNull File sourcePdf) {
    try {
      DocumentFile root = DocumentFile.fromTreeUri(context, treeUri);
      if (root == null || !root.isDirectory() || !root.canWrite()) {
        return null;
      }
      DocumentFile targetDir = root;
      if (!subdir.trim().isEmpty()) {
        targetDir = ensureChildDirectory(root, subdir.trim());
        if (targetDir == null) {
          return null;
        }
      }

      Set<String> existingNames = new HashSet<>();
      for (DocumentFile f : targetDir.listFiles()) {
        String name = f.getName();
        if (name != null) {
          existingNames.add(name.toLowerCase(Locale.ROOT));
        }
      }

      String uniqueName = pickUniquePdfName(baseFileName, existingNames);
      DocumentFile created = targetDir.createFile("application/pdf", uniqueName);
      if (created == null) {
        return null;
      }
      // Some document providers strip/append .pdf automatically; keep actual display name if valid
      String actualName =
          created.getName() != null && !created.getName().trim().isEmpty()
              ? created.getName().trim()
              : uniqueName;

      try (FileInputStream fis = new FileInputStream(sourcePdf);
          OutputStream os = context.getContentResolver().openOutputStream(created.getUri(), "w")) {
        if (os == null) {
          created.delete();
          return null;
        }
        copyStreams(fis, os);
      } catch (IOException | RuntimeException ex) {
        created.delete();
        return null;
      }
      return new WriteResult(created.getUri().toString(), actualName, true);
    } catch (RuntimeException ex) {
      return null;
    }
  }

  @Nullable
  private static DocumentFile ensureChildDirectory(
      @NonNull DocumentFile parent, @NonNull String dirName) {
    for (DocumentFile child : parent.listFiles()) {
      if (child.isDirectory()
          && child.getName() != null
          && child.getName().equalsIgnoreCase(dirName)) {
        return child;
      }
    }
    return parent.createDirectory(dirName);
  }

  @NonNull
  private static WriteResult writeLocalFallback(
      @NonNull Context context,
      @NonNull String subdir,
      @NonNull String baseFileName,
      @NonNull File sourcePdf)
      throws IOException {
    File baseDir = new File(context.getFilesDir(), LOCAL_FALLBACK_SUBDIR);
    File targetDir = subdir.trim().isEmpty() ? baseDir : new File(baseDir, subdir.trim());
    if (!targetDir.isDirectory() && !targetDir.mkdirs()) {
      throw new IOException("Cannot create local scanner directory: " + targetDir);
    }

    Set<String> existingNames = new HashSet<>();
    File[] children = targetDir.listFiles();
    if (children != null) {
      for (File f : children) {
        existingNames.add(f.getName().toLowerCase(Locale.ROOT));
      }
    }
    String uniqueName = pickUniquePdfName(baseFileName, existingNames);
    File dst = new File(targetDir, uniqueName);
    try (FileInputStream fis = new FileInputStream(sourcePdf);
        FileOutputStream fos = new FileOutputStream(dst)) {
      copyStreams(fis, fos);
    }
    Uri contentUri =
        FileProvider.getUriForFile(context, context.getPackageName() + ".fileprovider", dst);
    return new WriteResult(contentUri.toString(), uniqueName, false);
  }

  @NonNull
  static String pickUniquePdfName(
      @NonNull String baseFileName, @NonNull Set<String> existingLowerNames) {
    String cleanBase = baseFileName.trim();
    if (cleanBase.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
      cleanBase = cleanBase.substring(0, cleanBase.length() - 4);
    }
    if (cleanBase.isEmpty()) {
      cleanBase = "scan";
    }
    String candidate = cleanBase + ".pdf";
    if (!existingLowerNames.contains(candidate.toLowerCase(Locale.ROOT))) {
      return candidate;
    }
    int suffix = 1;
    while (existingLowerNames.contains(
        (cleanBase + "_" + suffix + ".pdf").toLowerCase(Locale.ROOT))) {
      suffix++;
    }
    return cleanBase + "_" + suffix + ".pdf";
  }

  private static void copyStreams(@NonNull FileInputStream fis, @NonNull OutputStream os)
      throws IOException {
    byte[] buf = new byte[8192];
    int n;
    while ((n = fis.read(buf)) != -1) {
      os.write(buf, 0, n);
    }
    os.flush();
  }
}
