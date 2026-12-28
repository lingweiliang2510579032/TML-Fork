package com.example.taczmeshloader.core;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;

import javax.annotation.Nullable;

/** Linear-blend skinned PolyMesh using live bone palette and streaming dynamic VertexBuffer (MC 1.21.1). */
public final class WeightedPolyMesh extends PolyMesh {
    private final WeightedSkin skin;
    private final int[] positionIndex;
    private final float[] uniquePos;
    private final float[] uniqueNorm;
    private long lastSkinnedVersion = -1L;
    private long bakedArraysVersion = -1L;
    private long uploadedPoseVersion = -1L;
    private int lastVboLight = Integer.MIN_VALUE;
    private boolean poseValid;
    @Nullable private VertexBuffer dynamicVbo;
    private final Matrix4f mvScratch = new Matrix4f();

    public WeightedPolyMesh(JsonObject mesh, float tw, float th, float[] pivot, IPolyMeshBone root, String owner) {
        super(mesh, tw, th, pivot);
        this.skin = new WeightedSkin(mesh.getAsJsonObject("skin"), mesh.getAsJsonArray("positions").size(), root, owner);
        int posCount = skin.getPositionCount();
        this.uniquePos = new float[posCount * 3];
        this.uniqueNorm = new float[posCount * 3];
        this.positionIndex = new int[getVertexCount()];
        int at = 0;
        for (JsonElement element : mesh.getAsJsonArray("polys")) {
            JsonArray face = element.getAsJsonArray();
            if (face.size() < 3) continue;
            for (int k = 1; k < face.size() - 1; k++) {
                positionIndex[at++] = face.get(0).getAsJsonArray().get(0).getAsInt();
                positionIndex[at++] = face.get(k).getAsJsonArray().get(0).getAsInt();
                positionIndex[at++] = face.get(k + 1).getAsJsonArray().get(0).getAsInt();
            }
        }
    }

    @Override
    public void capturePose() {
        capturedPose = skin.capturePalette(capturedPose);
    }

    private boolean updateSkinOnly() {
        try {
            if (capturedPose == null) skin.updatePalette();
            else skin.restorePalette(capturedPose);
        } catch (IllegalStateException invalidPose) {
            poseValid = false;
            return false;
        }
        poseValid = true;
        long ver = skin.getPaletteVersion();
        if (ver == lastSkinnedVersion) return true;
        skin.skinAllUnique(uniquePos, uniqueNorm);
        lastSkinnedVersion = ver;
        return true;
    }

    private void syncBakedArrays() {
        if (bakedArraysVersion == lastSkinnedVersion) return;
        for (int i = 0; i < vertexCount; i++) {
            int p3 = positionIndex[i] * 3;
            bakedX[i] = uniquePos[p3];
            bakedY[i] = uniquePos[p3 + 1];
            bakedZ[i] = uniquePos[p3 + 2];
            bakedNX[i] = uniqueNorm[p3];
            bakedNY[i] = uniqueNorm[p3 + 1];
            bakedNZ[i] = uniqueNorm[p3 + 2];
        }
        bakedArraysVersion = lastSkinnedVersion;
    }

    @Override
    public boolean isVboReady(int packedLight) {
        return true;
    }

    @Override
    public void ensureUploaded(int packedLight) {
        // Dynamic VBO uploads lazily during drawVBO using the live pose palette.
    }

    @Override
    public void drawVBO(Matrix4f posePose, int packedLight) {
        if (vertexCount == 0 || !updateSkinOnly()) return;
        if (dynamicVbo == null) {
            dynamicVbo = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        if (uploadedPoseVersion != lastSkinnedVersion || lastVboLight != packedLight) {
            BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);
            for (int i = 0; i < vertexCount; i++) {
                int p3 = positionIndex[i] * 3;
                builder.addVertex(uniquePos[p3], uniquePos[p3 + 1], uniquePos[p3 + 2])
                        .setColor(1f, 1f, 1f, 1f)
                        .setUv(bakedU[i], bakedV[i])
                        .setOverlay(OverlayTexture.NO_OVERLAY)
                        .setLight(packedLight)
                        .setNormal(-uniqueNorm[p3], -uniqueNorm[p3 + 1], -uniqueNorm[p3 + 2]);
            }
            MeshData mesh = builder.build();
            if (mesh == null) return;
            dynamicVbo.bind();
            dynamicVbo.upload(mesh);
            uploadedPoseVersion = lastSkinnedVersion;
            lastVboLight = packedLight;
        } else {
            dynamicVbo.bind();
        }
        mvScratch.set(RenderSystem.getModelViewMatrix()).mul(posePose);
        dynamicVbo.drawWithShader(mvScratch, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
        com.example.taczmeshloader.render.RenderStats.vboDraws[com.example.taczmeshloader.render.RenderStats.pass()]++;
    }

    @Override
    public boolean renderAccelerated(PoseStack.Pose pose, VertexConsumer consumer,
                                     int lightmap, int overlay,
                                     float red, float green, float blue, float alpha) {
        return false;
    }

    @Override
    public void compileConsumer(PoseStack.Pose pose, VertexConsumer consumer,
                                int lightmap, int overlay,
                                float red, float green, float blue, float alpha) {
        if (vertexCount == 0 || !updateSkinOnly()) return;
        syncBakedArrays();
        loadMatrices(pose);
        final int color = ((int) (alpha * 255.0f) << 24) | ((int) (red * 255.0f) << 16)
                | ((int) (green * 255.0f) << 8) | (int) (blue * 255.0f);
        float[] tmp = new float[8];
        for (int t = 0; t + 2 < vertexCount; t += 3) {
            emitSkinned(consumer, tmp, t, lightmap, overlay, color);
            emitSkinned(consumer, tmp, t + 1, lightmap, overlay, color);
            emitSkinned(consumer, tmp, t + 2, lightmap, overlay, color);
            emitSkinned(consumer, tmp, t + 2, lightmap, overlay, color);
        }
    }

    private void emitSkinned(VertexConsumer c, float[] tmp, int i, int light, int overlay, int color) {
        tmp[0] = bakedX[i];
        tmp[1] = bakedY[i];
        tmp[2] = bakedZ[i];
        tmp[3] = bakedU[i];
        tmp[4] = bakedV[i];
        tmp[5] = -bakedNX[i];
        tmp[6] = -bakedNY[i];
        tmp[7] = -bakedNZ[i];
        emitFast(c, tmp, 0, light, overlay, color);
    }

    @Override
    public void invalidateVboCache() {
        super.invalidateVboCache();
        if (dynamicVbo != null) {
            dynamicVbo.close();
            dynamicVbo = null;
        }
        uploadedPoseVersion = -1L;
        lastVboLight = Integer.MIN_VALUE;
    }

    @Override
    public void close() {
        invalidateVboCache();
        super.close();
    }
}
