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
    public static final int MIN_KILLS_PER_TRIGGER = 0;
    public static final int MAX_KILLS_PER_TRIGGER = 10000;
    public static final int DEFAULT_KILLS_PER_TRIGGER = 3;
    public static final boolean DEFAULT_ALWAYS_TRIGGER_ON_BOSS = true;
    public static final int MIN_COOLDOWN_TICKS_OVERRIDE = -1;
    public static final int MAX_COOLDOWN_TICKS_OVERRIDE = 12000;
    public static final int DEFAULT_COOLDOWN_TICKS_OVERRIDE = -1;

    private static final Logger LOGGER = LogManager.getLogger("TacZMeshLoader");
    private static final Path FILE = Paths.get("config", "taczmeshloader-common.properties");

    private static volatile boolean explosionDestroyBlocks = DEFAULT_EXPLOSION_DESTROY_BLOCKS;
    private static volatile boolean burnIgniteBlocks = DEFAULT_BURN_IGNITE_BLOCKS;
    private static volatile int killsPerTrigger = DEFAULT_KILLS_PER_TRIGGER;
    private static volatile boolean alwaysTriggerOnBoss = DEFAULT_ALWAYS_TRIGGER_ON_BOSS;
    private static volatile int cooldownTicksOverride = DEFAULT_COOLDOWN_TICKS_OVERRIDE;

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
                killsPerTrigger = DEFAULT_KILLS_PER_TRIGGER;
                alwaysTriggerOnBoss = DEFAULT_ALWAYS_TRIGGER_ON_BOSS;
                cooldownTicksOverride = DEFAULT_COOLDOWN_TICKS_OVERRIDE;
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
            killsPerTrigger = clampKillsPerTrigger(parseInt(p.getProperty("kills_per_trigger"), DEFAULT_KILLS_PER_TRIGGER));
            alwaysTriggerOnBoss = parseBool(p.getProperty("always_trigger_on_boss"), DEFAULT_ALWAYS_TRIGGER_ON_BOSS);
            cooldownTicksOverride = clampCooldownTicksOverride(parseInt(p.getProperty("cooldown_ticks_override"), DEFAULT_COOLDOWN_TICKS_OVERRIDE));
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

    private static int parseInt(String v, int def) {
        if (v == null) return def;
        try {
            return Integer.parseInt(v.trim().replace("\"", ""));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    public static int clampKillsPerTrigger(int value) {
        return Math.max(MIN_KILLS_PER_TRIGGER, Math.min(MAX_KILLS_PER_TRIGGER, value));
    }

    public static int clampCooldownTicksOverride(int value) {
        return Math.max(MIN_COOLDOWN_TICKS_OVERRIDE, Math.min(MAX_COOLDOWN_TICKS_OVERRIDE, value));
    }

    public static int killsPerTrigger() {
        refresh();
        return killsPerTrigger;
    }

    public static boolean alwaysTriggerOnBoss() {
        refresh();
        return alwaysTriggerOnBoss;
    }

    public static int cooldownTicksOverride() {
        refresh();
        return cooldownTicksOverride;
    }

    public static boolean explosionDestroyBlocks() {
        refresh();
        return explosionDestroyBlocks;
    }

    public static boolean burnIgniteBlocks() {
        refresh();
        return burnIgniteBlocks;
    }

    public static void setKillsPerTrigger(int value) {
        killsPerTrigger = clampKillsPerTrigger(value);
    }

    public static void setAlwaysTriggerOnBoss(boolean value) {
        alwaysTriggerOnBoss = value;
    }

    public static void setCooldownTicksOverride(int value) {
        cooldownTicksOverride = clampCooldownTicksOverride(value);
    }

    public static void setExplosionDestroyBlocks(boolean value) {
        explosionDestroyBlocks = value;
    }

    public static void setBurnIgniteBlocks(boolean value) {
        burnIgniteBlocks = value;
    }

    public static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            String text = String.join("\n",
                    "# TacZ Mesh Loader common gameplay settings.",
                    "explosion_destroy_blocks=" + explosionDestroyBlocks,
                    "burn_ignite_blocks=" + burnIgniteBlocks,
                    "kills_per_trigger=" + killsPerTrigger,
                    "always_trigger_on_boss=" + alwaysTriggerOnBoss,
                    "cooldown_ticks_override=" + cooldownTicksOverride,
                    "");
            Files.writeString(FILE, text, StandardCharsets.UTF_8);
            lastModified = Files.getLastModifiedTime(FILE).toMillis();
            lastCheck = System.currentTimeMillis();
        } catch (Throwable t) {
            LOGGER.warn("[TacZMeshLoader] Failed to save {}: {}", FILE, t.toString());
        }
    }
}
