package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/** One source material, never an appearance-sorted list. Prepared scopes must be closed. */
public final class NativeMaterial {
    final String id;
    final int kind;
    final boolean character;
    final ResourceLocation[] textures;
    final float[] params;
    final float defaultRatio;
    final int defaultPattern;
    void warmAlternateTextures(net.minecraft.client.renderer.texture.TextureManager tm) {
        // Warmed asynchronously during NativeGunModel.loadNative via TmlAsyncTexturePreloader.
    }

    public ResourceLocation[] textures() {
        return textures.clone();
    }

    NativeMaterial(String id, int kind, ResourceLocation[] textures, float[] params, float ratio, int pattern) {
        this(id,kind,textures,params,ratio,pattern,false);
    }
    NativeMaterial(String id, int kind, ResourceLocation[] textures, float[] params, float ratio, int pattern, boolean character) {
        this.id=id; this.kind=kind; this.textures=textures.clone(); this.params=params.clone();
        this.character=character;
        defaultRatio=ratio; defaultPattern=pattern;
    }
    public String id() { return id; }
    public String family() { return character ? (kind==0?"character_skin":"character_avatar_fx") : "weapon"; }
    public boolean translucent() { return !character && kind == 3; }
    /** Immutable source attributes, encoded once against the mesh's source-space bounds. */
    public static final class SourceVertex {
        private final SourceBounds bounds;
        private final float u, v, r, g, b, a;
        private final int restXY, restZ, rgba;
        public SourceVertex(SourceBounds bounds, float[] uv, float[] rest, int[] sourceRGBABytes) {
            this.bounds = java.util.Objects.requireNonNull(bounds);
            if (sourceRGBABytes.length != 4) throw new IllegalArgumentException("Expected source RGBA bytes");
            for (int c : sourceRGBABytes) if (c < 0 || c > 255) throw new IllegalArgumentException("NZM RGBA must be unsigned bytes");
            u=uv[0]; v=uv[1];
            r=sourceRGBABytes[0]/255f; g=sourceRGBABytes[1]/255f;
            b=sourceRGBABytes[2]/255f; a=sourceRGBABytes[3]/255f;
            restXY=(bounds.encodeX(rest[0]) & 65535) | ((bounds.encodeY(rest[1]) & 65535) << 16);
            restZ=bounds.encodeZ(rest[2]) & 65535;
            rgba=((int)(r*255f)&255) | (((int)(g*255f)&255)<<8)
                    | (((int)(b*255f)&255)<<16) | (((int)(a*255f)&255)<<24);
        }
    }
    /** Immutable source layout; all bounds checks happen at construction and batch entry. */
    public static final class SourceBatch {
        private final SourceBounds bounds;
        private final SourceVertex[] values;
        public SourceBatch(SourceBounds bounds, SourceVertex[] values) {
            this.bounds=java.util.Objects.requireNonNull(bounds);
            this.values=values.clone();
            for (SourceVertex value : this.values) {
                java.util.Objects.requireNonNull(value);
                if (value.bounds != bounds && !value.bounds.equals(bounds))
                    throw new IllegalArgumentException("NZM source vertex belongs to different source bounds");
            }
        }
    }
    public Prepared prepare(MultiBufferSource.BufferSource buffers, SourceBounds sourceBounds, DrawState state) {
        RenderSystem.assertOnRenderThread();
        NativeMaterialShaders.requireReady(character);
        return new Prepared(buffers,sourceBounds,state);
    }

