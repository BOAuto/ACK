/*
 * Copyright 2026 Christian Kierdorf
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package de.schliweb.makeacopy.ack.ui.courier;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import dagger.hilt.android.AndroidEntryPoint;
import de.schliweb.makeacopy.R;
import de.schliweb.makeacopy.ack.data.BosStoreRepository;
import de.schliweb.makeacopy.ack.data.CourierPartner;
import de.schliweb.makeacopy.ack.ui.common.BosUiUtils;
import de.schliweb.makeacopy.databinding.FragmentCourierTrackerBinding;
import javax.inject.Inject;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Interactive WebView screen serving two modes for a {@link CourierPartner}:
 *
 * <ol>
 *   <li><b>Configure Mode:</b> Courier user opens the partner's tracking portal URL, taps the
 *       docket/AWB input field on the live web page, and taps <i>Finalize Input</i> to capture its
 *       DOM CSS selector.
 *   <li><b>Track POD Mode:</b> Opens the saved tracking URL and automatically fills the saved
 *       docket/AWB number into the captured input field (dispatching framework input/change
 *       events).
 * </ol>
 */
@AndroidEntryPoint
public class CourierTrackingWebFragment extends Fragment {

  public static final String ARG_PARTNER_ID = "partner_id";
  public static final String ARG_TRACK_AWB = "track_awb";

  private static final String JS_CAPTURE_LISTENER =
      "(function() {if (window.__bosHookInstalled) return;window.__bosHookInstalled = true;function"
          + " esc(v){ return"
          + " (v||'').replace(/([!\"#$%&'()*+,./:;<=>?@\\[\\\\\\]^`{|}~])/g,'\\\\$1'); }function"
          + " buildSel(el){  if (!el || !el.tagName) return '';  if (el.id) return '#' +"
          + " esc(el.id);  var nm = el.getAttribute('name');  if (nm) return"
          + " el.tagName.toLowerCase() + '[name=\"' + nm.replace(/\"/g,'\\\\\"') + '\"]';  var ph ="
          + " el.getAttribute('placeholder');  if (ph) return el.tagName.toLowerCase() +"
          + " '[placeholder=\"' + ph.replace(/\"/g,'\\\\\"') + '\"]';  var parts = [];  var cur ="
          + " el;  while (cur && cur.nodeType === 1 && cur.tagName.toLowerCase() !== 'html') {   "
          + " var tag = cur.tagName.toLowerCase();    if (cur.id) { parts.unshift('#' +"
          + " esc(cur.id)); break; }    var sib = cur, idx = 1;    while ((sib ="
          + " sib.previousElementSibling) != null) {      if (sib.tagName === cur.tagName) idx++;  "
          + "  }    parts.unshift(tag + ':nth-of-type(' + idx + ')');    cur = cur.parentElement; "
          + " }  return parts.join(' > ');}function markEl(el){  if (!el || !el.tagName) return; "
          + " var tag = el.tagName.toLowerCase();  var type ="
          + " (el.getAttribute('type')||'text').toLowerCase();  if (tag !== 'input' && tag !=="
          + " 'textarea') return;  if (type === 'hidden' || type === 'submit' || type === 'button'"
          + " || type === 'checkbox' || type === 'radio') return;  if (window.__bosLastOutlined &&"
          + " window.__bosLastOutlined !== el) {    window.__bosLastOutlined.style.outline = '';  }"
          + "  el.style.outline = '3px solid #0B57D0';  window.__bosLastOutlined = el; "
          + " window.__bosSelectedSelector = buildSel(el);  window.__bosSelectedDesc = tag + (el.id"
          + " ? '#' + el.id : (el.name ? '[name=' + el.name + ']' : ''));"
          + "}document.addEventListener('focusin', function(e){ markEl(e.target); },"
          + " true);document.addEventListener('click', function(e){ markEl(e.target); }, true);"
          + "})();";

  private static final String JS_READ_SELECTED =
      "(function(){"
          + "var sel = window.__bosSelectedSelector || '';"
          + "var desc = window.__bosSelectedDesc || '';"
          + "if (!sel && document.activeElement) {"
          + "  var ae = document.activeElement;"
          + "  var t = (ae.tagName||'').toLowerCase();"
          + "  if (t === 'input' || t === 'textarea') {"
          + "    if (ae.id) sel = '#' + ae.id;"
          + "    else if (ae.name) sel = t + '[name=\"' + ae.name + '\"]';"
          + "    desc = t + (ae.id ? '#' + ae.id : (ae.name ? '[name=' + ae.name + ']' : ''));"
          + "  }"
          + "}"
          + "return JSON.stringify({selector: sel, desc: desc});"
          + "})();";

