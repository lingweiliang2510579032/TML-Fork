package com.example.taczmeshloader.core;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import javax.annotation.Nullable;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Only meshes with explicit skin JSON use this live-palette streaming dynamic VBO. */
public final class WeightedPolyMesh extends PolyMesh {
    private final WeightedSkin skin;
    private final int[] positionIndex;
    private final float[] uniquePos, uniqueNorm;
    private final byte[] uniqueNormB;
    private long lastSkinnedVersion = -1L;
    private long bakedArraysVersion = -1L;
    private long uploadedPoseVersion = -1L;
    private int lastVboLight = Integer.MIN_VALUE;
    private float lastVboR = Float.NaN, lastVboG = Float.NaN, lastVboB = Float.NaN, lastVboA = Float.NaN;

    @Nullable private ByteBuffer stagingBuf;
    private long stagingAddr = 0L;
    private int stagingBytes = 0;
    private int streamVboId = 0;
    private int streamStride = 0;
    private int streamPosOff = -1;
    private int streamNormOff = -1;
    private int streamColorAttrIdx = -1;
    private int streamUv2AttrIdx = -1;
    private boolean streamDirectReady = false;

    @Nullable private BufferBuilder fallbackBuilder;
    @Nullable private VertexBuffer dynamic;
    private float starR = 1f, starG = 1f, starB = 1f, starA = 1f;
    private int starLight = 15728880;
    private boolean poseValid;

