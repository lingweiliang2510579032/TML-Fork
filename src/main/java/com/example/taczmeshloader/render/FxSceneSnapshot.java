package com.example.taczmeshloader.render;

import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

/**
 * Lightweight color-only GPU framebuffer snapshot for screen-space refraction FX.
 * Restores all OpenGL framebuffer, texture, buffer, and scissor states cleanly.
 */
public final class FxSceneSnapshot {
    private static int fbo;
    private static int color;
    private static int width;
    private static int height;

    private FxSceneSnapshot() {}

    /** Captures the active viewport's color buffer and returns its GL texture ID, or 0 if unavailable. */
    public static int captureCurrentColor() {
        if (!RenderSystem.isOnRenderThread()) return 0;
        int[] vp = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
        int w = vp[2];
        int h = vp[3];
        if (w <= 0 || h <= 0) return 0;

        int drawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int readFbo = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int readBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        int activeTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int boundTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int unpackBuf = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        int sourceReadBuffer = -1;

        try {
            if (!ensure(w, h)) return 0;
            if (drawFbo > 0) {
                int sourceBuffer = GL11.glGetInteger(GL20.GL_DRAW_BUFFER0);
                if (sourceBuffer == GL11.GL_NONE) return 0;
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, drawFbo);
                sourceReadBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
                GL11.glReadBuffer(sourceBuffer);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
                GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL30.glBlitFramebuffer(vp[0], vp[1], vp[0] + w, vp[1] + h,
                        0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            } else {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
                GL11.glReadBuffer(GL11.GL_BACK);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
                GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, vp[0], vp[1], w, h);
            }
            return color;
        } catch (Throwable ignored) {
            return 0;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            if (sourceReadBuffer >= 0) {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, drawFbo);
                GL11.glReadBuffer(sourceReadBuffer);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
            GL11.glReadBuffer(readBuffer);
            SurfaceGlState.safeBindTexture2D(boundTex);
            GL13.glActiveTexture(activeTex);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, unpackBuf);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    private static boolean ensure(int w, int h) {
        if (fbo != 0 && color != 0 && width == w && height == h) {
            return true;
        }
        release();
        width = w;
        height = h;
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        fbo = GL30.glGenFramebuffers();
        color = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, color, 0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            release();
            return false;
        }
        return true;
    }

    /** Releases GL framebuffer and color snapshot texture on resource reload. */
    public static void release() {
        if (!RenderSystem.isOnRenderThread()) return;
        if (fbo != 0) {
            GL30.glDeleteFramebuffers(fbo);
            fbo = 0;
        }
        if (color != 0) {
            GL11.glDeleteTextures(color);
            color = 0;
        }
        width = 0;
        height = 0;
    }
}
