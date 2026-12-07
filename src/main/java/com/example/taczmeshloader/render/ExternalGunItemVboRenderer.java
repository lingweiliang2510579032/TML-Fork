package com.example.taczmeshloader.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Zero-GC frustum & distance LOD culling utilities for 3P, dropped, wall-frame, and world-block displays.
 *
 * <p>Never culls first-person renders, GUI/HUD icons, inventory player-doll screens, orthographic
 * projections, or Oculus shadow passes.</p>
 */
public final class ExternalGunItemVboRenderer {

    public static final float DEFAULT_OVERLAY_LOD_DIST =
            Float.parseFloat(System.getProperty("tml.lodOverlayDist", "16.0"));
    public static final float DEFAULT_DETAIL_LOD_DIST =
            Float.parseFloat(System.getProperty("tml.lodDetailDist", "24.0"));

    private static final float OVERLAY_LOD_DIST_SQ = DEFAULT_OVERLAY_LOD_DIST * DEFAULT_OVERLAY_LOD_DIST;
    private static final float DETAIL_LOD_DIST_SQ = DEFAULT_DETAIL_LOD_DIST * DEFAULT_DETAIL_LOD_DIST;

    private static final boolean CULLING_ENABLED =
            Boolean.parseBoolean(System.getProperty("tml.worldCulling", "true"));
    private static final boolean LOD_ENABLED =
            Boolean.parseBoolean(System.getProperty("tml.distanceLod", "true"));

    private static final MethodHandle IRIS_SHADOW_HANDLE = findShadowMethod();

    private static MethodHandle findShadowMethod() {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        for (String clsName : new String[]{
                "net.irisshaders.iris.shadows.ShadowRenderingState",
                "net.coderbot.iris.shadows.ShadowRenderingState"
        }) {
            try {
                Class<?> cls = Class.forName(clsName, false, ExternalGunItemVboRenderer.class.getClassLoader());
                return lookup.findStatic(cls, "areShadowsCurrentlyBeingRendered", MethodType.methodType(boolean.class));
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static final class Scratch {
        final Matrix4f viewPose = new Matrix4f();
        final FrustumIntersection frustum = new FrustumIntersection();
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private ExternalGunItemVboRenderer() {}

    public static boolean isShadowPass() {
        if (IRIS_SHADOW_HANDLE == null) return false;
        try {
            return (boolean) IRIS_SHADOW_HANDLE.invokeExact();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** True for 3D world-space non-first-person item displays (ground, frame, 3P, world block). */
    public static boolean isNonFirstPersonWorldContext(@Nullable ItemDisplayContext ctx) {
        if (ctx == null || ctx.firstPerson() || ctx == ItemDisplayContext.GUI || ctx == ItemDisplayContext.HEAD) {
            return false;
        }
        return !ScreenRenderTracker.isRenderingScreen();
    }

    /** True for stationary world item/block displays (ground drops, item frames, smithing table). */
    public static boolean isWorldDisplayContext(@Nullable ItemDisplayContext ctx) {
        if (ctx == null) return false;
        if (ctx != ItemDisplayContext.GROUND && ctx != ItemDisplayContext.FIXED && ctx != ItemDisplayContext.NONE) {
            return false;
        }
        return !ScreenRenderTracker.isRenderingScreen();
    }

    /** Squared distance from camera origin to the origin of {@code poseStack.last()} in view space (Zero-GC). */
    public static float distanceSqToCamera(@Nullable PoseStack poseStack) {
        if (poseStack == null) return 0f;
        Scratch s = SCRATCH.get();
        s.viewPose.set(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose());
        float x = s.viewPose.m30();
        float y = s.viewPose.m31();
        float z = s.viewPose.m32();
        return x * x + y * y + z * z;
    }

    /** Pure-math view-space sphere frustum check (testable without an active GL context). */
    public static boolean testViewSphereInFrustum(
            Matrix4f modelView,
            Matrix4f localPose,
            Matrix4f projection,
            float baseRadiusMeters
    ) {
        // Orthographic projections (GUI, maps) must never frustum-cull via perspective planes.
        if (projection.m33() != 0f) return true;
        Scratch s = SCRATCH.get();
        Matrix4f viewPose = s.viewPose.set(modelView).mul(localPose);
        float c0 = viewPose.m00() * viewPose.m00() + viewPose.m01() * viewPose.m01() + viewPose.m02() * viewPose.m02();
        float c1 = viewPose.m10() * viewPose.m10() + viewPose.m11() * viewPose.m11() + viewPose.m12() * viewPose.m12();
        float c2 = viewPose.m20() * viewPose.m20() + viewPose.m21() * viewPose.m21() + viewPose.m22() * viewPose.m22();
        float scale = (float) Math.sqrt(Math.max(1.0f, Math.max(c0, Math.max(c1, c2))));
        float radius = baseRadiusMeters * scale;
        s.frustum.set(projection);
        return s.frustum.testSphere(viewPose.m30(), viewPose.m31(), viewPose.m32(), radius);
    }

    public static boolean isInCameraFrustum(@Nullable PoseStack poseStack, float baseRadiusMeters) {
        if (poseStack == null) return true;
        return testViewSphereInFrustum(
                RenderSystem.getModelViewMatrix(),
                poseStack.last().pose(),
                RenderSystem.getProjectionMatrix(),
                baseRadiusMeters
        );
    }

    /**
     * Returns true when a world display (dropped gun, item frame, gunsmith table, ammo entity/item,
     * or non-shadow 3P display) lies completely outside the camera frustum and can be skipped safely.
     */
    public static boolean shouldCullWorldDisplay(
            @Nullable PoseStack poseStack,
            @Nullable ItemDisplayContext ctx,
            float baseRadiusMeters
    ) {
        if (!CULLING_ENABLED || poseStack == null || !isNonFirstPersonWorldContext(ctx)) {
            return false;
        }
        if (isShadowPass()) return false;
        return !isInCameraFrustum(poseStack, baseRadiusMeters);
    }

    /** Convenience alias for external gun VBO hookups. */
    public static boolean shouldCullExternalDisplay(
            @Nullable PoseStack poseStack,
            @Nullable ItemDisplayContext ctx,
            float baseRadiusMeters
    ) {
        return shouldCullWorldDisplay(poseStack, ctx, baseRadiusMeters);
    }

    /**
     * True for non-1P world renders beyond {@link #DEFAULT_OVERLAY_LOD_DIST} (default 16m):
     * skips expensive overlay sub-passes (starflow, refractive surface shaders, emissive overlays)
     * while keeping the base geometry visible.
     */
    public static boolean shouldSkipCostlyOverlays(
            @Nullable PoseStack poseStack,
            @Nullable ItemDisplayContext ctx
    ) {
        if (!LOD_ENABLED || poseStack == null || !isNonFirstPersonWorldContext(ctx)) {
            return false;
        }
        if (isShadowPass()) return false;
        return distanceSqToCamera(poseStack) > OVERLAY_LOD_DIST_SQ;
    }

    /**
     * True for non-1P world renders beyond {@link #DEFAULT_DETAIL_LOD_DIST} (default 24m):
     * skips secondary translucent layers on distant dropped/display models.
     */
    public static boolean shouldSkipSecondaryDetail(
            @Nullable PoseStack poseStack,
            @Nullable ItemDisplayContext ctx
    ) {
        if (!LOD_ENABLED || poseStack == null || !isNonFirstPersonWorldContext(ctx)) {
            return false;
        }
        if (isShadowPass()) return false;
        return distanceSqToCamera(poseStack) > DETAIL_LOD_DIST_SQ;
    }
}
