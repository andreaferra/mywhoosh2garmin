package com.mywhoosh2garmin.win.core;

import com.sun.jna.platform.win32.Crypt32Util;

/** Cifra i token su disco. Su Windows usa DPAPI: il file è leggibile solo dal tuo utente Windows. */
public interface DataProtector {

    byte[] protect(byte[] data);

    byte[] unprotect(byte[] data);

    String name();

    static DataProtector forCurrentOs() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.startsWith("windows")) return new Dpapi();
        AppLog.warn("Sistema non Windows: i token vengono salvati SENZA cifratura (solo per sviluppo)");
        return new Plain();
    }

    final class Dpapi implements DataProtector {
        @Override
        public byte[] protect(byte[] data) {
            return Crypt32Util.cryptProtectData(data);
        }

        @Override
        public byte[] unprotect(byte[] data) {
            return Crypt32Util.cryptUnprotectData(data);
        }

        @Override
        public String name() {
            return "DPAPI";
        }
    }

    /** Solo per sviluppo/test fuori da Windows. */
    final class Plain implements DataProtector {
        @Override
        public byte[] protect(byte[] data) {
            return data.clone();
        }

        @Override
        public byte[] unprotect(byte[] data) {
            return data.clone();
        }

        @Override
        public String name() {
            return "nessuna";
        }
    }
}
