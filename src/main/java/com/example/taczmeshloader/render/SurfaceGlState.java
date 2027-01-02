package com.example.taczmeshloader.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import java.lang.reflect.Field;

/**
 * Lightweight, Zero-GC OpenGL state snapshot/restore for surface and dissolve passes.
 *
 * <p>Reads CPU mirrors in {@link GlStateManager} and {@link RenderSystem} instead of issuing ~120
 * synchronous {@code glGet*} pipeline flushes and heap allocations per draw.</p>
 */
public final class SurfaceGlState implements AutoCloseable {

    // ---- Shared CPU state mirror accessors into GlStateManager (dev + SRG safe) ----
    private static final Object DEPTH_OBJ;
    private static final Object CULL_OBJ;
    private static final Object BLEND_OBJ;
    private static final Object SCISSOR_OBJ;
    private static final Object COLOR_MASK_OBJ;
    private static final Object[] TEXTURE_STATES;

    private static final Field BOOL_ENABLED;
    private static final Field BLEND_MODE;
    private static final Field BLEND_SRC_RGB;
    private static final Field BLEND_DST_RGB;
    private static final Field BLEND_SRC_ALPHA;
    private static final Field BLEND_DST_ALPHA;
    private static final Field CULL_ENABLE;
    private static final Field DEPTH_MODE;
    private static final Field DEPTH_MASK;
    private static final Field DEPTH_FUNC;
    private static final Field SCISSOR_MODE;
    private static final Field CM_RED;
    private static final Field CM_GREEN;
    private static final Field CM_BLUE;
    private static final Field CM_ALPHA;
    private static final Field TEX_BINDING;
    static final boolean MIRRORS_READY;

    static {
        Object depthObj = null, cullObj = null, blendObj = null, scissorObj = null, cmObj = null;
        Object[] texArr = null;
        Field bEn = null, bMode = null, bSr = null, bDr = null, bSa = null, bDa = null;
        Field cEn = null, dMode = null, dMask = null, dFunc = null, sMode = null;
        Field cmR = null, cmG = null, cmB = null, cmA = null, tBind = null;
        boolean ok = false;
        try {
            depthObj = readStaticField(GlStateManager.class, "DEPTH", "DepthState");
            cullObj = readStaticField(GlStateManager.class, "CULL", "CullState");
            blendObj = readStaticField(GlStateManager.class, "BLEND", "BlendState");
            scissorObj = readStaticField(GlStateManager.class, "SCISSOR", "ScissorState");
            cmObj = readStaticField(GlStateManager.class, "COLOR_MASK", "ColorMask");
            texArr = (Object[]) readStaticField(GlStateManager.class, "TEXTURES", "TextureState[]");

            if (depthObj != null && cullObj != null && blendObj != null && scissorObj != null
                    && cmObj != null && texArr != null && texArr.length >= 12) {
                dMode = findFieldByNamesOrType(depthObj.getClass(), new String[]{"mode", "f_84626_"}, "BooleanState", 0);
                dMask = findFieldByNamesOrType(depthObj.getClass(), new String[]{"mask", "f_84627_"}, "boolean", 0);
                dFunc = findFieldByNamesOrType(depthObj.getClass(), new String[]{"func", "f_84628_"}, "int", 0);

                cEn = findFieldByNamesOrType(cullObj.getClass(), new String[]{"enable", "f_84621_"}, "BooleanState", 0);

                bMode = findFieldByNamesOrType(blendObj.getClass(), new String[]{"mode", "f_84577_"}, "BooleanState", 0);
                bSr = findFieldByNamesOrType(blendObj.getClass(), new String[]{"srcRgb", "f_84578_"}, "int", 0);
                bDr = findFieldByNamesOrType(blendObj.getClass(), new String[]{"dstRgb", "f_84579_"}, "int", 1);
                bSa = findFieldByNamesOrType(blendObj.getClass(), new String[]{"srcAlpha", "f_84580_"}, "int", 2);
                bDa = findFieldByNamesOrType(blendObj.getClass(), new String[]{"dstAlpha", "f_84581_"}, "int", 3);

                sMode = findFieldByNamesOrType(scissorObj.getClass(), new String[]{"mode", "f_84732_"}, "BooleanState", 0);

                cmR = findFieldByNamesOrType(cmObj.getClass(), new String[]{"red", "f_84608_"}, "boolean", 0);
                cmG = findFieldByNamesOrType(cmObj.getClass(), new String[]{"green", "f_84609_"}, "boolean", 1);
                cmB = findFieldByNamesOrType(cmObj.getClass(), new String[]{"blue", "f_84610_"}, "boolean", 2);
                cmA = findFieldByNamesOrType(cmObj.getClass(), new String[]{"alpha", "f_84611_"}, "boolean", 3);

                Object modeObj = dMode != null ? dMode.get(depthObj) : null;
                if (modeObj != null) {
                    bEn = findFieldByNamesOrType(modeObj.getClass(), new String[]{"enabled", "f_84586_"}, "boolean", 0);
                }
                if (texArr[0] != null) {
                    tBind = findFieldByNamesOrType(texArr[0].getClass(), new String[]{"binding", "f_84801_"}, "int", 0);
                }

                ok = dMode != null && dMask != null && dFunc != null && cEn != null
                        && bMode != null && bSr != null && bDr != null && bSa != null && bDa != null
                        && sMode != null && cmR != null && cmG != null && cmB != null && cmA != null
                        && bEn != null && tBind != null;
            }
        } catch (Throwable ignored) {
            ok = false;
        }
        DEPTH_OBJ = depthObj;
        CULL_OBJ = cullObj;
        BLEND_OBJ = blendObj;
        SCISSOR_OBJ = scissorObj;
        COLOR_MASK_OBJ = cmObj;
        TEXTURE_STATES = texArr;
        BOOL_ENABLED = bEn;
        BLEND_MODE = bMode;
        BLEND_SRC_RGB = bSr;
        BLEND_DST_RGB = bDr;
        BLEND_SRC_ALPHA = bSa;
        BLEND_DST_ALPHA = bDa;
        CULL_ENABLE = cEn;
        DEPTH_MODE = dMode;
        DEPTH_MASK = dMask;
        DEPTH_FUNC = dFunc;
        SCISSOR_MODE = sMode;
        CM_RED = cmR;
        CM_GREEN = cmG;
        CM_BLUE = cmB;
        CM_ALPHA = cmA;
        TEX_BINDING = tBind;
        MIRRORS_READY = ok;
    }

