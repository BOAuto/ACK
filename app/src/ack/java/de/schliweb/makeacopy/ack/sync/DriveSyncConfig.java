/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.sync;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import de.schliweb.makeacopy.BuildConfig;

/**
 * Holds Apps Script endpoint URL, HMAC app secret, per-user session token, and last sync status
 * inside {@code ack_prefs} with build-time {@link BuildConfig} fallbacks.
 */
public class DriveSyncConfig {

  private static final String PREFS_NAME = "ack_prefs";
  private static final String KEY_SYNC_URL = "bos_sync_url";
  private static final String KEY_APP_SECRET = "bos_app_secret";
  private static final String KEY_SESSION_TOKEN = "bos_session_token";
  private static final String KEY_LAST_SYNC_EPOCH = "bos_last_sync_epoch_ms";
  private static final String KEY_LAST_SYNC_ERROR = "bos_last_sync_error";

  @Nullable private final SharedPreferences prefs;
  private String memUrl;
  private String memSecret;
  @Nullable private String memToken;
  private long memLastSyncEpoch;
  @Nullable private String memLastSyncError;

  public DriveSyncConfig(@NonNull Context context) {
    this.prefs =
        context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    this.memUrl = BuildConfig.BOS_SYNC_URL != null ? BuildConfig.BOS_SYNC_URL.trim() : "";
    this.memSecret = BuildConfig.BOS_APP_SECRET != null ? BuildConfig.BOS_APP_SECRET.trim() : "";
  }

  /** In-memory constructor for JVM unit tests without Android Context. */
  public DriveSyncConfig(
      @Nullable String url, @Nullable String secret, @Nullable String sessionToken) {
    this.prefs = null;
    this.memUrl = url != null ? url.trim() : "";
    this.memSecret = secret != null ? secret.trim() : "";
    this.memToken =
        sessionToken != null && !sessionToken.trim().isEmpty() ? sessionToken.trim() : null;
  }

  @NonNull
  public String getSyncUrl() {
    if (prefs != null) {
      String override = prefs.getString(KEY_SYNC_URL, null);
      if (override != null && !override.trim().isEmpty()) {
        return override.trim();
      }
    }
    return memUrl != null ? memUrl : "";
  }

  @NonNull
  public String getAppSecret() {
    if (prefs != null) {
      String override = prefs.getString(KEY_APP_SECRET, null);
      if (override != null && !override.trim().isEmpty()) {
        return override.trim();
      }
    }
    return memSecret != null ? memSecret : "";
  }

  public boolean isConfigured() {
    String url = getSyncUrl();
    String secret = getAppSecret();
    return url.startsWith("https://") && secret.length() >= 16;
  }

  public void saveConfig(@Nullable String url, @Nullable String secret) {
    String cleanUrl = url != null ? url.trim() : "";
    String cleanSecret = secret != null ? secret.trim() : "";
    this.memUrl = cleanUrl;
    this.memSecret = cleanSecret;
    if (prefs != null) {
      SharedPreferences.Editor ed = prefs.edit();
      if (cleanUrl.isEmpty()) {
        ed.remove(KEY_SYNC_URL);
      } else {
        ed.putString(KEY_SYNC_URL, cleanUrl);
      }
      if (cleanSecret.isEmpty()) {
        ed.remove(KEY_APP_SECRET);
      } else {
        ed.putString(KEY_APP_SECRET, cleanSecret);
      }
      ed.apply();
    }
  }

  @Nullable
  public String getSessionToken() {
    if (prefs != null) {
      return prefs.getString(KEY_SESSION_TOKEN, null);
    }
    return memToken;
  }

  public void setSessionToken(@Nullable String token) {
    String clean = token != null && !token.trim().isEmpty() ? token.trim() : null;
    this.memToken = clean;
    if (prefs != null) {
      if (clean == null) {
        prefs.edit().remove(KEY_SESSION_TOKEN).apply();
      } else {
        prefs.edit().putString(KEY_SESSION_TOKEN, clean).apply();
      }
    }
  }

  public long getLastSyncEpochMs() {
    if (prefs != null) {
      return prefs.getLong(KEY_LAST_SYNC_EPOCH, 0L);
    }
    return memLastSyncEpoch;
  }

  @Nullable
  public String getLastSyncError() {
    if (prefs != null) {
      return prefs.getString(KEY_LAST_SYNC_ERROR, null);
    }
    return memLastSyncError;
  }

  public void recordSyncResult(long epochMs, @Nullable String error) {
    this.memLastSyncEpoch = epochMs;
    this.memLastSyncError = error;
    if (prefs != null) {
      SharedPreferences.Editor ed = prefs.edit().putLong(KEY_LAST_SYNC_EPOCH, epochMs);
      if (error == null || error.trim().isEmpty()) {
        ed.remove(KEY_LAST_SYNC_ERROR);
      } else {
        ed.putString(KEY_LAST_SYNC_ERROR, error.trim());
      }
      ed.apply();
    }
  }
}
