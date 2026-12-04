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

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import de.schliweb.makeacopy.ack.data.BosStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Pure Java HTTP + HMAC-SHA256 client communicating with {@code docs/apps_script/Code.gs} deployed
 * as a private Google Apps Script Web App.
 */
public class DriveAppsScriptClient {

  public interface HttpTransport {
    @NonNull
    String postJson(@NonNull String url, @NonNull String jsonBody) throws IOException;
  }

  private static final int CONNECT_TIMEOUT_MS = 15000;
  private static final int READ_TIMEOUT_MS = 45000;
  private static final int MAX_REDIRECTS = 4;

  private final DriveSyncConfig config;
  private final HttpTransport transport;
  private final Gson gson = new GsonBuilder().create();

  public DriveAppsScriptClient(@NonNull DriveSyncConfig config) {
    this(config, DriveAppsScriptClient::defaultPostJson);
  }

  public DriveAppsScriptClient(@NonNull DriveSyncConfig config, @NonNull HttpTransport transport) {
    this.config = config;
    this.transport = transport;
  }

  @NonNull
  public DriveSyncModels.PingResponse ping() throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    String resp = signedPost("ping", "", body);
    DriveSyncModels.PingResponse parsed = gson.fromJson(resp, DriveSyncModels.PingResponse.class);
    if (parsed == null) {
      throw new IOException("Empty ping response from Apps Script");
    }
    return parsed;
  }

  @NonNull
  public DriveSyncModels.StoreResponse login(@NonNull String phone, @NonNull String passcode)
      throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("phone", phone.trim());
    body.put("passcode", passcode.trim());
    String payloadHash = DriveSyncModels.sha256Hex(phone.trim() + "|" + passcode.trim());
    String resp = signedPost("login", phone.trim(), payloadHash, body);
    return parseStoreResponse(resp);
  }

  @NonNull
  public DriveSyncModels.StoreResponse pullStore(@Nullable String actorPhone) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    requireSessionToken(body);
    String resp = signedPost("pullStore", safePhone(actorPhone), "", body);
    return parseStoreResponse(resp);
  }

  @NonNull
  public DriveSyncModels.StoreResponse pushStore(
      @NonNull BosStore store, @Nullable String actorPhone) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    requireSessionToken(body);
    body.put("store", store);
    String storeJson = gson.toJson(store);
    String payloadHash = DriveSyncModels.sha256Hex(storeJson);
    String resp = signedPost("pushStore", safePhone(actorPhone), payloadHash, body);
    return parseStoreResponse(resp);
  }

  @NonNull
  public DriveSyncModels.UploadFileResponse uploadFile(
      @Nullable String actorPhone,
      @NonNull String taskId,
      @NonNull String segment,
      @NonNull String financialYear,
      @NonNull String folderKind,
      @NonNull String fileName,
      @NonNull String mimeType,
      @NonNull byte[] bytes)
      throws IOException {
    return uploadFile(
        actorPhone, taskId, segment, financialYear, folderKind, null, fileName, mimeType, bytes);
  }

  @NonNull
  public DriveSyncModels.UploadFileResponse uploadFile(
      @Nullable String actorPhone,
      @NonNull String taskId,
      @NonNull String segment,
      @NonNull String financialYear,
      @NonNull String folderKind,
      @Nullable String docRole,
      @NonNull String fileName,
      @NonNull String mimeType,
      @NonNull byte[] bytes)
      throws IOException {
    String base64 = Base64.getEncoder().encodeToString(bytes);
    Map<String, Object> body = new LinkedHashMap<>();
    requireSessionToken(body);
    body.put("taskId", taskId);
    body.put("segment", segment);
    body.put("financialYear", financialYear);
    body.put("folderKind", folderKind);
    if (docRole != null && !docRole.trim().isEmpty()) {
      body.put("docRole", docRole.trim());
    }
    body.put("fileName", fileName);
    body.put("mimeType", mimeType);
    body.put("base64Data", base64);

    String payloadHash =
        DriveSyncModels.sha256Hex(taskId + "|" + segment + "|" + financialYear + "|" + fileName);
    String resp = signedPost("uploadFile", safePhone(actorPhone), payloadHash, body);
    DriveSyncModels.UploadFileResponse parsed =
        gson.fromJson(resp, DriveSyncModels.UploadFileResponse.class);
    if (parsed == null) {
      throw new IOException("Empty uploadFile response");
    }
    return parsed;
  }

  @NonNull
  public DriveSyncModels.DownloadFileResponse downloadFile(
      @Nullable String actorPhone, @NonNull String fileId) throws IOException {
    Map<String, Object> body = new LinkedHashMap<>();
    requireSessionToken(body);
    body.put("fileId", fileId);
    String payloadHash = DriveSyncModels.sha256Hex(fileId);
    String resp = signedPost("downloadFile", safePhone(actorPhone), payloadHash, body);
    DriveSyncModels.DownloadFileResponse parsed =
        gson.fromJson(resp, DriveSyncModels.DownloadFileResponse.class);
    if (parsed == null) {
      throw new IOException("Empty downloadFile response");
    }
    return parsed;
  }

  private void requireSessionToken(Map<String, Object> body) throws IOException {
    String tok = config.getSessionToken();
    if (tok == null || tok.trim().isEmpty()) {
      throw new IOException("No active cloud session token; log in again with internet access.");
    }
    body.put("sessionToken", tok.trim());
  }

  private String signedPost(
      @NonNull String action, @NonNull String payloadHash, @NonNull Map<String, Object> body)
      throws IOException {
    return signedPost(action, "", payloadHash, body);
  }

  private String signedPost(
      @NonNull String action,
      @NonNull String actorPhone,
      @NonNull String payloadHash,
      @NonNull Map<String, Object> body)
      throws IOException {
    if (!config.isConfigured()) {
      throw new IOException("Google Drive Sync URL or Secret not configured.");
    }
    long ts = System.currentTimeMillis();
    String nonce = UUID.randomUUID().toString();
    String canonical = action + "|" + ts + "|" + nonce + "|" + actorPhone + "|" + payloadHash;
    String sig = DriveSyncModels.computeHmacSha256Hex(config.getAppSecret(), canonical);

    body.put("action", action);
    body.put("ts", ts);
    body.put("nonce", nonce);
    body.put("actorPhone", actorPhone);
    body.put("payloadHash", payloadHash);
    body.put("sig", sig);

    String jsonBody = gson.toJson(body);
    return transport.postJson(config.getSyncUrl(), jsonBody);
  }

  @NonNull
  private DriveSyncModels.StoreResponse parseStoreResponse(String resp) throws IOException {
    DriveSyncModels.StoreResponse parsed = gson.fromJson(resp, DriveSyncModels.StoreResponse.class);
    if (parsed == null) {
      throw new IOException("Empty store response from Apps Script");
    }
    return parsed;
  }

  private static String safePhone(@Nullable String p) {
    return p != null ? p.trim() : "";
  }

  /**
   * Executes HTTP POST and follows Google Apps Script 301/302/303 redirects via GET across {@code
   * script.google.com -> script.googleusercontent.com}.
   */
  @NonNull
  public static String defaultPostJson(@NonNull String urlStr, @NonNull String jsonBody)
      throws IOException {
    URL url = URI.create(urlStr).toURL();
    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
    conn.setInstanceFollowRedirects(false);
    conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
    conn.setReadTimeout(READ_TIMEOUT_MS);
    conn.setRequestMethod("POST");
    conn.setDoOutput(true);
    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
    conn.setRequestProperty("Accept", "application/json");

    byte[] outBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
    conn.setFixedLengthStreamingMode(outBytes.length);
    try (OutputStream os = conn.getOutputStream()) {
      os.write(outBytes);
      os.flush();
    }

    int code = conn.getResponseCode();
    int hops = 0;
    while ((code == HttpURLConnection.HTTP_MOVED_TEMP
            || code == HttpURLConnection.HTTP_MOVED_PERM
            || code == HttpURLConnection.HTTP_SEE_OTHER
            || code == 307
            || code == 308)
        && hops < MAX_REDIRECTS) {
      String location = conn.getHeaderField("Location");
      conn.disconnect();
      if (location == null || location.trim().isEmpty()) {
        throw new IOException("Redirect without Location header (HTTP " + code + ")");
      }
      URL nextUrl = URI.create(location.trim()).toURL();
      conn = (HttpURLConnection) nextUrl.openConnection();
      conn.setInstanceFollowRedirects(false);
      conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
      conn.setReadTimeout(READ_TIMEOUT_MS);
      // Google Apps Script executes doPost first and redirects 302 -> script.googleusercontent.com
      // to serve the JSON output over GET.
      conn.setRequestMethod("GET");
      conn.setRequestProperty("Accept", "application/json");
      code = conn.getResponseCode();
      hops++;
    }

    InputStream stream = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
    try {
      String text = stream != null ? readAllUtf8(stream) : "";
      if (code < 200 || code >= 300) {
        throw new IOException("HTTP " + code + ": " + text);
      }
      return text;
    } finally {
      if (stream != null) stream.close();
      conn.disconnect();
    }
  }

  private static String readAllUtf8(InputStream is) throws IOException {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    byte[] chunk = new byte[8192];
    int n;
    while ((n = is.read(chunk)) != -1) {
      buffer.write(chunk, 0, n);
    }
    return buffer.toString(StandardCharsets.UTF_8);
  }
}
