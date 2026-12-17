package com.example.taczmeshloader.render;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.*;
/** Captures the actual current consumer pose; one shared staging allocator and one reusable GPU VBO per glass group. */
public final class SurfaceDeferredMesh implements AutoCloseable {
    private static final ByteBufferBuilder ALLOC = new ByteBufferBuilder(65536);
    private VertexBuffer vbo;
    private boolean ready;
    private final Matrix4f identity = new Matrix4f();
    public final Vector3f centerView = new Vector3f();
    public boolean capture(PolyMeshModel model, PoseStack pose, GunSurfacePlan.Material m, int light) {
        ready = false;
        BufferBuilder builder = new BufferBuilder(ALLOC, VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);
        model.renderSurfaceSubsetConsumer(pose, m.bones, builder, light);
        try (MeshData result = builder.build()) {
            if (result == null) return false;
            if (vbo == null) vbo = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
            vbo.bind();
            try { vbo.upload(result); } finally { VertexBuffer.unbind(); }
        } finally {
            ALLOC.clear();
        }
        if (m.objectCenter != null) {
            pose.last().pose().transformPosition(centerView.set(m.objectCenter[0], m.objectCenter[1], m.objectCenter[2]));
        }
        ready = true;
        return true;
    }
    public boolean isReady() { return ready; }
    public void draw(Matrix4f projection, ShaderInstance shader) {
        draw(identity, projection, shader);
    }
    public void draw(Matrix4f modelView, Matrix4f projection, ShaderInstance shader) {
        if (!ready) return;
        vbo.bind();
        try { vbo.drawWithShader(modelView != null ? modelView : identity, projection, shader); } finally { VertexBuffer.unbind(); }
    }
    public void close() { ready = false; if (vbo != null) { vbo.close(); vbo = null; } }
}
