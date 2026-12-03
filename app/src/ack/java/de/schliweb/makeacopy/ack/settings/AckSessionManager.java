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
  private static final String KEY_LOGGED_IN_PHONE = "logged_in_phone";
  private static final String KEY_PENDING_TASK_ID = "pending_upload_task_id";
  private static final String KEY_WAREHOUSE_SCAN_TYPE = "warehouse_scan_type";
  private static final String KEY_WAREHOUSE_OCR_RESULT_JSON = "warehouse_ocr_result_json";
  private static final String KEY_WAREHOUSE_BATCH_DRAFT_JSON = "warehouse_batch_draft_json";

  private final SharedPreferences prefs;

  public AckSessionManager(@NonNull Context context) {
    this.prefs =
        context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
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

  private void putOrRemove(String key, @Nullable String value) {
    if (value == null) {
      prefs.edit().remove(key).apply();
    } else {
      prefs.edit().putString(key, value).apply();
    }
  }
}