  @Inject BosStoreRepository storeRepository;

  private FragmentCourierTrackerBinding binding;
  private final Handler mainHandler = new Handler(Looper.getMainLooper());
  private CourierPartner partner;
  @Nullable private String trackAwb;
  private String currentLoadedUrl;

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    binding = FragmentCourierTrackerBinding.inflate(inflater, container, false);
    return binding.getRoot();
  }

  @SuppressLint("SetJavaScriptEnabled")
  @Override
  public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
    super.onViewCreated(view, savedInstanceState);
    BosUiUtils.applySystemBarInsets(view, binding.topAppBar, binding.containerFinalize, null);

    binding.topAppBar.setNavigationOnClickListener(
        v -> NavHostFragment.findNavController(this).popBackStack());

    Bundle args = getArguments();
    String partnerId = args != null ? args.getString(ARG_PARTNER_ID) : null;
    trackAwb = args != null ? args.getString(ARG_TRACK_AWB) : null;

    if (partnerId != null) {
      for (CourierPartner p : storeRepository.getCourierPartners()) {
        if (partnerId.equals(p.id)) {
          partner = p;
          break;
        }
      }
    }
    if (partner == null) {
      Toast.makeText(requireContext(), "Courier partner not found", Toast.LENGTH_SHORT).show();
      NavHostFragment.findNavController(this).popBackStack();
      return;
    }

    boolean isTrackMode = trackAwb != null && !trackAwb.trim().isEmpty();
    binding.topAppBar.setTitle(
        isTrackMode
            ? (partner.name + " • Track " + trackAwb)
            : (partner.name + " • Configure Tracking"));

    WebSettings settings = binding.webCourierTracker.getSettings();
    settings.setJavaScriptEnabled(true);
    settings.setDomStorageEnabled(true);
    settings.setUseWideViewPort(true);
    settings.setLoadWithOverviewMode(true);

    binding.webCourierTracker.setWebChromeClient(
        new WebChromeClient() {
          @Override
          public void onProgressChanged(WebView wv, int newProgress) {
            if (binding == null) return;
            if (newProgress < 100) {
              binding.progressWeb.setVisibility(View.VISIBLE);
              binding.progressWeb.setProgress(newProgress);
            } else {
              binding.progressWeb.setVisibility(View.GONE);
            }
          }
        });

    binding.webCourierTracker.setWebViewClient(
        new WebViewClient() {
          @Override
          public boolean shouldOverrideUrlLoading(WebView wv, WebResourceRequest request) {
            return false;
          }

          @Override
          public void onPageFinished(WebView wv, String url) {
            if (binding == null) return;
            currentLoadedUrl = url;
            if (isTrackMode) {
              scheduleAutoFillRetries();
            } else {
              injectSelectionCaptureListener();
            }
          }
        });

    if (isTrackMode) {
      binding.containerUrlBar.setVisibility(View.GONE);
      binding.containerFinalize.setVisibility(View.GONE);
      binding.textTrackerHint.setText(
          getString(R.string.bos_courier_tracker_track_hint, partner.name, trackAwb));
      if (partner.trackingUrl != null && !partner.trackingUrl.trim().isEmpty()) {
        loadNormalizedUrl(partner.trackingUrl);
      }
    } else {
      binding.containerUrlBar.setVisibility(View.VISIBLE);
      binding.containerFinalize.setVisibility(View.VISIBLE);
      binding.textTrackerHint.setText(R.string.bos_courier_tracker_setup_hint);
      if (partner.trackingUrl != null && !partner.trackingUrl.trim().isEmpty()) {
        binding.editTrackingUrl.setText(partner.trackingUrl);
        loadNormalizedUrl(partner.trackingUrl);
      }
      if (partner.inputTagDescription != null && !partner.inputTagDescription.isEmpty()) {
        binding.textSelectedInputPreview.setText("Saved input: " + partner.inputTagDescription);
      }
      binding.buttonLoadUrl.setOnClickListener(
          v -> {
            String rawUrl =
                binding.editTrackingUrl.getText() != null
                    ? binding.editTrackingUrl.getText().toString().trim()
                    : "";
            if (!rawUrl.isEmpty()) {
              loadNormalizedUrl(rawUrl);
            }
          });
      binding.buttonFinalizeInput.setOnClickListener(v -> finalizeSelectedInput());
    }
  }

  private void loadNormalizedUrl(@NonNull String rawUrl) {
    if (binding == null) return;
    String url = rawUrl.trim();
    if (!url.startsWith("http://") && !url.startsWith("https://")) {
      url = "https://" + url;
    }
    currentLoadedUrl = url;
    if (binding.editTrackingUrl.getText() == null
        || !url.equals(binding.editTrackingUrl.getText().toString().trim())) {
      binding.editTrackingUrl.setText(url);
    }
    binding.webCourierTracker.loadUrl(url);
  }

  private void injectSelectionCaptureListener() {
    if (binding == null) return;
    binding.webCourierTracker.evaluateJavascript(JS_CAPTURE_LISTENER, null);
    pollSelectionPreview();
  }

  private void pollSelectionPreview() {
    if (binding == null || !isAdded()) return;
    binding.webCourierTracker.evaluateJavascript(
        JS_READ_SELECTED,
        raw -> {
          if (binding == null) return;
          ParsedSelection sel = parseSelectionJson(raw);
          if (sel != null && !sel.selector.isEmpty()) {
            binding.textSelectedInputPreview.setText(
                "Selected input: " + (sel.desc.isEmpty() ? sel.selector : sel.desc));
          }
        });
    mainHandler.postDelayed(this::pollSelectionPreview, 800L);
  }

  private void finalizeSelectedInput() {
    if (binding == null || partner == null) return;
    String typedUrl =
        binding.editTrackingUrl.getText() != null
            ? binding.editTrackingUrl.getText().toString().trim()
            : "";
    final String finalUrl =
        (currentLoadedUrl != null && !currentLoadedUrl.isEmpty()) ? currentLoadedUrl : typedUrl;
    if (finalUrl.isEmpty()) {
      Toast.makeText(requireContext(), "Enter and load tracking URL first", Toast.LENGTH_SHORT)
          .show();
      return;
    }

    binding.webCourierTracker.evaluateJavascript(
        JS_READ_SELECTED,
        raw -> {
          if (binding == null || !isAdded()) return;
          ParsedSelection sel = parseSelectionJson(raw);
          if (sel == null || sel.selector.isEmpty()) {
            Toast.makeText(
                    requireContext(), R.string.bos_courier_tracker_no_input, Toast.LENGTH_SHORT)
                .show();
            return;
          }
          storeRepository.configureCourierPartnerTracking(
              partner.id, finalUrl, sel.selector, sel.desc.isEmpty() ? sel.selector : sel.desc);
          Toast.makeText(
                  requireContext(),
                  getString(R.string.bos_courier_tracker_saved, partner.name),
                  Toast.LENGTH_SHORT)
              .show();
          NavHostFragment.findNavController(this).popBackStack();
        });
  }

  private void scheduleAutoFillRetries() {
    autoFillOnce();
    mainHandler.postDelayed(this::autoFillOnce, 450L);
    mainHandler.postDelayed(this::autoFillOnce, 1250L);
  }

  private void autoFillOnce() {
    if (binding == null
        || partner == null
        || partner.inputSelector == null
        || trackAwb == null
        || trackAwb.trim().isEmpty()) {
      return;
    }
    String quotedSelector = JSONObject.quote(partner.inputSelector);
    String quotedAwb = JSONObject.quote(trackAwb.trim());
    String js =
        "(function(sel, val){var el = document.querySelector(sel);if (!el) return 'NOT_FOUND';var"
            + " proto = el.tagName === 'TEXTAREA' ? window.HTMLTextAreaElement.prototype :"
            + " window.HTMLInputElement.prototype;var d = proto ?"
            + " Object.getOwnPropertyDescriptor(proto, 'value') : null;if (d && d.set) {"
            + " d.set.call(el, val); } else { el.value = val; }el.focus();el.dispatchEvent(new"
            + " Event('input', {bubbles: true}));el.dispatchEvent(new Event('change', {bubbles:"
            + " true}));el.dispatchEvent(new KeyboardEvent('keyup', {bubbles: true}));return"
            + " 'FILLED';})("
            + quotedSelector
            + ","
            + quotedAwb
            + ");";
    binding.webCourierTracker.evaluateJavascript(js, null);
  }

  @Nullable
  private static ParsedSelection parseSelectionJson(@Nullable String raw) {
    if (raw == null || raw.equals("null") || raw.isEmpty()) return null;
    try {
      String unquoted = new org.json.JSONTokener(raw).nextValue().toString();
      JSONObject obj = new JSONObject(unquoted);
      return new ParsedSelection(obj.optString("selector", ""), obj.optString("desc", ""));
    } catch (JSONException | RuntimeException ex) {
      return null;
    }
  }

  private static final class ParsedSelection {
    final String selector;
    final String desc;

    ParsedSelection(String selector, String desc) {
      this.selector = selector;
      this.desc = desc;
    }
  }

  @Override
  public void onDestroyView() {
    mainHandler.removeCallbacksAndMessages(null);
    if (binding != null) {
      binding.webCourierTracker.destroy();
      binding = null;
    }
    super.onDestroyView();
  }
}
