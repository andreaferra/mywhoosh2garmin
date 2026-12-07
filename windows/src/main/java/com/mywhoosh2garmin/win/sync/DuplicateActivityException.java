package com.mywhoosh2garmin.win.sync;

import java.io.IOException;

public class DuplicateActivityException extends IOException {
    public DuplicateActivityException() {
        super("Attività già presente su Garmin Connect");
    }
}
