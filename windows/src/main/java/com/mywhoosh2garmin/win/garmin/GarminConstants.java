package com.mywhoosh2garmin.win.garmin;

import java.util.List;

/**
 * Costanti del flusso di login "mobile" di Garmin, le stesse della versione Android.
 * L'API è non ufficiale: se Garmin cambia il flusso, si interviene qui e in GarminLoginWindow.
 */
public final class GarminConstants {

    private GarminConstants() {}

    /** Client ID DI provati in ordine; il refresh usa quello che ha funzionato. */
    public static final List<String> DI_CLIENT_IDS = List.of(
            "GARMIN_CONNECT_MOBILE_ANDROID_DI_2025Q2",
            "GARMIN_CONNECT_MOBILE_ANDROID_DI_2024Q4",
            "GARMIN_CONNECT_MOBILE_ANDROID_DI");

    public static final String DI_TOKEN_URL = "https://diauth.garmin.com/di-oauth2-service/oauth/token";

    public static final String DI_GRANT_TYPE_SERVICE_TICKET =
            "https://connectapi.garmin.com/di-oauth2-service/oauth/grant/service_ticket";

    public static final String UPLOAD_URL = "https://connectapi.garmin.com/upload-service/upload/.fit";

    public static final String SERVICE_URL = "https://mobile.integration.garmin.com/gcm/android";

    public static final String USER_AGENT = "GCM-Android-5.23";
    public static final String X_USER_AGENT =
            "com.garmin.android.apps.connectmobile/5.23; ; Google/sdk_gphone64_arm64/google; Android/33; Dalvik/2.1.0";

    /** Pagina di login mostrata nella WebView. */
    public static final String LOGIN_URL = "https://sso.garmin.com/mobile/sso/en_US/sign-in"
            + "?clientId=GCM_ANDROID_DARK&service=" + SERVICE_URL;

    /** User agent della WebView: la pagina di login mobile si aspetta un browser Android. */
    public static final String WEBVIEW_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0.0.0 Mobile Safari/537.36";
}
