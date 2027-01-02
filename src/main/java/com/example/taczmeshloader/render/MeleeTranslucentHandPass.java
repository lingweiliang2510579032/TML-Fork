package com.example.taczmeshloader.render;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.function.Consumer;

/**
 * Defers first-person melee {@code depthMask=false} translucent glass and emissive glow passes
 * during Iris's {@code HandRenderer.renderSolid()} stage to {@code AFTER_LEVEL}
 * ({@link com.example.taczmeshloader.mixin.FxAfterHandRenderMixin}), compositing against the
 * copied Iris compressed hand depth buffer after {@code deferred.fsh} and {@code gbuffers_water.fsh}
 * so hollow translucent melee geometry is never sliced by sea-level water or overwritten by clouds/sky.
 */
public final class MeleeTranslucentHandPass {
    public static final int MODE_LIT_GLASS = 0;
    public static final int MODE_UNLIT_ALPHA = 1;
    public static final int MODE_UNLIT_ADDITIVE = 2;

    private static final ByteBufferBuilder VERT_ALLOC = new ByteBufferBuilder(65536);
    private static final ByteBufferBuilder SORT_ALLOC = new ByteBufferBuilder(16384);
    private static final ArrayList<Record> POOL = new ArrayList<>();
    private static int count = 0;
    private static long readyFrame = -1;
    private static Object readyWorld;
    private static final int[] readyViewport = new int[4];
    private static final int[] viewport = new int[4];

    private static int scopeDepth = 0;
    private static ItemStack scopeStack = ItemStack.EMPTY;

    private static final Matrix4f PROJ_BACKUP = new Matrix4f();
    private static final Matrix4f INV_MV_SCRATCH = new Matrix4f();
    private static final Matrix4f TEX_MAT = new Matrix4f();
    private static final Vector3f EYE_SCRATCH = new Vector3f();
    private static final double[] PREV_DEPTH_RANGE = new double[2];

    private static final class Record implements AutoCloseable {
        VertexBuffer vbo;
        ResourceLocation texture;
        int mode;
        boolean cull;
        float scrollU, scrollV, scaleU, scaleV;
        final Matrix4f projection = new Matrix4f();
        final Matrix4f modelView = new Matrix4f();
        final double[] depthRange = new double[2];
        ItemStack stackSnapshot = ItemStack.EMPTY;

        @Override
        public void close() {
            texture = null;
            stackSnapshot = ItemStack.EMPTY;
            if (vbo != null) {
                vbo.close();
                vbo = null;
            }
        }
    }

    private MeleeTranslucentHandPass() {}

    public static boolean shouldDefer(boolean isGuiLike, boolean inShadow, boolean firstPerson) {
        if (isGuiLike || inShadow || !firstPerson || MeleeSurfaceShader.handTranslucent == null) {
            return false;
        }
        if (!OculusStateGuard.isOculusHandPass() || ScreenRenderTracker.isRenderingScreen()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.player.isDeadOrDying()
                || mc.getCameraEntity() != mc.player || !mc.options.getCameraType().isFirstPerson()) {
            return false;
        }
        int winW = mc.getWindow().getWidth();
        int winH = mc.getWindow().getHeight();
        return GlStateManager.Viewport.x() == 0 && GlStateManager.Viewport.y() == 0
                && GlStateManager.Viewport.width() == winW && GlStateManager.Viewport.height() == winH;
    }

    public static boolean beginCaptureScope(boolean isGuiLike, boolean inShadow, boolean firstPerson, ItemStack stack) {
        if (!shouldDefer(isGuiLike, inShadow, firstPerson)) {
            return false;
        }
        scopeDepth++;
        scopeStack = stack == null ? ItemStack.EMPTY : stack;
        return true;
    }

    public static void endCaptureScope() {
        if (scopeDepth > 0) {
            scopeDepth--;
            if (scopeDepth == 0) {
                scopeStack = ItemStack.EMPTY;
            }
        }
    }

    public static boolean isScopeActive() {
        return scopeDepth > 0 && MeleeSurfaceShader.handTranslucent != null;
    }

