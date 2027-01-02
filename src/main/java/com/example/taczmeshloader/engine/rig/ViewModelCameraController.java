package com.example.taczmeshloader.engine.rig;

import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.mojang.blaze3d.systems.RenderSystem;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.other.KeepingItemRenderer;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import javax.annotation.Nullable;

/**
 * Opt-in first-person viewmodel camera controller driving 6-DoF camera bone deltas and custom
 * near-plane projection overrides for weapons that declare {@code extras.native_rig}.
 * Strictly a no-op for legacy packs and weapons without {@code native_rig}.
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class ViewModelCameraController {
    private static @Nullable CameraBoneTrack activeTrack;
    private static float activeTrackTime;
    private static boolean activeTrackLoop;
    private static @Nullable RigBoneProfile activeTrackProfile;
    private static final CameraBoneTrack.CameraSample SAMPLE_SCRATCH = new CameraBoneTrack.CameraSample();
    private static final Vector3f EULER_DEG_SCRATCH = new Vector3f();
    private static final Matrix4f SAVED_PROJ = new Matrix4f();
    private static final Matrix4f VM_PROJ = new Matrix4f();
    private static boolean projOverridden;

    private ViewModelCameraController() {}

    /** Fast lookup returning {@code null} for all legacy guns without an enabled {@code native_rig}. */
    @Nullable
    public static RigBoneProfile getActiveProfile(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof IGun)) {
            return null;
        }
        return TimelessAPI.getGunDisplay(stack)
                .map(display -> {
                    if (display.getGunModel() instanceof TaczPolyMeshGunModel poly) {
                        RigBoneProfile p = poly.getRigBoneProfile();
                        return (p != null && p.enabled) ? p : null;
                    }
                    return null;
                })
                .orElse(null);
    }

    /** Activates or updates the 6-DoF camera track for the current animation frame. */
    public static void setActiveCameraTrack(@Nullable CameraBoneTrack track, float seconds,
                                            boolean loop, @Nullable RigBoneProfile profile) {
        activeTrack = track;
        activeTrackTime = seconds;
        activeTrackLoop = loop;
        activeTrackProfile = profile;
    }

    public static void clearActiveCameraTrack() {
        activeTrack = null;
        activeTrackProfile = null;
        activeTrackTime = 0f;
        activeTrackLoop = false;
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        CameraBoneTrack track = activeTrack;
        RigBoneProfile profile = activeTrackProfile;
        if (track == null || profile == null || !profile.enabled || !profile.hasCameraBone()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !mc.options.getCameraType().isFirstPerson()
                || event.getCamera().getEntity() != mc.player) {
            return;
        }
        track.sample(activeTrackTime, activeTrackLoop,
                profile.cameraPosScale, profile.cameraRotScale,
                profile.maxCameraPosMeters, profile.maxCameraRotDeg, SAMPLE_SCRATCH);
        SAMPLE_SCRATCH.deltaEulerDeg(profile.maxCameraRotDeg, EULER_DEG_SCRATCH);
        event.setPitch(event.getPitch() + EULER_DEG_SCRATCH.x);
        event.setYaw(event.getYaw() + EULER_DEG_SCRATCH.y);
        event.setRoll(event.getRoll() + EULER_DEG_SCRATCH.z);
    }

    /**
     * Pushes a dedicated 1P ViewModel projection matrix (custom FOV and/or near clip plane to
     * prevent wall clipping). Always pair with {@link #popViewModelProjection()}.
     */
    public static boolean pushViewModelProjection(@Nullable RigBoneProfile profile, float fallbackFovDeg) {
        if (projOverridden || profile == null || !profile.enabled) return false;
        if (com.tacz.guns.client.animation.screen.RefitTransform.getOpeningProgress() > 0f) return false;
        float near = profile.viewModelNearPlane;
        float fov = profile.viewModelFov;
        if (near <= 0f && fov <= 0f) return false;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getWindow() == null || mc.getWindow().getHeight() <= 0) return false;
        SAVED_PROJ.set(RenderSystem.getProjectionMatrix());
        // Defer near-plane overrides whenever a shaderpack pipeline is loaded (including sub-passes
        // where shouldOverrideShaders temporarily flips false) so GL_LEQUAL depth parity holds
        // against Iris's hand depth buffer until ViewModelDepthSpace isolates depth onto its own RT.
        if (com.example.taczmeshloader.render.OculusStateGuard.isShaderPipelineLoaded()
                || com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack()
                || com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow()
                || Math.abs(SAVED_PROJ.m22()) < 0.5f) {
            return false;
        }
        float aspect = (float) mc.getWindow().getWidth() / mc.getWindow().getHeight();
        float useFov = (fov >= 20f && fov <= 90f) ? fov : fallbackFovDeg;
        float m11 = SAVED_PROJ.m11();
        if (Float.isFinite(m11) && m11 > 0.1f) {
            float liveFovDeg = (float) Math.toDegrees(2.0 * Math.atan(1.0 / m11));
            if (Float.isFinite(liveFovDeg) && liveFovDeg >= 5f && liveFovDeg <= 120f) {
                useFov = Math.min(useFov, liveFovDeg);
            }
        }
        float useNear = near > 0f ? near : 0.05f;
        float useFar = Math.max(20f, mc.gameRenderer.getDepthFar());
        VM_PROJ.setPerspective((float) Math.toRadians(useFov), aspect, useNear, useFar);
        RenderSystem.setProjectionMatrix(VM_PROJ, RenderSystem.getVertexSorting());
        projOverridden = true;
        return true;
    }

    public static void popViewModelProjection() {
        if (!projOverridden) return;
        RenderSystem.setProjectionMatrix(SAVED_PROJ, RenderSystem.getVertexSorting());
        projOverridden = false;
    }

    public static boolean shouldDisableDefaultBob() {
        RigBoneProfile p = resolveHeldProfile();
        return p != null && p.disableDefaultBob;
    }

    public static boolean shouldDisableDefaultCrouchOffset() {
        RigBoneProfile p = resolveHeldProfile();
        return p != null && p.disableDefaultCrouchOffset;
    }

    public static boolean shouldDisableDefaultSprintLean() {
        RigBoneProfile p = resolveHeldProfile();
        return p != null && p.disableDefaultSprintLean;
    }

    @Nullable
    private static RigBoneProfile resolveHeldProfile() {
        ItemStack stack = KeepingItemRenderer.getRenderer().getCurrentItem();
        if (stack == null || stack.isEmpty()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null) stack = mc.player.getMainHandItem();
        }
        return getActiveProfile(stack);
    }
}
