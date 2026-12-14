/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.settings;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Persists the remembered BOS user session, active Driver upload task ID, and transient Warehouse
 * OCR scan / batch state in {@code ack_prefs} without touching upstream prefs.
 */
public class AckSessionManager {

  private static final String PREFS_NAME = "ack_prefs";
  private static final String PREFS_EXPORT_OPTIONS = "export_options";
  private static final String PREFS_CROP_OPTIONS = "crop_options";
  private static final String KEY_A4_DEFAULTS_APPLIED = "bos_a4_defaults_v1";
  private static final String KEY_LOGGED_IN_PHONE = "logged_in_phone";
  private static final String KEY_PENDING_TASK_ID = "pending_upload_task_id";
  private static final String KEY_WAREHOUSE_SCAN_TYPE = "warehouse_scan_type";
  private static final String KEY_WAREHOUSE_OCR_RESULT_JSON = "warehouse_ocr_result_json";
  private static final String KEY_WAREHOUSE_BATCH_DRAFT_JSON = "warehouse_batch_draft_json";
  private static final String KEY_SCANNER_TREE_URI = "scanner_tree_uri";
  private static final String KEY_SCANNER_TREE_LABEL = "scanner_tree_label";

  private final SharedPreferences prefs;
  private final SharedPreferences exportPrefs;
  private final SharedPreferences cropPrefs;

  public AckSessionManager(@NonNull Context context) {
    Context appContext = context.getApplicationContext();
    this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    this.exportPrefs = appContext.getSharedPreferences(PREFS_EXPORT_OPTIONS, Context.MODE_PRIVATE);
    this.cropPrefs = appContext.getSharedPreferences(PREFS_CROP_OPTIONS, Context.MODE_PRIVATE);
    applyBosGeneralSettingsA4IfNeeded();
  }

  /** Ensures BOS general scan/export settings default to A4 paper size. */
  public void applyBosGeneralSettingsA4IfNeeded() {
    if (!prefs.getBoolean(KEY_A4_DEFAULTS_APPLIED, false)) {
      exportPrefs.edit().putString("page_format", "A4").apply();
      cropPrefs.edit().putString("aspect", "A4").apply();
      prefs.edit().putBoolean(KEY_A4_DEFAULTS_APPLIED, true).apply();
    }
  }

  /** Configures MakeACopy scan flow for Drivers: skip OCR completely and export on A4 paper. */
  public void prepareDriverScanPrefs() {
    exportPrefs
        .edit()
        .putBoolean("skip_ocr", true)
        .putBoolean("ocr_in_background", false)
        .putBoolean("include_ocr", false)
        .putString("page_format", "A4")
        .apply();
    cropPrefs.edit().putString("aspect", "A4").apply();
  }

  /** Configures MakeACopy scan flow for Warehouse OCR scanning on A4 paper. */
  public void prepareWarehouseOcrScanPrefs() {
    exportPrefs
        .edit()
        .putBoolean("skip_ocr", false)
        .putBoolean("ocr_in_background", false)
        .putBoolean("include_ocr", false)
        .putString("page_format", "A4")
        .apply();
    cropPrefs.edit().putString("aspect", "A4").apply();
  }

  @Nullable
  public String getLoggedInPhone() {
    return prefs.getString(KEY_LOGGED_IN_PHONE, null);
  }

  public void setLoggedInPhone(@NonNull String phone) {
    prefs.edit().putString(KEY_LOGGED_IN_PHONE, phone).apply();
  }

  public void clearSession() {
    prefs
        .edit()
        .remove(KEY_LOGGED_IN_PHONE)
        .remove("bos_session_token")
        .remove(KEY_PENDING_TASK_ID)
        .remove(KEY_WAREHOUSE_SCAN_TYPE)
        .remove(KEY_WAREHOUSE_OCR_RESULT_JSON)
        .remove(KEY_WAREHOUSE_BATCH_DRAFT_JSON)
        .apply();
  }

  @Nullable
  public String getPendingUploadTaskId() {
    return prefs.getString(KEY_PENDING_TASK_ID, null);
  }

  public void setPendingUploadTaskId(@Nullable String taskId) {
    putOrRemove(KEY_PENDING_TASK_ID, taskId);
  }

  @Nullable
  public String getPendingWarehouseScanType() {
    return prefs.getString(KEY_WAREHOUSE_SCAN_TYPE, null);
  }

  public void setPendingWarehouseScanType(@Nullable String scanType) {
    putOrRemove(KEY_WAREHOUSE_SCAN_TYPE, scanType);
  }

  @Nullable
  public String getPendingWarehouseOcrResultJson() {
    return prefs.getString(KEY_WAREHOUSE_OCR_RESULT_JSON, null);
  }

  public void setPendingWarehouseOcrResultJson(@Nullable String json) {
    putOrRemove(KEY_WAREHOUSE_OCR_RESULT_JSON, json);
  }

  @Nullable
  public String getWarehouseBatchDraftJson() {
    return prefs.getString(KEY_WAREHOUSE_BATCH_DRAFT_JSON, null);
  }

  public void setWarehouseBatchDraftJson(@Nullable String json) {
    putOrRemove(KEY_WAREHOUSE_BATCH_DRAFT_JSON, json);
  }

  @Nullable
  public String getScannerOutputTreeUri() {
    return prefs.getString(KEY_SCANNER_TREE_URI, null);
  }

  public void setScannerOutputTreeUri(@Nullable String treeUri) {
    putOrRemove(KEY_SCANNER_TREE_URI, treeUri);
  }

  @Nullable
  public String getScannerOutputTreeLabel() {
    return prefs.getString(KEY_SCANNER_TREE_LABEL, null);
  }

  public void setScannerOutputTreeLabel(@Nullable String label) {
    putOrRemove(KEY_SCANNER_TREE_LABEL, label);
  }

  private void putOrRemove(String key, @Nullable String value) {
    if (value == null) {
      prefs.edit().remove(key).apply();
    } else {
      prefs.edit().putString(key, value).apply();
    }
  }
}
