package com.example.taczmeshloader.nzmrender.material;

import com.example.taczmeshloader.nzmrender.NativeGlState;
import com.example.taczmeshloader.nzmrender.NativeLatePass;
import com.google.common.collect.ImmutableMap;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import org.lwjgl.opengl.*;
import java.nio.FloatBuffer;
import java.util.*;

/** Owned static weapon geometry. CPU pose and all compatibility consumers remain active. */
public final class NativeGpuMesh implements AutoCloseable {
    private static int findFreeVertexElementId() {
        for (int id = VertexFormatElement.MAX_COUNT - 1; id >= 0; id--) {
            if (VertexFormatElement.byId(id) == null) return id;
        }
        return VertexFormatElement.MAX_COUNT - 1;
    }
    private static final VertexFormatElement ELEMENT_NORMAL_FLOAT = VertexFormatElement.register(
        findFreeVertexElementId(), 0, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.NORMAL, 3);
    public static final VertexFormat FORMAT = VertexFormat.builder()
        .add("Position", VertexFormatElement.POSITION)
        .add("Color", VertexFormatElement.COLOR)
        .add("UV0", VertexFormatElement.UV0)
        .add("UV1", VertexFormatElement.UV1)
        .add("UV2", VertexFormatElement.UV2)
        .add("Normal", ELEMENT_NORMAL_FLOAT)
        .build();
    private static final Set<NativeGpuMesh> LIVE=Collections.newSetFromMap(new IdentityHashMap<>());
    private static final java.lang.reflect.Method NATIVE_BEGIN=null;
    private static Capacity capacity;
    private VertexBuffer vbo;
    private final int[] buffers=new int[4],textures=new int[4];
    private final int vertices,bones;
    private boolean closed;
/*120:FPP_FILTER_TRANSPORT:Fields:BEGIN*/
    private int fppPositionsBuffer,fppPositionsTexture;
    private boolean fppFilterAttempted;
/*120:FPP_FILTER_TRANSPORT:Fields:END*/

