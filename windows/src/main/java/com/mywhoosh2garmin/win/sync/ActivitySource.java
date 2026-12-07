package com.mywhoosh2garmin.win.sync;

import com.mywhoosh2garmin.win.mywhoosh.MyWhooshActivity;

import java.io.IOException;
import java.util.List;

/** Da dove arrivano le attività (MyWhoosh). Interfaccia per poter testare la sync con dati finti. */
public interface ActivitySource {

    boolean isLoggedIn();

    /** Dalla più recente alla meno recente. */
    List<MyWhooshActivity> recentActivities(int pageSize) throws IOException;

    byte[] downloadFit(MyWhooshActivity activity) throws IOException;
}
