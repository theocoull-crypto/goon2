package com.ngrok;

/**
 * Loads ngrok's native code from the app's own libraries.
 *
 * ngrok looks for it in a JAR file, which only works for one kind of processor per app. Its failed attempt is harmless:
 * the code is already there by then.
 */
public final class AndroidNgrok {
    private AndroidNgrok() {}

    public static void load() {
        System.loadLibrary("ngrok_java");
        Runtime.init(Runtime.getLogger());
    }
}
