package com.example.taczmeshloader.nzmrender.material;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.RenderType;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Ring-buffered RenderTypes avoid per-frame CompositeState/WeakHashMap allocation while isolating every draw slot. */
public final class NativeMaterialRenderTypes extends RenderType {
    private static final int RING_SIZE = 256;
    private static final int RING_MASK = RING_SIZE - 1;
    private static final Set<RenderType> OPAQUE_TYPES = Collections.newSetFromMap(new IdentityHashMap<>(RING_SIZE * 2));
    private static final CpuDrawSlot[] OPAQUE_RING = new CpuDrawSlot[RING_SIZE];
    private static final CpuDrawSlot[] TRANSLUCENT_RING = new CpuDrawSlot[RING_SIZE];
    private static int opaqueCursor;
    private static int translucentCursor;

    /** Unknown particle types retain sorting; only our proven opaque depth-writing draws skip it. */
    public static boolean requiresSorting(RenderType type) {
        return !OPAQUE_TYPES.contains(type);
    }

    private NativeMaterialRenderTypes() {
        super("nzm_unused", DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 256, false, false, () -> {}, () -> {});
    }

    static RenderType create(NativeMaterial material, SourceBounds bounds, DrawState state) {
        boolean translucent = material.translucent();
        CpuDrawSlot slot;
        if (translucent) {
            int idx = (translucentCursor++) & RING_MASK;
            slot = TRANSLUCENT_RING[idx];
            if (slot == null) {
                slot = new CpuDrawSlot(idx, true);
                TRANSLUCENT_RING[idx] = slot;
            }
        } else {
            int idx = (opaqueCursor++) & RING_MASK;
            slot = OPAQUE_RING[idx];
            if (slot == null) {
                slot = new CpuDrawSlot(idx, false);
                OPAQUE_RING[idx] = slot;
                OPAQUE_TYPES.add(slot.type);
            }
        }
        slot.bind(material, bounds, state);
        return slot.type;
    }

    private static final class CpuDrawSlot {
        NativeMaterial material;
        SourceBounds bounds;
        DrawState state;
        final RenderType type;

        CpuDrawSlot(int index, boolean translucent) {
            var composite = CompositeState.builder()
                    .setShaderState(new ShaderStateShard(() -> NativeMaterialShaders.forDraw(material, bounds, state)))
                    .setTransparencyState(translucent ? TRANSLUCENT_TRANSPARENCY : NO_TRANSPARENCY)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    .setCullState(NO_CULL)
                    .setLightmapState(LIGHTMAP)
                    .setOverlayState(OVERLAY)
                    .setWriteMaskState(translucent ? COLOR_WRITE : COLOR_DEPTH_WRITE)
                    .createCompositeState(false);
            this.type = RenderType.create("nzm_native_" + (translucent ? "trans_" : "opaq_") + index,
                    DefaultVertexFormat.NEW_ENTITY, VertexFormat.Mode.QUADS, 65536, false, translucent, composite);
        }

        void bind(NativeMaterial material, SourceBounds bounds, DrawState state) {
            this.material = material;
            this.bounds = bounds;
            this.state = state;
        }
    }
}
