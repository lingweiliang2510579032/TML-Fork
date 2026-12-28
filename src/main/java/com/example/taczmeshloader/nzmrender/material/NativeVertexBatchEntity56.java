package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.jellysquid.mods.sodium.client.render.vertex.buffer.ExtendedBufferBuilder;
import me.jellysquid.mods.sodium.client.render.vertex.buffer.SodiumBufferBuilder;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatDescription;
import net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatRegistry;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.irisshaders.iris.vertices.IrisExtendedBufferBuilder;
import net.irisshaders.iris.vertices.IrisVertexFormats;
import net.minecraft.client.renderer.MultiBufferSource;
import org.lwjgl.system.MemoryStack;
import java.lang.reflect.Field;
import java.nio.ByteOrder;

/** Optional API island. No target address access, writes, begin/end, flush, or consumer unwrapping. */
final class NativeVertexBatchEntity56 {
    private static final int STRIDE=56, CAPACITY=64, REQUIRED=767;
    // Exactly the two private fields read by the main operator's writer-state probe.
    private static final Field WRITTEN=field("writtenAttributes");
    private static final Field REQUIRED_FIELD=field("requiredAttributes");
    private static Field field(String name) {
        try {
            Field f=SodiumBufferBuilder.class.getDeclaredField(name);
            return f.getType()==int.class && f.trySetAccessible() ? f : null;
        } catch (ReflectiveOperationException | RuntimeException unavailable) { return null; }
    }
    private static int read(Field field,Object owner) throws IllegalAccessException {
        if (field==null) throw new IllegalAccessException("Unobservable delegate state");
        return field.getInt(owner);
    }
    static NativeVertexBatch.Sink open(MultiBufferSource.BufferSource buffers,VertexConsumer out,int count) {
        if (count<=0 || (count&3)!=0 || count>Integer.MAX_VALUE/STRIDE
                || ByteOrder.nativeOrder()!=ByteOrder.LITTLE_ENDIAN
                || !buffers.getClass().getName().equals("net.irisshaders.batchedentityrendering.impl.FullyBufferedMultiBufferSource")
                || out.getClass()!=BufferBuilder.class || !ShadowRenderingState.areShadowsCurrentlyBeingRendered()
                || WRITTEN==null || REQUIRED_FIELD==null) return null;
        BufferBuilder builder=(BufferBuilder)out;
        if (!((Object)builder instanceof ExtendedBufferBuilder extended)
                || !((Object)builder instanceof IrisExtendedBufferBuilder iris)) return null;
        VertexBufferWriter writer=VertexBufferWriter.tryOf(out);
        VertexFormatDescription format=extended.sodium$getFormatDescription();
        Object delegate=extended.sodium$getDelegate(); // Read state only; never submit through this object.
        int offset=extended.sodium$getElementOffset();
        if (writer==null || format==null || format.stride()!=STRIDE || !format.isSimpleFormat()
                || format!=VertexFormatRegistry.instance().get(IrisVertexFormats.ENTITY)
                || !layout(iris.iris$format()) || delegate==null || delegate.getClass()!=SodiumBufferBuilder.class
                || offset<0 || (long)offset+(long)count*STRIDE+STRIDE>Integer.MAX_VALUE) return null;
        try {
            if (!ready(builder,extended,iris,delegate)) return null;
        } catch (IllegalAccessException unavailable) { return null; }
        return new WriterSink(builder,extended,iris,delegate,writer,format,offset,count);
    }
    private static boolean ready(BufferBuilder builder,ExtendedBufferBuilder extended,
                                 IrisExtendedBufferBuilder iris,Object delegate) throws IllegalAccessException {
        return builder.building() && iris.iris$format()==IrisVertexFormats.ENTITY
                && iris.iris$mode()==VertexFormat.Mode.QUADS && iris.iris$extending()
                && !iris.iris$isTerrain() && !iris.iris$injectNormalAndUV1() && iris.iris$vertexCount()==0
                && !extended.sodium$usingFixedColor() && extended.sodium$getDelegate()==delegate
                && read(WRITTEN,delegate)==0 && read(REQUIRED_FIELD,delegate)==REQUIRED;
    }
    private static boolean layout(VertexFormat format) {
        if (format!=IrisVertexFormats.ENTITY || format.getVertexSize()!=STRIDE) return false;
        var elements=format.getElements();
        String[] types={"FLOAT","UBYTE","FLOAT","SHORT","SHORT","BYTE","BYTE","USHORT","FLOAT","BYTE","SHORT"};
        String[] usages={"POSITION","COLOR","UV","UV","UV","NORMAL","PADDING","UV","GENERIC","GENERIC","PADDING"};
        int[] indices={0,0,0,1,2,0,0,11,12,13,1};
        int[] counts={3,4,2,2,2,3,1,3,2,4,1};
        int[] offsets={0,12,16,24,28,32,35,36,42,50,54};
        if (elements.size()!=11) return false;
        int offset=0;
        for (int i=0;i<11;i++) {
            var e=elements.get(i);
            if (offset!=offsets[i] || !e.getType().name().equals(types[i])
                    || !e.getUsage().name().equals(usages[i]) || e.getIndex()!=indices[i]
                    || e.getCount()!=counts[i]) return false;
            offset+=e.getByteSize();
        }
        return offset==STRIDE;
    }
    private static final class WriterSink extends NativeVertexBatch.Sink {
        private final BufferBuilder builder;
        private final ExtendedBufferBuilder extended;
        private final IrisExtendedBufferBuilder iris;
        private final Object delegate;
        private final VertexBufferWriter writer;
        private final VertexFormatDescription format;
        private final NativeEntity56Encoder encoder=new NativeEntity56Encoder();
        private final MemoryStack scratch=MemoryStack.stackPush();
        private final long pointer;
        private final int expected;
        private int offset,count,total;
        private boolean failed,finished,closed;
        WriterSink(BufferBuilder builder,ExtendedBufferBuilder extended,IrisExtendedBufferBuilder iris,
                   Object delegate,VertexBufferWriter writer,VertexFormatDescription format,int offset,int expected) {
            this.builder=builder; this.extended=extended; this.iris=iris; this.delegate=delegate;
            this.writer=writer; this.format=format; this.offset=offset; this.expected=expected;
            try { pointer=scratch.nmalloc(4,STRIDE*CAPACITY); }
            catch (RuntimeException | Error failure) { scratch.close(); throw failure; }
        }
        @Override boolean intrinsic() { return true; }
        private void active() {
            if (failed || finished || closed) throw new IllegalStateException("Entity56 sink inactive");
        }
        @Override void vertex(float x,float y,float z,float r,float g,float b,float a,int rgba,
                              float u,float v,int overlay,int light,float nx,float ny,float nz) {
            active();
            try {
                if (total>=expected) throw new IllegalStateException("Entity56 count overflow");
                long p=pointer+(long)count*STRIDE;
                encoder.vertexForQuad(p,x,y,z,rgba,u,v,overlay,light);
                count++; total++;
                if ((count&3)==0) encoder.completeQuad(p);
                if (count==CAPACITY) submit();
            } catch (RuntimeException | Error failure) { failed=true; throw failure; }
        }
        private void submit() {
            if (count==0) return;
            try {
                if ((count&3)!=0 || !ready(builder,extended,iris,delegate)
                        || extended.sodium$getFormatDescription()!=format
                        || extended.sodium$getElementOffset()!=offset || !writer.canUseIntrinsics())
                    throw new IllegalStateException("Entity56 writer state changed");
            } catch (IllegalAccessException failure) { throw new IllegalStateException(failure); }
            // Commit boundary: exceptions propagate; no retry or consumer replay.
            try (MemoryStack stack=MemoryStack.stackPush()) { writer.push(stack,pointer,count,format); }
            offset+=count*STRIDE;
            count=0;
        }
        @Override void finish() {
            active();
            try {
                if (total!=expected || (count&3)!=0) throw new IllegalStateException("Entity56 incomplete batch");
                submit(); finished=true; NativeVertexBatch.committed(true,total);NativeVertexBatch.entity56Committed(total);
            } catch (RuntimeException | Error failure) { failed=true; throw failure; }
        }
        @Override public void close() {
            if (!closed) { closed=true; scratch.close(); }
        }
    }
}
