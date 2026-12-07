package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;

/** Optional transport for synchronous material batches. Never unwraps a consumer. */
public final class NativeVertexBatch {
    /** Implement only for a successful, live, unextended NEW_ENTITY/QUADS begin.
     * The source owns the wrapper contract, including bounded scratch needs for 64 vertices. */
    public interface UnextendedSource {
        boolean supportsNativeBatch(RenderType type, VertexConsumer out);
    }
    interface Backend { Sink open(VertexConsumer out); }
    abstract static class Sink implements AutoCloseable {
        boolean intrinsic() { return false; }
        abstract void vertex(float x,float y,float z,float r,float g,float b,float a,int rgba,
                             float u,float v,int overlay,int light,float nx,float ny,float nz);
        void finish() {}
        @Override public void close() {}
    }
    private static final Backend BACKEND = backend();
    private static boolean forceConsumer;
    // Render-thread-only writes. Snapshot is also render-thread-only.
    private static final long[] COUNTERS = new long[8];
    private NativeVertexBatch() {}
    private static Backend backend() {
        try {
            Class.forName("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter", false,
                    NativeVertexBatch.class.getClassLoader());
            return new NativeVertexBatchSodium();
        } catch (ClassNotFoundException | LinkageError unavailable) { return null; }
    }
    private static final boolean ENTITY56_AVAILABLE = probeEntity56Available();
    private static boolean probeEntity56Available() {
        ClassLoader loader = NativeVertexBatch.class.getClassLoader();
        String[] required = {
                "me.jellysquid.mods.sodium.client.render.vertex.buffer.ExtendedBufferBuilder",
                "me.jellysquid.mods.sodium.client.render.vertex.buffer.SodiumBufferBuilder",
                "net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter",
                "net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatDescription",
                "net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatRegistry",
                "net.irisshaders.iris.shadows.ShadowRenderingState",
                "net.irisshaders.iris.vertices.IrisExtendedBufferBuilder",
                "net.irisshaders.iris.vertices.IrisVertexFormats",
                "net.irisshaders.iris.compat.sodium.impl.vertex_format.SodiumBufferBuilderPolygonView",
                "net.irisshaders.iris.uniforms.CapturedRenderingState",
                "net.irisshaders.iris.vertices.NormalHelper",
                "net.irisshaders.iris.vertices.NormI8"
        };
        try {
            for (String cls : required) {
                Class.forName(cls, false, loader);
            }
            return true;
        } catch (ClassNotFoundException | LinkageError unavailable) {
            return false;
        }
    }
    /** [fast batches, fast vertices, forced fallback, unknown scope, no API,
     * unsupported consumer, consumer batches, consumer vertices]. */
    public static long[] snapshotCounters() { RenderSystem.assertOnRenderThread(); return COUNTERS.clone(); }
    /** Transient diagnostic switch; never changes files or optional-mod configuration. */
    public static void forceConsumerPathForProbe(boolean value) {
        RenderSystem.assertOnRenderThread(); forceConsumer=value;
    }

    private static boolean entity56Enabled=true;
    private static boolean entity56Broken=false;
    private static long entity56Batches,entity56Vertices;
    public static void entity56ForProbe(boolean enabled) { RenderSystem.assertOnRenderThread();entity56Enabled=enabled; }
    public static long[] entity56SnapshotForProbe() { RenderSystem.assertOnRenderThread();return new long[]{(ENTITY56_AVAILABLE&&entity56Enabled&&!entity56Broken)?1:0,entity56Batches,entity56Vertices}; }
    static void entity56Committed(int count) { entity56Batches++;entity56Vertices+=count; }
    static Sink open(MultiBufferSource.BufferSource buffers, RenderType type, VertexConsumer out, int count) {
        RenderSystem.assertOnRenderThread();
        if (ENTITY56_AVAILABLE && entity56Enabled && !entity56Broken && !forceConsumer) {
            try {
                Sink sink=NativeVertexBatchEntity56.open(buffers,out,count);
                if (sink!=null) return sink;
            } catch (LinkageError unavailable) {
                entity56Broken=true;
            } catch (RuntimeException unavailable) {
                // Setup only. No vertex has been submitted; original route remains safe.
            }
        }
        return open(buffers,type,out);
    }
    static Sink open(MultiBufferSource.BufferSource buffers, RenderType type, VertexConsumer out) {
        if (forceConsumer) COUNTERS[2]++;
        else if (!(buffers instanceof UnextendedSource scope) || !scope.supportsNativeBatch(type,out)) COUNTERS[3]++;
        else if (BACKEND == null) COUNTERS[4]++;
        else {
            // Selection/setup happens before any vertex can be submitted. A push failure is never retried.
            Sink sink;
            try { sink=BACKEND.open(out); }
            catch (LinkageError unsupportedApi) { sink=null; }
            if (sink != null) return sink;
            COUNTERS[5]++;
        }
        return new ConsumerSink(out);
    }
    static void committed(boolean fast, int count) {
        COUNTERS[fast?0:6]++; COUNTERS[fast?1:7]+=count;
    }
    private static final class ConsumerSink extends Sink {
        private final VertexConsumer out;
        private int count;
        ConsumerSink(VertexConsumer out) { this.out=out; }
        @Override void vertex(float x,float y,float z,float r,float g,float b,float a,int rgba,
                              float u,float v,int overlay,int light,float nx,float ny,float nz) {
            out.vertex(x,y,z,r,g,b,a,u,v,overlay,light,nx,ny,nz); count++;
        }
        @Override void finish() { committed(false,count); }
    }
}
