package com.example.taczmeshloader.render;

/** Minimal no-op stage timer stub for nzmrender/nzmfx on MC 1.21.1. */
public final class GpuStageTimer {
    public enum Stage { FX_PARTICLES, NZM_GUN, SHADOW, SCENE_CAP, POLY_LINEFX, BLOOM }

    private GpuStageTimer() {}

    public static int push(Stage stage) {
        return 0;
    }

    public static void pop(int token) {}
}