    private static java.lang.reflect.Method nativeBegin() {
        try {return BufferBuilder.class.getMethod("iris$beginWithoutExtending",VertexFormat.Mode.class,VertexFormat.class);}
        catch(NoSuchMethodException absent){return null;}
    }
    /** Optional transport is available in the unextended late scope with or without Oculus installed. */
    public static boolean available() {
        RenderSystem.assertOnRenderThread();
        return (NATIVE_BEGIN != null || (!net.neoforged.fml.ModList.get().isLoaded("iris")
                && !net.neoforged.fml.ModList.get().isLoaded("oculus")))
            && GL.getCapabilities().OpenGL31 && FORMAT.getVertexSize() == 44
            && java.nio.ByteOrder.nativeOrder() == java.nio.ByteOrder.LITTLE_ENDIAN;
    }
    /** Pure size gate: no GL calls, allocation, or lossy weight truncation. */
    public record Capacity(int textureBufferSize,int vertexTextureUnits,int combinedTextureUnits) {
        public boolean supports(int vertices,long influences,int bones) {
            if(vertices<=0 || influences<0 || bones<=0)
                throw new IllegalArgumentException("Invalid GPU native mesh counts");
            return vertexTextureUnits>=4 && combinedTextureUnits>=16
                && vertices<=textureBufferSize && influences<=textureBufferSize && (long)bones*7<=textureBufferSize
                // Direct ByteBuffers use int byte capacities, including the per-draw palette.
                && vertices<=Integer.MAX_VALUE/44 && influences<=Integer.MAX_VALUE/Integer.BYTES
                && bones<=Integer.MAX_VALUE/(28*Float.BYTES);
        }
    }
    /** Render-thread cache shared by all meshes until shader reload/disconnect invalidation. */
    public static Capacity capacity() {
        RenderSystem.assertOnRenderThread();
        if(capacity==null)capacity=new Capacity(GL11.glGetInteger(GL31.GL_MAX_TEXTURE_BUFFER_SIZE),
            GL11.glGetInteger(GL20.GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS),
            GL11.glGetInteger(GL20.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS));
        return capacity;
    }
    public NativeGpuMesh(NativeGpuMeshData data) {
        RenderSystem.assertOnRenderThread();
        if(!available())throw new IllegalStateException("GPU native vertex scope unavailable");
        vertices=data.vertexCount();bones=data.boneCount();
        // The render selector checks this same cached gate before packing any GPU data.
        if(!capacity().supports(vertices,data.influenceCount(),bones))
            throw new IllegalStateException("GPU native mesh capacity unavailable");
        try(NativeGlState saved=new NativeGlState()) {
            java.nio.ByteBuffer src = data.vertices().duplicate();
            int byteLen = src.remaining();
            if (byteLen != vertices * FORMAT.getVertexSize()) {
                throw new IllegalStateException("GPU native vertex byte length mismatch");
            }
            try (ByteBufferBuilder alloc = new ByteBufferBuilder(Math.max(256, byteLen))) {
                long dstPtr = alloc.reserve(byteLen);
                if (src.isDirect()) {
                    org.lwjgl.system.MemoryUtil.memCopy(
                            org.lwjgl.system.MemoryUtil.memAddress(src), dstPtr, byteLen);
                } else {
                    byte[] tmp = new byte[byteLen];
                    src.get(tmp);
                    org.lwjgl.system.MemoryUtil.memByteBuffer(dstPtr, byteLen).put(tmp);
                }
                ByteBufferBuilder.Result built = alloc.build();
                if (built == null) throw new IllegalStateException("GPU native vertex buffer empty");
                MeshData.DrawState drawState = new MeshData.DrawState(
                        FORMAT, vertices, vertices, VertexFormat.Mode.TRIANGLES, VertexFormat.IndexType.least(vertices));
                MeshData rendered = new MeshData(built, drawState);
                vbo = new VertexBuffer(VertexBuffer.Usage.STATIC);
                BufferUploader.invalidate();
                vbo.bind();
                vbo.upload(rendered);
            }
            for(int i=0;i<4;i++) {
                buffers[i]=GL15.glGenBuffers();textures[i]=GL11.glGenTextures();
                GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER,buffers[i]);
                if(i==0)GL15.glBufferData(GL31.GL_TEXTURE_BUFFER,data.weightRanges(),GL15.GL_STATIC_DRAW);
                if(i==1)GL15.glBufferData(GL31.GL_TEXTURE_BUFFER,data.boneIndices(),GL15.GL_STATIC_DRAW);
                if(i==2)GL15.glBufferData(GL31.GL_TEXTURE_BUFFER,data.weights(),GL15.GL_STATIC_DRAW);
                if(i==3)GL15.glBufferData(GL31.GL_TEXTURE_BUFFER,(long)bones*28*4,GL15.GL_STREAM_DRAW);
                GL13.glActiveTexture(GL13.GL_TEXTURE0+12+i);
                GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER,textures[i]);
                GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER,i==0?GL30.GL_RG32I:i==1?GL30.GL_R32I:i==2?GL30.GL_R32F:GL30.GL_RGBA32F,buffers[i]);
            }
            GL13.glActiveTexture(GlStateManager._getActiveTexture());
            LIVE.add(this);
        } catch(RuntimeException|Error failure) {close();throw failure;}
    }
    public int vertexCount(){return vertices;}
    public boolean isInvalid(){return closed||vbo==null||vbo.isInvalid();}/*123:FPP_COMMAND_LIFECYCLE:ReadOnlyMesh:BEGIN*/
    /** Diagnostic identity only; copied at capture. No GL, mutation or ownership transfer. */
    public boolean isFppFilteredForWitness123() { return fppPositionsTexture != 0; }
/*123:FPP_COMMAND_LIFECYCLE:ReadOnlyMesh:END*/
    /** palette belongs to this command, never to a mutable mesh pose array. */
    public void draw(FloatBuffer palette) {
long nzmWorkStarted=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{
        RenderSystem.assertOnRenderThread();
        if(isInvalid() || palette.remaining()!=bones*28)throw new IllegalStateException("Invalid GPU native draw snapshot");
        GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER,buffers[3]);
long nzmUpload=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{        GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER,0,palette.duplicate());}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(8,nzmUpload);}
/*120:FPP_FILTER_TRANSPORT:DrawBinding:BEGIN*/
        if(fppPositionsTexture!=0) {com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.drawing();
            GL13.glActiveTexture(GL13.GL_TEXTURE0+11);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER,fppPositionsTexture);
        }
