package com.mywhoosh2garmin.win.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

public final class Json {

    public static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private Json() {}
}
