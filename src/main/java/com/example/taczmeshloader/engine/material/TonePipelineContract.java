package com.example.taczmeshloader.engine.material;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/**
 * Defines the single-pass tone-mapping contract ({@code OnePass}) separating linear HDR render
 * targets (e.g. shaderpack hand buffers) from 8-bit sRGB display targets (Vanilla).
 */
public final class TonePipelineContract {
    public enum Mode {
        /** Preserve exact legacy shader behavior (always ACES/soft + linear-to-sRGB). */
        LEGACY_DEFAULT(0),
        /** Output linear HDR values directly without applying sRGB encoding twice. */
        LINEAR_HDR_PASSTHROUGH(1);

        public final int shaderValue;

        Mode(int shaderValue) {
            this.shaderValue = shaderValue;
        }
    }

    private TonePipelineContract() {}

    /** Returns {@code true} when an OpenGL color attachment internal format holds linear floating-point HDR data. */
    public static boolean isFloatingPointHdrFormat(int glInternalFormat) {
        return glInternalFormat == GL30.GL_RGBA16F
                || glInternalFormat == GL30.GL_RGBA32F
                || glInternalFormat == GL30.GL_RGB16F
                || glInternalFormat == GL30.GL_RGB32F
                || glInternalFormat == GL30.GL_R11F_G11F_B10F;
    }

    /** Recommends {@link Mode#LINEAR_HDR_PASSTHROUGH} only when explicitly opted in and writing to an HDR target. */
    public static Mode resolve(boolean optInOnePass, boolean shaderPackActive, int colorInternalFormat) {
        if (!optInOnePass) return Mode.LEGACY_DEFAULT;
        if (shaderPackActive && (colorInternalFormat == 0 || isFloatingPointHdrFormat(colorInternalFormat))) {
            return Mode.LINEAR_HDR_PASSTHROUGH;
        }
        return Mode.LEGACY_DEFAULT;
    }

    /** Safe non-intrusive probe of current {@code GL_COLOR_ATTACHMENT0} internal format (0 when unavailable). */
    public static int queryBoundColorAttachmentFormat() {
        int drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        if (drawFbo == 0) return GL11.GL_RGBA8;
        int type = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        if (type != GL11.GL_TEXTURE) return 0;
        int tex = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        if (tex <= 0) return 0;
        int prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
        } finally {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev);
        }
    }
}
