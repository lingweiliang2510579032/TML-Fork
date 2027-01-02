package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.item.SkinWeapon;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Client-side session state shared between the interactive 3D charm editor screen,
 * camera/refit mixins, and {@link CharmRenderer}.
 *
 * <p>Holds the live unpersisted {@link CharmTransform} draft, eye-space camera orbit/zoom/pan
 * state, tracked 3D charm socket anchor (with zero-jump pivot re-anchoring), panel docking/collapse
 * preferences, observed weapon skeleton bone names, gizmo toggle, and animation/physics test
 * triggers so adjustments render in real time at zero allocation cost per frame.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class CharmEditorSession {

    public static final float MIN_ZOOM = 0.20f;
    public static final float MAX_ZOOM = 28.0f;
    public static final float DEFAULT_YAW_DEG = 16.0f;
    public static final float DEFAULT_PITCH_DEG = -6.0f;
    public static final float DEFAULT_ZOOM = 1.05f;
    public static final float DEFAULT_PAN_X = -0.22f;
    public static final float DEFAULT_PAN_Y = 0.0f;
    public static final float DEFAULT_ORBIT_PIVOT_Z = -0.55f;

    private static volatile boolean active = false;
    private static volatile int gunSlot = -1;
    private static volatile @Nullable ResourceLocation weaponId = null;
    private static volatile String skinId = "";
    private static volatile @Nullable ResourceLocation charmId = null;
    private static volatile String mountType = CharmDefinition.MOUNT_PENDANT;
    private static volatile CharmTransform liveDraft = CharmTransform.IDENTITY;
    private static volatile CharmTransform savedBaseline = CharmTransform.IDENTITY;
    private static volatile CharmSocketConfig.ResolvedSocket resolvedDefaultSocket = null;
    private static volatile String activeResolvedBone = "";

    private static volatile boolean viewOrbitMode = true;
    private static volatile boolean panelDockLeft = false;
    private static volatile boolean panelDockUserChosen = false;
    private static volatile boolean panelCollapsed = false;

    // Free 360° inspection camera state
    private static volatile float yawDeg = DEFAULT_YAW_DEG;
    private static volatile float pitchDeg = DEFAULT_PITCH_DEG;
    private static volatile float zoom = DEFAULT_ZOOM;
    private static volatile float panX = DEFAULT_PAN_X;
    private static volatile float panY = DEFAULT_PAN_Y;
    private static volatile float panZ = 0.0f;

    // 1P stance zoom/pan state (preserved separately so switching 360 <-> 1P never loses framing)
    private static volatile float fpZoom = 1.0f;
    private static volatile float fpPanX = 0.0f;
    private static volatile float fpPanY = 0.0f;
    private static volatile float fpPanZ = 0.0f;

    // Locked orbit/zoom pivot in eye space + live reported charm socket eye-space position
    private static volatile boolean pivotInitialized = false;
    private static volatile float pivotEyeX = 0.0f;
    private static volatile float pivotEyeY = 0.0f;
    private static volatile float pivotEyeZ = DEFAULT_ORBIT_PIVOT_Z;

    private static volatile boolean fpPivotInitialized = false;
    private static volatile float fpPivotEyeX = 0.0f;
    private static volatile float fpPivotEyeY = 0.0f;
    private static volatile float fpPivotEyeZ = DEFAULT_ORBIT_PIVOT_Z;

    private static volatile boolean charmAnchorValid = false;
    private static volatile float charmAnchorEyeX = 0.0f;
    private static volatile float charmAnchorEyeY = 0.0f;
    private static volatile float charmAnchorEyeZ = DEFAULT_ORBIT_PIVOT_Z;
    private static volatile long charmAnchorLastNs = 0L;
    private static volatile float activePivotDepth = 0.55f;

    private static volatile boolean showGizmo = true;

    private static volatile @Nullable String previewAnimSlot = null;
    private static volatile long previewAnimSeq = 0L;
    private static volatile long previewAnimStartNs = 0L;

    private static volatile long impulseSeq = 0L;
    private static volatile float impulseX = 0f;
    private static volatile float impulseY = 0f;
    private static volatile float impulseZ = 0f;

    private static final Object BONE_LOCK = new Object();
    private static final LinkedHashSet<String> observedBonesSet = new LinkedHashSet<>();
    private static volatile List<String> observedBonesList = Collections.emptyList();
    private static volatile Map<String, String> observedBoneParents = Collections.emptyMap();
    private static volatile WeakReference<Object> lastBonesOwnerRef = new WeakReference<>(null);
    private static volatile int lastBonesCount = -1;

    // Render-thread scratch objects for zero-allocation camera orbit transforms.
    private static final Matrix4f ORBIT_MAT_SCRATCH = new Matrix4f();
    private static final Matrix4f ORBIT_RES_SCRATCH = new Matrix4f();
    private static final Matrix4f ORBIT_MV_SCRATCH = new Matrix4f();
    private static final Matrix4f ORBIT_INV_MV_SCRATCH = new Matrix4f();
    private static final Matrix4f ORBIT_BASE_EYE_SCRATCH = new Matrix4f();
    private static final Matrix4f LAST_APPLIED_CAM_INV = new Matrix4f();
    private static volatile boolean lastCamInvValid = false;
    private static final Quaternionf ORBIT_QUAT_SCRATCH = new Quaternionf();
    private static final Quaternionf REANCHOR_QUAT_SCRATCH = new Quaternionf();
    private static final Matrix3f ORBIT_ROT3_SCRATCH = new Matrix3f();
    private static final Matrix3f ORBIT_MV3_SCRATCH = new Matrix3f();
    private static final Matrix3f ORBIT_INV_MV3_SCRATCH = new Matrix3f();
    private static final Matrix3f ORBIT_NRM_RES_SCRATCH = new Matrix3f();

    private CharmEditorSession() {}

    public static void begin(
            int slot,
            @Nullable ItemStack gunStack,
            @Nullable CharmDefinition def,
            @Nullable CharmSocketConfig.ResolvedSocket defaultSocket,
            @Nullable CharmTransform initialTransform
    ) {
        ResourceLocation nextWeaponId = SkinWeapon.id(gunStack);
        String nextSkin = readSkinId(gunStack);
        String nextMount = def != null ? def.mountType() : CharmDefinition.MOUNT_PENDANT;
        ResourceLocation nextCharm = def != null
                ? def.id()
                : (BrainlayersCharmCompat.hasGunExternalCharm(gunStack) ? BrainlayersCharmCompat.SENTINEL_CHARM_ID : null);

        CharmTransform baseline;
        if (initialTransform != null) {
            baseline = initialTransform.sanitize();
        } else if (defaultSocket != null) {
            baseline = new CharmTransform(
                    "",
                    defaultSocket.offsetX(),
                    defaultSocket.offsetY(),
                    defaultSocket.offsetZ(),
                    defaultSocket.rotXDeg(),
                    defaultSocket.rotYDeg(),
                    defaultSocket.rotZDeg(),
                    defaultSocket.scale(),
                    CharmTransform.PHYS_AUTO,
                    def != null && def.hideInAds()
            ).sanitize();
        } else {
            boolean isDoll = CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(nextMount);
            baseline = new CharmTransform(
                    "",
                    isDoll ? 0.07f : 0.09f,
                    isDoll ? -0.14f : -0.05f,
                    0f,
                    0f, 0f, 0f,
                    1.0f,
                    CharmTransform.PHYS_AUTO,
                    def != null && def.hideInAds()
            ).sanitize();
        }

        if (nextWeaponId == null || !nextWeaponId.equals(weaponId)) {
            clearObservedBones();
        }

        gunSlot = slot;
        weaponId = nextWeaponId;
        skinId = nextSkin;
        charmId = nextCharm;
        mountType = nextMount;
        resolvedDefaultSocket = defaultSocket;
        savedBaseline = baseline;
        liveDraft = baseline;
        activeResolvedBone = (baseline.bone().isEmpty() && defaultSocket != null)
                ? defaultSocket.bone()
                : baseline.bone();
        viewOrbitMode = true;
        panelCollapsed = false;
        showGizmo = true;
        charmAnchorValid = false;
        pivotInitialized = false;
        fpPivotInitialized = false;
        lastCamInvValid = false;
        resetAllCameras();
        previewAnimSlot = null;
        active = true;
    }

    public static void end() {
        active = false;
        previewAnimSlot = null;
        charmAnchorValid = false;
        pivotInitialized = false;
        fpPivotInitialized = false;
        lastCamInvValid = false;
    }

    public static boolean isActive() {
        return active;
    }

    public static boolean isOrbitMode() {
        return active && viewOrbitMode;
    }

    public static boolean isViewOrbitMode() {
        return viewOrbitMode;
    }

    public static void setViewOrbitMode(boolean orbit) {
        if (viewOrbitMode == orbit) {
            return;
        }
        viewOrbitMode = orbit;
        if (!orbit && !panelDockLeft && !panelDockUserChosen) {
            // Right-hand inspector would cover the vanilla 1P right-hand weapon; auto-dock left.
            panelDockLeft = true;
        }
    }

    public static void toggleViewMode() {
        setViewOrbitMode(!viewOrbitMode);
    }

    public static boolean isPanelDockLeft() {
        return panelDockLeft;
    }

    public static void setPanelDockLeft(boolean left, boolean userAction) {
        boolean prev = panelDockLeft;
        panelDockLeft = left;
        if (userAction) {
            panelDockUserChosen = true;
        }
        if (prev != left && viewOrbitMode && Math.abs(panX - (prev ? 0.22f : -0.22f)) < 0.08f) {
            panX = defaultOrbitPanX();
        }
    }

    public static void togglePanelDockSide() {
        setPanelDockLeft(!panelDockLeft, true);
    }

    public static boolean isPanelCollapsed() {
        return panelCollapsed;
    }

    public static void togglePanelCollapsed() {
        panelCollapsed = !panelCollapsed;
    }

    public static void setPanelCollapsed(boolean collapsed) {
        panelCollapsed = collapsed;
    }

    private static float defaultOrbitPanX() {
        if (panelCollapsed) {
            return 0.0f;
        }
        return panelDockLeft ? 0.22f : -0.22f;
    }

    public static int getGunSlot() {
        return gunSlot;
    }

    @Nullable
    public static ResourceLocation getWeaponId() {
        return weaponId;
    }

    public static String getSkinId() {
        return skinId;
    }

    @Nullable
    public static ResourceLocation getCharmId() {
        return charmId;
    }

    public static String getMountType() {
        return mountType;
    }

    public static CharmTransform getLiveDraft() {
        return liveDraft;
    }

    public static void setLiveDraft(CharmTransform draft) {
        liveDraft = draft != null ? draft.sanitize() : CharmTransform.IDENTITY;
    }

    public static CharmTransform getSavedBaseline() {
        return savedBaseline;
    }

    public static void commitBaseline(CharmTransform saved) {
        savedBaseline = saved != null ? saved.sanitize() : liveDraft;
    }

    @Nullable
    public static CharmSocketConfig.ResolvedSocket getResolvedDefaultSocket() {
        return resolvedDefaultSocket;
    }

    public static String getActiveResolvedBone() {
        return activeResolvedBone;
    }

    public static void setActiveResolvedBone(@Nullable String bone) {
        activeResolvedBone = bone != null ? bone : "";
    }

    public static float getYawDeg() {
        return yawDeg;
    }

    public static float getPitchDeg() {
        return pitchDeg;
    }

    public static float getZoom() {
        return viewOrbitMode ? zoom : fpZoom;
    }

    public static float getPanX() {
        return viewOrbitMode ? panX : fpPanX;
    }

    public static float getPanY() {
        return viewOrbitMode ? panY : fpPanY;
    }

    public static float getActivePivotDepth() {
        return activePivotDepth;
    }

    public static boolean isShowGizmo() {
        return showGizmo;
    }

    public static void setShowGizmo(boolean show) {
        showGizmo = show;
    }

    public static void toggleGizmo() {
        showGizmo = !showGizmo;
    }

    /**
     * Seamlessly moves the active orbit/zoom pivot to the latest reported charm socket
     * position in eye space while compensating {@code panX/Y/Z} so the rendered frame
     * exhibits zero visual jump.
     */
    public static void reanchorPivotToCharm() {
        if (!hasFreshCharmAnchor()) {
            return;
        }
        float nx = charmAnchorEyeX;
        float ny = charmAnchorEyeY;
        float nz = charmAnchorEyeZ;
        if (viewOrbitMode) {
            if (!pivotInitialized) {
                pivotEyeX = nx;
                pivotEyeY = ny;
                pivotEyeZ = nz;
                pivotInitialized = true;
                return;
            }
            float dx = nx - pivotEyeX;
            float dy = ny - pivotEyeY;
            float dz = nz - pivotEyeZ;
            if (dx * dx + dy * dy + dz * dz < 1e-8f) {
                return;
            }
            REANCHOR_QUAT_SCRATCH.identity()
                    .rotateX((float) Math.toRadians(pitchDeg))
                    .rotateY((float) Math.toRadians(yawDeg));
            // Rotate delta by R: q * v * q^-1
            float qx = REANCHOR_QUAT_SCRATCH.x, qy = REANCHOR_QUAT_SCRATCH.y, qz = REANCHOR_QUAT_SCRATCH.z, qw = REANCHOR_QUAT_SCRATCH.w;
            float tx = 2.0f * (qy * dz - qz * dy);
            float ty = 2.0f * (qz * dx - qx * dz);
            float tz = 2.0f * (qx * dy - qy * dx);
            float rx = dx + qw * tx + (qy * tz - qz * ty);
            float ry = dy + qw * ty + (qz * tx - qx * tz);
            float rz = dz + qw * tz + (qx * ty - qy * tx);

            float qEyeX = pivotEyeX + panX + zoom * rx;
            float qEyeY = pivotEyeY + panY + zoom * ry;
            float qEyeZ = pivotEyeZ + panZ + zoom * rz;

            pivotEyeX = nx;
            pivotEyeY = ny;
            pivotEyeZ = nz;
            panX = qEyeX - nx;
            panY = qEyeY - ny;
            panZ = qEyeZ - nz;
        } else {
            if (!fpPivotInitialized) {
                fpPivotEyeX = nx;
                fpPivotEyeY = ny;
                fpPivotEyeZ = nz;
                fpPivotInitialized = true;
                return;
            }
            float dx = nx - fpPivotEyeX;
            float dy = ny - fpPivotEyeY;
            float dz = nz - fpPivotEyeZ;
            if (dx * dx + dy * dy + dz * dz < 1e-8f) {
                return;
            }
            float qEyeX = fpPivotEyeX + fpPanX + fpZoom * dx;
            float qEyeY = fpPivotEyeY + fpPanY + fpZoom * dy;
            float qEyeZ = fpPivotEyeZ + fpPanZ + fpZoom * dz;

            fpPivotEyeX = nx;
            fpPivotEyeY = ny;
            fpPivotEyeZ = nz;
            fpPanX = qEyeX - nx;
            fpPanY = qEyeY - ny;
            fpPanZ = qEyeZ - nz;
        }
    }

    public static void addOrbitDelta(float dYawDeg, float dPitchDeg) {
        float y = (yawDeg + dYawDeg) % 360.0f;
        if (y > 180.0f) y -= 360.0f;
        if (y < -180.0f) y += 360.0f;
        yawDeg = y;
        pitchDeg = clamp(pitchDeg + dPitchDeg, -88.0f, 88.0f);
    }

    public static void addPanDelta(float dx, float dy) {
        if (viewOrbitMode) {
            float limit = Math.max(3.5f, zoom * 1.8f);
            panX = clamp(panX + dx, -limit, limit);
            panY = clamp(panY + dy, -limit, limit);
        } else {
            float limit = Math.max(2.5f, fpZoom * 1.5f);
            fpPanX = clamp(fpPanX + dx, -limit, limit);
            fpPanY = clamp(fpPanY + dy, -limit, limit);
        }
    }

    public static void zoomByFactor(float multiplier) {
        if (multiplier <= 0.01f || !Float.isFinite(multiplier)) {
            return;
        }
        reanchorPivotToCharm();
        if (viewOrbitMode) {
            zoom = clamp(zoom * multiplier, MIN_ZOOM, MAX_ZOOM);
        } else {
            fpZoom = clamp(fpZoom * multiplier, MIN_ZOOM, MAX_ZOOM);
        }
    }

    public static void addZoomDelta(float delta) {
        zoomByFactor(delta >= 0.0f ? 1.18f : (1.0f / 1.18f));
    }

    /**
     * Centers the currently equipped charm in the unobstructed viewport area and cycles
     * through close-up magnification tiers (3.8x -> 8.5x -> 16.0x) so tiny charms are
     * immediately visible at a single click or double-click.
     */
    public static void focusOnCharm(float viewportOffsetRatioX, float screenAspect) {
        float curZ = getZoom();
        float nextZoom;
        if (curZ < 3.0f) {
            nextZoom = 3.8f;
        } else if (curZ < 7.0f) {
            nextZoom = 8.5f;
        } else if (curZ < 14.0f) {
            nextZoom = 16.0f;
        } else {
            nextZoom = 3.8f;
        }

        float ax = hasFreshCharmAnchor() ? charmAnchorEyeX : (viewOrbitMode ? pivotEyeX : fpPivotEyeX);
        float ay = hasFreshCharmAnchor() ? charmAnchorEyeY : (viewOrbitMode ? pivotEyeY : fpPivotEyeY);
        float az = hasFreshCharmAnchor() ? charmAnchorEyeZ : (viewOrbitMode ? pivotEyeZ : fpPivotEyeZ);
        if (az > -0.08f) az = DEFAULT_ORBIT_PIVOT_Z;

        // Eye-space horizontal offset matching the center of the unobstructed viewport half
        float safeTargetZ = Math.min(az, -0.12f - 0.020f * nextZoom);
        float halfHeightAtZ = Math.abs(safeTargetZ) * 0.7002f; // tan(35 deg)
        float goalEyeX = viewportOffsetRatioX * 2.0f * halfHeightAtZ * Math.max(1.0f, screenAspect);

        if (viewOrbitMode) {
            pivotEyeX = ax;
            pivotEyeY = ay;
            pivotEyeZ = az;
            pivotInitialized = true;
            zoom = nextZoom;
            panX = goalEyeX - ax;
            panY = -ay;
            panZ = 0.0f;
        } else {
            fpPivotEyeX = ax;
            fpPivotEyeY = ay;
            fpPivotEyeZ = az;
            fpPivotInitialized = true;
            fpZoom = nextZoom;
            fpPanX = goalEyeX - ax;
            fpPanY = -ay;
            fpPanZ = 0.0f;
        }
    }

    private static void resetAllCameras() {
        yawDeg = DEFAULT_YAW_DEG;
        pitchDeg = DEFAULT_PITCH_DEG;
        zoom = DEFAULT_ZOOM;
        panX = defaultOrbitPanX();
        panY = DEFAULT_PAN_Y;
        panZ = 0.0f;
        fpZoom = 1.0f;
        fpPanX = 0.0f;
        fpPanY = 0.0f;
        fpPanZ = 0.0f;
        pivotInitialized = false;
        fpPivotInitialized = false;
    }

    public static void resetCamera() {
        if (viewOrbitMode) {
            yawDeg = DEFAULT_YAW_DEG;
            pitchDeg = DEFAULT_PITCH_DEG;
            zoom = DEFAULT_ZOOM;
            panX = defaultOrbitPanX();
            panY = DEFAULT_PAN_Y;
            panZ = 0.0f;
            pivotInitialized = false;
        } else {
            fpZoom = 1.0f;
            fpPanX = 0.0f;
            fpPanY = 0.0f;
            fpPanZ = 0.0f;
            fpPivotInitialized = false;
        }
    }

    public static void setSideProfileCamera() {
        viewOrbitMode = true;
        yawDeg = 0.0f;
        pitchDeg = 0.0f;
        zoom = DEFAULT_ZOOM;
        panX = defaultOrbitPanX();
        panY = 0.0f;
        panZ = 0.0f;
        pivotInitialized = false;
    }

    private static boolean hasFreshCharmAnchor() {
        return charmAnchorValid && (System.nanoTime() - charmAnchorLastNs) < 600_000_000L;
    }

    /**
     * Reports the current rendered charm origin matrix from {@link CharmRenderer} so the
     * editor can track the exact 3D charm socket anchor in eye space with zero allocations.
     */
    public static void reportCharmAnchorFromPose(@Nullable Matrix4f charmPoseMat) {
        if (!active || charmPoseMat == null) {
            return;
        }
        float cx = charmPoseMat.m30();
        float cy = charmPoseMat.m31();
        float cz = charmPoseMat.m32();
        try {
            Matrix4f mv = RenderSystem.getModelViewMatrix();
            if (mv != null && mv.isFinite() && Math.abs(mv.determinant3x3()) > 1e-6f) {
                float nx = mv.m00() * cx + mv.m10() * cy + mv.m20() * cz + mv.m30();
                float ny = mv.m01() * cx + mv.m11() * cy + mv.m21() * cz + mv.m31();
                float nz = mv.m02() * cx + mv.m12() * cy + mv.m22() * cz + mv.m32();
                cx = nx;
                cy = ny;
                cz = nz;
            }
        } catch (Throwable ignored) {
        }
        float bx = cx;
        float by = cy;
        float bz = cz;
        if (lastCamInvValid) {
            Matrix4f inv = LAST_APPLIED_CAM_INV;
            bx = inv.m00() * cx + inv.m10() * cy + inv.m20() * cz + inv.m30();
            by = inv.m01() * cx + inv.m11() * cy + inv.m21() * cz + inv.m31();
            bz = inv.m02() * cx + inv.m12() * cy + inv.m22() * cz + inv.m32();
        }
        if (Float.isFinite(bx) && Float.isFinite(by) && Float.isFinite(bz) && bz < -0.02f && bz > -8.0f) {
            charmAnchorEyeX = bx;
            charmAnchorEyeY = by;
            charmAnchorEyeZ = bz;
            charmAnchorLastNs = System.nanoTime();
            charmAnchorValid = true;
            if (!pivotInitialized && viewOrbitMode) {
                // Seed initial pivot without shifting initial framing
                pivotEyeX = 0.0f;
                pivotEyeY = 0.0f;
                pivotEyeZ = bz;
                pivotInitialized = true;
            }
            if (!fpPivotInitialized && !viewOrbitMode) {
                fpPivotEyeX = bx;
                fpPivotEyeY = by;
                fpPivotEyeZ = bz;
                fpPivotInitialized = true;
            }
        }
    }

    public static void triggerPreviewAnimation(@Nullable String slot) {
        previewAnimSlot = slot;
        previewAnimStartNs = System.nanoTime();
        previewAnimSeq++;
    }

    @Nullable
    public static String getPreviewAnimSlot() {
        return previewAnimSlot;
    }

    public static long getPreviewAnimSeq() {
        return previewAnimSeq;
    }

    public static long getPreviewAnimStartNs() {
        return previewAnimStartNs;
    }

    public static void triggerPhysicsImpulse(float ix, float iy, float iz) {
        impulseX = ix;
        impulseY = iy;
        impulseZ = iz;
        impulseSeq++;
    }

    public static long getImpulseSeq() {
        return impulseSeq;
    }

    public static float getImpulseX() {
        return impulseX;
    }

    public static float getImpulseY() {
        return impulseY;
    }

    public static float getImpulseZ() {
        return impulseZ;
    }

    public static void clearObservedBones() {
        synchronized (BONE_LOCK) {
            observedBonesSet.clear();
            observedBonesList = Collections.emptyList();
            observedBoneParents = Collections.emptyMap();
            lastBonesOwnerRef = new WeakReference<>(null);
            lastBonesCount = -1;
        }
    }

    public static void reportAvailableBones(@Nullable Object owner, @Nullable Collection<String> bones) {
        reportAvailableBones(owner, bones, null);
    }

    public static void reportAvailableBones(
            @Nullable Object owner,
            @Nullable Collection<String> bones,
            @Nullable Map<String, String> parentMap
    ) {
        if (!active || bones == null || bones.isEmpty()) {
            return;
        }
        int sz = bones.size();
        boolean hasParents = parentMap != null && !parentMap.isEmpty();
        if (owner != null && lastBonesOwnerRef.get() == owner && lastBonesCount == sz
                && !observedBonesSet.isEmpty() && (!hasParents || !observedBoneParents.isEmpty())) {
            return;
        }
        synchronized (BONE_LOCK) {
            boolean changed = observedBonesSet.isEmpty();
            for (String b : bones) {
                if (b != null && !b.isEmpty() && observedBonesSet.add(b)) {
                    changed = true;
                }
            }
            if (changed) {
                List<String> sorted = new ArrayList<>(observedBonesSet.size());
                for (String b : observedBonesSet) {
                    if (!CharmSocketConfig.isUtilityBoneName(b)) {
                        sorted.add(b);
                    }
                }
                for (String b : observedBonesSet) {
                    if (CharmSocketConfig.isUtilityBoneName(b)) {
                        sorted.add(b);
                    }
                }
                observedBonesList = Collections.unmodifiableList(sorted);
            }
            if (hasParents) {
                observedBoneParents = Collections.unmodifiableMap(new LinkedHashMap<>(parentMap));
            }
            if (owner != null) {
                lastBonesOwnerRef = new WeakReference<>(owner);
                lastBonesCount = sz;
            }
        }
    }

    public static Map<String, String> getAvailableBoneParents() {
        return observedBoneParents;
    }

    public static void reportObservedBone(@Nullable String boneName) {
        if (!active || boneName == null || boneName.isEmpty() || observedBonesSet.contains(boneName)) {
            return;
        }
        synchronized (BONE_LOCK) {
            if (observedBonesSet.add(boneName)) {
                List<String> next = new ArrayList<>(observedBonesSet);
                observedBonesList = Collections.unmodifiableList(next);
            }
        }
    }

    public static List<String> getAvailableBones() {
        return observedBonesList;
    }

    public static void applyFreeOrbitTransform(PoseStack poseStack) {
        applyEditorCameraTransform(poseStack, DEFAULT_ORBIT_PIVOT_Z);
    }

    public static void applyFreeOrbitTransform(PoseStack poseStack, float fallbackPivotZ) {
        applyEditorCameraTransform(poseStack, fallbackPivotZ);
    }

    public static void applyEditorCameraTransform(PoseStack poseStack) {
        applyEditorCameraTransform(poseStack, DEFAULT_ORBIT_PIVOT_Z);
    }

    public static void applyEditorCameraTransform(PoseStack poseStack, float fallbackPivotZ) {
        Matrix4f mv = null;
        try {
            mv = RenderSystem.getModelViewMatrix();
        } catch (Throwable ignored) {
        }
        applyEditorCameraTransform(poseStack, fallbackPivotZ, mv);
    }

    static void applyEditorCameraTransform(PoseStack poseStack, float fallbackPivotZ, @Nullable Matrix4f modelView) {
        if (!active || poseStack == null) {
            return;
        }

        PoseStack.Pose last = poseStack.last();
        boolean hasValidMv = modelView != null && modelView.isFinite() && Math.abs(modelView.determinant3x3()) > 1e-6f;
        if (hasValidMv) {
            ORBIT_MV_SCRATCH.set(modelView);
            ORBIT_MV_SCRATCH.mul(last.pose(), ORBIT_BASE_EYE_SCRATCH);
        } else {
            ORBIT_BASE_EYE_SCRATCH.set(last.pose());
        }

        float gunZ = ORBIT_BASE_EYE_SCRATCH.m32();
        float safeFallbackZ = (gunZ < -0.08f && gunZ > -4.0f) ? gunZ : fallbackPivotZ;

        if (!viewOrbitMode) {
            if (Math.abs(fpZoom - 1.0f) < 1e-4f
                    && Math.abs(fpPanX) < 1e-4f
                    && Math.abs(fpPanY) < 1e-4f
                    && Math.abs(fpPanZ) < 1e-4f) {
                LAST_APPLIED_CAM_INV.identity();
                lastCamInvValid = true;
                activePivotDepth = Math.max(0.20f, hasFreshCharmAnchor() ? -charmAnchorEyeZ : -safeFallbackZ);
                return;
            }
            float px = fpPivotInitialized ? fpPivotEyeX : (hasFreshCharmAnchor() ? charmAnchorEyeX : 0.0f);
            float py = fpPivotInitialized ? fpPivotEyeY : (hasFreshCharmAnchor() ? charmAnchorEyeY : 0.0f);
            float pz = fpPivotInitialized ? fpPivotEyeZ : (hasFreshCharmAnchor() ? charmAnchorEyeZ : safeFallbackZ);
            float minSafeZ = -0.10f - 0.020f * fpZoom;
            float targetZ = Math.min(pz + fpPanZ, minSafeZ);
            activePivotDepth = Math.max(0.18f, -targetZ);

            ORBIT_QUAT_SCRATCH.identity();
            ORBIT_MAT_SCRATCH.identity()
                    .translate(px + fpPanX, py + fpPanY, targetZ)
                    .scale(fpZoom)
                    .translate(-px, -py, -pz);
        } else {
            float px = pivotInitialized ? pivotEyeX : 0.0f;
            float py = pivotInitialized ? pivotEyeY : 0.0f;
            float pz = pivotInitialized ? pivotEyeZ : (hasFreshCharmAnchor() ? charmAnchorEyeZ : safeFallbackZ);
            float minSafeZ = -0.10f - 0.020f * zoom;
            float targetZ = Math.min(pz + panZ, minSafeZ);
            activePivotDepth = Math.max(0.18f, -targetZ);

            ORBIT_QUAT_SCRATCH.identity()
                    .rotateX((float) Math.toRadians(pitchDeg))
                    .rotateY((float) Math.toRadians(yawDeg));

            ORBIT_MAT_SCRATCH.identity()
                    .translate(px + panX, py + panY, targetZ)
                    .scale(zoom)
                    .rotate(ORBIT_QUAT_SCRATCH)
                    .translate(-px, -py, -pz);
        }

        ORBIT_MAT_SCRATCH.invert(LAST_APPLIED_CAM_INV);
        lastCamInvValid = LAST_APPLIED_CAM_INV.isFinite();

        if (hasValidMv) {
            ORBIT_INV_MV_SCRATCH.set(ORBIT_MV_SCRATCH).invert();
            ORBIT_MAT_SCRATCH.mul(ORBIT_BASE_EYE_SCRATCH, ORBIT_RES_SCRATCH);
            ORBIT_INV_MV_SCRATCH.mul(ORBIT_RES_SCRATCH, last.pose());

            ORBIT_MV3_SCRATCH.set(ORBIT_MV_SCRATCH);
            ORBIT_INV_MV3_SCRATCH.set(ORBIT_INV_MV_SCRATCH);
            ORBIT_ROT3_SCRATCH.set(ORBIT_QUAT_SCRATCH);
            ORBIT_MV3_SCRATCH.mul(last.normal(), ORBIT_NRM_RES_SCRATCH);
            ORBIT_ROT3_SCRATCH.mul(ORBIT_NRM_RES_SCRATCH, ORBIT_NRM_RES_SCRATCH);
            ORBIT_INV_MV3_SCRATCH.mul(ORBIT_NRM_RES_SCRATCH, last.normal());
        } else {
            ORBIT_MAT_SCRATCH.mul(last.pose(), ORBIT_RES_SCRATCH);
            last.pose().set(ORBIT_RES_SCRATCH);

            ORBIT_ROT3_SCRATCH.set(ORBIT_QUAT_SCRATCH);
            ORBIT_ROT3_SCRATCH.mul(last.normal(), ORBIT_NRM_RES_SCRATCH);
            last.normal().set(ORBIT_NRM_RES_SCRATCH);
        }
    }

    @Nullable
    public static CharmTransform effectiveTransformForRender(
            @Nullable ItemStack gunStack,
            @Nullable String defMountType
    ) {
        if (active && isEditingGun(gunStack, defMountType)) {
            return liveDraft;
        }
        return CharmTransform.readFromGun(gunStack);
    }

    public static boolean isEditingGun(@Nullable ItemStack gunStack, @Nullable String defMountType) {
        if (!active || gunStack == null || gunStack.isEmpty()) {
            return false;
        }
        ResourceLocation stackWeaponId = SkinWeapon.id(gunStack);
        if (weaponId != null && !weaponId.equals(stackWeaponId)) {
            return false;
        }
        if (defMountType != null && !mountType.equalsIgnoreCase(defMountType)) {
            return false;
        }
        return true;
    }

    private static String readSkinId(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty() || gunStack.getTag() == null) {
            return "";
        }
        try {
            String key = GunSkinCatalog.nbtKeyOfGun(gunStack);
            if (key != null && !key.isEmpty() && gunStack.getTag().contains(key)) {
                return gunStack.getTag().getString(key);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
