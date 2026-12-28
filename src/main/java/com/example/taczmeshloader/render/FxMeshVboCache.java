package com.example.taczmeshloader.render;

import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;

import javax.annotation.Nullable;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Static indexed GPU VBO/VAO cache for 3D {@link FxMesh} particles.
 *
 * <p>Eliminates per-frame CPU matrix transformation, normal transformation, and degenerate quad
 * expansion for heavy 3D FX meshes (and avoids repeating that CPU work during the bloom pass).
 * Emitters sharing the same {@code float[][]} instance via {@code vertices_ref} share ONE GPU buffer.</p>
 */
public final class FxMeshVboCache {

    private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("tml.fx.meshVbo", "true"));
    private static final int STRIDE_BYTES = 8 * Float.BYTES; // pos(3f) + uv(2f) + normal(3f)

    private static final Map<float[][], MeshVbo> CACHE = new IdentityHashMap<>();
    private static final Map<Integer, ProgramAttribs> ATTRIB_CACHE = new HashMap<>();
    private static final AtomicLong DRAWS = new AtomicLong();
    private static final AtomicLong UPLOADED = new AtomicLong();
    private static Boolean supportedCache = null;

    private FxMeshVboCache() {}

    public static boolean isEnabled() {
        return ENABLED;
    }

    public static boolean isSupported() {
        if (!ENABLED) return false;
        Boolean s = supportedCache;
        if (s == null) {
            try {
                s = GL.getCapabilities().OpenGL30;
            } catch (Throwable ignored) {
                s = false;
            }
            supportedCache = s;
        }
        return s;
    }

    public static long drawCount() {
        return DRAWS.get();
    }

    public static long uploadedCount() {
        return UPLOADED.get();
    }

    public static int cachedMeshCount() {
        return CACHE.size();
    }

    private record VertexKey(int x, int y, int z, int u, int v, int nx, int ny, int nz) {
        static VertexKey of(float px, float py, float pz, float tu, float tv, float nx, float ny, float nz) {
            return new VertexKey(
                    Float.floatToRawIntBits(px),
                    Float.floatToRawIntBits(py),
                    Float.floatToRawIntBits(pz),
                    Float.floatToRawIntBits(tu),
                    Float.floatToRawIntBits(tv),
                    Float.floatToRawIntBits(nx),
                    Float.floatToRawIntBits(ny),
                    Float.floatToRawIntBits(nz)
            );
        }
    }

    private static final class ProgramAttribs {
        final int programId;
        final int pos;
        final int color;
        final int uv0;
        final int uv1;
        final int uv2;
        final int normal;
        final boolean entityCompatible;
        final boolean plainCompatible;

        ProgramAttribs(ShaderInstance shader) {
            this.programId = shader.getId();
            this.pos = GL20.glGetAttribLocation(programId, "Position");
            this.color = GL20.glGetAttribLocation(programId, "Color");
            this.uv0 = GL20.glGetAttribLocation(programId, "UV0");
            this.uv1 = GL20.glGetAttribLocation(programId, "UV1");
            this.uv2 = GL20.glGetAttribLocation(programId, "UV2");
            this.normal = GL20.glGetAttribLocation(programId, "Normal");
            this.entityCompatible = pos >= 0 && uv0 >= 0 && color >= 0 && uv1 >= 0 && uv2 >= 0 && normal >= 0;
            this.plainCompatible = pos >= 0 && uv0 >= 0 && color >= 0 && uv2 >= 0;
        }
    }

    private static final class MeshVbo {
        final int vbo;
        final int ebo;
        final int indexCount;
        final int indexType;
        final int uniqueVertices;
        // Cached VAOs bound to the last matching attribute location signature.
        int entityVao;
        int entityPosLoc = -1, entityUv0Loc = -1, entityNormLoc = -1;
        int plainVao;
        int plainPosLoc = -1, plainUv0Loc = -1;

        MeshVbo(int vbo, int ebo, int indexCount, int indexType, int uniqueVertices) {
            this.vbo = vbo;
            this.ebo = ebo;
            this.indexCount = indexCount;
            this.indexType = indexType;
            this.uniqueVertices = uniqueVertices;
        }

        int bindEntityVao(ProgramAttribs a) {
            if (entityVao == 0 || entityPosLoc != a.pos || entityUv0Loc != a.uv0 || entityNormLoc != a.normal) {
                if (entityVao != 0) GL30.glDeleteVertexArrays(entityVao);
                entityVao = GL30.glGenVertexArrays();
                entityPosLoc = a.pos;
                entityUv0Loc = a.uv0;
                entityNormLoc = a.normal;
                GL30.glBindVertexArray(entityVao);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                GL20.glEnableVertexAttribArray(a.pos);
                GL20.glVertexAttribPointer(a.pos, 3, GL11.GL_FLOAT, false, STRIDE_BYTES, 0L);
                GL20.glEnableVertexAttribArray(a.uv0);
                GL20.glVertexAttribPointer(a.uv0, 2, GL11.GL_FLOAT, false, STRIDE_BYTES, 3L * Float.BYTES);
                GL20.glEnableVertexAttribArray(a.normal);
                GL20.glVertexAttribPointer(a.normal, 3, GL11.GL_FLOAT, false, STRIDE_BYTES, 5L * Float.BYTES);
                GL20.glDisableVertexAttribArray(a.color);
                GL20.glDisableVertexAttribArray(a.uv1);
                GL20.glDisableVertexAttribArray(a.uv2);
            } else {
                GL30.glBindVertexArray(entityVao);
            }
            return entityVao;
        }

        int bindPlainVao(ProgramAttribs a) {
            if (plainVao == 0 || plainPosLoc != a.pos || plainUv0Loc != a.uv0) {
                if (plainVao != 0) GL30.glDeleteVertexArrays(plainVao);
                plainVao = GL30.glGenVertexArrays();
                plainPosLoc = a.pos;
                plainUv0Loc = a.uv0;
                GL30.glBindVertexArray(plainVao);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
                GL20.glEnableVertexAttribArray(a.pos);
                GL20.glVertexAttribPointer(a.pos, 3, GL11.GL_FLOAT, false, STRIDE_BYTES, 0L);
                GL20.glEnableVertexAttribArray(a.uv0);
                GL20.glVertexAttribPointer(a.uv0, 2, GL11.GL_FLOAT, false, STRIDE_BYTES, 3L * Float.BYTES);
                GL20.glDisableVertexAttribArray(a.color);
                GL20.glDisableVertexAttribArray(a.uv2);
            } else {
                GL30.glBindVertexArray(plainVao);
            }
            return plainVao;
        }

        void close() {
            if (entityVao != 0) GL30.glDeleteVertexArrays(entityVao);
            if (plainVao != 0) GL30.glDeleteVertexArrays(plainVao);
            if (vbo != 0) GL15.glDeleteBuffers(vbo);
            if (ebo != 0) GL15.glDeleteBuffers(ebo);
            entityVao = plainVao = 0;
        }
    }

    @Nullable
    private static MeshVbo getOrCreate(float[][] vertices) {
        if (vertices == null || vertices.length == 0 || vertices.length % 3 != 0) return null;
        MeshVbo cached = CACHE.get(vertices);
        if (cached != null) return cached;

        int rawCount = vertices.length;
        Map<VertexKey, Integer> dedup = new HashMap<>(rawCount * 2);
        float[] tmpVerts = new float[rawCount * 8];
        int[] indices = new int[rawCount];
        int uniqueCount = 0;

        for (int i = 0; i < rawCount; i++) {
            float[] row = vertices[i];
            float px = row[0], py = row[1], pz = row[2];
            float tu = row[3], tv = row[4];
            float nx = row.length >= 8 ? row[5] : 0f;
            float ny = row.length >= 8 ? row[6] : 0f;
            float nz = row.length >= 8 ? row[7] : 1f;
            VertexKey key = VertexKey.of(px, py, pz, tu, tv, nx, ny, nz);
            Integer existing = dedup.get(key);
            if (existing != null) {
                indices[i] = existing;
            } else {
                int idx = uniqueCount++;
                dedup.put(key, idx);
                int off = idx * 8;
                tmpVerts[off] = px;
                tmpVerts[off + 1] = py;
                tmpVerts[off + 2] = pz;
                tmpVerts[off + 3] = tu;
                tmpVerts[off + 4] = tv;
                tmpVerts[off + 5] = nx;
                tmpVerts[off + 6] = ny;
                tmpVerts[off + 7] = nz;
                indices[i] = idx;
            }
        }

        boolean useShort = uniqueCount <= 65535;
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevArrayBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int prevElemBuf = GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING);

        ByteBuffer vBuf = MemoryUtil.memAlloc(uniqueCount * STRIDE_BYTES);
        ByteBuffer iBuf = MemoryUtil.memAlloc(rawCount * (useShort ? Short.BYTES : Integer.BYTES));
        int vbo = 0;
        int ebo = 0;
        try {
            FloatBuffer fv = vBuf.asFloatBuffer();
            fv.put(tmpVerts, 0, uniqueCount * 8);
            if (useShort) {
                for (int idx : indices) iBuf.putShort((short) idx);
            } else {
                for (int idx : indices) iBuf.putInt(idx);
            }
            iBuf.flip();

            GL30.glBindVertexArray(0);
            vbo = GL15.glGenBuffers();
            ebo = GL15.glGenBuffers();
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, vBuf, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, iBuf, GL15.GL_STATIC_DRAW);

            MeshVbo created = new MeshVbo(vbo, ebo, rawCount,
                    useShort ? GL11.GL_UNSIGNED_SHORT : GL11.GL_UNSIGNED_INT, uniqueCount);
            CACHE.put(vertices, created);
            UPLOADED.incrementAndGet();
            vbo = 0;
            ebo = 0;
            return created;
        } finally {
            MemoryUtil.memFree(vBuf);
            MemoryUtil.memFree(iBuf);
            if (vbo != 0) GL15.glDeleteBuffers(vbo);
            if (ebo != 0) GL15.glDeleteBuffers(ebo);
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevElemBuf);
        }
    }

    private static ProgramAttribs getAttribs(ShaderInstance shader) {
        int id = shader.getId();
        ProgramAttribs cached = ATTRIB_CACHE.get(id);
        if (cached != null && cached.programId == id) return cached;
        ProgramAttribs created = new ProgramAttribs(shader);
        ATTRIB_CACHE.put(id, created);
        return created;
    }

    public static void releaseAll() {
        RenderSystem.assertOnRenderThread();
        for (MeshVbo v : CACHE.values()) {
            v.close();
        }
        CACHE.clear();
        ATTRIB_CACHE.clear();
    }

    /**
     * Batched GPU draw scope for consecutive 3D {@link FxMesh} particles sharing the same
     * {@link RenderType} and optional uniforms.
     */
    public static final class MeshBatchSession {
        @Nullable private RenderType activeType;
        @Nullable private ShaderInstance activeShader;
        @Nullable private ProgramAttribs activeAttribs;
        @Nullable private Uniform modelViewUniform;
        private boolean plainMode;
        private int lastVao = -1;
        private float lastDepthFade = Float.NaN;
        private boolean lastSubBlend = false;
        private float lastR = Float.NaN, lastG = Float.NaN, lastB = Float.NaN, lastA = Float.NaN;
        private int lastUv1X = Integer.MIN_VALUE, lastUv1Y = Integer.MIN_VALUE;
        private int lastUv2X = Integer.MIN_VALUE, lastUv2Y = Integer.MIN_VALUE;

        public boolean isOpen() {
            return activeType != null;
        }

        public boolean matches(RenderType type, float depthFade, boolean subBlend) {
            return activeType == type
                    && Float.compare(lastDepthFade, depthFade) == 0
                    && lastSubBlend == subBlend;
        }

        public boolean begin(RenderType type, float depthFade, boolean subBlend, boolean plainMode,
                             @Nullable Runnable uniformApplier) {
            close();
            if (!isSupported()) return false;
            type.setupRenderState();
            if (uniformApplier != null) {
                uniformApplier.run();
            }
            ShaderInstance shader = RenderSystem.getShader();
            if (shader == null) {
                type.clearRenderState();
                return false;
            }
            ProgramAttribs attribs = getAttribs(shader);
            if (plainMode ? !attribs.plainCompatible : !attribs.entityCompatible) {
                type.clearRenderState();
                return false;
            }
            for (int i = 0; i < 12; i++) {
                shader.setSampler("Sampler" + i, RenderSystem.getShaderTexture(i));
            }
            if (shader.MODEL_VIEW_MATRIX != null) shader.MODEL_VIEW_MATRIX.set(RenderSystem.getModelViewMatrix());
            if (shader.PROJECTION_MATRIX != null) shader.PROJECTION_MATRIX.set(RenderSystem.getProjectionMatrix());
            if (shader.INVERSE_VIEW_ROTATION_MATRIX != null) shader.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
            if (shader.COLOR_MODULATOR != null) shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
            if (shader.GLINT_ALPHA != null) shader.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
            if (shader.FOG_START != null) shader.FOG_START.set(RenderSystem.getShaderFogStart());
            if (shader.FOG_END != null) shader.FOG_END.set(RenderSystem.getShaderFogEnd());
            if (shader.FOG_COLOR != null) shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
            if (shader.FOG_SHAPE != null) shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
            if (shader.TEXTURE_MATRIX != null) shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
            if (shader.GAME_TIME != null) shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
            if (shader.SCREEN_SIZE != null) {
                Window window = Minecraft.getInstance().getWindow();
                shader.SCREEN_SIZE.set((float) window.getWidth(), (float) window.getHeight());
            }
            if (shader.LINE_WIDTH != null) shader.LINE_WIDTH.set(RenderSystem.getShaderLineWidth());
            RenderSystem.setupShaderLights(shader);
            shader.apply();

            this.activeType = type;
            this.activeShader = shader;
            this.activeAttribs = attribs;
            this.modelViewUniform = shader.MODEL_VIEW_MATRIX;
            this.plainMode = plainMode;
            this.lastDepthFade = depthFade;
            this.lastSubBlend = subBlend;
            this.lastVao = -1;
            this.lastR = this.lastG = this.lastB = this.lastA = Float.NaN;
            this.lastUv1X = this.lastUv1Y = this.lastUv2X = this.lastUv2Y = Integer.MIN_VALUE;
            return true;
        }

        public boolean draw(float[][] vertices, Matrix4f modelView,
                            float r, float g, float b, float a,
                            int uv1x, int uv1y, int uv2x, int uv2y) {
            if (activeType == null || activeShader == null || activeAttribs == null) return false;
            MeshVbo meshVbo = getOrCreate(vertices);
            if (meshVbo == null) return false;
            int vao = plainMode ? meshVbo.bindPlainVao(activeAttribs) : meshVbo.bindEntityVao(activeAttribs);
            this.lastVao = vao;

            if (r != lastR || g != lastG || b != lastB || a != lastA) {
                GL20.glVertexAttrib4f(activeAttribs.color, r, g, b, a);
                lastR = r; lastG = g; lastB = b; lastA = a;
            }
            if (!plainMode && (uv1x != lastUv1X || uv1y != lastUv1Y)) {
                GL30.glVertexAttribI4i(activeAttribs.uv1, uv1x, uv1y, 0, 1);
                lastUv1X = uv1x; lastUv1Y = uv1y;
            }
            if (uv2x != lastUv2X || uv2y != lastUv2Y) {
                GL30.glVertexAttribI4i(activeAttribs.uv2, uv2x, uv2y, 0, 1);
                lastUv2X = uv2x; lastUv2Y = uv2y;
            }
            if (modelViewUniform != null) {
                modelViewUniform.set(modelView);
                modelViewUniform.upload();
            }
            GL11.glDrawElements(GL11.GL_TRIANGLES, meshVbo.indexCount, meshVbo.indexType, 0L);
            DRAWS.incrementAndGet();
            return true;
        }

        public void close() {
            if (activeType == null) return;
            try {
                if (activeAttribs != null) {
                    GL20.glVertexAttrib4f(activeAttribs.color, 1f, 1f, 1f, 1f);
                }
                GL30.glBindVertexArray(0);
                BufferUploader.invalidate();
                if (activeShader != null) {
                    activeShader.clear();
                }
            } finally {
                RenderType t = activeType;
                activeType = null;
                activeShader = null;
                activeAttribs = null;
                modelViewUniform = null;
                lastVao = -1;
                t.clearRenderState();
            }
        }
    }
}
