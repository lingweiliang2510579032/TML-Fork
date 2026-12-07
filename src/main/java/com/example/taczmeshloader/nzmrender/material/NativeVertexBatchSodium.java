package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.vertex.BufferVertexConsumer;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatDescription;
import net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatRegistry;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/** Optional API symbols live exclusively here. Writes only caller-owned scratch, never a target buffer. */
final class NativeVertexBatchSodium implements NativeVertexBatch.Backend {
    @Override public NativeVertexBatch.Sink open(VertexConsumer out) {
        VertexBufferWriter writer=VertexBufferWriter.tryOf(out);
        if (writer==null || DefaultVertexFormat.NEW_ENTITY.getVertexSize()!=36
                || java.nio.ByteOrder.nativeOrder()!=java.nio.ByteOrder.LITTLE_ENDIAN) return null;
        VertexFormatDescription format=VertexFormatRegistry.instance().get(DefaultVertexFormat.NEW_ENTITY);
        if (format==null || format.stride()!=36 || !format.isSimpleFormat()) return null;
        return new WriterSink(writer,format);
    }
    private static final class WriterSink extends NativeVertexBatch.Sink {
        private static final int STRIDE=36, CAPACITY=64;
        private final VertexBufferWriter writer;
        private final VertexFormatDescription format;
        private final MemoryStack scratch=MemoryStack.stackPush();
        private final long pointer;
        private int count, total;
        WriterSink(VertexBufferWriter writer, VertexFormatDescription format) {
            this.writer=writer; this.format=format;
            try { pointer=scratch.nmalloc(4,STRIDE*CAPACITY); }
            catch (RuntimeException | Error failure) { scratch.close(); throw failure; }
        }
        @Override boolean intrinsic() { return true; }
        @Override void vertex(float x,float y,float z,float r,float g,float b,float a,int rgba,
                              float u,float v,int overlay,int light,float nx,float ny,float nz) {
            long p=pointer+(long)count*STRIDE;
            MemoryUtil.memPutFloat(p,x); MemoryUtil.memPutFloat(p+4,y); MemoryUtil.memPutFloat(p+8,z);
            MemoryUtil.memPutInt(p+12,rgba);
            MemoryUtil.memPutFloat(p+16,u); MemoryUtil.memPutFloat(p+20,v);
            MemoryUtil.memPutInt(p+24,overlay); MemoryUtil.memPutInt(p+28,light);
            MemoryUtil.memPutByte(p+32,BufferVertexConsumer.normalIntValue(nx));
            MemoryUtil.memPutByte(p+33,BufferVertexConsumer.normalIntValue(ny));
            MemoryUtil.memPutByte(p+34,BufferVertexConsumer.normalIntValue(nz));
            MemoryUtil.memPutByte(p+35,(byte)0); // Undefined GPU padding is initialized, never read from a target.
            count++; total++;
            if (count==CAPACITY) flush();
        }
        private void flush() {
            if (count==0) return;
            // Wrapper copies may allocate scratch and mutate the supplied bytes. Refill every subsequent chunk.
            try (MemoryStack stack=MemoryStack.stackPush()) { writer.push(stack,pointer,count,format); }
            count=0;
        }
        @Override void finish() { flush(); NativeVertexBatch.committed(true,total); }
        @Override public void close() { scratch.close(); } // Never flush during exceptional unwinding.
    }
}
