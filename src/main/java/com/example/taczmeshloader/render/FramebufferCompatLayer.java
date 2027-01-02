package com.example.taczmeshloader.render;

import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.systems.RenderSystem;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43C;

import java.util.HashSet;
import java.util.Set;

/**
 * Centralized framebuffer format inspection and compatible color/depth copy layer.
 * Prevents GL_INVALID_OPERATION (1282) when source and destination attachment internal
 * formats diverge (for example, after stencil enablement flips DEPTH_COMPONENT to
 * DEPTH24_STENCIL8, or between Oculus/Iris HDR color buffers and private targets).
 */
public final class FramebufferCompatLayer {
    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final Set<String> LOGGED_KEYS = new HashSet<>();

    private static int blitProgram;
    private static int blitVao;
    private static int blitSamplerLoc = -1;

    private static boolean lastSyncedMainStencil;
    private static int lastSyncedMainDepthId = -1;
    private static int lastSyncedPipeVer = -1;
    private static boolean irisSyncDiscovered, irisSyncAvailable;
    private static java.lang.reflect.Method irisSyncManagerMethod, irisSyncPipelineMethod;
    private static java.lang.reflect.Field irisSyncTargetsField;

    private FramebufferCompatLayer() {}

    public static boolean isSupportedDepthFormat(int fmt) {
        return switch (fmt) {
            case GL11.GL_DEPTH_COMPONENT, GL14.GL_DEPTH_COMPONENT16, GL14.GL_DEPTH_COMPONENT24,
                 GL14.GL_DEPTH_COMPONENT32, GL30.GL_DEPTH_COMPONENT32F,
                 GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8 -> true;
            default -> false;
        };
    }

    public static boolean isPackedDepthStencil(int fmt) {
        return fmt == GL30.GL_DEPTH24_STENCIL8 || fmt == GL30.GL_DEPTH32F_STENCIL8;
    }

    public static int depthAttachmentFor(int fmt) {
        return isPackedDepthStencil(fmt) ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
    }

    public static int depthPixelFormatFor(int fmt) {
        return isPackedDepthStencil(fmt) ? GL30.GL_DEPTH_STENCIL : GL11.GL_DEPTH_COMPONENT;
    }

    public static int depthPixelTypeFor(int fmt) {
        if (fmt == GL30.GL_DEPTH32F_STENCIL8) return GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV;
        if (fmt == GL30.GL_DEPTH24_STENCIL8) return GL30.GL_UNSIGNED_INT_24_8;
        return GL11.GL_FLOAT;
    }

    public static boolean isIntegerColorFormat(int fmt) {
        return switch (fmt) {
            case GL30.GL_RGBA8I, GL30.GL_RGBA8UI, GL30.GL_RGBA16I, GL30.GL_RGBA16UI,
                 GL30.GL_RGBA32I, GL30.GL_RGBA32UI, GL30.GL_RGB8I, GL30.GL_RGB8UI,
                 GL30.GL_RGB16I, GL30.GL_RGB16UI, GL30.GL_RGB32I, GL30.GL_RGB32UI,
                 GL30.GL_R32I, GL30.GL_R32UI, GL30.GL_RG32I, GL30.GL_RG32UI,
                 0x906F /* GL33.GL_RGB10_A2UI */ -> true;
            default -> false;
        };
    }

    public static boolean isSrgbColorFormat(int fmt) {
        return fmt == 0x8C43 /* GL_SRGB8_ALPHA8 */ || fmt == 0x8C41 /* GL_SRGB8 */;
    }

