package com.example.taczmeshloader.render.dissolve;

import com.example.taczmeshloader.core.PolyMesh;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.core.WeightedPolyMesh;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.render.SurfaceGlState;
import com.example.taczmeshloader.render.SurfaceMcLightmapBinding;
import com.example.taczmeshloader.render.SurfaceSamplerBinding;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.tacz.guns.compat.ar.ARCompat;
import com.tacz.guns.compat.oculus.OculusCompat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

/**
 * Coordinates data-driven per-bone dissolve drawing across both vanilla rendering (immediate VBO)
 * and Oculus/Iris shaderpack rendering (deferred post-{@code final} queue).
 */
public final class MeshDissolveRenderer {

    private MeshDissolveRenderer() {}

    public static int quantizeLight(int packedLight) {
        int sky = (packedLight >> 20) & 255;
        int blk = (packedLight >> 4) & 255;
        return ((sky & 252) << 20) | ((blk & 252) << 4);
    }

    /**
     * Evaluates whether a bone should bypass standard drawing (or be routed through dissolve).
     *
     * @return {@code true} if the caller's normal draw call should be skipped because this method
     *         culled, drew, or queued the mesh.
     */
    public static boolean handleBoneMeshDraw(
            PolyMeshModel model,
            String boneName,
            PolyMesh mesh,
            Matrix4f poseMat,
            int packedLight,
            ResourceLocation baseTexture,
            boolean translucentPass,
            boolean isGlowBone
    ) {
        if (model == null || boneName == null || mesh == null) {
            return false;
        }
        if (translucentPass || mesh instanceof WeightedPolyMesh) {
            return false;
        }
        PolyMeshDissolveAccess access = (PolyMeshDissolveAccess) (Object) model;
        MeshDissolveConfig cfg = access.tml$getDissolveConfig();
        if (cfg == null) {
            return false;
        }

        boolean interrupted = MeshDissolveContext.isGloballyInterrupted();
        boolean fpActive = !interrupted
                && access.tml$isFirstPersonActive()
                && !ScreenRenderTracker.isRenderingScreen()
                && !MeshDissolveContext.isShadowPass();
        float inspectSec = fpActive ? access.tml$getInspectSeconds() : -1.0f;

        MeshDissolveConfig.Layer layer = cfg.layerForBone(boneName);
        if (layer == null) {
            if (fpActive && !isGlowBone && OculusCompat.isUsingRenderPack() && access.tml$hasActiveLayerThisFrame()) {
                int qLight = quantizeLight(packedLight);
                mesh.ensureUploaded(qLight);
                MeshDissolveLateQueue.recordDepthPrepass(mesh, poseMat, qLight, baseTexture, getPivot(mesh));
            }
            return false;
        }

        // Hidden-outside-inspect parts must stay hidden even in 3rd-person, GUI, or non-inspect FP.
        if (!fpActive) {
            return layer.hideOutsideFpInspect;
        }

        if (isGlowBone) {
            return false;
        }

        if (!layer.isShaderActive(true, inspectSec)) {
            if (layer.hideOutsideFpInspect) {
                return true;
            }
            if (OculusCompat.isUsingRenderPack() && access.tml$hasActiveLayerThisFrame()) {
                int qLight = quantizeLight(packedLight);
                mesh.ensureUploaded(qLight);
                MeshDissolveLateQueue.recordDepthPrepass(mesh, poseMat, qLight, baseTexture, getPivot(mesh));
            }
            return false;
        }

        float control = layer.evalControl(inspectSec);
        if (inspectSec >= 0.0f && !layer.alwaysActive) {
            MeshDissolveContext.setActiveDissolveProgress(control);
        }
        if (layer.isCulled(true, inspectSec, control)) {
            return true;
        }

        ShaderInstance shader = MeshDissolveShader.get();
        if (shader == null) {
            return layer.hideOutsideFpInspect;
        }

        int qLight = quantizeLight(packedLight);
        mesh.ensureUploaded(qLight);

        float gridStrength = layer.gridGlow != null ? layer.gridGlow.evalStrength(inspectSec) : 0.0f;
        float fxTime = (float) ((System.nanoTime() / 1_000_000_000.0) % 3600.0);
        float[] pivot = getPivot(mesh);
        String skinId = access.tml$getSkinId();

        if (OculusCompat.isUsingRenderPack()) {
            MeshDissolveLateQueue.recordDissolve(
                    mesh, poseMat, qLight, baseTexture, pivot,
                    layer, control, gridStrength, skinId, fxTime
            );
            return true;
        }

        boolean restoreAr = ARCompat.shouldAccelerate();
        if (restoreAr) {
            ARCompat.disableAcceleration();
        }
        float[] savedColor = RenderSystem.getShaderColor().clone();
        try (SurfaceGlState ignored = new SurfaceGlState()) {
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
            RenderSystem.enableDepthTest();
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            drawDissolveEntry(shader, mesh, poseMat, qLight, baseTexture, pivot, layer, control, gridStrength, skinId, fxTime);
        } finally {
            RenderSystem.setShaderColor(savedColor[0], savedColor[1], savedColor[2], savedColor[3]);
            if (restoreAr) {
                ARCompat.resetAcceleration();
            }
        }
        return true;
    }

