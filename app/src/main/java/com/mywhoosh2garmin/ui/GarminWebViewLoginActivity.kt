package com.mywhoosh2garmin.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import com.mywhoosh2garmin.network.GARMIN_REDIRECT_PREFIX
import com.mywhoosh2garmin.network.GARMIN_WEBVIEW_LOGIN_URL

/**
 * Login Garmin in una WebView.
 *
 * Dove si trova il service ticket (fonti pubbliche sul flusso mobile di Garmin): è il campo JSON
 * `serviceTicketId` nella RISPOSTA della chiamata POST `/mobile/api/login` (o `/mobile/api/mfa/verifyCode`)
 * fatta dalla pagina di login, non un parametro di redirect. Per questo si inietta uno script che
 * intercetta fetch/XHR e inoltra il ticket all'app. Come ripiego si controlla anche un eventuale
 * redirect verso GARMIN_REDIRECT_PREFIX con `serviceTicketId=` / `ticket=` / "ST-…" nell'URL.
 *
 * Risultato:
 *   RESULT_OK       → Intent con EXTRA_SERVICE_TICKET
 *   RESULT_CANCELED → annullato o fallito (EXTRA_ERROR_MESSAGE opzionale)
 */
class GarminWebViewLoginActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SERVICE_TICKET = "garmin_service_ticket"
        const val EXTRA_ERROR_MESSAGE  = "garmin_error_message"

        private val TICKET_REGEX = Regex("""^ST-[A-Za-z0-9._-]{8,}$""")
        private val TICKET_IN_URL = Regex("""ST-[A-Za-z0-9._-]{8,}""")

        /** Intercetta le risposte JSON di login e passa serviceTicketId al ponte nativo. */
        private const val HOOK_JS = """
(function () {
  if (window.__mw2gHooked) return;
  window.__mw2gHooked = true;
  function inspect(url, text) {
    try {
      if (!url) return;
      var u = String(url);
      if (u.indexOf('/mobile/api/login') === -1 && u.indexOf('/mobile/api/mfa/verifyCode') === -1) return;
      var j = JSON.parse(text);
      if (j && j.serviceTicketId) { MW2G.onServiceTicket(String(j.serviceTicketId)); }
    } catch (e) {}
  }
  var origFetch = window.fetch;
  if (origFetch) {
    window.fetch = function () {
      var args = arguments;
      var u = (args[0] && args[0].url) ? args[0].url : String(args[0]);
      return origFetch.apply(this, args).then(function (resp) {
        try { resp.clone().text().then(function (t) { inspect(u, t); }); } catch (e) {}
        return resp;
      });
    };
  }
  var origOpen = XMLHttpRequest.prototype.open;
  XMLHttpRequest.prototype.open = function (method, url) {
    this.__mw2gUrl = url;
    return origOpen.apply(this, arguments);
  };
  var origSend = XMLHttpRequest.prototype.send;
  XMLHttpRequest.prototype.send = function () {
    var xhr = this;
    xhr.addEventListener('load', function () {
      try { inspect(xhr.__mw2gUrl, xhr.responseText); } catch (e) {}
    });
    return origSend.apply(this, arguments);
  };
})();
"""
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private var finished = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Sessione pulita: evita di restare loggati con un account Garmin precedente
        CookieManager.getInstance().removeAllCookies(null)

        val container = FrameLayout(this)

        progressBar = ProgressBar(this).apply {
            isIndeterminate = true
            visibility = View.VISIBLE
        }

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true // obbligatorio per la pagina SSO
            settings.domStorageEnabled = true
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/124.0.0.0 Mobile Safari/537.36"
            webViewClient = GarminWebViewClient()
            addJavascriptInterface(TicketBridge(), "MW2G")
        }

        container.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        container.addView(
            progressBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        setContentView(container)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    setResult(Activity.RESULT_CANCELED)
                    finish()
                }
            }
        })

        webView.loadUrl(GARMIN_WEBVIEW_LOGIN_URL)
    }

    override fun onDestroy() {
        webView.removeJavascriptInterface("MW2G")
        webView.destroy()
        super.onDestroy()
    }

    // ── Ponte JS → nativo ────────────────────────────────────────────────────

    inner class TicketBridge {
        @JavascriptInterface
        fun onServiceTicket(ticket: String) {
            // Chiamato su un thread della WebView
            runOnUiThread { finishWithTicket(ticket) }
        }
    }

    // ── WebViewClient ────────────────────────────────────────────────────────

    private inner class GarminWebViewClient : WebViewClient() {

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            progressBar.visibility = View.VISIBLE
            if (url.startsWith(GARMIN_REDIRECT_PREFIX)) handleRedirect(url)
        }

        override fun onPageFinished(view: WebView, url: String) {
            progressBar.visibility = View.GONE
            // Inietta lo script solo su pagine garmin.com (il ponte JS non va esposto ad altri siti)
            if (isGarminHost(url)) view.evaluateJavascript(HOOK_JS, null)
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (url.startsWith(GARMIN_REDIRECT_PREFIX)) {
                handleRedirect(url)
                return true
            }
            // Naviga solo dentro garmin.com
            return !isGarminHost(url)
        }
    }

    private fun isGarminHost(url: String): Boolean {
        val host = Uri.parse(url).host ?: return false
        return host == "garmin.com" || host.endsWith(".garmin.com")
    }

    // ── Estrazione ticket ────────────────────────────────────────────────────

    private fun handleRedirect(url: String) {
        val uri = Uri.parse(url)
        val ticket = uri.getQueryParameter("serviceTicketId")
            ?: uri.getQueryParameter("ticket")
            ?: TICKET_IN_URL.find(url)?.value
        if (ticket != null) {
            finishWithTicket(ticket)
        } else {
            fail("Redirect Garmin senza service ticket: $url")
        }
    }

    private fun finishWithTicket(ticket: String) {
        if (finished) return
        if (!TICKET_REGEX.matches(ticket)) {
            fail("Service ticket in formato inatteso")
            return
        }
        finished = true
        setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_SERVICE_TICKET, ticket))
        finish()
    }

    private fun fail(message: String) {
        if (finished) return
        finished = true
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_ERROR_MESSAGE, message))
        finish()
    }
}