    /** Per-draw RenderType captures immutable uniforms; close flushes only this exact type. */
    public final class Prepared implements AutoCloseable {
        private final MultiBufferSource.BufferSource buffers;
        private final SourceBounds bounds;
        private final DrawState state;
        private final RenderType type;
        private VertexConsumer consumer;
        private final org.joml.Vector4f position = new org.joml.Vector4f();
        private final org.joml.Vector3f normal = new org.joml.Vector3f();
        private boolean closed, batchActive;
        private Prepared(MultiBufferSource.BufferSource buffers, SourceBounds bounds, DrawState state) {
            this.buffers=java.util.Objects.requireNonNull(buffers);
            this.bounds=java.util.Objects.requireNonNull(bounds);
            this.state=java.util.Objects.requireNonNull(state);
            type=NativeMaterialRenderTypes.create(NativeMaterial.this,bounds,state);
        }
        public RenderType renderType() { ensureOpen(); return type; }
        public VertexConsumer buffer() {
            ensureOpen();
            if (consumer == null) consumer=buffers.getBuffer(type);
            
            return consumer;
        }
        /** rest is UE XYZ centimetres (ActorX x,-y,z). posed/normal stay in the renderer's posed space.
         * UV and unsigned color bytes are unchanged source attributes; color is never a surface-alpha multiplier. */
        public void vertex(PoseStack stack, VertexConsumer out, float[] posed, float[] skinnedNormal,
                           float[] uv, float[] rest, int[] sourceRGBABytes) {
            ensureOpen();
            if (out != buffer()) throw new IllegalArgumentException("NZM consumer belongs to another prepared draw");
            if (sourceRGBABytes.length != 4) throw new IllegalArgumentException("Expected source RGBA bytes");
            for (int c : sourceRGBABytes) if (c<0 || c>255) throw new IllegalArgumentException("NZM RGBA must be unsigned bytes");
            position.set(posed[0],posed[1],posed[2],1f).mul(stack.last().pose());
            normalizeSafe(normal.set(skinnedNormal[0],skinnedNormal[1],skinnedNormal[2]).mul(stack.last().normal()));
            int restXY = (bounds.encodeX(rest[0]) & 65535) | ((bounds.encodeY(rest[1]) & 65535) << 16);
            int restZ = bounds.encodeZ(rest[2]) & 65535;
            // BufferBuilder's complete-vertex path preserves the layout without per-element advancement.
            out.addVertex(position.x(),position.y(),position.z(),
                    net.minecraft.util.FastColor.ARGB32.color(sourceRGBABytes[3], sourceRGBABytes[0], sourceRGBABytes[1], sourceRGBABytes[2]),
                    uv[0],uv[1],restXY,restZ,normal.x(),normal.y(),normal.z());
        }
        /** Pre-encoded path still submits through the actual consumer, including wrapped consumers. */
        public void vertex(PoseStack stack, VertexConsumer out, float[] posed, float[] skinnedNormal,
                           SourceVertex source) {
            ensureOpen();
            if (out != (consumer == null ? buffer() : consumer)) throw new IllegalArgumentException("NZM consumer belongs to another prepared draw");
            if (source.bounds != bounds && !source.bounds.equals(bounds))
                throw new IllegalArgumentException("NZM source vertex belongs to different source bounds");
            position.set(posed[0],posed[1],posed[2],1f).mul(stack.last().pose());
            normalizeSafe(normal.set(skinnedNormal[0],skinnedNormal[1],skinnedNormal[2]).mul(stack.last().normal()));
            out.addVertex(position.x(),position.y(),position.z(),
                    net.minecraft.util.FastColor.ARGB32.colorFromFloat(source.a, source.r, source.g, source.b),
                    source.u,source.v,source.restXY,source.restZ,normal.x(),normal.y(),normal.z());
        }
        /** Synchronous transaction. Caller keeps source arrays, indices and PoseStack stable until return. */
        public void vertices(PoseStack stack, VertexConsumer out, float[][] posed, float[][] skinnedNormals,
                             SourceBatch source, int[] order, int count) {
long nzmWorkStarted=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{
            ensureOpen();
            if (batchActive) throw new IllegalStateException("Nested NZM material batch");
            if (out != (consumer == null ? buffer() : consumer))
                throw new IllegalArgumentException("NZM consumer belongs to another prepared draw");
            if (source.bounds != bounds && !source.bounds.equals(bounds))
                throw new IllegalArgumentException("NZM source vertex belongs to different source bounds");
            if (posed.length != source.values.length || skinnedNormals.length != source.values.length
                    || count < 0 || count > order.length || (count & 3) != 0)
                throw new IllegalArgumentException("Invalid NZM material batch layout");
            batchActive=true;
            try (NativeVertexBatch.Sink sink=NativeVertexBatch.open(buffers,type,out,count)) {
                boolean intrinsic=sink.intrinsic();
                var pose=stack.last().pose(); var normalMatrix=stack.last().normal();
                for (int i=0; i<count; i++) {
                    int index=order[i];
                    SourceVertex vertex=source.values[index];
                    float[] p=posed[index], n=skinnedNormals[index];
                    position.set(p[0],p[1],p[2],1f).mul(intrinsic?pose:stack.last().pose());
                    normalizeSafe(normal.set(n[0],n[1],n[2]).mul(intrinsic?normalMatrix:stack.last().normal()));
                    sink.vertex(position.x(),position.y(),position.z(),vertex.r,vertex.g,vertex.b,vertex.a,
                            vertex.rgba,vertex.u,vertex.v,vertex.restXY,vertex.restZ,normal.x(),normal.y(),normal.z());
                }
                sink.finish();
            } finally { batchActive=false; }
        

}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(5,nzmWorkStarted);}
}
        private static void normalizeSafe(org.joml.Vector3f n) {
            if (n.lengthSquared() > 1e-12f) n.normalize();
        }
        private void ensureOpen() {
            RenderSystem.assertOnRenderThread();
            if (closed) throw new IllegalStateException("Closed NZM material draw");
        }
        @Override public void close() {
            if (batchActive) throw new IllegalStateException("Cannot close NZM material draw during a batch");
            if (closed) return;
            ensureOpen();
            try { if (consumer != null) { buffers.endBatch(type); } }
            finally { closed=true; }
        }
    }
}