    /** Inspects the live depth attachment of {@code fbo}, returning its internal format or 0. */
    public static int inspectDepthFormat(int fbo, int expectedW, int expectedH) {
        if (fbo <= 0) return 0;
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevRb = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            int attachmentEnum = GL30.GL_DEPTH_ATTACHMENT;
            int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    attachmentEnum, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int obj = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    attachmentEnum, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            if (obj == 0) {
                attachmentEnum = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
                type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        attachmentEnum, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
                obj = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        attachmentEnum, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            }
            if (obj == 0) return 0;
            int fmt, w, h;
            if (type == GL11.GL_TEXTURE) {
                int level = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        attachmentEnum, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, obj);
                fmt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH);
                h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_HEIGHT);
            } else if (type == GL30.GL_RENDERBUFFER) {
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, obj);
                fmt = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);
                w = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_WIDTH);
                h = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_HEIGHT);
            } else {
                return 0;
            }
            if (expectedW > 0 && expectedH > 0 && (w != expectedW || h != expectedH)) return 0;
            return isSupportedDepthFormat(fmt) ? fmt : 0;
        } finally {
            SurfaceGlState.safeBindTexture2D(prevTex);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, prevRb);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
        }
    }

    /** Inspects the live internal format of a color attachment, returning 0 if unavailable. */
    public static int inspectColorFormat(int fbo, int attachment) {
        if (fbo <= 0 || attachment < GL30.GL_COLOR_ATTACHMENT0 || attachment > GL30.GL_COLOR_ATTACHMENT0 + 31) {
            return 0;
        }
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevRb = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int obj = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            if (obj == 0) return 0;
            if (type == GL11.GL_TEXTURE) {
                int level = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, obj);
                return GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            }
            if (type == GL30.GL_RENDERBUFFER) {
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, obj);
                return GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);
            }
            return 0;
        } finally {
            SurfaceGlState.safeBindTexture2D(prevTex);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, prevRb);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
        }
    }

    /** Returns the backing GL texture ID if {@code attachment} on {@code fbo} is a 2D texture, else 0. */
    public static int inspectColorTextureId(int fbo, int attachment) {
        if (fbo <= 0 || attachment < GL30.GL_COLOR_ATTACHMENT0 || attachment > GL30.GL_COLOR_ATTACHMENT0 + 31) {
            return 0;
        }
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            if (type != GL11.GL_TEXTURE) return 0;
            return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    attachment, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
        }
    }

    /** Returns the backing GL texture ID if the depth attachment on {@code fbo} is a 2D texture, else 0. */
    public static int inspectDepthTextureId(int fbo) {
        if (fbo <= 0) return 0;
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
            int att = GL30.GL_DEPTH_ATTACHMENT;
            int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    att, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int obj = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    att, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            if (obj == 0) {
                att = GL30.GL_DEPTH_STENCIL_ATTACHMENT;
                type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        att, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
                obj = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        att, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            }
            if (obj == 0 || type != GL11.GL_TEXTURE) return 0;
            return obj;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
        }
    }

    private static void drainGlErrorsIfDebug() {
        if (!TmlDebug.ENABLED) return;
        while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
    }

    private static void logGlErrorOnce(String key, String op, int srcFbo, int dstFbo, int srcFmt, int dstFmt) {
        if (!TmlDebug.ENABLED) return;
        int err = GL11.glGetError();
        if (err != GL11.GL_NO_ERROR) {
            logOnce(key + ":err:" + err,
                    "[FbCompat] GL error {} right after {} srcFbo={} fmt=0x{} dstFbo={} fmt=0x{}",
                    err, op, srcFbo, Integer.toHexString(srcFmt), dstFbo, Integer.toHexString(dstFmt));
        }
    }

    /**
     * Performs a format-verified depth blit. OpenGL requires identical internal formats for
     * {@code GL_DEPTH_BUFFER_BIT}; mismatches return {@code false} instead of emitting GL 1282.
     */
    public static boolean blitDepthChecked(int srcFbo, int dstFbo, int w, int h, String tag) {
        return blitDepthChecked(srcFbo, dstFbo, 0, 0, w, h, 0, 0, w, h, tag);
    }

    public static boolean blitDepthChecked(int srcFbo, int dstFbo,
                                           int srcX0, int srcY0, int srcX1, int srcY1,
                                           int dstX0, int dstY0, int dstX1, int dstY1,
                                           String tag) {
        if (srcFbo <= 0 || dstFbo <= 0) return false;
        int srcFmt = inspectDepthFormat(srcFbo, 0, 0);
        int dstFmt = inspectDepthFormat(dstFbo, 0, 0);
        if (srcFmt == 0 || dstFmt == 0) {
            logOnce(tag + ":depth_missing:" + srcFmt + ":" + dstFmt,
                    "[FbCompat] depth missing in {}: srcFbo={} fmt=0x{} dstFbo={} fmt=0x{}",
                    tag, srcFbo, Integer.toHexString(srcFmt), dstFbo, Integer.toHexString(dstFmt));
            return false;
        }
        if (srcFmt != dstFmt) {
            logOnce(tag + ":depth_mismatch:" + srcFmt + ":" + dstFmt,
                    "[FbCompat] depth format mismatch in {}: srcFbo={} fmt=0x{} dstFbo={} fmt=0x{} (skipped to prevent GL 1282)",
                    tag, srcFbo, Integer.toHexString(srcFmt), dstFbo, Integer.toHexString(dstFmt));
            return false;
        }
        int copyW = srcX1 - srcX0;
        int copyH = srcY1 - srcY0;
        boolean sameSize = (copyW > 0 && copyH > 0 && copyW == (dstX1 - dstX0) && copyH == (dstY1 - dstY0));
        boolean packed = isPackedDepthStencil(srcFmt);
        if (packed && sameSize && GL.getCapabilities().glCopyImageSubData != 0L) {
            int srcTex = inspectDepthTextureId(srcFbo);
            int dstTex = inspectDepthTextureId(dstFbo);
            if (srcTex > 0 && dstTex > 0) {
                boolean checkErr = TmlDebug.ENABLED && LOGGED_KEYS.add(tag + ":depth_copyimg:" + srcFmt + ":" + dstFmt);
                if (checkErr) {
                    drainGlErrorsIfDebug();
                    LOG.info("[FbCompat] depth copyImageSubData in {}: srcTex={} dstTex={} fmt=0x{} {}x{}",
                            tag, srcTex, dstTex, Integer.toHexString(srcFmt), copyW, copyH);
                }
                GL43C.glCopyImageSubData(srcTex, GL11.GL_TEXTURE_2D, 0, srcX0, srcY0, 0,
                        dstTex, GL11.GL_TEXTURE_2D, 0, dstX0, dstY0, 0, copyW, copyH, 1);
                if (checkErr) {
                    logGlErrorOnce(tag + ":depth_copyimg:" + srcFmt, "glCopyImageSubData", srcFbo, dstFbo, srcFmt, dstFmt);
                }
                return true;
            }
        }
        boolean checkErr = TmlDebug.ENABLED && LOGGED_KEYS.add(tag + ":depth_ok:" + srcFmt + ":" + dstFmt);
        if (checkErr) {
            drainGlErrorsIfDebug();
            LOG.info("[FbCompat] depth blit OK in {}: srcFbo={} dstFbo={} fmt=0x{} {}x{} packed={}",
                    tag, srcFbo, dstFbo, Integer.toHexString(srcFmt), (dstX1 - dstX0), (dstY1 - dstY0), packed);
        }
        int mask = packed ? (GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT) : GL11.GL_DEPTH_BUFFER_BIT;
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, srcFbo);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dstFbo);
        GL30.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, GL11.GL_NEAREST);
        if (checkErr) {
            logGlErrorOnce(tag + ":depth_blit:" + srcFmt, "glBlitFramebuffer(depth)", srcFbo, dstFbo, srcFmt, dstFmt);
        }
        return true;
    }

    /**
     * Copies color from {@code srcFbo/srcAttachment} to {@code dstFbo/dstAttachment}.
     * Uses fast-path {@code glBlitFramebuffer} when formats are strictly blit-compatible, and
     * falls back to a fullscreen shader copy if a backing 2D texture is available.
     */
    public static boolean copyColorChecked(int srcFbo, int srcAttachment,
                                           int dstFbo, int dstAttachment,
                                           int srcX0, int srcY0, int srcX1, int srcY1,
                                           int dstW, int dstH, String tag) {
        if (srcFbo <= 0 || dstFbo <= 0 || dstW <= 0 || dstH <= 0) return false;
        int srcFmt = inspectColorFormat(srcFbo, srcAttachment);
        int dstFmt = inspectColorFormat(dstFbo, dstAttachment);
        if (srcFmt == 0 || dstFmt == 0) {
            logOnce(tag + ":color_missing:" + srcFmt + ":" + dstFmt,
                    "[FbCompat] color missing in {}: srcFbo={} att=0x{} fmt=0x{} dstFbo={} att=0x{} fmt=0x{}",
                    tag, srcFbo, Integer.toHexString(srcAttachment), Integer.toHexString(srcFmt),
                    dstFbo, Integer.toHexString(dstAttachment), Integer.toHexString(dstFmt));
            return false;
        }
        boolean exactOrSafeFloat = (srcFmt == dstFmt)
                || (!isIntegerColorFormat(srcFmt) && !isIntegerColorFormat(dstFmt)
                && !isSrgbColorFormat(srcFmt) && !isSrgbColorFormat(dstFmt));
        if (exactOrSafeFloat) {
            boolean checkErr = TmlDebug.ENABLED && LOGGED_KEYS.add(tag + ":color_blit:" + srcFmt + ":" + dstFmt);
            if (checkErr) {
                drainGlErrorsIfDebug();
                LOG.info("[FbCompat] color blit in {}: src=0x{} dst=0x{} {}x{}",
                        tag, Integer.toHexString(srcFmt), Integer.toHexString(dstFmt), dstW, dstH);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, srcFbo);
            GL11.glReadBuffer(srcAttachment);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dstFbo);
            GL11.glDrawBuffer(dstAttachment);
            GL30.glBlitFramebuffer(srcX0, srcY0, srcX1, srcY1, 0, 0, dstW, dstH,
                    GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            if (checkErr) {
                logGlErrorOnce(tag + ":color_blit:" + srcFmt + ":" + dstFmt, "glBlitFramebuffer(color)", srcFbo, dstFbo, srcFmt, dstFmt);
            }
            return true;
        }
        int srcTex = inspectColorTextureId(srcFbo, srcAttachment);
        if (srcTex > 0 && copyColorViaShader(srcTex, dstFbo, dstAttachment, dstW, dstH)) {
            logOnce(tag + ":color_shader:" + srcFmt + ":" + dstFmt,
                    "[FbCompat] color shader fallback in {}: src=0x{} dst=0x{} {}x{}",
                    tag, Integer.toHexString(srcFmt), Integer.toHexString(dstFmt), dstW, dstH);
            return true;
        }
        logOnce(tag + ":color_skip:" + srcFmt + ":" + dstFmt,
                "[FbCompat] color copy skipped in {}: src=0x{} dst=0x{} (incompatible)",
                tag, Integer.toHexString(srcFmt), Integer.toHexString(dstFmt));
        return false;
    }

    private static boolean copyColorViaShader(int srcTex, int dstFbo, int dstAttachment, int dstW, int dstH) {
        if (!ensureBlitProgram()) return false;
        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int[] prevVp = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, prevVp);
        boolean prevDepth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean prevBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean prevScissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        try {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dstFbo);
            GL11.glDrawBuffer(dstAttachment);
            GL11.glViewport(0, 0, dstW, dstH);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDepthMask(false);
            GL11.glColorMask(true, true, true, true);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcTex);
            GL20.glUseProgram(blitProgram);
            if (blitSamplerLoc >= 0) GL20.glUniform1i(blitSamplerLoc, 0);
            GL30.glBindVertexArray(blitVao);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            return true;
        } finally {
            GL30.glBindVertexArray(prevVao);
            GL20.glUseProgram(prevProg);
            GL13.glActiveTexture(prevActive);
            SurfaceGlState.safeBindTexture2D(prevTex);
            GL11.glViewport(prevVp[0], prevVp[1], prevVp[2], prevVp[3]);
            GL11.glDepthMask(prevDepthMask);
            setCap(GL11.GL_DEPTH_TEST, prevDepth);
            setCap(GL11.GL_BLEND, prevBlend);
            setCap(GL11.GL_CULL_FACE, prevCull);
            setCap(GL11.GL_SCISSOR_TEST, prevScissor);
        }
    }

    private static boolean ensureBlitProgram() {
        if (blitProgram != 0 && blitVao != 0) return true;
        String vsh = "#version 150\n"
                + "out vec2 vUv;\n"
                + "void main(){\n"
                + "  vec2 p=vec2((gl_VertexID<<1)&2, gl_VertexID&2);\n"
                + "  vUv=p;\n"
                + "  gl_Position=vec4(p*2.0-1.0, 0.0, 1.0);\n"
                + "}\n";
        String fsh = "#version 150\n"
                + "uniform sampler2D SrcTex;\n"
                + "in vec2 vUv;\n"
                + "out vec4 fragColor;\n"
                + "void main(){ fragColor=texture(SrcTex, vUv); }\n";
        int vs = 0, fs = 0, prog = 0;
        try {
            vs = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
            GL20.glShaderSource(vs, vsh);
            GL20.glCompileShader(vs);
            if (GL20.glGetShaderi(vs, GL20.GL_COMPILE_STATUS) == 0) return false;
            fs = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
            GL20.glShaderSource(fs, fsh);
            GL20.glCompileShader(fs);
            if (GL20.glGetShaderi(fs, GL20.GL_COMPILE_STATUS) == 0) return false;
            prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vs);
            GL20.glAttachShader(prog, fs);
            GL30.glBindFragDataLocation(prog, 0, "fragColor");
            GL20.glLinkProgram(prog);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) return false;
            blitProgram = prog;
            prog = 0;
            blitSamplerLoc = GL20.glGetUniformLocation(blitProgram, "SrcTex");
            blitVao = GL30.glGenVertexArrays();
            return true;
        } finally {
            if (vs != 0) GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
            if (prog != 0) GL20.glDeleteProgram(prog);
        }
    }

    /**
     * Synchronizes Oculus/Iris {@code RenderTargets}' auxiliary depth textures ({@code noHand} and
     * {@code noTranslucents}) when {@code mainRenderTarget.enableStencil()} mutates the main depth
     * buffer mid-frame (after {@code beginLevelRendering}'s {@code resizeIfNeeded} already ran).
     * Prevents the one-shot {@code GL_INVALID_OPERATION (1282)} when Iris subsequently copies depth.
     */
    public static boolean syncIrisDepthFormatIfStale(Object renderTargets, int w, int h, int liveFmt) {
        if (renderTargets == null || w <= 0 || h <= 0 || !isSupportedDepthFormat(liveFmt)) return false;
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            Class<?> rtCls = renderTargets.getClass();
            var noHandField = rtCls.getDeclaredField("noHand");
            noHandField.setAccessible(true);
            Object noHand = noHandField.get(renderTargets);
            if (noHand == null) return false;
            var getTexId = noHand.getClass().getMethod("getTextureId");
            int noHandTex = (Integer) getTexId.invoke(noHand);
            if (noHandTex <= 0) return false;
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, noHandTex);
            int noHandFmt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            if (noHandFmt == 0 || noHandFmt == liveFmt) return false;

            ClassLoader loader = renderTargets.getClass().getClassLoader();
            Class<?> dbfCls = Class.forName("net.irisshaders.iris.gl.texture.DepthBufferFormat", false, loader);
            Object dbf = dbfCls.getMethod("fromGlEnumOrDefault", int.class).invoke(null, liveFmt);
            boolean combined = (Boolean) dbfCls.getMethod("isCombinedStencil").invoke(dbf);
            Class<?> strategyCls = Class.forName("net.irisshaders.iris.gl.texture.DepthCopyStrategy", false, loader);
            Object strategy = strategyCls.getMethod("fastest", boolean.class).invoke(null, combined);

            var noTransField = rtCls.getDeclaredField("noTranslucents");
            noTransField.setAccessible(true);
            Object noTrans = noTransField.get(renderTargets);
            var resizeMethod = noHand.getClass().getDeclaredMethod("resize", int.class, int.class, dbfCls);
            resizeMethod.setAccessible(true);

            var fmtField = rtCls.getDeclaredField("currentDepthFormat");
            fmtField.setAccessible(true);
            fmtField.set(renderTargets, dbf);
            var strategyField = rtCls.getDeclaredField("copyStrategy");
            strategyField.setAccessible(true);
            strategyField.set(renderTargets, strategy);

            if (noTrans != null) resizeMethod.invoke(noTrans, w, h, dbf);
            resizeMethod.invoke(noHand, w, h, dbf);

            // Leave dirty flags false so Iris uses Gl43CopyImage / BlitFb instead of glCopyTexImage2D,
            // which rejects packed DEPTH32F_STENCIL8 with GL_INVALID_OPERATION ("Invalid format.").
            var transDirty = rtCls.getDeclaredField("translucentDepthDirty");
            transDirty.setAccessible(true);
            transDirty.setBoolean(renderTargets, false);
            var handDirty = rtCls.getDeclaredField("handDepthDirty");
            handDirty.setAccessible(true);
            handDirty.setBoolean(renderTargets, false);

            logOnce("iris_depth_sync:" + noHandFmt + ":" + liveFmt,
                    "[FbCompat] synced Iris RenderTargets depth format 0x{} -> 0x{} ({}x{}) after mid-frame stencil change",
                    Integer.toHexString(noHandFmt), Integer.toHexString(liveFmt), w, h);
            return true;
        } catch (Throwable err) {
            logOnce("iris_depth_sync_err:" + err.getClass().getSimpleName(),
                    "[FbCompat] failed syncing Iris RenderTargets depth format: {}", err.toString());
            return false;
        } finally {
            SurfaceGlState.safeBindTexture2D(prevTex);
        }
    }

    /**
     * Fast-path guard callable after any scope/sight stencil pass. No-ops unless shaders are active
     * and {@code mainRenderTarget}'s stencil/depth identity changed (e.g., mid-frame {@code enableStencil()}).
     */
    public static void syncIrisDepthFormatIfMainStencilChanged() {
        if (!OculusStateGuard.shouldOverrideShaders()) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc == null) return;
        com.mojang.blaze3d.pipeline.RenderTarget main = mc.getMainRenderTarget();
        if (main == null) return;
        boolean mainStencil = main.isStencilEnabled();
        int mainDepthId = main.getDepthTextureId();
        int pipeVer = OculusStateGuard.pipelineVersion();
        if (mainStencil == lastSyncedMainStencil && mainDepthId == lastSyncedMainDepthId && pipeVer == lastSyncedPipeVer) {
            return;
        }
        lastSyncedMainStencil = mainStencil;
        lastSyncedMainDepthId = mainDepthId;
        lastSyncedPipeVer = pipeVer;
        if (!mainStencil || mainDepthId <= 0) return;

        if (!irisSyncDiscovered) {
            irisSyncDiscovered = true;
            try {
                ClassLoader loader = FramebufferCompatLayer.class.getClassLoader();
                Class<?> iris = Class.forName("net.irisshaders.iris.Iris", false, loader);
                irisSyncManagerMethod = iris.getMethod("getPipelineManager");
                irisSyncPipelineMethod = Class.forName("net.irisshaders.iris.pipeline.PipelineManager", false, loader)
                        .getMethod("getPipelineNullable");
                Class<?> pipeline = Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline", false, loader);
                irisSyncTargetsField = pipeline.getDeclaredField("renderTargets");
                irisSyncTargetsField.setAccessible(true);
                irisSyncAvailable = true;
            } catch (Throwable ignored) {}
        }
        if (!irisSyncAvailable) return;

        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, mainDepthId);
            int liveFmt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            int w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            if (!isSupportedDepthFormat(liveFmt) || w <= 0 || h <= 0) return;
            Object pm = irisSyncManagerMethod.invoke(null);
            Object pl = pm != null ? irisSyncPipelineMethod.invoke(pm) : null;
            Object tg = (pl != null && irisSyncTargetsField.getDeclaringClass().isInstance(pl))
                    ? irisSyncTargetsField.get(pl) : null;
            if (tg != null) {
                syncIrisDepthFormatIfStale(tg, w, h, liveFmt);
            }
        } catch (Throwable ignored) {
        } finally {
            SurfaceGlState.safeBindTexture2D(prevTex);
        }
    }

    public static void release() {
        if (!RenderSystem.isOnRenderThread()) return;
        if (blitProgram != 0) {
            GL20.glDeleteProgram(blitProgram);
            blitProgram = 0;
        }
        if (blitVao != 0) {
            GL30.glDeleteVertexArrays(blitVao);
            blitVao = 0;
        }
        blitSamplerLoc = -1;
        lastSyncedMainStencil = false;
        lastSyncedMainDepthId = -1;
        lastSyncedPipeVer = -1;
        LOGGED_KEYS.clear();
    }

    public static void logOnce(String key, String fmt, Object... args) {
        if (LOGGED_KEYS.add(key)) {
            LOG.info(fmt, args);
        }
    }

    private static void setCap(int cap, boolean on) {
        if (on) GL11.glEnable(cap); else GL11.glDisable(cap);
    }
}
