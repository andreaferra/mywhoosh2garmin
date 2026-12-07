package com.mywhoosh2garmin.win.sync;

import java.io.IOException;

/** Dove vanno le attività (Garmin Connect). */
public interface ActivityUploader {

    boolean isLoggedIn();

    /** Rinnova la sessione se serve. @throws SessionExpiredException se serve un nuovo login */
    void ensureSession() throws IOException;

    /**
     * @return ID dell'attività creata
     * @throws DuplicateActivityException se l'attività è già presente
     * @throws SessionExpiredException se serve un nuovo login
     */
    String upload(byte[] fit, String fileName) throws IOException;
}
