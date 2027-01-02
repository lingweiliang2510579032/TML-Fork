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
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class GunSurfacePass {
    private static final ResourceLocation DEFAULT_SURFACE_SHADER =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "gun_source_surface");
    private static final ResourceLocation HOLOGRAM_SHADER =
            ResourceLocation.fromNamespaceAndPath("taczmeshloader", "gun_hologram");
    private static final Map<String, ShaderInstance> shaders = new HashMap<>();
    private static ShaderInstance prewarmedSurfaceMasked, prewarmedSurfaceAlpha, prewarmedSurfaceAdditive;
    private static ShaderInstance prewarmedHoloMasked, prewarmedHoloAlpha, prewarmedHoloAdditive;
    private static final SurfaceSceneSnapshot scene = new SurfaceSceneSnapshot();
    private static final int[] viewport = new int[4], readyViewport = new int[4];
    private static GunSurfacePlan current, pending;
    private static long readyFrame = -1;
    private static Object readyWorld;
    private static ItemStack readyStack = ItemStack.EMPTY;
    private static String readySkin = "";
    private static ResourceLocation readyTexture;
    private static boolean readyOculusHand;
    private static final Matrix4f projection = new Matrix4f();
    private static final Matrix4f capturedModelView = new Matrix4f();
    private static final Matrix4f envViewToWorld = new Matrix4f();
    private static final org.joml.Vector3f centerViewScratch = new org.joml.Vector3f();
    public static long draws, skipped;
    private static final Matrix4f opaqueProjectionBackup = new Matrix4f();
    private static final double[] prevDepthRange = new double[2];
    private static long oculusDepthUpdatedFrame = -1;
    private static boolean opaqueReported;
    private static final long START_NS = System.nanoTime();
    private static DynamicTexture whiteTex;
    private static int whiteTexId = -1;
    private static DynamicTexture flatNormalTex;
    private static int flatNormalTexId = -1;
    // Private copy of Iris hand depth + composite FBO so opaque/holo surface passes match 0.125x compressed depth.
    private static int oculusReadFbo, oculusCopyFbo, oculusHandDepthTex, oculusDrawFbo;
    private static int oculusDepthW, oculusDepthH, oculusDepthFmt;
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

    private static int getFlatNormalTexId() {
        if (flatNormalTex != null && flatNormalTexId > 0) return flatNormalTexId;
        NativeImage img = new NativeImage(1, 1, false);
        // ABGR packed: R=128, G=128, B=255, A=255 -> neutral tangent-space normal (0, 0, 1).
        img.setPixelRGBA(0, 0, 0xFFFF8080);
        flatNormalTex = new DynamicTexture(img);
        flatNormalTex.upload();
        flatNormalTexId = flatNormalTex.getId();
        return flatNormalTexId;
    }

    private static void releaseOculusTargets() {
        if (oculusReadFbo != 0) GL30.glDeleteFramebuffers(oculusReadFbo);
        if (oculusCopyFbo != 0) GL30.glDeleteFramebuffers(oculusCopyFbo);
        if (oculusDrawFbo != 0) GL30.glDeleteFramebuffers(oculusDrawFbo);
        if (oculusHandDepthTex != 0) GL11.glDeleteTextures(oculusHandDepthTex);
        oculusReadFbo = oculusCopyFbo = oculusDrawFbo = oculusHandDepthTex = 0;
        oculusDepthW = oculusDepthH = oculusDepthFmt = 0;
        oculusDepthUpdatedFrame = -1;
    }

    private static boolean copyOculusHandDepth(int w, int h) {
        int srcTex = FxHeldDepth.resolveOculusDepthForComposite(w, h);
        if (srcTex <= 0) return false;
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, srcTex);
            int internal = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            boolean supported = internal == GL11.GL_DEPTH_COMPONENT || internal == GL14.GL_DEPTH_COMPONENT16
                    || internal == GL14.GL_DEPTH_COMPONENT24 || internal == GL14.GL_DEPTH_COMPONENT32
                    || internal == GL30.GL_DEPTH_COMPONENT32F || internal == GL30.GL_DEPTH24_STENCIL8
                    || internal == GL30.GL_DEPTH32F_STENCIL8;
            if (!supported) return false;
            boolean stencil = internal == GL30.GL_DEPTH24_STENCIL8 || internal == GL30.GL_DEPTH32F_STENCIL8;
            int attachment = stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
            if (oculusHandDepthTex == 0 || oculusDepthW != w || oculusDepthH != h || oculusDepthFmt != internal) {
                if (oculusHandDepthTex != 0) GL11.glDeleteTextures(oculusHandDepthTex);
                oculusHandDepthTex = GL11.glGenTextures();
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, oculusHandDepthTex);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0,
                        stencil ? GL30.GL_DEPTH_STENCIL : GL11.GL_DEPTH_COMPONENT,
                        internal == GL30.GL_DEPTH32F_STENCIL8 ? GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                                : stencil ? GL30.GL_UNSIGNED_INT_24_8 : GL11.GL_FLOAT, (ByteBuffer) null);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
                oculusDepthW = w; oculusDepthH = h; oculusDepthFmt = internal;
            }
            if (oculusReadFbo == 0) oculusReadFbo = GL30.glGenFramebuffers();
            if (oculusCopyFbo == 0) oculusCopyFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oculusReadFbo);
            GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, srcTex, 0);
            GL11.glReadBuffer(GL11.GL_NONE);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oculusCopyFbo);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, oculusHandDepthTex, 0);
            GL30.glDrawBuffer(GL11.GL_NONE);
            if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE
                    || GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                return false;
            }
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            return FramebufferCompatLayer.blitDepthChecked(oculusReadFbo, oculusCopyFbo, w, h, "GunSurfacePass.oculusDepth");
        } finally {
            if (oculusReadFbo != 0) {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oculusReadFbo);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            SurfaceGlState.safeBindTexture2D(prevTex);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    private static int bindOculusCompositeTarget(int mainColorTex) {
        if (oculusDrawFbo == 0) oculusDrawFbo = GL30.glGenFramebuffers();
        boolean stencil = oculusDepthFmt == GL30.GL_DEPTH24_STENCIL8 || oculusDepthFmt == GL30.GL_DEPTH32F_STENCIL8;
        int attachment = stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oculusDrawFbo);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, mainColorTex, 0);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, oculusHandDepthTex, 0);
        GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            return 0;
        }
        return oculusDrawFbo;
    }

    private static void detachOculusCompositeTarget() {
        if (oculusDrawFbo == 0) return;
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oculusDrawFbo);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
    }

    static boolean ensureOculusHandDepthCopied(int w, int h) {
        long cur = BloomPostProcessor.currentFrameId();
        if (cur > 0 && oculusDepthUpdatedFrame == cur && oculusHandDepthTex != 0
                && oculusDepthW == w && oculusDepthH == h) {
            return true;
        }
        if (copyOculusHandDepth(w, h)) {
            oculusDepthUpdatedFrame = cur;
            return true;
        }
        return false;
    }

    static int bindSharedOculusCompositeTarget(int mainColorTex) {
        return bindOculusCompositeTarget(mainColorTex);
    }

    static void detachSharedOculusCompositeTarget() {
        detachOculusCompositeTarget();
    }

    private static void clearPending() {
        SurfaceOpaqueQueue.clear();
        pending = null;
        readyFrame = -1;
        readyStack = ItemStack.EMPTY;
        readySkin = "";
        readyWorld = null;
        readyOculusHand = false;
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
        event.registerShader(new FxShaderInstance(
                event.getResourceProvider(), DEFAULT_SURFACE_SHADER,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ADDITIVE), s -> prewarmedSurfaceAdditive = s);
        event.registerShader(new FxSourceLitShaderInstance(
                event.getResourceProvider(), HOLOGRAM_SHADER,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                FxSourceLitShaderInstance.Blend.MASKED), s -> prewarmedHoloMasked = s);
        event.registerShader(new FxShaderInstance(
                event.getResourceProvider(), HOLOGRAM_SHADER,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ALPHA), s -> prewarmedHoloAlpha = s);
        event.registerShader(new FxShaderInstance(
                event.getResourceProvider(), HOLOGRAM_SHADER,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY,
                FxShaderInstance.Blend.ADDITIVE), s -> prewarmedHoloAdditive = s);
    }

    private static ShaderInstance resolveShader(GunSurfacePlan.Material m) throws IOException {
        if (DEFAULT_SURFACE_SHADER.equals(m.shader)) {
            ShaderInstance pre = m.additive ? prewarmedSurfaceAdditive
                    : (m.depthWrite ? prewarmedSurfaceMasked : prewarmedSurfaceAlpha);
            if (pre != null) return pre;
        } else if (HOLOGRAM_SHADER.equals(m.shader)) {
            ShaderInstance pre = m.additive ? prewarmedHoloAdditive
                    : (m.depthWrite ? prewarmedHoloMasked : prewarmedHoloAlpha);
            if (pre != null) return pre;
        }
        ShaderInstance cached = shaders.get(m.shaderKey);
        if (cached != null) return cached;
        ShaderInstance created = m.additive
                ? new FxShaderInstance(Minecraft.getInstance().getResourceManager(), m.shader,
                com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY, FxShaderInstance.Blend.ADDITIVE)
                : m.depthWrite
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
        if (!net.neoforged.fml.ModList.get().isLoaded("iris")
                && !net.neoforged.fml.ModList.get().isLoaded("oculus")) return false;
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
        int flatNormal = getFlatNormalTexId();
        for (int unit = 0; unit <= 5; unit++) {
            SurfaceSamplerBinding.bind(shader, "Sampler" + unit, white);
        }
        SurfaceSamplerBinding.bind(shader, "Sampler7", white);
        SurfaceSamplerBinding.bind(shader, "Sampler8", white);
        SurfaceSamplerBinding.bind(shader, "Sampler9", flatNormal);
        SurfaceSamplerBinding.bind(shader, "Sampler10", white);
        if (!sceneEnabled) {
            shader.setSampler("SceneColor", null);
            shader.setSampler("SceneDepth", null);
        }
        var texMgr = Minecraft.getInstance().getTextureManager();
        var activeTex = m.texturesForSkin(skinId);
        float maxEnvLod = 5f;
        int prevBound2D = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean touchedRawTex2D = false;
        for (var t : activeTex.entrySet()) {
            int texId = texMgr.getTexture(t.getValue()).getId();
            if (m.isHologram && "Sampler0".equals(t.getKey())) {
                touchedRawTex2D = true;
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
                if (m.holoLodBias < -1e-4f) {
                    // Generate mipmaps once with capped max level for crisp 2048px sheets without shimmer or cell bleed.
                    if (GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL) > 2
                            || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 1, GL11.GL_TEXTURE_WIDTH) == 0) {
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 2);
                        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
                    }
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS, m.holoLodBias);
                } else {
                    // Disable mipmaps and force edge clamp on flipbook atlases to prevent cross-cell seam bleeding.
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameterf(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS, 0f);
                }
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            } else if ("Sampler10".equals(t.getKey())) {
                touchedRawTex2D = true;
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
                int tw = Math.max(1, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH));
                int th = Math.max(1, GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT));
                int levels = Math.min(6, Math.max(1, 31 - Integer.numberOfLeadingZeros(Math.max(tw, th))));
                if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 1, GL11.GL_TEXTURE_WIDTH) == 0) {
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, levels);
                    GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
                }
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                maxEnvLod = (float) levels;
            }
            SurfaceSamplerBinding.bind(shader, t.getKey(), texId);
        }
        if (touchedRawTex2D) {
            SurfaceGlState.safeBindTexture2D(prevBound2D);
        }
        var bloomOnly = shader.getUniform("BloomPassOnly");
        if (bloomOnly != null) bloomOnly.set(0);
        if (!activeTex.containsKey("Sampler6")) {
            SurfaceMcLightmapBinding.bind(shader);
        }
        for (var e : m.uniforms.entrySet()) {
            var u = shader.getUniform(e.getKey());
            if (u != null) setUniformValues(u, e.getValue());
        }
        if (m.materialV2 != null && m.materialV2.enabled) {
            var op = shader.getUniform("PbrOnePassMode");
            if (op != null) {
                boolean sp = com.tacz.guns.compat.iris.IrisCompat.isUsingRenderPack();
                int fmt = sp ? com.example.taczmeshloader.engine.material.TonePipelineContract.queryBoundColorAttachmentFormat() : 0x8058;
                op.set(com.example.taczmeshloader.engine.material.TonePipelineContract.resolve(
                        m.materialV2.onePassLinearHdr, sp, fmt).shaderValue);
            }
        }
        var iridExt = shader.getUniform("PbrIridExt");
        if (iridExt != null && m.uniforms.containsKey("PbrIridExt")) {
            float[] arr = m.uniforms.get("PbrIridExt");
            iridExt.set(arr[0], arr[1], arr[2], maxEnvLod);
        }
        var envMatU = shader.getUniform("EnvViewToWorld");
        if (envMatU != null) {
            Minecraft mc = Minecraft.getInstance();
            envViewToWorld.identity();
            if (mc != null && mc.gameRenderer != null) {
                var cam = mc.gameRenderer.getMainCamera();
                var left = cam.getLeftVector();
                var up = cam.getUpVector();
                var look = cam.getLookVector();
                // View space: +X = right (-left), +Y = up, +Z = backward (-look).
                envViewToWorld.m00(-left.x()).m01(-left.y()).m02(-left.z());
                envViewToWorld.m10(up.x()).m11(up.y()).m12(up.z());
                envViewToWorld.m20(-look.x()).m21(-look.y()).m22(-look.z());
            }
            envMatU.set(envViewToWorld);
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
        boolean late = OculusStateGuard.isShaderPipelineLoaded()
                || com.tacz.guns.compat.iris.IrisCompat.isUsingRenderPack();
        long curFrame = BloomPostProcessor.currentFrameId();
        if (late && !OculusStateGuard.isOculusHandPass()
                && curFrame > 0 && readyFrame == curFrame && readyOculusHand && SurfaceOpaqueQueue.hasDraws()) {
            return;
        }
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
            String activeSkin = activeSkinOf(stack);
            // Deterministic 3-pass order for both inline (Vanilla) and queued (Iris/Oculus) paths:
            // opaque(0) -> translucent(1) -> additive(2).
            for (int pass = 0; pass < 3; pass++) {
                for (int i = 0; i < p.materials.size(); i++) {
                    var m = p.materials.get(i);
                    if (m.scene) continue;
                    int mPass = m.additive ? 2 : (m.depthWrite ? 0 : 1);
                    if (mPass != pass) continue;
                    RenderSystem.depthMask(m.depthWrite && !m.additive);
                    if (m.additive) {
                        RenderSystem.enableBlend();
                        RenderSystem.blendFuncSeparate(
                                com.mojang.blaze3d.platform.GlStateManager.SourceFactor.SRC_ALPHA,
                                com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE,
                                com.mojang.blaze3d.platform.GlStateManager.SourceFactor.ONE,
                                com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                    } else if (m.depthWrite) {
                        RenderSystem.disableBlend();
                    } else {
                        RenderSystem.enableBlend();
                        RenderSystem.defaultBlendFunc();
                    }
                    var shader = resolveShader(m);
                    bind(m, shader, false, activeSkin);
                    if (late) {
                        SurfaceOpaqueQueue.capture(model, pose, m, light);
                    } else {
                        model.renderSurfaceSubsetVbo(pose, m.bones, light);
                        draws++;
                    }
                    completed++;
                }
            }
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(true);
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
                readyOculusHand = late;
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
                int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                boolean usingOculusTarget = false;
                float maxBloom = 0f;
                int bloomTargetFbo = prevDrawFbo;
                GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, prevDepthRange);
                var mvStack = RenderSystem.getModelViewStack();
                mvStack.pushMatrix();
                mvStack.set(capturedModelView);
                RenderSystem.applyModelViewMatrix();
                try {
                    if (readyOculusHand && copyOculusHandDepth(viewport[2], viewport[3])) {
                        int mainColor = mc.getMainRenderTarget().getColorTextureId();
                        if (mainColor > 0) {
                            int bound = bindOculusCompositeTarget(mainColor);
                            if (bound != 0) {
                                usingOculusTarget = true;
                                bloomTargetFbo = bound;
                            } else {
                                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                            }
                        }
                    }
                    RenderSystem.setProjectionMatrix(projection, sorting);
                    RenderSystem.enableDepthTest();
                    RenderSystem.depthFunc(GL11.GL_LEQUAL);
                    GL11.glDepthFunc(GL11.GL_LEQUAL);
                    GL11.glDepthRange(0.0, 1.0);
                    RenderSystem.disableCull();
                    RenderSystem.colorMask(true, true, true, true);
                    GunSurfacePlan.Material previous = null;
                    // Deterministic 3-pass order: opaque(0) -> translucent(1) -> additive(2).
                    for (int pass = 0; pass < 3; pass++) {
                        for (int i = 0; i < SurfaceOpaqueQueue.size(); i++) {
                            var m = SurfaceOpaqueQueue.materialAt(i);
                            int mPass = m.additive ? 2 : (m.depthWrite ? 0 : 1);
                            if (mPass != pass) continue;
                            if (m != previous) {
                                RenderSystem.depthMask(m.depthWrite && !m.additive);
                                if (m.additive) {
                                    RenderSystem.enableBlend();
                                    RenderSystem.blendFuncSeparate(
                                            com.mojang.blaze3d.platform.GlStateManager.SourceFactor.SRC_ALPHA,
                                            com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE,
                                            com.mojang.blaze3d.platform.GlStateManager.SourceFactor.ONE,
                                            com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                                } else if (m.depthWrite) {
                                    RenderSystem.disableBlend();
                                } else {
                                    RenderSystem.enableBlend();
                                    RenderSystem.defaultBlendFunc();
                                }
                                bind(m, resolveShader(m), false, readySkin);
                                if (m.bloomIntensity > maxBloom) maxBloom = m.bloomIntensity;
                                previous = m;
                            }
                            SurfaceOpaqueQueue.drawAt(i);
                            draws++;
                        }
                    }
                    if (usingOculusTarget) {
                        oculusDepthUpdatedFrame = BloomPostProcessor.currentFrameId();
                    }
                    if (maxBloom > 0f && FxDiagnostics.bloomEnabled() && BloomPostProcessor.currentFrameId() != 0) {
                        var bloomRt = BloomPostProcessor.beginEmissivePass(
                                viewport[2], viewport[3], bloomTargetFbo,
                                usingOculusTarget ? oculusHandDepthTex : 0,
                                usingOculusTarget ? oculusDepthFmt : 0);
                        if (bloomRt != null) {
                            try {
                                RenderSystem.enableDepthTest();
                                RenderSystem.depthMask(false);
                                RenderSystem.disableCull();
                                RenderSystem.enableBlend();
                                GunSurfacePlan.Material prevB = null;
                                for (int i = 0; i < SurfaceOpaqueQueue.size(); i++) {
                                    var m = SurfaceOpaqueQueue.materialAt(i);
                                    if (m.bloomIntensity <= 0f) continue;
                                    if (m != prevB) {
                                        if (m.additive) {
                                            RenderSystem.blendFuncSeparate(
                                                    com.mojang.blaze3d.platform.GlStateManager.SourceFactor.SRC_ALPHA,
                                                    com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE,
                                                    com.mojang.blaze3d.platform.GlStateManager.SourceFactor.ONE,
                                                    com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
                                        } else {
                                            RenderSystem.defaultBlendFunc();
                                        }
                                        ShaderInstance bShader = resolveShader(m);
                                        bind(m, bShader, false, readySkin);
                                        var bloomOnly = bShader.getUniform("BloomPassOnly");
                                        if (bloomOnly != null) bloomOnly.set(1);
                                        prevB = m;
                                    }
                                    SurfaceOpaqueQueue.drawAt(i);
                                }
                            } finally {
                                BloomPostProcessor.endEmissivePass(bloomTargetFbo, viewport[2], viewport[3], maxBloom);
                            }
                        }
                    }
                    if (Boolean.getBoolean("tml.surfaceTrace") && !opaqueReported) {
                        opaqueReported = true;
                        org.apache.logging.log4j.LogManager.getLogger(GunSurfacePass.class)
                                .info("[TML SurfaceOrder] opaqueAfterFinal={} oculusDepthAligned={} pooledRecords={} vertexRebuilds=0",
                                        SurfaceOpaqueQueue.size(), usingOculusTarget, SurfaceOpaqueQueue.pooledRecords());
                    }
                } finally {
                    GL11.glDepthRange(prevDepthRange[0], prevDepthRange[1]);
                    RenderSystem.defaultBlendFunc();
                    RenderSystem.depthMask(true);
                    if (usingOculusTarget) {
                        detachOculusCompositeTarget();
                        FxHeldDepth.syncFromOculusCompositeDepth(oculusCopyFbo, viewport[2], viewport[3], oculusDepthFmt);
                        var mainRt = mc.getMainRenderTarget();
                        if (mainRt != null && prevDrawFbo == mainRt.frameBufferId) {
                            mainRt.bindWrite(false);
                        } else {
                            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                        }
                    }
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
        boolean oculusHand = readyOculusHand;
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
        int prevDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean usingOculusTarget = false;
        try (SurfaceGlState saved = new SurfaceGlState()) {
            OculusStateGuard.ensureUnlockedForComposite();
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            if (!Arrays.equals(viewport, readyViewport)) {
                skipped++;
                return;
            }
            if (oculusHand) {
                boolean hasFreshOpaqueDepth = oculusHandDepthTex != 0
                        && oculusDepthW == viewport[2] && oculusDepthH == viewport[3]
                        && BloomPostProcessor.currentFrameId() > 0
                        && oculusDepthUpdatedFrame == BloomPostProcessor.currentFrameId();
                if (hasFreshOpaqueDepth || copyOculusHandDepth(viewport[2], viewport[3])) {
                    int mainColor = mc.getMainRenderTarget().getColorTextureId();
                    if (mainColor > 0) {
                        int bound = bindOculusCompositeTarget(mainColor);
                        if (bound != 0) {
                            usingOculusTarget = true;
                        } else {
                            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                        }
                    }
                }
            }
            boolean captured = scene.capture(viewport);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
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
                    boolean rawUnit12 = SurfaceGlState.textureStateCapacity() <= 12;
                    if (!rawUnit12) {
                        shader.setSampler("SceneDepth", scene.depth());
                    } else {
                        shader.setSampler("SceneDepth", null);
                        int prevActive = com.mojang.blaze3d.platform.GlStateManager._getActiveTexture();
                        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
                        GL20.glUseProgram(shader.getId());
                        int depthLoc = GL20.glGetUniformLocation(shader.getId(), "SceneDepth");
                        if (depthLoc >= 0) GL20.glUniform1i(depthLoc, 12);
                        GL20.glUseProgram(prevProg);
                        GL13.glActiveTexture(GL13.GL_TEXTURE12);
                        GL11.glBindTexture(GL11.GL_TEXTURE_2D, scene.depth());
                        GL13.glActiveTexture(prevActive);
                    }
                    var c = shader.getUniform("SurfaceObjectCenterView");
                    if (c != null) {
                        capturedModelView.transformPosition(m.deferred.centerView, centerViewScratch);
                        c.set(centerViewScratch.x, centerViewScratch.y, centerViewScratch.z);
                    }
                    var ready = shader.getUniform("SurfaceObjectCenterReady");
                    if (ready != null) ready.set(m.objectCenter == null ? 0 : 1);
                    try {
                        m.deferred.draw(capturedModelView, projection, shader);
                    } finally {
                        if (rawUnit12) {
                            int prevActive = com.mojang.blaze3d.platform.GlStateManager._getActiveTexture();
                            GL13.glActiveTexture(GL13.GL_TEXTURE12);
                            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                            GL13.glActiveTexture(prevActive);
                        }
                    }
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
            if (usingOculusTarget) {
                detachOculusCompositeTarget();
                var mainRt = mc.getMainRenderTarget();
                if (mainRt != null && prevDrawFbo == mainRt.frameBufferId) {
                    mainRt.bindWrite(false);
                } else {
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDrawFbo);
                }
            }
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
        releaseOculusTargets();
        if (whiteTex != null) {
            whiteTex.close();
            whiteTex = null;
            whiteTexId = -1;
        }
        if (flatNormalTex != null) {
            flatNormalTex.close();
            flatNormalTex = null;
            flatNormalTexId = -1;
        }
    }

    public static long sceneCopies() { return scene.copies; }
    public static long sceneAllocations() { return scene.allocations; }
}
