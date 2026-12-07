package com.mywhoosh2garmin.win.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.StandardOpenOption;

/** Evita due copie dell'app in esecuzione (due sync in parallelo sullo stesso puntatore). */
public final class SingleInstance {

    private static FileChannel channel;
    private static FileLock lock; // tenuto per tutta la vita del processo

    private SingleInstance() {}

    public static synchronized boolean acquire() {
        try {
            channel = FileChannel.open(AppPaths.lockFile(), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            lock = channel.tryLock();
            return lock != null;
        } catch (IOException | OverlappingFileLockException e) {
            return false;
        }
    }
}
