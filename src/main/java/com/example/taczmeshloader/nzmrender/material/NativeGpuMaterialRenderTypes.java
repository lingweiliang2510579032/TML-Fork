package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Zero-allocation ring-buffered GPU RenderTypes supporting both opaque and translucent weapon/character slots. */
public final class NativeGpuMaterialRenderTypes extends RenderType {
    private static final int RING_SIZE = 256;
    private static final int RING_MASK = RING_SIZE - 1;
    private static final GpuDrawSlot[] OPAQUE_RING = new GpuDrawSlot[RING_SIZE];
    private static final GpuDrawSlot[] TRANSLUCENT_RING = new GpuDrawSlot[RING_SIZE];
    private static final GpuDrawSlot[] FILTERED_OPAQUE_RING = new GpuDrawSlot[RING_SIZE];
    private static final GpuDrawSlot[] FILTERED_TRANSLUCENT_RING = new GpuDrawSlot[RING_SIZE];
    private static int opaqueCursor;
    private static int translucentCursor;
    private static int filteredOpaqueCursor;
    private static int filteredTranslucentCursor;

    private NativeGpuMaterialRenderTypes() {
        super("nzm_gpu_unused", NativeGpuMesh.FORMAT, VertexFormat.Mode.TRIANGLES, 256, false, false, () -> {}, () -> {});
    }

    public static RenderType create(NativeMaterial material, SourceBounds bounds, DrawState state, Matrix4f pose, Matrix3f normal) {
        if (material.character && material.translucent()) {
            throw new IllegalArgumentException("GPU character material requires opaque surface");
        }
        boolean translucent = material.translucent();
        GpuDrawSlot slot;
        if (translucent) {
            int idx = (translucentCursor++) & RING_MASK;
            slot = TRANSLUCENT_RING[idx];
            if (slot == null) {
                slot = new GpuDrawSlot(idx, false, true);
                TRANSLUCENT_RING[idx] = slot;
            }
        } else {
            int idx = (opaqueCursor++) & RING_MASK;
            slot = OPAQUE_RING[idx];
            if (slot == null) {
                slot = new GpuDrawSlot(idx, false, false);
                OPAQUE_RING[idx] = slot;
            }
        }
        slot.bind(material, bounds, state, pose, normal);
        return slot.type;
    }

    public static RenderType createFiltered(NativeMaterial material, SourceBounds bounds, DrawState state, Matrix4f pose, Matrix3f normal) {
        if (material.character) {
            throw new IllegalArgumentException("GPU filtered material requires weapon surface");
        }
        boolean translucent = material.translucent();
        GpuDrawSlot slot;
        if (translucent) {
            int idx = (filteredTranslucentCursor++) & RING_MASK;
            slot = FILTERED_TRANSLUCENT_RING[idx];
            if (slot == null) {
                slot = new GpuDrawSlot(idx, true, true);
                FILTERED_TRANSLUCENT_RING[idx] = slot;
            }
        } else {
            int idx = (filteredOpaqueCursor++) & RING_MASK;
            slot = FILTERED_OPAQUE_RING[idx];
            if (slot == null) {
                slot = new GpuDrawSlot(idx, true, false);
                FILTERED_OPAQUE_RING[idx] = slot;
            }
        }
        slot.bind(material, bounds, state, pose, normal);
        return slot.type;
    }

    private static final class GpuDrawSlot {
        NativeMaterial material;
        SourceBounds bounds;
        DrawState state;
        final Matrix4f pose = new Matrix4f();
        final Matrix3f normal = new Matrix3f();
        final RenderType type;

        GpuDrawSlot(int index, boolean filtered, boolean translucent) {
            var shaderShard = filtered
                    ? new ShaderStateShard(() -> NativeGpuMaterialShaders.forFilteredDraw(material, bounds, state, pose, normal))
                    : new ShaderStateShard(() -> NativeGpuMaterialShaders.forDraw(material, bounds, state, pose, normal));
            var composite = CompositeState.builder()
                    .setShaderState(shaderShard)
                    .setTransparencyState(translucent ? TRANSLUCENT_TRANSPARENCY : NO_TRANSPARENCY)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    .setCullState(NO_CULL)
                    .setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY)
                    .setWriteMaskState(translucent ? COLOR_WRITE : COLOR_DEPTH_WRITE)
                    .createCompositeState(false);
            String prefix = filtered ? "nzm_native_gpu_filtered_" : "nzm_native_gpu_";
            this.type = RenderType.create(prefix + (translucent ? "trans_" : "opaq_") + index,
                    NativeGpuMesh.FORMAT, VertexFormat.Mode.TRIANGLES, 65536, false, translucent, composite);
        }

        void bind(NativeMaterial material, SourceBounds bounds, DrawState state, Matrix4f pose, Matrix3f normal) {
            this.material = material;
            this.bounds = bounds;
            this.state = state;
            this.pose.set(pose);
            this.normal.set(normal);
        }
    }
}
