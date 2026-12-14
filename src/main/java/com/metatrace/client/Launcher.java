package com.metatrace.client;

/**
 * Non-Application main launcher so fat JARs and jpackage installers on both macOS and Windows
 * launch JavaFX cleanly without requiring module-path hacks.
 */
public final class Launcher {
    public static void main(String[] args) {
        MetaTraceApp.main(args);
    }
}
