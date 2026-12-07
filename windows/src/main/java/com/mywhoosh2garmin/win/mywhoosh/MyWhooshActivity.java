package com.mywhoosh2garmin.win.mywhoosh;

public record MyWhooshActivity(
        String id,
        String name,
        long startTime,
        int durationSeconds,
        double distanceMeters,
        Integer avgPowerWatts,
        Integer avgHeartRate,
        String fitFileUrl) {
}
