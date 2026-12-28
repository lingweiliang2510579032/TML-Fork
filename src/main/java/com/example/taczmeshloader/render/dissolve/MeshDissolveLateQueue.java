package com.example.taczmeshloader.render.dissolve;

import com.example.taczmeshloader.core.PolyMesh;
import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.render.SurfaceGlState;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.tacz.guns.compat.ar.ARCompat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Pooled late-pass queue used when an Oculus/Iris shader pack is active. Dissolve draws and
 * non-dissolved opaque depth pre-writes are captured during hand rendering and replayed after Iris
 * {@code final} inside {@code FxParticles.renderAfterHand}, preserving hand depth range and
 * preventing Iris composite passes from overwriting emissive dissolve borders.
 */
public final class MeshDissolveLateQueue {

    public static final class Entry {
        public final Matrix4f pose = new Matrix4f();
        public final float[] pivot = new float[3];
        public final double[] depthRange = new double[2];
        public PolyMesh mesh;
        public int quantizedLight;
        public ResourceLocation baseTexture;
        public boolean depthOnly;
        public MeshDissolveConfig.Layer layer;
        public float control;
        public float gridStrength;
        public String skinId;
        public float fxTime;
    }

    private static final List<Entry> POOL = new ArrayList<>(64);
    private static int count = 0;

    private static final Matrix4f CAPTURED_PROJECTION = new Matrix4f();
    private static final Matrix4f CAPTURED_MODEL_VIEW = new Matrix4f();
    private static final int[] CAPTURED_VIEWPORT = new int[4];
    private static final int[] CURRENT_VIEWPORT = new int[4];
    private static final Matrix4f SAVED_PROJECTION = new Matrix4f();
    private static long readyFrame = -1L;

    private MeshDissolveLateQueue() {}

    public static void recordDepthPrepass(
            PolyMesh mesh,
            Matrix4f poseMat,
            int quantizedLight,
            ResourceLocation baseTexture,
            float[] pivot
    ) {
        Entry e = alloc(mesh, poseMat, quantizedLight, baseTexture, pivot);
        e.depthOnly = true;
        e.layer = null;
        e.control = 1.0f;
        e.gridStrength = 0.0f;
        e.skinId = "base";
        e.fxTime = 0.0f;
    }

    public static void recordDissolve(
            PolyMesh mesh,
            Matrix4f poseMat,
            int quantizedLight,
            ResourceLocation baseTexture,
            float[] pivot,
            MeshDissolveConfig.Layer layer,
            float control,
            float gridStrength,
            String skinId,
            float fxTime
    ) {
        Entry e = alloc(mesh, poseMat, quantizedLight, baseTexture, pivot);
        e.depthOnly = false;
        e.layer = layer;
        e.control = control;
        e.gridStrength = gridStrength;
        e.skinId = skinId;
        e.fxTime = fxTime;
    }

