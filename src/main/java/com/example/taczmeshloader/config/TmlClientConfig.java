package com.example.taczmeshloader.config;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * TML 客户端配置：生成 {@code config/taczmeshloader-client.toml}，并支持模组配置界面即时读写保存。
 */
public final class TmlClientConfig {
    public static final boolean DEFAULT_STARFLOW_ENABLED = true;
    public static final boolean DEFAULT_AIM_CYCLE = false;
    public static final boolean DEFAULT_CLASSIC_SNIPER_SCOPE = false;
    public static final int MIN_KNIFE_MARK_DURATION_SECONDS = 0;
    public static final int MAX_KNIFE_MARK_DURATION_SECONDS = 600;
    public static final int DEFAULT_KNIFE_MARK_DURATION_SECONDS = 90;
    public static final boolean DEFAULT_TEXTURE_QUALITY_SCALING_ENABLED = true;
    public static final int MIN_TEXTURE_MAX_RESOLUTION = 0;
    public static final int MAX_TEXTURE_MAX_RESOLUTION = 4096;
    public static final int DEFAULT_TEXTURE_MAX_RESOLUTION = 0;

    private TmlClientConfig() {}

    public static final ForgeConfigSpec SPEC;
    private static final ForgeConfigSpec.BooleanValue STARFLOW_ENABLED;
    private static final ForgeConfigSpec.BooleanValue AIM_CYCLE;
    private static final ForgeConfigSpec.BooleanValue CLASSIC_SNIPER_SCOPE;
    private static final ForgeConfigSpec.IntValue KNIFE_MARK_DURATION_SECONDS;
    private static final ForgeConfigSpec.BooleanValue TEXTURE_QUALITY_SCALING_ENABLED;
    private static final ForgeConfigSpec.IntValue TEXTURE_MAX_RESOLUTION;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.comment("星流叠加层（皮肤里的“星空流动”）开关。",
                        "关掉可以省掉“整把枪每帧再叠画一遍”的开销，弱显存机器建议 false。",
                        "Star-flow overlay (the animated starfield on some skins).",
                        "Set false to skip one extra full-model pass per frame on low-end GPUs.")
                .push("starflow");
        STARFLOW_ENABLED = b.define("enabled", DEFAULT_STARFLOW_ENABLED);
        b.pop();

        b.comment("【同一个键：开镜 → 切倍率 → 关镜】（默认关）",
                        "只在 TaCZ 客户端配置里「长按瞄准」= false（切换式开镜）时生效；长按用户完全不受影响。",
                        "One-key cycle: aim -> next magnification -> close, all on the aim key.",
                        "Only active when TaCZ's hold_to_aim is false (toggle aiming).")
                .push("aim");
        AIM_CYCLE = b.define("cycle_zoom_on_aim_key", DEFAULT_AIM_CYCLE);
        b.pop();

        b.comment("狙击镜开镜风格切换（false = TaCZ 版 3D 镜体与枪身可见；true = 原版全屏光学遮罩镜并按配件配置隐藏第一人称枪身，保存即实时生效）。",
                        "Sniper scope ADS style: false = TaCZ 3D scope & gun visible; true = Classic full-screen optical mask on supported scopes (applies live).")
                .push("scope");
        CLASSIC_SNIPER_SCOPE = b.define("classic_sniper_scope", DEFAULT_CLASSIC_SNIPER_SCOPE);
        b.pop();

        b.comment("近战刀痕与技能表面裂痕在世界中的保留时间（单位：秒，默认 90 秒；0 = 关闭刀痕，范围 0~600，保存即生效）。",
                        "Duration in seconds that melee knife marks and surface slash marks remain visible.",
                        "0 disables knife marks; valid range 0..600, default 90, applies live.")
                .push("knife_marks");
        KNIFE_MARK_DURATION_SECONDS = b.defineInRange(
                "duration_seconds",
                DEFAULT_KNIFE_MARK_DURATION_SECONDS,
                MIN_KNIFE_MARK_DURATION_SECONDS,
                MAX_KNIFE_MARK_DURATION_SECONDS);
        b.pop();

        b.comment("仅针对 TML-Fork 自有枪包的自适应贴图分辨率缩放（绝不影响第三方/原版方块枪包）。",
                        "max_resolution: 0 = 随画面品质自动 (流畅512 / 华丽+光影1024 / 极佳2048)；>=256 为强制上限。",
                        "Adaptive texture resolution scaling for verified TML-Fork gunpacks only (never affects third-party packs).",
                        "max_resolution: 0 = automatic from Graphics mode; >= 256 enforces an explicit cap.")
                .push("texture_quality");
        TEXTURE_QUALITY_SCALING_ENABLED = b.define("enabled", DEFAULT_TEXTURE_QUALITY_SCALING_ENABLED);
        TEXTURE_MAX_RESOLUTION = b.defineInRange(
                "max_resolution",
                DEFAULT_TEXTURE_MAX_RESOLUTION,
                MIN_TEXTURE_MAX_RESOLUTION,
                MAX_TEXTURE_MAX_RESOLUTION);
        b.pop();