    private static Object readStaticField(Class<?> cls, String name, String simpleTypeSuffix) throws IllegalAccessException {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f.get(null);
        } catch (NoSuchFieldException ignored) {
            for (Field f : cls.getDeclaredFields()) {
                if ((f.getModifiers() & java.lang.reflect.Modifier.STATIC) == 0) continue;
                if (f.getType().getSimpleName().endsWith(simpleTypeSuffix)) {
                    f.setAccessible(true);
                    return f.get(null);
                }
            }
            return null;
        }
    }

    private static Field findFieldByNamesOrType(Class<?> cls, String[] names, String typeKey, int ordinal) {
        for (String name : names) {
            try {
                Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        int seen = 0;
        for (Field f : cls.getDeclaredFields()) {
            if ((f.getModifiers() & java.lang.reflect.Modifier.STATIC) != 0) continue;
            Class<?> ft = f.getType();
            boolean match = "boolean".equals(typeKey) ? ft == boolean.class
                    : "int".equals(typeKey) ? ft == int.class
                    : ft.getSimpleName().endsWith(typeKey) || ft.getName().endsWith(typeKey);
            if (match) {
                if (seen == ordinal) {
                    f.setAccessible(true);
                    return f;
                }
                seen++;
            }
        }
        return null;
    }

    // Small pooled texture arrays for nested scopes (Zero-GC per frame)
    private static final int MAX_POOL_DEPTH = 4;
    private static final int[][] TEX_POOL = new int[MAX_POOL_DEPTH][12];
    private static final int[][] LOGICAL_TEX_POOL = new int[MAX_POOL_DEPTH][12];
    private static int poolDepth = 0;

    static void captureGlStateMirrors(Snapshot out) {
        out.active = GlStateManager._getActiveTexture();
        out.shader = RenderSystem.getShader();
        if (MIRRORS_READY) {
            try {
                out.depth = BOOL_ENABLED.getBoolean(DEPTH_MODE.get(DEPTH_OBJ));
                out.depthWrite = DEPTH_MASK.getBoolean(DEPTH_OBJ);
                out.depthFunc = DEPTH_FUNC.getInt(DEPTH_OBJ);
                out.cull = BOOL_ENABLED.getBoolean(CULL_ENABLE.get(CULL_OBJ));
                out.scissor = BOOL_ENABLED.getBoolean(SCISSOR_MODE.get(SCISSOR_OBJ));
                out.blend = BOOL_ENABLED.getBoolean(BLEND_MODE.get(BLEND_OBJ));
                out.srcRgb = BLEND_SRC_RGB.getInt(BLEND_OBJ);
                out.dstRgb = BLEND_DST_RGB.getInt(BLEND_OBJ);
                out.srcAlpha = BLEND_SRC_ALPHA.getInt(BLEND_OBJ);
                out.dstAlpha = BLEND_DST_ALPHA.getInt(BLEND_OBJ);
                out.maskR = CM_RED.getBoolean(COLOR_MASK_OBJ);
                out.maskG = CM_GREEN.getBoolean(COLOR_MASK_OBJ);
                out.maskB = CM_BLUE.getBoolean(COLOR_MASK_OBJ);
                out.maskA = CM_ALPHA.getBoolean(COLOR_MASK_OBJ);
                for (int i = 0; i < 12; i++) {
                    out.logicalTextures[i] = RenderSystem.getShaderTexture(i);
                    out.textures[i] = TEX_BINDING.getInt(TEXTURE_STATES[i]);
                }
                return;
            } catch (IllegalAccessException ignored) {
            }
        }
        // Fallback only if mirror reflection could not initialize
        out.depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        out.depthWrite = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        out.depthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        out.cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        out.scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        out.blend = GL11.glIsEnabled(GL11.GL_BLEND);
        out.srcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        out.dstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        out.srcAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        out.dstAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
            java.nio.ByteBuffer mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            out.maskR = mask.get(0) != 0;
            out.maskG = mask.get(1) != 0;
            out.maskB = mask.get(2) != 0;
            out.maskA = mask.get(3) != 0;
        }
        for (int i = 0; i < 12; i++) {
            out.logicalTextures[i] = RenderSystem.getShaderTexture(i);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            out.textures[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        }
        GL13.glActiveTexture(out.active);
    }

    static void restoreGlStateMirrors(Snapshot s) {
        if (s.depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
        // Force GL_DEPTH_FUNC sync in case caller modified GL11.glDepthFunc directly (bypassing GlStateManager).
        RenderSystem.depthFunc(s.depthFunc);
        GL11.glDepthFunc(s.depthFunc);
        RenderSystem.depthMask(s.depthWrite);
        if (s.cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
        if (s.scissor) GlStateManager._enableScissorTest(); else GlStateManager._disableScissorTest();
        RenderSystem.colorMask(s.maskR, s.maskG, s.maskB, s.maskA);
        if (s.blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
        GlStateManager._blendFuncSeparate(s.srcRgb, s.dstRgb, s.srcAlpha, s.dstAlpha);

        for (int i = 0; i < 12; i++) {
            int targetLogical = (s.logicalTextures[i] > 0 && GL11.glIsTexture(s.logicalTextures[i])) ? s.logicalTextures[i] : 0;
            if (RenderSystem.getShaderTexture(i) != targetLogical) {
                RenderSystem.setShaderTexture(i, targetLogical);
            }
            int currentBound = currentTexBinding(i);
            int targetTex = (s.textures[i] > 0 && GL11.glIsTexture(s.textures[i])) ? s.textures[i] : 0;
            if (currentBound != targetTex) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + i);
                GlStateManager._bindTexture(targetTex);
            }
        }
        GlStateManager._activeTexture(s.active);
        ShaderInstance currentShader = RenderSystem.getShader();
        if (currentShader != s.shader) {
            RenderSystem.setShader(() -> s.shader);
            if (s.shader != null) {
                GlStateManager._glUseProgram(s.shader.getId());
            } else {
                GlStateManager._glUseProgram(0);
            }
        }
    }

    /** Restores a GL_TEXTURE_2D binding only if it still refers to a live GL texture object. */
    static void safeBindTexture2D(int texId) {
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, (texId > 0 && GL11.glIsTexture(texId)) ? texId : 0);
    }

    static void safeBindTexture2DState(int texId) {
        GlStateManager._bindTexture((texId > 0 && GL11.glIsTexture(texId)) ? texId : 0);
    }

    static int textureStateCapacity() {
        return TEXTURE_STATES != null ? TEXTURE_STATES.length : 12;
    }

    static int currentTexBinding(int unit) {
        if (MIRRORS_READY && TEXTURE_STATES != null && unit >= 0 && unit < TEXTURE_STATES.length) {
            try {
                return TEX_BINDING.getInt(TEXTURE_STATES[unit]);
            } catch (IllegalAccessException ignored) {
            }
        }
        return -1;
    }

    static boolean mirrorDepthEnabled() {
        if (MIRRORS_READY) {
            try { return BOOL_ENABLED.getBoolean(DEPTH_MODE.get(DEPTH_OBJ)); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
    }

    static boolean mirrorDepthMask() {
        if (MIRRORS_READY) {
            try { return DEPTH_MASK.getBoolean(DEPTH_OBJ); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
    }

    static int mirrorDepthFunc() {
        if (MIRRORS_READY) {
            try { return DEPTH_FUNC.getInt(DEPTH_OBJ); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
    }

    static boolean mirrorCullEnabled() {
        if (MIRRORS_READY) {
            try { return BOOL_ENABLED.getBoolean(CULL_ENABLE.get(CULL_OBJ)); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glIsEnabled(GL11.GL_CULL_FACE);
    }

    static boolean mirrorScissorEnabled() {
        if (MIRRORS_READY) {
            try { return BOOL_ENABLED.getBoolean(SCISSOR_MODE.get(SCISSOR_OBJ)); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
    }

    static boolean mirrorBlendEnabled() {
        if (MIRRORS_READY) {
            try { return BOOL_ENABLED.getBoolean(BLEND_MODE.get(BLEND_OBJ)); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glIsEnabled(GL11.GL_BLEND);
    }

    static int mirrorBlendSrcRgb() {
        if (MIRRORS_READY) {
            try { return BLEND_SRC_RGB.getInt(BLEND_OBJ); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
    }

    static int mirrorBlendDstRgb() {
        if (MIRRORS_READY) {
            try { return BLEND_DST_RGB.getInt(BLEND_OBJ); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
    }

    static int mirrorBlendSrcAlpha() {
        if (MIRRORS_READY) {
            try { return BLEND_SRC_ALPHA.getInt(BLEND_OBJ); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
    }

    static int mirrorBlendDstAlpha() {
        if (MIRRORS_READY) {
            try { return BLEND_DST_ALPHA.getInt(BLEND_OBJ); } catch (IllegalAccessException ignored) {}
        }
        return GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
    }

    static final class Snapshot {
        int active, depthFunc, srcRgb, dstRgb, srcAlpha, dstAlpha;
        boolean depth, depthWrite, cull, scissor, blend, maskR, maskG, maskB, maskA;
        ShaderInstance shader;
        int[] textures;
        int[] logicalTextures;
    }

    private final Snapshot snapshot = new Snapshot();
    private final boolean pooled;

    public SurfaceGlState() {
        if (poolDepth < MAX_POOL_DEPTH) {
            this.snapshot.textures = TEX_POOL[poolDepth];
            this.snapshot.logicalTextures = LOGICAL_TEX_POOL[poolDepth];
            poolDepth++;
            this.pooled = true;
        } else {
            this.snapshot.textures = new int[12];
            this.snapshot.logicalTextures = new int[12];
            this.pooled = false;
        }
        captureGlStateMirrors(snapshot);
    }

    @Override
    public void close() {
        try {
            restoreGlStateMirrors(snapshot);
        } finally {
            if (pooled && poolDepth > 0) {
                poolDepth--;
            }
        }
    }
}
