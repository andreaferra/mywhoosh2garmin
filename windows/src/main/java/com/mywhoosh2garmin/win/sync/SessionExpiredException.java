package com.mywhoosh2garmin.win.sync;

import java.io.IOException;

/** La sessione Garmin non è più valida: serve un nuovo login nella finestra. */
public class SessionExpiredException extends IOException {
    public SessionExpiredException(String message) {
        super(message);
    }
}