        SPEC = b.build();
    }

    /** 是否启用「开镜键循环：开镜 → 切倍率 → 关镜」（需 TaCZ 长按瞄准 = false）。 */
    public static boolean aimCycleZoomEnabled() {
        try {
            return SPEC != null && SPEC.isLoaded() ? AIM_CYCLE.get() : DEFAULT_AIM_CYCLE;
        } catch (Throwable ignored) {
            return DEFAULT_AIM_CYCLE;
        }
    }

    public static void setAimCycleZoomEnabled(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            AIM_CYCLE.set(value);
        }
    }

    /** 是否启用「原版」全屏狙击镜开镜风格（默认 false = TaCZ 版 3D 镜身）。 */
    public static boolean classicSniperScopeEnabled() {
        try {
            return SPEC != null && SPEC.isLoaded() ? CLASSIC_SNIPER_SCOPE.get() : DEFAULT_CLASSIC_SNIPER_SCOPE;
        } catch (Throwable ignored) {
            return DEFAULT_CLASSIC_SNIPER_SCOPE;
        }
    }

    public static void setClassicSniperScopeEnabled(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            CLASSIC_SNIPER_SCOPE.set(value);
        }
    }

    /** 星流叠加层是否启用。配置尚未加载时保持默认开启。 */
    public static boolean starflowEnabled() {
        try {
            return SPEC != null && SPEC.isLoaded() ? STARFLOW_ENABLED.get() : DEFAULT_STARFLOW_ENABLED;
        } catch (Throwable ignored) {
            return DEFAULT_STARFLOW_ENABLED;
        }
    }

    public static void setStarflowEnabled(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            STARFLOW_ENABLED.set(value);
        }
    }

    public static int clampKnifeMarkDurationSeconds(int value) {
        return Math.max(MIN_KNIFE_MARK_DURATION_SECONDS, Math.min(MAX_KNIFE_MARK_DURATION_SECONDS, value));
    }

    /** 近战刀痕与技能表面裂痕保留时长（秒）；0 表示关闭，配置尚未加载时回退默认值 90 秒。 */
    public static int knifeMarkDurationSeconds() {
        try {
            return SPEC != null && SPEC.isLoaded()
                    ? clampKnifeMarkDurationSeconds(KNIFE_MARK_DURATION_SECONDS.get())
                    : DEFAULT_KNIFE_MARK_DURATION_SECONDS;
        } catch (Throwable ignored) {
            return DEFAULT_KNIFE_MARK_DURATION_SECONDS;
        }
    }

    public static void setKnifeMarkDurationSeconds(int value) {
        if (SPEC != null && SPEC.isLoaded()) {
            KNIFE_MARK_DURATION_SECONDS.set(clampKnifeMarkDurationSeconds(value));
        }
    }

    /** 是否启用 TML-Fork 自有枪包自适应贴图缩放（默认开；对第三方枪包恒不生效）。 */
    public static boolean textureQualityScalingEnabled() {
        try {
            return SPEC != null && SPEC.isLoaded()
                    ? TEXTURE_QUALITY_SCALING_ENABLED.get()
                    : DEFAULT_TEXTURE_QUALITY_SCALING_ENABLED;
        } catch (Throwable ignored) {
            return DEFAULT_TEXTURE_QUALITY_SCALING_ENABLED;
        }
    }

    public static void setTextureQualityScalingEnabled(boolean value) {
        if (SPEC != null && SPEC.isLoaded()) {
            TEXTURE_QUALITY_SCALING_ENABLED.set(value);
        }
    }

    public static int clampTextureMaxResolution(int value) {
        if (value <= 0) return 0;
        return Math.max(256, Math.min(MAX_TEXTURE_MAX_RESOLUTION, value));
    }

    /** 贴图最大尺寸上限（0 = 随画面品质自动；>=256 为自定义上限）。 */
    public static int textureMaxResolution() {
        try {
            return SPEC != null && SPEC.isLoaded()
                    ? clampTextureMaxResolution(TEXTURE_MAX_RESOLUTION.get())
                    : DEFAULT_TEXTURE_MAX_RESOLUTION;
        } catch (Throwable ignored) {
            return DEFAULT_TEXTURE_MAX_RESOLUTION;
        }
    }

    public static void setTextureMaxResolution(int value) {
        if (SPEC != null && SPEC.isLoaded()) {
            TEXTURE_MAX_RESOLUTION.set(clampTextureMaxResolution(value));
        }
    }

    public static void save() {
        if (SPEC != null && SPEC.isLoaded()) {
            SPEC.save();
        }
    }

    public static void resetDefaults() {
        setStarflowEnabled(DEFAULT_STARFLOW_ENABLED);
        setAimCycleZoomEnabled(DEFAULT_AIM_CYCLE);
        setClassicSniperScopeEnabled(DEFAULT_CLASSIC_SNIPER_SCOPE);
        setKnifeMarkDurationSeconds(DEFAULT_KNIFE_MARK_DURATION_SECONDS);
        setTextureQualityScalingEnabled(DEFAULT_TEXTURE_QUALITY_SCALING_ENABLED);
        setTextureMaxResolution(DEFAULT_TEXTURE_MAX_RESOLUTION);
        save();
    }
}
