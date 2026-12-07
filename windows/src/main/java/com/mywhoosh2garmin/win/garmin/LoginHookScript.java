package com.mywhoosh2garmin.win.garmin;

/**
 * Script iniettato nella pagina di login Garmin: intercetta le risposte JSON di
 * /mobile/api/login e /mobile/api/mfa/verifyCode (fetch e XHR) e consegna `serviceTicketId`
 * a Java tramite la funzione JS passata. Usato sia dal browser JCEF sia dalla WebView JavaFX.
 * Idempotente: iniettarlo più volte nella stessa pagina non fa danni.
 */
public final class LoginHookScript {

    private LoginHookScript() {}

    /** @param deliverFunctionJs espressione JS di una funzione che riceve il ticket, es. "function (t) { ... }" */
    public static String build(String deliverFunctionJs) {
        return """
                (function () {
                  if (window.__mw2gHooked) return;
                  window.__mw2gHooked = true;
                  var deliver = %s;
                  function inspect(url, text) {
                    try {
                      if (!url) return;
                      var u = String(url);
                      if (u.indexOf('/mobile/api/login') === -1 && u.indexOf('/mobile/api/mfa/verifyCode') === -1) return;
                      var j = JSON.parse(text);
                      if (j && j.serviceTicketId) { deliver(String(j.serviceTicketId)); }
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
                """.formatted(deliverFunctionJs);
    }

    /** Prefisso del messaggio inviato da JS a Java nel browser JCEF (window.cefQuery). */
    public static final String CEF_PREFIX = "mw2g-ticket:";

    /** Versione per JCEF: consegna tramite il message router di CEF. */
    public static String forCef() {
        return build("function (t) { if (window.cefQuery) { window.cefQuery({request: '" + CEF_PREFIX
                + "' + t, onSuccess: function () {}, onFailure: function () {}}); } }");
    }

    /** Versione per la WebView JavaFX: consegna tramite l'oggetto Java esposto come MW2G. */
    public static String forJavaFx() {
        return build("function (t) { MW2G.onServiceTicket(t); }");
    }
}
