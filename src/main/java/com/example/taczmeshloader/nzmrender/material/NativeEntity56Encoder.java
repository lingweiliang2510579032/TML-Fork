package com.example.taczmeshloader.nzmrender.material;

import net.irisshaders.iris.compat.sodium.impl.vertex_format.SodiumBufferBuilderPolygonView;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.vertices.NormalHelper;
import net.irisshaders.iris.vertices.NormI8;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;

/** Only caller-owned, little-endian 56-byte scratch. Never pass a target buffer address. */
public final class NativeEntity56Encoder {
    private final SodiumBufferBuilderPolygonView polygon=new SodiumBufferBuilderPolygonView();
    private final Vector3f normal=new Vector3f();

    public void vertex(long pointer, float x, float y, float z,
                       int rgba, float u, float v, int overlay, int light) {
        MemoryUtil.memPutFloat(pointer,x);
        MemoryUtil.memPutFloat(pointer+4,y);
        MemoryUtil.memPutFloat(pointer+8,z);
        MemoryUtil.memPutInt(pointer+12,rgba);
        MemoryUtil.memPutFloat(pointer+16,u);
        MemoryUtil.memPutFloat(pointer+20,v);
        MemoryUtil.memPutInt(pointer+24,overlay);
        MemoryUtil.memPutInt(pointer+28,light);
        MemoryUtil.memPutInt(pointer+32,0);
        var state=CapturedRenderingState.INSTANCE;
        MemoryUtil.memPutShort(pointer+36,(short)state.getCurrentRenderedEntity());
        MemoryUtil.memPutShort(pointer+38,(short)state.getCurrentRenderedBlockEntity());
        MemoryUtil.memPutShort(pointer+40,(short)state.getCurrentRenderedItem());
        MemoryUtil.memPutFloat(pointer+42,0);
        MemoryUtil.memPutFloat(pointer+46,0);
        MemoryUtil.memPutInt(pointer+50,0);
        MemoryUtil.memPutShort(pointer+54,(short)0);
    }

    /** Private batch scratch only; completeQuad must precede every publication. */
    void vertexForQuad(long pointer, float x, float y, float z,
                       int rgba, float u, float v, int overlay, int light) {
        MemoryUtil.memPutFloat(pointer,x);
        MemoryUtil.memPutFloat(pointer+4,y);
        MemoryUtil.memPutFloat(pointer+8,z);
        MemoryUtil.memPutInt(pointer+12,rgba);
        MemoryUtil.memPutFloat(pointer+16,u);
        MemoryUtil.memPutFloat(pointer+20,v);
        MemoryUtil.memPutInt(pointer+24,overlay);
        MemoryUtil.memPutInt(pointer+28,light);
        var state=CapturedRenderingState.INSTANCE;
        MemoryUtil.memPutShort(pointer+36,(short)state.getCurrentRenderedEntity());
        MemoryUtil.memPutShort(pointer+38,(short)state.getCurrentRenderedBlockEntity());
        MemoryUtil.memPutShort(pointer+40,(short)state.getCurrentRenderedItem());
        MemoryUtil.memPutShort(pointer+54,(short)0);
    }

    /** lastVertexPointer is the fourth vertex, not the address after the quad. */
    public void completeQuad(long lastVertexPointer) {
        polygon.setup(lastVertexPointer,0,16,56,4);
        float u=0, v=0;
        for (int i=0;i<4;i++) { u+=polygon.u(i); v+=polygon.v(i); }
        u/=4; v/=4;
        NormalHelper.computeFaceNormal(normal,polygon);
        int packed=NormI8.pack(normal.x,normal.y,normal.z,0);
        int tangent=NormalHelper.computeTangent(normal.x,normal.y,normal.z,polygon);
        for (int i=0;i<4;i++) {
            long p=lastVertexPointer-56L*i;
            MemoryUtil.memPutInt(p+32,packed);
            MemoryUtil.memPutFloat(p+42,u);
            MemoryUtil.memPutFloat(p+46,v);
            MemoryUtil.memPutInt(p+50,tangent);
        }
    }
}
