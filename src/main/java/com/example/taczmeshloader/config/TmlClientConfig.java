package com.example.taczmeshloader.config;

import net.minecraftforge.common.ForgeConfigSpec;

/**
 * TML 客户端配置：生成 {@code config/taczmeshloader-client.toml}，并支持模组配置界面即时读写保存。
 */
public final class TmlClientConfig {
    public static final boolean DEFAULT_STARFLOW_ENABLED = true;
    public static final boolean DEFAULT_AIM_CYCLE = false;

    private TmlClientConfig() {}

    public static final ForgeConfigSpec SPEC;
    private static final ForgeConfigSpec.BooleanValue STARFLOW_ENABLED;
    private static final ForgeConfigSpec.BooleanValue AIM_CYCLE;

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

    public static void save() {
        if (SPEC != null && SPEC.isLoaded()) {
            SPEC.save();
        }
    }

    public static void resetDefaults() {
        setStarflowEnabled(DEFAULT_STARFLOW_ENABLED);
        setAimCycleZoomEnabled(DEFAULT_AIM_CYCLE);
        save();
    }
}
