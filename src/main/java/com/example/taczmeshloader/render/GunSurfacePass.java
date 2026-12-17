package com.example.taczmeshloader.render;

import com.example.taczmeshloader.client.RenderedHand;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GunSurfacePass {
    private static final ResourceLocation DEFAULT_SURFACE_SHADER =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "gun_source_surface");
    private static final Map<String, ShaderInstance> shaders = new HashMap<>();
    private static ShaderInstance prewarmedSurfaceMasked, prewarmedSurfaceAlpha;
    private static final SurfaceSceneSnapshot scene = new SurfaceSceneSnapshot();
    private static final int[] viewport = new int[4], readyViewport = new int[4];
    private static GunSurfacePlan current, pending;
    private static long readyFrame = -1;
    private static Object readyWorld;
    private static ItemStack readyStack = ItemStack.EMPTY;
    private static String readySkin = "";
    private static ResourceLocation readyTexture;
    private static final Matrix4f projection = new Matrix4f();
    private static final Matrix4f capturedModelView = new Matrix4f();
    private static final org.joml.Vector3f centerViewScratch = new org.joml.Vector3f();
    public static long draws, skipped;
    private static final Matrix4f opaqueProjectionBackup = new Matrix4f();
    private static boolean opaqueReported;
    private static final long START_NS = System.nanoTime();
    private static DynamicTexture whiteTex;
    private static int whiteTexId = -1;
    private static volatile boolean shadowLookupAttempted;
    private static volatile java.lang.reflect.Method shadowMethod;

    private static int getWhiteTexId() {
        if (whiteTex != null && whiteTexId > 0) return whiteTexId;
        NativeImage img = new NativeImage(1, 1, false);
        img.setPixelRGBA(0, 0, 0xFFFFFFFF);
        whiteTex = new DynamicTexture(img);
        whiteTex.upload();
        whiteTexId = whiteTex.getId();
        return whiteTexId;
    }

    private static void clearPending() {
        SurfaceOpaqueQueue.clear();
        pending = null;
        readyFrame = -1;
        readyStack = ItemStack.EMPTY;
        readySkin = "";
        readyWorld = null;
    }

    private static void release(GunSurfacePlan p) {
        if (p != null) {
            for (var m : p.materials) {
                if (m.deferred != null) {
                    m.deferred.close();
                    m.deferred = null;
                }
            }
        }
    }

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) throws IOException {
        event.registerShader(new FxSourceLitShaderInstance(
                event.getResourceProvider(), DEFAULT_SURFACE_SHADER,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                FxSourceLitShaderInstance.Blend.MASKED), s -> prewarmedSurfaceMasked = s);
        event.registerShader(new FxShaderInstance(
                event.getResourceProvider(), DEFAULT_SURFACE_SHADER,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ALPHA), s -> prewarmedSurfaceAlpha = s);
    }

    private static ShaderInstance resolveShader(GunSurfacePlan.Material m) throws IOException {
        if (DEFAULT_SURFACE_SHADER.equals(m.shader)) {
            ShaderInstance pre = m.depthWrite ? prewarmedSurfaceMasked : prewarmedSurfaceAlpha;
            if (pre != null) return pre;
        }
        ShaderInstance cached = shaders.get(m.shaderKey);
        if (cached != null) return cached;
        ShaderInstance created = m.depthWrite
                ? new FxSourceLitShaderInstance(Minecraft.getInstance().getResourceManager(), m.shader,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY, FxSourceLitShaderInstance.Blend.MASKED)
                : new FxShaderInstance(Minecraft.getInstance().getResourceManager(), m.shader,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY, FxShaderInstance.Blend.ALPHA);
        shaders.put(m.shaderKey, created);
        return created;
    }

    public static boolean begin(PolyMeshModel model, boolean firstPerson) {
        GunSurfacePlan p = model.getGunSurfacePlan();
        if (p == null || !firstPerson || ScreenRenderTracker.isRenderingScreen() || shadowPass()) return false;
        if (readyFrame >= 0 && readyFrame != BloomPostProcessor.currentFrameId()) {
            clearPending();
            p.active = false;
            skipped++;
            return false;
        }
        if (current != p) {
            clearPending();
            release(current);
            current = p;
        }
        try {
            for (var m : p.materials) {
                resolveShader(m);
            }
            p.active = true;
            return true;
        } catch (IOException | RuntimeException ex) {
            skipped++;
            p.active = false;
            return false;
        }
    }

    public static void end(PolyMeshModel model) {
        var p = model.getGunSurfacePlan();
        if (p != null) p.active = false;
    }

    private static boolean shadowPass() {
        if (!net.neoforged.fml.ModList.get().isLoaded("iris")) return false;
        if (!shadowLookupAttempted) {
            shadowLookupAttempted = true;
            for (String n : new String[]{
                    "net.irisshaders.iris.shadows.ShadowRenderingState",
                    "net.coderbot.iris.shadows.ShadowRenderingState"}) {
                try {
                    shadowMethod = Class.forName(n).getMethod("areShadowsCurrentlyBeingRendered");
                    break;
                } catch (Throwable ignored) {
                }
            }
        }
        if (shadowMethod == null) return false;
        try {
            return Boolean.TRUE.equals(shadowMethod.invoke(null));
        } catch (Throwable ex) {
            return false;
        }
    }

    private static void setUniformValues(com.mojang.blaze3d.shaders.Uniform u, float[] vals) {
        if (vals == null || vals.length == 0) return;
        int t = u.getType();
        if (t <= 3) {
            if (vals.length >= 4) u.set((int) vals[0], (int) vals[1], (int) vals[2], (int) vals[3]);
            else if (vals.length == 3) u.set((int) vals[0], (int) vals[1], (int) vals[2]);
            else if (vals.length == 2) u.set((int) vals[0], (int) vals[1]);
            else u.set((int) vals[0]);
        } else {
            u.set(vals);
        }
    }

    private static String activeSkinOf(ItemStack stack) {
        var tag = com.example.taczmeshloader.util.TmlItemData.getTag(stack);
        if (stack == null || stack.isEmpty() || tag == null) return "";
        if (tag.contains("MeshSkin")) return tag.getString("MeshSkin");
        return "";
    }

    private static void bind(GunSurfacePlan.Material m, ShaderInstance shader, boolean sceneEnabled, String skinId) {
        int white = getWhiteTexId();
        for (int unit = 0; unit <= 5; unit++) {
            SurfaceSamplerBinding.bind(shader, "Sampler" + unit, white);
        }
        SurfaceSamplerBinding.bind(shader, "Sampler7", white);
        var texMgr = Minecraft.getInstance().getTextureManager();
        var activeTex = m.texturesForSkin(skinId);
        for (var t : activeTex.entrySet()) {
            SurfaceSamplerBinding.bind(shader, t.getKey(), texMgr.getTexture(t.getValue()).getId());
        }
        if (!activeTex.containsKey("Sampler6")) {
            SurfaceMcLightmapBinding.bind(shader);
        }
        for (var e : m.uniforms.entrySet()) {
            var u = shader.getUniform(e.getKey());
            if (u != null) setUniformValues(u, e.getValue());
        }
        var fxTime = shader.getUniform("FxTime");
        if (fxTime != null) {
            fxTime.set((float) (((System.nanoTime() - START_NS) / 1_000_000_000.0) % 3600.0));
        }
        var sceneFlag = shader.getUniform("SurfaceSceneEnabled");
        if (sceneFlag != null) {
            sceneFlag.set(sceneEnabled ? 1 : 0);
        }
        var v = shader.getUniform("FxViewport");
        if (v != null) v.set((float) viewport[2], (float) viewport[3]);
        var full = shader.getUniform("Viewport");
        if (full != null) full.set((float) viewport[0], (float) viewport[1], (float) viewport[2], (float) viewport[3]);
        RenderSystem.setupShaderLights(shader);
        RenderSystem.setShader(() -> shader);
    }

    public static void draw(PolyMeshModel model, PoseStack pose, ResourceLocation fallback, int light, ItemStack stack) {
        var p = model.getGunSurfacePlan();
        if (p == null || !p.active) return;
        clearPending();
        int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.POLY_LINEFX);
        int completed = 0;
        final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        try (SurfaceGlState saved = new SurfaceGlState()) {
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            RenderSystem.enableDepthTest();
            RenderSystem.disableCull();
            RenderSystem.colorMask(true, true, true, true);
            boolean late = com.tacz.guns.compat.iris.IrisCompat.isUsingRenderPack();
            String activeSkin = activeSkinOf(stack);
            for (int i = 0; i < p.materials.size(); i++) {
                var m = p.materials.get(i);
                if (!m.scene) {
                    RenderSystem.depthMask(m.depthWrite);
                    if (m.depthWrite) RenderSystem.disableBlend();
                    else { RenderSystem.enableBlend(); RenderSystem.defaultBlendFunc(); }
                    var shader = resolveShader(m);
                    bind(m, shader, false, activeSkin);
                    if (late) {
                        SurfaceOpaqueQueue.capture(model, pose, m, light);
                    } else {
                        model.renderSurfaceSubsetVbo(pose, m.bones, light);
                        draws++;
                    }
                }
                completed = i + 1;
            }
            boolean any = SurfaceOpaqueQueue.hasDraws();
            for (var m : p.materials) {
                if (m.scene) {
                    if (m.deferred == null) m.deferred = new SurfaceDeferredMesh();
                    any |= m.deferred.capture(model, pose, m, light);
                }
            }
            if (any) {
                projection.set(RenderSystem.getProjectionMatrix());
                capturedModelView.set(RenderSystem.getModelViewMatrix());
                System.arraycopy(viewport, 0, readyViewport, 0, 4);
                readyFrame = BloomPostProcessor.currentFrameId();
                readyWorld = Minecraft.getInstance().level;
                readyStack = stack;
                readySkin = activeSkin;
                readyTexture = fallback;
                pending = p;
            }
        } catch (IOException | RuntimeException ex) {
            skipped++;
            clearPending();
            fallbackImmediate(model, pose, p, fallback, light, completed);
        } finally {
            GpuStageTimer.pop(timerTok);
            if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
        }
    }

    /** Replay captured mesh references and bone matrices after shader-pack final, before FX and glass. */
    public static void presentOpaque() {
        if (!SurfaceOpaqueQueue.hasDraws()) return;
        Minecraft mc = Minecraft.getInstance();
        final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        try {
            if (pending == null || readyFrame != BloomPostProcessor.currentFrameId() || readyWorld != mc.level
                    || mc.player == null || mc.getCameraEntity() != mc.player
                    || !mc.options.getCameraType().isFirstPerson() || !ItemStack.matches(readyStack, RenderedHand.stack())
                    || ScreenRenderTracker.isRenderingScreen() || shadowPass()) {
                skipped++;
                return;
            }
            int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.POLY_LINEFX);
            try (SurfaceGlState saved = new SurfaceGlState()) {
                OculusStateGuard.ensureUnlockedForComposite();
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                if (!Arrays.equals(viewport, readyViewport)) {
                    skipped++;
                    return;
                }
                opaqueProjectionBackup.set(RenderSystem.getProjectionMatrix());
                var sorting = RenderSystem.getVertexSorting();
                var mvStack = RenderSystem.getModelViewStack();
                mvStack.pushMatrix();
                mvStack.set(capturedModelView);
                RenderSystem.applyModelViewMatrix();
                try {
                    RenderSystem.setProjectionMatrix(projection, sorting);
                    RenderSystem.enableDepthTest();
                    RenderSystem.disableCull();
                    RenderSystem.colorMask(true, true, true, true);
                    GunSurfacePlan.Material previous = null;
                    for (int i = 0; i < SurfaceOpaqueQueue.size(); i++) {
                        var m = SurfaceOpaqueQueue.materialAt(i);
                        if (m != previous) {
                            RenderSystem.depthMask(m.depthWrite);
                            if (m.depthWrite) RenderSystem.disableBlend();
                            else { RenderSystem.enableBlend(); RenderSystem.defaultBlendFunc(); }
                            bind(m, resolveShader(m), false, readySkin);
                            previous = m;
                        }
                        SurfaceOpaqueQueue.drawAt(i);
                        draws++;
                    }
                    if (Boolean.getBoolean("tml.surfaceTrace") && !opaqueReported) {
                        opaqueReported = true;
                        org.apache.logging.log4j.LogManager.getLogger(GunSurfacePass.class)
                                .info("[TML SurfaceOrder] opaqueAfterFinal={} pooledRecords={} vertexRebuilds=0",
                                        SurfaceOpaqueQueue.size(), SurfaceOpaqueQueue.pooledRecords());
                    }
                } finally {
                    mvStack.popMatrix();
                    RenderSystem.applyModelViewMatrix();
                    RenderSystem.setProjectionMatrix(opaqueProjectionBackup, sorting);
                }
            } finally {
                GpuStageTimer.pop(timerTok);
            }
        } catch (IOException | RuntimeException ex) {
            skipped++;
        } finally {
            SurfaceOpaqueQueue.clear();
            if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
        }
    }

    /** Called strictly after FxParticles.renderAfterHand: body and fish are now in the snapshot. */
    public static void present() {
        var p = pending;
        if (p == null) return;
        long frame = readyFrame;
        ItemStack stack = readyStack;
        String activeSkin = readySkin;
        Object world = readyWorld;
        ResourceLocation texture = readyTexture;
        clearPending();
        Minecraft mc = Minecraft.getInstance();
        if (frame != BloomPostProcessor.currentFrameId() || world != mc.level || mc.player == null
                || mc.getCameraEntity() != mc.player || !mc.options.getCameraType().isFirstPerson()
                || !ItemStack.matches(stack, RenderedHand.stack()) || ScreenRenderTracker.isRenderingScreen()
                || shadowPass()) {
            skipped++;
            return;
        }
        final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (restoreAr) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.POLY_LINEFX);
        int completed = 0;
        try (SurfaceGlState saved = new SurfaceGlState()) {
            OculusStateGuard.ensureUnlockedForComposite();
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            if (!Arrays.equals(viewport, readyViewport)) {
                skipped++;
                return;
            }
            boolean captured = scene.capture(viewport);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.colorMask(true, true, true, true);
            for (int i = 0; i < p.materials.size(); i++) {
                var m = p.materials.get(i);
                if (m.scene && m.deferred != null && m.deferred.isReady()) {
                    if (!captured) {
                        fallbackDeferred(m, texture);
                        completed = i + 1;
                        continue;
                    }
                    var shader = resolveShader(m);
                    bind(m, shader, true, activeSkin);
                    shader.setSampler("SceneColor", scene.color());
                    shader.setSampler("SceneDepth", scene.depth());
                    var c = shader.getUniform("SurfaceObjectCenterView");
                    if (c != null) {
                        capturedModelView.transformPosition(m.deferred.centerView, centerViewScratch);
                        c.set(centerViewScratch.x, centerViewScratch.y, centerViewScratch.z);
                    }
                    var ready = shader.getUniform("SurfaceObjectCenterReady");
                    if (ready != null) ready.set(m.objectCenter == null ? 0 : 1);
                    m.deferred.draw(capturedModelView, projection, shader);
                    draws++;
                }
                completed = i + 1;
            }
        } catch (IOException | RuntimeException ex) {
            skipped++;
            try (SurfaceGlState saved = new SurfaceGlState()) {
                for (int i = completed; i < p.materials.size(); i++) {
                    var m = p.materials.get(i);
                    if (m.scene && m.deferred != null && m.deferred.isReady()) {
                        try {
                            fallbackDeferred(m, texture);
                        } catch (RuntimeException failed) {
                            skipped++;
                        }
                    }
                }
            }
        } finally {
            GpuStageTimer.pop(timerTok);
            if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
        }
    }

    private static void fallbackDeferred(GunSurfacePlan.Material m, ResourceLocation texture) {
        var type = net.minecraft.client.renderer.RenderType.entityTranslucent(texture);
        type.setupRenderState();
        try {
            m.deferred.draw(capturedModelView, projection, RenderSystem.getShader());
            draws++;
        } finally {
            type.clearRenderState();
        }
    }

    private static void fallbackImmediate(PolyMeshModel model, PoseStack pose, GunSurfacePlan p,
                                          ResourceLocation texture, int light, int completed) {
        try (SurfaceGlState saved = new SurfaceGlState()) {
            for (int i = 0; i < p.materials.size(); i++) {
                var m = p.materials.get(i);
                if (!m.scene && i < completed) continue;
                var type = m.depthWrite
                        ? net.minecraft.client.renderer.RenderType.entityCutoutNoCull(texture)
                        : net.minecraft.client.renderer.RenderType.entityTranslucent(texture);
                type.setupRenderState();
                try {
                    model.renderSurfaceSubsetVbo(pose, m.bones, light);
                } finally {
                    type.clearRenderState();
                }
            }
        } catch (RuntimeException ex) {
            skipped++;
        }
    }

    public static void invalidate() {
        clearPending();
        release(current);
        current = null;
        for (var s : shaders.values()) s.close();
        shaders.clear();
        scene.close();
        if (whiteTex != null) {
            whiteTex.close();
            whiteTex = null;
            whiteTexId = -1;
        }
    }

    public static long sceneCopies() { return scene.copies; }
    public static long sceneAllocations() { return scene.allocations; }
}