    public static boolean enqueue(ResourceLocation texture, int mode, boolean cull,
                                  float scrollU, float scrollV, float scaleU, float scaleV,
                                  Consumer<VertexConsumer> emitter) {
        if (!isScopeActive() || texture == null || emitter == null) {
            return false;
        }
        long curFrame = BloomPostProcessor.currentFrameId();
        if (curFrame <= 0) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            return false;
        }
        if (readyFrame != curFrame || readyWorld != mc.level) {
            clearPending();
            readyFrame = curFrame;
            readyWorld = mc.level;
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, readyViewport);
        }
        final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        try {
            BufferBuilder builder = new BufferBuilder(VERT_ALLOC, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
            emitter.accept(builder);
            Matrix4f curMv = RenderSystem.getModelViewMatrix();
            try (MeshData result = builder.build()) {
                if (result == null) {
                    return true;
                }
                if (mode != MODE_UNLIT_ADDITIVE) {
                    EYE_SCRATCH.set(0f, 0f, 0f);
                    if (Math.abs(curMv.determinant()) > 1.0e-12f) {
                        INV_MV_SCRATCH.set(curMv).invert().transformPosition(EYE_SCRATCH);
                    }
                    result.sortQuads(SORT_ALLOC, VertexSorting.byDistance(EYE_SCRATCH.x, EYE_SCRATCH.y, EYE_SCRATCH.z));
                }
                Record rec;
                if (count == POOL.size()) {
                    rec = new Record();
                    POOL.add(rec);
                } else {
                    rec = POOL.get(count);
                }
                if (rec.vbo == null) {
                    rec.vbo = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
                }
                BufferUploader.invalidate();
                rec.vbo.bind();
                try {
                    rec.vbo.upload(result);
                } finally {
                    VertexBuffer.unbind();
                }
                rec.texture = texture;
                rec.mode = mode;
                rec.cull = cull;
                rec.scrollU = scrollU;
                rec.scrollV = scrollV;
                rec.scaleU = scaleU;
                rec.scaleV = scaleV;
                rec.projection.set(RenderSystem.getProjectionMatrix());
                rec.modelView.set(curMv);
                GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, rec.depthRange);
                rec.stackSnapshot = scopeStack.isEmpty() ? ItemStack.EMPTY : scopeStack.copy();
                count++;
                return true;
            }
        } catch (RuntimeException ex) {
            return false;
        } finally {
            VERT_ALLOC.clear();
            SORT_ALLOC.clear();
            if (restoreAr) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }

    public static void present() {
        if (count == 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        try {
            FxShaderInstance shader = MeleeSurfaceShader.handTranslucent;
            if (shader == null || readyFrame != BloomPostProcessor.currentFrameId()
                    || readyWorld != mc.level || mc.player == null || mc.player.isDeadOrDying()
                    || mc.getCameraEntity() != mc.player || !mc.options.getCameraType().isFirstPerson()
                    || ScreenRenderTracker.isRenderingScreen() || OculusStateGuard.isShadowPass()) {
                return;
            }
            int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.POLY_LINEFX);
            try (SurfaceGlState saved = new SurfaceGlState()) {
                OculusStateGuard.ensureUnlockedForComposite();
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                if (!Arrays.equals(viewport, readyViewport)) {
                    return;
                }
                var mainRt = mc.getMainRenderTarget();
                int mainColor = mainRt != null ? mainRt.getColorTextureId() : 0;
                if (mainColor <= 0 || !GunSurfacePass.ensureOculusHandDepthCopied(viewport[2], viewport[3])) {
                    return;
                }
                int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                boolean srgbWasEnabled = GL11.glIsEnabled(GL30.GL_FRAMEBUFFER_SRGB);
                int boundFbo = GunSurfacePass.bindSharedOculusCompositeTarget(mainColor);
                if (boundFbo == 0) {
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                    return;
                }
                PROJ_BACKUP.set(RenderSystem.getProjectionMatrix());
                var prevSorting = RenderSystem.getVertexSorting();
                float[] prevColor = RenderSystem.getShaderColor().clone();
                GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, PREV_DEPTH_RANGE);
                var mvStack = RenderSystem.getModelViewStack();
                mvStack.pushMatrix();
                boolean lightLayerOn = false;
                try {
                    if (srgbWasEnabled) {
                        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                    }
                    Lighting.setupLevel();
                    mc.gameRenderer.overlayTexture().setupOverlayColor();
                    mc.gameRenderer.lightTexture().turnOnLightLayer();
                    lightLayerOn = true;

                    RenderSystem.enableDepthTest();
                    RenderSystem.depthFunc(GL11.GL_LEQUAL);
                    GL11.glDepthFunc(GL11.GL_LEQUAL);
                    RenderSystem.depthMask(false);
                    RenderSystem.colorMask(true, true, true, true);
                    RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

                    ItemStack mainItem = mc.player.getMainHandItem();
                    ItemStack offItem = mc.player.getOffhandItem();

                    // Deterministic 3-subpass order: lit glass (0) -> unlit alpha glow (1) -> unlit additive glow (2).
                    for (int passMode = 0; passMode < 3; passMode++) {
                        for (int i = 0; i < count; i++) {
                            Record rec = POOL.get(i);
                            if (rec.mode != passMode || rec.vbo == null || rec.texture == null) {
                                continue;
                            }
                            if (!rec.stackSnapshot.isEmpty()
                                    && !ItemStack.isSameItem(rec.stackSnapshot, mainItem)
                                    && !ItemStack.isSameItem(rec.stackSnapshot, offItem)) {
                                continue;
                            }
                            if (rec.cull) {
                                RenderSystem.enableCull();
                            } else {
                                RenderSystem.disableCull();
                            }
                            GL11.glDepthRange(rec.depthRange[0], rec.depthRange[1]);
                            RenderSystem.setProjectionMatrix(rec.projection, prevSorting);
                            mvStack.set(rec.modelView);
                            RenderSystem.applyModelViewMatrix();

                            shader.setBlend(passMode == MODE_UNLIT_ADDITIVE
                                    ? FxShaderInstance.Blend.ADDITIVE
                                    : FxShaderInstance.Blend.ALPHA);
                            RenderSystem.setShaderTexture(0, rec.texture);
                            var unlitUniform = shader.getUniform("UnlitMode");
                            if (unlitUniform != null) {
                                unlitUniform.set(passMode == MODE_LIT_GLASS ? 0 : 1);
                            }
                            TEX_MAT.identity()
                                    .translate(rec.scrollU, rec.scrollV, 0f)
                                    .scale(rec.scaleU, rec.scaleV, 1f);
                            if (shader.TEXTURE_MATRIX != null) {
                                shader.TEXTURE_MATRIX.set(TEX_MAT);
                            }
                            if (passMode == MODE_LIT_GLASS) {
                                RenderSystem.setupShaderLights(shader);
                            }
                            BufferUploader.invalidate();
                            rec.vbo.bind();
                            try {
                                rec.vbo.drawWithShader(RenderSystem.getModelViewMatrix(),
                                        RenderSystem.getProjectionMatrix(), shader);
                            } finally {
                                VertexBuffer.unbind();
                            }
                        }
                    }
                } finally {
                    if (shader.TEXTURE_MATRIX != null) {
                        shader.TEXTURE_MATRIX.set(TEX_MAT.identity());
                    }
                    if (lightLayerOn) {
                        mc.gameRenderer.overlayTexture().teardownOverlayColor();
                        mc.gameRenderer.lightTexture().turnOffLightLayer();
                    }
                    RenderSystem.setShaderColor(prevColor[0], prevColor[1], prevColor[2], prevColor[3]);
                    GL11.glDepthRange(PREV_DEPTH_RANGE[0], PREV_DEPTH_RANGE[1]);
                    RenderSystem.defaultBlendFunc();
                    RenderSystem.depthMask(true);
                    GunSurfacePass.detachSharedOculusCompositeTarget();
                    if (mainRt != null && prevDrawFbo == mainRt.frameBufferId) {
                        mainRt.bindWrite(false);
                    } else {
                        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                    }
                    if (srgbWasEnabled) {
                        GL11.glEnable(GL30.GL_FRAMEBUFFER_SRGB);
                    } else {
                        GL11.glDisable(GL30.GL_FRAMEBUFFER_SRGB);
                    }
                    mvStack.popMatrix();
                    RenderSystem.applyModelViewMatrix();
                    RenderSystem.setProjectionMatrix(PROJ_BACKUP, prevSorting);
                }
            } finally {
                GpuStageTimer.pop(timerTok);
            }
        } finally {
            clearPending();
            if (restoreAr) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }

    public static void clearPending() {
        for (int i = 0; i < count; i++) {
            Record r = POOL.get(i);
            r.texture = null;
            r.stackSnapshot = ItemStack.EMPTY;
        }
        count = 0;
        readyFrame = -1;
        readyWorld = null;
    }

    public static void release() {
        clearPending();
        scopeDepth = 0;
        scopeStack = ItemStack.EMPTY;
        for (Record r : POOL) {
            r.close();
        }
        POOL.clear();
    }
}