    public WeightedPolyMesh(JsonObject mesh, float tw, float th, float[] pivot, IPolyMeshBone root, String owner) {
        super(mesh, tw, th, pivot);
        skin = new WeightedSkin(mesh.getAsJsonObject("skin"), mesh.getAsJsonArray("positions").size(), root, owner);
        int posCount = skin.getPositionCount();
        uniquePos = new float[posCount * 3];
        uniqueNorm = new float[posCount * 3];
        uniqueNormB = new byte[posCount * 3];
        positionIndex = new int[getVertexCount()];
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

    /** Matches Minecraft BufferVertexConsumer.normalIntValue(float) bit-for-bit. */
    static byte normalByte(float v) {
        float c = v < -1f ? -1f : (v > 1f ? 1f : v);
        return (byte) ((int) (c * 127.0f) & 0xFF);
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
        int nLen = uniqueNorm.length;
        for (int i = 0; i < nLen; i++) {
            uniqueNormB[i] = normalByte(uniqueNorm[i]);
        }
        lastSkinnedVersion = ver;
        return true;
    }

    private void ensureBakedArraysSynced() {
        if (bakedArraysVersion == lastSkinnedVersion) return;
        int vc = getVertexCount();
        for (int i = 0; i < vc; i++) {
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

    private void initStreamingVbo() {
        int vc = getVertexCount();
        if (vc == 0) return;
        releaseGpuAndStaging();

        BufferBuilder tmp = new BufferBuilder(Math.max(4096, vc * 64));
        tmp.begin(getDrawMode(), DefaultVertexFormat.NEW_ENTITY);
        fillDynamicBuffer(tmp, 0, 1f, 1f, 1f, 1f);
        BufferBuilder.RenderedBuffer rendered = tmp.end();

        BufferBuilder.DrawState ds = rendered.drawState();
        VertexFormat fmt = ds.format();
        if (fmt == null) fmt = DefaultVertexFormat.NEW_ENTITY;
        List<VertexFormatElement> elements = fmt.getElements();
        int posOff = -1, normOff = -1, cIdx = -1, uIdx = -1;
        int offset = 0;
        for (int idx = 0; idx < elements.size(); idx++) {
            VertexFormatElement el = elements.get(idx);
            if (posOff < 0 && el.equals(DefaultVertexFormat.ELEMENT_POSITION)
                    && el.getType() == VertexFormatElement.Type.FLOAT) {
                posOff = offset;
            } else if (normOff < 0 && el.equals(DefaultVertexFormat.ELEMENT_NORMAL)
                    && el.getType() == VertexFormatElement.Type.BYTE) {
                normOff = offset;
            }
            if (cIdx < 0 && el.equals(DefaultVertexFormat.ELEMENT_COLOR)) cIdx = idx;
            else if (uIdx < 0 && el.equals(DefaultVertexFormat.ELEMENT_UV2)) uIdx = idx;
            offset += el.getByteSize();
        }
        int stride = fmt.getVertexSize();
        int expectedBytes = vc * stride;
        ByteBuffer src = rendered.vertexBuffer();
        ByteBuffer copy = null;
        if (src != null && ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN
                && posOff >= 0 && normOff >= 0 && stride > 0
                && src.remaining() == expectedBytes && expectedBytes > 0) {
            copy = MemoryUtil.memAlloc(expectedBytes).order(ByteOrder.LITTLE_ENDIAN);
            copy.clear().put(src.duplicate()).flip();
        }

        VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        int vboId = 0;
        try {
            vb.bind();
            vb.upload(rendered);
            vboId = GL20.glGetVertexAttribi(0, GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
            if (copy != null && vboId > 0) {
                if (uIdx >= 0) GlStateManager._disableVertexAttribArray(uIdx);
                if (cIdx >= 0) GlStateManager._disableVertexAttribArray(cIdx);
            }
            VertexBuffer.unbind();
        } catch (RuntimeException | Error err) {
            VertexBuffer.unbind();
            if (copy != null) {
                MemoryUtil.memFree(copy);
            }
            closeVboSafely(vb);
            throw err;
        }

        this.dynamic = vb;
        this.uploadedPoseVersion = -1L;
        this.lastVboLight = Integer.MIN_VALUE;
        if (copy != null && vboId > 0) {
            this.stagingBuf = copy;
            this.stagingAddr = MemoryUtil.memAddress(copy);
            this.stagingBytes = expectedBytes;
            this.streamVboId = vboId;
            this.streamStride = stride;
            this.streamPosOff = posOff;
            this.streamNormOff = normOff;
            this.streamColorAttrIdx = cIdx;
            this.streamUv2AttrIdx = uIdx;
            this.streamDirectReady = true;
        } else {
            if (copy != null) {
                MemoryUtil.memFree(copy);
            }
            this.streamDirectReady = false;
        }
    }

    private void uploadStreamingPose() {
        final int vc = getVertexCount();
        final int[] pIdx = this.positionIndex;
        final float[] up = this.uniquePos;
        final byte[] unb = this.uniqueNormB;
        final long base = this.stagingAddr;
        final long stride = this.streamStride;
        final long pOff = this.streamPosOff;
        final long nOff = this.streamNormOff;
        for (int i = 0; i < vc; i++) {
            int p3 = pIdx[i] * 3;
            long vAddr = base + i * stride;
            long pa = vAddr + pOff;
            MemoryUtil.memPutFloat(pa, up[p3]);
            MemoryUtil.memPutFloat(pa + 4L, up[p3 + 1]);
            MemoryUtil.memPutFloat(pa + 8L, up[p3 + 2]);
            long na = vAddr + nOff;
            MemoryUtil.memPutByte(na, unb[p3]);
            MemoryUtil.memPutByte(na + 1L, unb[p3 + 1]);
            MemoryUtil.memPutByte(na + 2L, unb[p3 + 2]);
        }
        int prevArrayBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.streamVboId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, this.stagingBuf, GL15.GL_STREAM_DRAW);
        } finally {
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
        }
        this.uploadedPoseVersion = this.lastSkinnedVersion;
    }

    private boolean syncStreamingPose() {
        if (!updateSkinOnly()) return false;
        if (dynamic == null) {
            initStreamingVbo();
            if (dynamic == null) return false;
        }
        if (streamDirectReady && uploadedPoseVersion != lastSkinnedVersion) {
            uploadStreamingPose();
        }
        return true;
    }

    boolean isStreamVboInitialized() {
        return dynamic != null;
    }

    boolean isPoseValid() {
        return poseValid;
    }

    int getStreamUv2AttrIndex() {
        return streamUv2AttrIdx;
    }

    int getStreamColorAttrIndex() {
        return streamColorAttrIdx;
    }

    /** Updates skin & streams vertices into VBO; returns ready buffer for BatchDrawSession, or null for fallback/skip. */
    @Nullable
    VertexBuffer prepareForBatchDraw() {
        if (!syncStreamingPose()) return null;
        return streamDirectReady ? dynamic : null;
    }

    @Override
    public void ensureUploaded(int light) {
        if (getVertexCount() > 0 && dynamic == null) {
            initStreamingVbo();
        }
    }

    @Override
    public boolean isVboReady(int light) {
        return getVertexCount() == 0 || dynamic != null;
    }

    @Override
    public void drawVBO(Matrix4f pose, int light) {
        drawVBO(pose, light, 1f, 1f, 1f, 1f);
    }

    @Override
    public void drawVBO(Matrix4f pose, int light, float r, float g, float b, float a) {
        if (!syncStreamingPose()) return;
        VertexBuffer vb = this.dynamic;
        if (vb == null) return;
        float cr = clamp01(r), cg = clamp01(g), cb = clamp01(b), ca = clamp01(a);
        if (streamDirectReady) {
            vb.bind();
            int uIdx = this.streamUv2AttrIdx;
            int cIdx = this.streamColorAttrIdx;
            if (uIdx >= 0) {
                GL30.glVertexAttribI4i(uIdx, unpackLightU(light), unpackLightV(light), 0, 1);
            }
            if (cIdx >= 0) {
                GL20.glVertexAttrib4f(cIdx, PolyMesh.clamp01(cr), PolyMesh.clamp01(cg), PolyMesh.clamp01(cb), PolyMesh.clamp01(ca));
            }
            vb.drawWithShader(pose, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
            if (cIdx >= 0 && (cr != 1f || cg != 1f || cb != 1f || ca != 1f)) {
                GL20.glVertexAttrib4f(cIdx, 1f, 1f, 1f, 1f);
            }
            VertexBuffer.unbind();
            return;
        }
        // Fallback path when direct streaming buffer is unavailable (e.g. unexpected vertex format or big-endian)
        ensureBakedArraysSynced();
        boolean needUpload = (uploadedPoseVersion != lastSkinnedVersion
                || light != lastVboLight
                || cr != lastVboR || cg != lastVboG || cb != lastVboB || ca != lastVboA);
        if (needUpload) {
            if (fallbackBuilder == null) {
                fallbackBuilder = new BufferBuilder(Math.max(4096, getVertexCount() * 64));
            }
            fallbackBuilder.begin(getDrawMode(), DefaultVertexFormat.NEW_ENTITY);
            fillDynamicBuffer(fallbackBuilder, light, cr, cg, cb, ca);
            vb.bind();
            vb.upload(fallbackBuilder.end());
            uploadedPoseVersion = lastSkinnedVersion;
            lastVboLight = light;
            lastVboR = cr;
            lastVboG = cg;
            lastVboB = cb;
            lastVboA = ca;
        } else {
            vb.bind();
        }
        vb.drawWithShader(pose, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
    }

    /** Same attributes used by both real dynamic VBO uploads; package access for capture tests. */
    void fillDynamicBuffer(VertexConsumer output, int light, float r, float g, float b, float a) {
        float cr = PolyMesh.clamp01(r), cg = PolyMesh.clamp01(g), cb = PolyMesh.clamp01(b), ca = PolyMesh.clamp01(a);
        for (int i = 0; i < getVertexCount(); i++) {
            output.vertex(bakedX[i], bakedY[i], bakedZ[i]).color(cr, cg, cb, ca)
                    .uv(bakedU[i], bakedV[i]).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                    .normal(bakedNX[i], bakedNY[i], bakedNZ[i]).endVertex();
        }
    }

    @Override
    public void compileConsumer(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay,
                                float r, float g, float b, float a, float u, float v) {
        if (!updateSkinOnly()) return;
        ensureBakedArraysSynced();
        emit(pose, consumer, light, overlay, r, g, b, a, u, v, false);
    }

    @Override
    public void compileTrianglesConsumer(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay,
                                         float r, float g, float b, float a) {
        if (!hasSmoothNormals()) throw new IllegalStateException("Triangle consumer requires smooth_normals");
        if (!updateSkinOnly()) return;
        ensureBakedArraysSynced();
        emit(pose, consumer, light, overlay, r, g, b, a, 0, 0, true);
    }

    private void emit(PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay,
                      float r, float g, float b, float a, float u, float v, boolean triangles) {
        float cr = PolyMesh.clamp01(r), cg = PolyMesh.clamp01(g), cb = PolyMesh.clamp01(b), ca = PolyMesh.clamp01(a);
        boolean expand = !triangles;
        int n = expand ? getVertexCount() / 3 * 4 : getVertexCount();
        for (int output = 0; output < n; output++) {
            int i = expand ? output / 4 * 3 + Math.min(output % 4, 2) : output;
            consumer.vertex(pose.pose(), bakedX[i], bakedY[i], bakedZ[i]).color(cr, cg, cb, ca)
                    .uv(bakedU[i] + u, bakedV[i] + v).overlayCoords(overlay).uv2(light)
                    .normal(pose.normal(), bakedNX[i], bakedNY[i], bakedNZ[i]).endVertex();
        }
    }

    @Override
    public void ensureStarflowUploaded(float r, float g, float b, float a, int light) {
        starR = r;
        starG = g;
        starB = b;
        starA = a;
        starLight = light;
        ensureUploaded(light);
    }

    @Override
    public void drawStarflowVbo(Matrix4f pose) {
        drawVBO(pose, starLight, starR, starG, starB, starA);
    }

    @Override
    public void drawStarflowVbo(Matrix4f pose, float r, float g, float b, float a, int light) {
        drawVBO(pose, light, r, g, b, a);
    }

    @Override
    public void invalidateStarflowVbo() {
        super.invalidateStarflowVbo();
    }

    private void releaseGpuAndStaging() {
        if (dynamic != null) {
            closeVboSafely(dynamic);
            dynamic = null;
        }
        if (stagingBuf != null) {
            MemoryUtil.memFree(stagingBuf);
            stagingBuf = null;
            stagingAddr = 0L;
            stagingBytes = 0;
        }
        streamVboId = 0;
        streamStride = 0;
        streamPosOff = -1;
        streamNormOff = -1;
        streamColorAttrIdx = -1;
        streamUv2AttrIdx = -1;
        streamDirectReady = false;
        fallbackBuilder = null;
        uploadedPoseVersion = -1L;
        lastVboLight = Integer.MIN_VALUE;
    }

    @Override
    public void invalidateVboCache() {
        releaseGpuAndStaging();
        super.invalidateVboCache();
    }

    @Override
    public void close() {
        releaseGpuAndStaging();
        super.close();
    }

    @Override
    public int getUploadedVboCount() {
        return dynamic != null ? 1 : 0;
    }

    private WeightedSkin.PoseSnapshot capturedPose;

    public WeightedSkin.PoseSnapshot captureSurfacePose(WeightedSkin.PoseSnapshot reuse) {
        try {
            return skin.capturePalette(reuse);
        } catch (IllegalStateException invalidPose) {
            return null;
        }
    }

    public void drawCapturedVBO(Matrix4f pose, int light, WeightedSkin.PoseSnapshot snapshot) {
        if (snapshot == null) return;
        capturedPose = snapshot;
        try {
            drawVBO(pose, light);
        } finally {
            capturedPose = null;
        }
    }
}
