package com.example.taczmeshloader.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Properties;

/**
 * Lightweight common gameplay settings ({@code config/taczmeshloader-common.properties}).
 * Reads lazily only when the file exists so headless tests and default environments run cleanly
 * with safe non-destructive defaults.
 */
public final class TmlCommonConfig {

    public static final boolean DEFAULT_EXPLOSION_DESTROY_BLOCKS = false;
    public static final boolean DEFAULT_BURN_IGNITE_BLOCKS = false;

    private static final Logger LOGGER = LogManager.getLogger("TacZMeshLoader");
    private static final Path FILE = Paths.get("config", "taczmeshloader-common.properties");

    private static volatile boolean explosionDestroyBlocks = DEFAULT_EXPLOSION_DESTROY_BLOCKS;
    private static volatile boolean burnIgniteBlocks = DEFAULT_BURN_IGNITE_BLOCKS;

    private static long lastCheck = 0L;
    private static long lastModified = Long.MIN_VALUE;

    private TmlCommonConfig() {}

    private static void refresh() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 2000L) return;
        lastCheck = now;
        try {
            if (!Files.exists(FILE)) {
                explosionDestroyBlocks = DEFAULT_EXPLOSION_DESTROY_BLOCKS;
                burnIgniteBlocks = DEFAULT_BURN_IGNITE_BLOCKS;
                lastModified = Long.MIN_VALUE;
                return;
            }
            long modified = Files.getLastModifiedTime(FILE).toMillis();
            if (modified == lastModified) return;
            lastModified = modified;

            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
                p.load(r);
            }
            explosionDestroyBlocks = parseBool(p.getProperty("explosion_destroy_blocks"), DEFAULT_EXPLOSION_DESTROY_BLOCKS);
            burnIgniteBlocks = parseBool(p.getProperty("burn_ignite_blocks"), DEFAULT_BURN_IGNITE_BLOCKS);
        } catch (Throwable t) {
            LOGGER.warn("[TacZMeshLoader] Failed to read {}: {}", FILE, t.toString());
        }
    }

    private static boolean parseBool(String v, boolean def) {
        if (v == null) return def;
        String s = v.trim().replace("\"", "").toLowerCase(Locale.ROOT);
        if ("true".equals(s)) return true;
        if ("false".equals(s)) return false;
        return def;
    }

    public static boolean explosionDestroyBlocks() {
        refresh();
        return explosionDestroyBlocks;
    }

    public static boolean burnIgniteBlocks() {
        refresh();
        return burnIgniteBlocks;
    }
}
