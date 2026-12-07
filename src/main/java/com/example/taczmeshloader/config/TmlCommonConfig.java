package com.example.taczmeshloader.config;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * Common Forge configuration for TacZMeshLoader gameplay tuning.
 * Saved to config/taczmeshloader-common.toml so players can edit it directly or via the Mods config GUI.
 */
public final class TmlCommonConfig {
    public static final int MIN_KILLS_PER_TRIGGER = 0;
    public static final int MAX_KILLS_PER_TRIGGER = 10000;
    public static final int DEFAULT_KILLS_PER_TRIGGER = 3;
    public static final boolean DEFAULT_ALWAYS_TRIGGER_ON_BOSS = true;
    public static final int MIN_COOLDOWN_TICKS_OVERRIDE = -1;
    public static final int MAX_COOLDOWN_TICKS_OVERRIDE = 12000;
    public static final int DEFAULT_COOLDOWN_TICKS_OVERRIDE = -1;
    public static final boolean DEFAULT_EXPLOSION_DESTROY_BLOCKS = false;
    public static final boolean DEFAULT_BURN_IGNITE_BLOCKS = false;

    public static final ForgeConfigSpec SPEC;

    private static final ForgeConfigSpec.IntValue KILLS_PER_TRIGGER;
    private static final ForgeConfigSpec.BooleanValue ALWAYS_TRIGGER_ON_BOSS;
    private static final ForgeConfigSpec.IntValue COOLDOWN_TICKS_OVERRIDE;
    private static final ForgeConfigSpec.BooleanValue EXPLOSION_DESTROY_BLOCKS;
    private static final ForgeConfigSpec.BooleanValue BURN_IGNITE_BLOCKS;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.comment("TacZMeshLoader common gameplay settings (config/taczmeshloader-common.toml)").push("killfx");

        KILLS_PER_TRIGGER = builder
                .comment(
                        "Trigger KillFX once every N qualifying kills per player.",
                        "0 = disable KillFX, 1 = trigger on every kill, 3 = trigger every 3 kills (default).")
                .defineInRange("kills_per_trigger", DEFAULT_KILLS_PER_TRIGGER,
                        MIN_KILLS_PER_TRIGGER, MAX_KILLS_PER_TRIGGER);

        ALWAYS_TRIGGER_ON_BOSS = builder
                .comment("If true, boss kills trigger KillFX immediately without waiting for the N-kill interval.")
                .define("always_trigger_on_boss", DEFAULT_ALWAYS_TRIGGER_ON_BOSS);

        COOLDOWN_TICKS_OVERRIDE = builder
                .comment(
                        "Optional global KillFX cooldown override in ticks (20 ticks = 1 second).",
                        "-1 = use each gun's configured cooldown_ticks, >=0 = force this cooldown for all guns.")
                .defineInRange("cooldown_ticks_override", DEFAULT_COOLDOWN_TICKS_OVERRIDE,
                        MIN_COOLDOWN_TICKS_OVERRIDE, MAX_COOLDOWN_TICKS_OVERRIDE);

        builder.pop();

        builder.comment("Data-driven special projectile terrain interaction rules").push("projectile_effects");

        EXPLOSION_DESTROY_BLOCKS = builder
                .comment("If true, data-driven explosive projectiles/arrows can destroy terrain blocks. Default: false (safe).")
                .define("explosion_destroy_blocks", DEFAULT_EXPLOSION_DESTROY_BLOCKS);

        BURN_IGNITE_BLOCKS = builder
                .comment("If true, data-driven incendiary projectiles/arrows can place fire blocks on terrain. Default: false (safe).")
                .define("burn_ignite_blocks", DEFAULT_BURN_IGNITE_BLOCKS);

        builder.pop();
        SPEC = builder.build();
    }

    private TmlCommonConfig() {
    }

    public static int clampKillsPerTrigger(int value) {
        return Math.max(MIN_KILLS_PER_TRIGGER, Math.min(MAX_KILLS_PER_TRIGGER, value));
    }

    public static int clampCooldownTicksOverride(int value) {
        return Math.max(MIN_COOLDOWN_TICKS_OVERRIDE, Math.min(MAX_COOLDOWN_TICKS_OVERRIDE, value));
    }

    public static int killsPerTrigger() {
        try {
            return SPEC != null && SPEC.isLoaded() ? KILLS_PER_TRIGGER.get() : DEFAULT_KILLS_PER_TRIGGER;
        } catch (Throwable ignored) {
            return DEFAULT_KILLS_PER_TRIGGER;
        }
    }

    public static void setKillsPerTrigger(int value) {
        if (SPEC != null && SPEC.isLoaded()) {
            KILLS_PER_TRIGGER.set(clampKillsPerTrigger(value));
        }
    }

    public static boolean alwaysTriggerOnBoss() {
        try {
            return SPEC != null && SPEC.isLoaded() ? ALWAYS_TRIGGER_ON_BOSS.get() : DEFAULT_ALWAYS_TRIGGER_ON_BOSS;
        } catch (Throwable ignored) {
            return DEFAULT_ALWAYS_TRIGGER_ON_BOSS;
        }
    }

    public static void setAlwaysTriggerOnBoss(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            ALWAYS_TRIGGER_ON_BOSS.set(value);
        }
    }

    public static int cooldownTicksOverride() {
        try {
            return SPEC != null && SPEC.isLoaded() ? COOLDOWN_TICKS_OVERRIDE.get() : DEFAULT_COOLDOWN_TICKS_OVERRIDE;
        } catch (Throwable ignored) {
            return DEFAULT_COOLDOWN_TICKS_OVERRIDE;
        }
    }

    public static void setCooldownTicksOverride(int value) {
        if (SPEC != null && SPEC.isLoaded()) {
            COOLDOWN_TICKS_OVERRIDE.set(clampCooldownTicksOverride(value));
        }
    }

    public static boolean explosionDestroyBlocks() {
        try {
            return SPEC != null && SPEC.isLoaded() ? EXPLOSION_DESTROY_BLOCKS.get() : DEFAULT_EXPLOSION_DESTROY_BLOCKS;
        } catch (Throwable ignored) {
            return DEFAULT_EXPLOSION_DESTROY_BLOCKS;
        }
    }

    public static void setExplosionDestroyBlocks(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            EXPLOSION_DESTROY_BLOCKS.set(value);
        }
    }

    public static boolean burnIgniteBlocks() {
        try {
            return SPEC != null && SPEC.isLoaded() ? BURN_IGNITE_BLOCKS.get() : DEFAULT_BURN_IGNITE_BLOCKS;
        } catch (Throwable ignored) {
            return DEFAULT_BURN_IGNITE_BLOCKS;
        }
    }

    public static void setBurnIgniteBlocks(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            BURN_IGNITE_BLOCKS.set(value);
        }
    }

    public static void save() {
        if (SPEC != null && SPEC.isLoaded()) {
            SPEC.save();
        }
    }

    public static void resetDefaults() {
        setKillsPerTrigger(DEFAULT_KILLS_PER_TRIGGER);
        setAlwaysTriggerOnBoss(DEFAULT_ALWAYS_TRIGGER_ON_BOSS);
        setCooldownTicksOverride(DEFAULT_COOLDOWN_TICKS_OVERRIDE);
        setExplosionDestroyBlocks(DEFAULT_EXPLOSION_DESTROY_BLOCKS);
        setBurnIgniteBlocks(DEFAULT_BURN_IGNITE_BLOCKS);
        save();
    }
}