    static void drawDepthPrepass(
            ShaderInstance shader,
            PolyMesh mesh,
            Matrix4f poseMat,
            int qLight,
            ResourceLocation baseTexture,
            float[] pivot
    ) {
        setInt(shader, "DissolveMode", MeshDissolveConfig.MODE_NONE);
        setVec4(shader, "DissolveParams", 1.0f, 0.05f, 0.0f, 0.1f);
        setVec3(shader, "BonePivot", pivot[0], pivot[1], pivot[2]);
        SurfaceMcLightmapBinding.bind(shader);
        SurfaceSamplerBinding.bind(shader, "Sampler0", MeshDissolveShader.resolveTextureId(baseTexture));
        int white = MeshDissolveShader.getWhiteTexId();
        SurfaceSamplerBinding.bind(shader, "Sampler1", white);
        SurfaceSamplerBinding.bind(shader, "Sampler2", white);
        SurfaceSamplerBinding.bind(shader, "Sampler3", white);
        SurfaceSamplerBinding.bind(shader, "Sampler4", white);
        SurfaceSamplerBinding.bind(shader, "Sampler5", white);
        RenderSystem.setupShaderLights(shader);
        RenderSystem.setShader(() -> shader);
        mesh.drawVBO(poseMat, qLight);
    }

    static void drawDissolveEntry(
            ShaderInstance shader,
            PolyMesh mesh,
            Matrix4f poseMat,
            int qLight,
            ResourceLocation baseTexture,
            float[] pivot,
            MeshDissolveConfig.Layer layer,
            float control,
            float gridStrength,
            String skinId,
            float fxTime
    ) {
        setInt(shader, "DissolveMode", layer.mode);
        setInt(shader, "DissolveSubMode", layer.subMode);
        setVec4(shader, "DissolveParams", control, layer.edgeWidth, fxTime, layer.alphaCutoff);
        setVec4(shader, "CeilParams", layer.ceilValue, layer.ceilStrength, layer.ceilPow, layer.patternSpeed);
        setVec4(shader, "UvTransform", layer.uvTransform[0], layer.uvTransform[1], layer.uvTransform[2], layer.uvTransform[3]);
        setVec4(shader, "SweepPlane", layer.sweepPlane[0], layer.sweepPlane[1], layer.sweepPlane[2], layer.sweepPlane[3]);
        setInt(shader, "SweepSource", layer.sweepSource);
        boolean hasGrid = layer.gridGlow != null && gridStrength > 0.001f;
        setVec4(
                shader,
                "SweepFlags",
                layer.clampCoord ? 1.0f : 0.0f,
                (float) layer.maskChannel,
                gridStrength,
                hasGrid ? 1.0f : 0.0f
        );
        setVec3(shader, "BonePivot", pivot[0], pivot[1], pivot[2]);

        float[] c1 = layer.edgeColor1ForSkin(skinId);
        float[] c2 = layer.edgeColor2ForSkin(skinId);
        setVec3(shader, "EdgeColor1", c1[0], c1[1], c1[2]);
        setVec3(shader, "EdgeColor2", c2[0], c2[1], c2[2]);

        if (layer.gridGlow != null) {
            setVec4(shader, "GridColor", layer.gridGlow.color[0], layer.gridGlow.color[1], layer.gridGlow.color[2], layer.gridGlow.tileScale);
        } else {
            setVec4(shader, "GridColor", 0.0f, 0.0f, 0.0f, 4.0f);
        }

        SurfaceMcLightmapBinding.bind(shader);
        SurfaceSamplerBinding.bind(shader, "Sampler0", MeshDissolveShader.resolveTextureId(baseTexture));
        SurfaceSamplerBinding.bind(shader, "Sampler1", MeshDissolveShader.resolveTextureId(layer.noiseTexture));
        SurfaceSamplerBinding.bind(shader, "Sampler2", MeshDissolveShader.resolveTextureId(layer.maskTexture));

        ResourceLocation s3 = (layer.gridGlow != null && layer.gridGlow.tileTexture != null) ? layer.gridGlow.tileTexture : layer.edgeNoise1;
        ResourceLocation s4 = (layer.gridGlow != null && layer.gridGlow.gradTexture != null) ? layer.gridGlow.gradTexture : layer.edgeNoise2;
        ResourceLocation s5 = (layer.gridGlow != null && layer.gridGlow.edgeTexture != null) ? layer.gridGlow.edgeTexture : layer.auxMaskTexture;
        SurfaceSamplerBinding.bind(shader, "Sampler3", MeshDissolveShader.resolveTextureId(s3));
        SurfaceSamplerBinding.bind(shader, "Sampler4", MeshDissolveShader.resolveTextureId(s4));
        SurfaceSamplerBinding.bind(shader, "Sampler5", MeshDissolveShader.resolveTextureId(s5));

        RenderSystem.setupShaderLights(shader);
        RenderSystem.setShader(() -> shader);
        mesh.drawVBO(poseMat, qLight);
    }

    private static float[] getPivot(PolyMesh mesh) {
        if (mesh instanceof RestPivotHolder holder) {
            float[] p = holder.tml$getRestPivot();
            if (p != null) {
                return p;
            }
        }
        return new float[]{0.0f, 0.0f, 0.0f};
    }

    private static void setInt(ShaderInstance shader, String name, int val) {
        Uniform u = shader.getUniform(name);
        if (u != null) {
            u.set(val);
        }
    }

    private static void setVec3(ShaderInstance shader, String name, float x, float y, float z) {
        Uniform u = shader.getUniform(name);
        if (u != null) {
            u.set(x, y, z);
        }
    }

    private static void setVec4(ShaderInstance shader, String name, float x, float y, float z, float w) {
        Uniform u = shader.getUniform(name);
        if (u != null) {
            u.set(x, y, z, w);
        }
    }
}