    private static Entry alloc(
            PolyMesh mesh,
            Matrix4f poseMat,
            int quantizedLight,
            ResourceLocation baseTexture,
            float[] pivot
    ) {
        long frame = BloomPostProcessor.currentFrameId();
        if (readyFrame != frame) {
            clear();
            readyFrame = frame;
            CAPTURED_PROJECTION.set(RenderSystem.getProjectionMatrix());
            CAPTURED_MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, CAPTURED_VIEWPORT);
        }
        Entry e;
        if (count == POOL.size()) {
            e = new Entry();
            POOL.add(e);
        } else {
            e = POOL.get(count);
        }
        count++;
        e.mesh = mesh;
        e.pose.set(poseMat);
        e.quantizedLight = quantizedLight;
        e.baseTexture = baseTexture;
        if (pivot != null && pivot.length >= 3) {
            e.pivot[0] = pivot[0];
            e.pivot[1] = pivot[1];
            e.pivot[2] = pivot[2];
        } else {
            e.pivot[0] = 0.0f;
            e.pivot[1] = 0.0f;
            e.pivot[2] = 0.0f;
        }
        GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, e.depthRange);
        return e;
    }

    public static boolean hasEntries() {
        return count > 0;
    }

    public static void present() {
        if (count == 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        long frame = BloomPostProcessor.currentFrameId();
        if (mc == null
                || mc.level == null
                || mc.player == null
                || mc.getCameraEntity() != mc.player
                || !mc.options.getCameraType().isFirstPerson()
                || MeshDissolveContext.isGloballyInterrupted()
                || readyFrame != frame
                || ScreenRenderTracker.isRenderingScreen()
                || MeshDissolveContext.isShadowPass()) {
            clear();
            return;
        }

        ShaderInstance shader = MeshDissolveShader.get();
        if (shader == null) {
            clear();
            return;
        }

        GL11.glGetIntegerv(GL11.GL_VIEWPORT, CURRENT_VIEWPORT);
        if (!Arrays.equals(CURRENT_VIEWPORT, CAPTURED_VIEWPORT)) {
            clear();
            return;
        }

        boolean restoreAr = ARCompat.shouldAccelerate();
        if (restoreAr) {
            ARCompat.disableAcceleration();
        }
        double[] savedDepthRange = new double[2];
        GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, savedDepthRange);
        float[] savedColor = RenderSystem.getShaderColor().clone();
        SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
        VertexSorting savedSorting = RenderSystem.getVertexSorting();

        var mvStack = RenderSystem.getModelViewStack();
        try (SurfaceGlState ignored = new SurfaceGlState()) {
            mvStack.pushMatrix();
            mvStack.set(CAPTURED_MODEL_VIEW);
            RenderSystem.applyModelViewMatrix();
            try {
                RenderSystem.setProjectionMatrix(CAPTURED_PROJECTION, savedSorting);
                RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
                RenderSystem.enableDepthTest();
                GL11.glDepthFunc(GL11.GL_LEQUAL);
                RenderSystem.disableCull();
                RenderSystem.depthMask(true);

                // Pass 1: depth-only pre-pass for non-dissolved opaque parts so inner cores occlude back faces.
                RenderSystem.colorMask(false, false, false, false);
                for (int i = 0; i < count; i++) {
                    Entry e = POOL.get(i);
                    if (e.depthOnly && e.mesh != null) {
                        GL11.glDepthRange(e.depthRange[0], e.depthRange[1]);
                        MeshDissolveRenderer.drawDepthPrepass(shader, e.mesh, e.pose, e.quantizedLight, e.baseTexture, e.pivot);
                    }
                }

                // Pass 2: dissolved shells & holographic overlays with exact hand depth testing.
                RenderSystem.colorMask(true, true, true, true);
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                for (int i = 0; i < count; i++) {
                    Entry e = POOL.get(i);
                    if (!e.depthOnly && e.mesh != null && e.layer != null) {
                        GL11.glDepthRange(e.depthRange[0], e.depthRange[1]);
                        MeshDissolveRenderer.drawDissolveEntry(
                                shader, e.mesh, e.pose, e.quantizedLight, e.baseTexture, e.pivot,
                                e.layer, e.control, e.gridStrength, e.skinId, e.fxTime
                        );
                    }
                }
            } finally {
                mvStack.popMatrix();
                RenderSystem.applyModelViewMatrix();
            }
        } finally {
            GL11.glDepthRange(savedDepthRange[0], savedDepthRange[1]);
            RenderSystem.setShaderColor(savedColor[0], savedColor[1], savedColor[2], savedColor[3]);
            RenderSystem.setProjectionMatrix(SAVED_PROJECTION, savedSorting);
            clear();
            if (restoreAr) {
                ARCompat.resetAcceleration();
            }
        }
    }

    public static void clear() {
        for (int i = 0; i < count; i++) {
            Entry e = POOL.get(i);
            e.mesh = null;
            e.layer = null;
            e.baseTexture = null;
        }
        count = 0;
        readyFrame = -1L;
    }
}