/*120:FPP_FILTER_TRANSPORT:DrawBinding:END*/
        for(int i=0;i<4;i++) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0+12+i);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER,textures[i]);
        }
        // Keep hardware active texture synchronized with GlStateManager (< 12 in vanilla without Oculus)
        // so ShaderInstance.apply() never saves/restores activeTexture >= 12 into GlStateManager!
        GL13.glActiveTexture(GlStateManager._getActiveTexture());
        BufferUploader.invalidate();vbo.bind();
        vbo.drawWithShader(RenderSystem.getModelViewMatrix(),RenderSystem.getProjectionMatrix(),RenderSystem.getShader());
    
}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(7,nzmWorkStarted);}
}
    @Override public void close() {
        RenderSystem.assertOnRenderThread();if(closed)return;closed=true;
/*120:FPP_FILTER_TRANSPORT:CloseTry:BEGIN*/
        try {
/*120:FPP_FILTER_TRANSPORT:CloseTry:END*/
        if(vbo!=null)vbo.close();
        for(int id:buffers)if(id!=0)GL15.glDeleteBuffers(id);
        for(int id:textures)if(id!=0)GL11.glDeleteTextures(id);
        LIVE.remove(this);
/*120:FPP_FILTER_TRANSPORT:CloseFinally:BEGIN*/
        } finally {releaseFppPositions();}
/*120:FPP_FILTER_TRANSPORT:CloseFinally:END*/
    }
    public static void invalidateAll() {
        RenderSystem.assertOnRenderThread();NativeLatePass.cancel();
        com.example.taczmeshloader.nzmrender.NativeWorldLatePass.invalidateResources();
        NativeShadowRouteWitness.invalidate("native_gpu_invalidate");
        for(NativeGpuMesh mesh:List.copyOf(LIVE))mesh.close();
        capacity=null;com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.writeSnapshot();
    }
/*120:FPP_FILTER_TRANSPORT:MeshMethods:BEGIN*/
    /** Optional FPP classification; the original availability/stride gate remains authoritative. */
    public static boolean filteredAvailable() {
        return available() && GL.getCapabilities().OpenGL40
            && capacity().vertexTextureUnits()>=5 && !org.joml.Options.USE_MATH_FMA;
    }
    /**
     * Call once after successful construction, with the SAME full-triangle data used by this mesh.
     * Counts do not prove data identity; the route must retain the exact slot/reverse association.
     * A failed packing/upload attempt is not retried on this mesh. The old transport remains owned.
     * Requires the separately integrated unit11 NativeGlState restore patch (111) before runtime.
     */
    public void enableFppFilter(NativeGpuMeshData data) {
int[] fppPrior=com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.stateBefore();try{
        RenderSystem.assertOnRenderThread();
        if(isInvalid())throw new IllegalStateException("Invalid FPP GPU mesh");
        if(fppFilterAttempted)throw new IllegalStateException("FPP GPU filter already attempted");
        if(data==null || data.vertexCount()!=vertices || data.boneCount()!=bones)
            throw new IllegalArgumentException("FPP GPU source counts do not match mesh");
        if(!filteredAvailable())throw new IllegalStateException("FPP GPU filter unavailable");
        fppFilterAttempted=true;
        java.nio.ByteBuffer positions=NativeFppGpuSourcePositions110.pack(data);
        try(NativeGlState saved=new NativeGlState()) {
            fppPositionsBuffer=GL15.glGenBuffers();
            if(fppPositionsBuffer==0)throw new IllegalStateException("FPP position buffer allocation failed");
            fppPositionsTexture=GL11.glGenTextures();
            if(fppPositionsTexture==0)throw new IllegalStateException("FPP position texture allocation failed");
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER,fppPositionsBuffer);
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER,positions,GL15.GL_STATIC_DRAW);
            GL13.glActiveTexture(GL13.GL_TEXTURE0+11);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER,fppPositionsTexture);
            GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER,GL30.GL_RGBA32F,fppPositionsBuffer);
            GL13.glActiveTexture(GlStateManager._getActiveTexture());
        } catch(RuntimeException|Error failure) {
            try {releaseFppPositions();}
            catch(RuntimeException|Error cleanup) {failure.addSuppressed(cleanup);}
            throw failure;
        }
    com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.created();}finally{com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.stateAfter(fppPrior,"enable");}
}
    private void releaseFppPositions() {
        if(fppPositionsTexture!=0)com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.closed();
        int texture=fppPositionsTexture,buffer=fppPositionsBuffer;
        fppPositionsTexture=0;fppPositionsBuffer=0;
        try {if(texture!=0)GL11.glDeleteTextures(texture);}
        finally {try{if(buffer!=0)GL15.glDeleteBuffers(buffer);}finally{com.example.taczmeshloader.nzmrender.NativeFppFilterWitness.released(texture,buffer);}}
    }
/*120:FPP_FILTER_TRANSPORT:MeshMethods:END*/
}
