package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.item.SkinWeapon;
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
import java.util.Set;

/**
 * Client-side session state shared between the interactive 3D charm editor screen,
 * camera/refit mixins, and {@link CharmRenderer}.
 *
 * <p>Holds the live unpersisted {@link CharmTransform} draft, camera orbit state,
 * observed weapon skeleton bone names, gizmo toggle, and animation/physics test
 * triggers so adjustments render in real time at zero allocation cost per frame.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class CharmEditorSession {

    public static final float DEFAULT_YAW_DEG = 16.0f;
    public static final float DEFAULT_PITCH_DEG = -6.0f;
    public static final float DEFAULT_ZOOM = 1.05f;
    public static final float DEFAULT_PAN_X = -0.18f;
    public static final float DEFAULT_PAN_Y = 0.0f;
    public static final float DEFAULT_ORBIT_PIVOT_Z = -1.15f;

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
    private static volatile float yawDeg = DEFAULT_YAW_DEG;
    private static volatile float pitchDeg = DEFAULT_PITCH_DEG;
    private static volatile float zoom = DEFAULT_ZOOM;
    private static volatile float panX = DEFAULT_PAN_X;
    private static volatile float panY = DEFAULT_PAN_Y;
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
    private static final Quaternionf ORBIT_QUAT_SCRATCH = new Quaternionf();
    private static final Matrix3f ORBIT_ROT3_SCRATCH = new Matrix3f();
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
        showGizmo = true;
        resetCamera();
        previewAnimSlot = null;
        active = true;
    }

    public static void end() {
        active = false;
        previewAnimSlot = null;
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
        viewOrbitMode = orbit;
    }

    public static void toggleViewMode() {
        viewOrbitMode = !viewOrbitMode;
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
        return zoom;
    }

    public static float getPanX() {
        return panX;
    }

    public static float getPanY() {
        return panY;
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

    public static void addOrbitDelta(float dYawDeg, float dPitchDeg) {
        float y = (yawDeg + dYawDeg) % 360.0f;
        if (y > 180.0f) y -= 360.0f;
        if (y < -180.0f) y += 360.0f;
        yawDeg = y;
        pitchDeg = clamp(pitchDeg + dPitchDeg, -85.0f, 85.0f);
    }

    public static void addPanDelta(float dx, float dy) {
        panX = clamp(panX + dx, -1.5f, 1.5f);
        panY = clamp(panY + dy, -1.5f, 1.5f);
    }

    public static void addZoomDelta(float factor) {
        zoom = clamp(zoom + factor, 0.35f, 3.2f);
    }

    public static void resetCamera() {
        yawDeg = DEFAULT_YAW_DEG;
        pitchDeg = DEFAULT_PITCH_DEG;
        zoom = DEFAULT_ZOOM;
        panX = DEFAULT_PAN_X;
        panY = DEFAULT_PAN_Y;
    }

    public static void setSideProfileCamera() {
        yawDeg = 0.0f;
        pitchDeg = 0.0f;
        zoom = DEFAULT_ZOOM;
        panX = DEFAULT_PAN_X;
        panY = 0.0f;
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

    /**
     * Records live bone names from the active weapon renderer with an identity fast-path
     * so repeated render frames incur zero allocations when the model owner has not changed.
     */
    public static void reportAvailableBones(@Nullable Object owner, @Nullable Collection<String> bones) {
        reportAvailableBones(owner, bones, null);
    }

    /**
     * Records live bone names and optional parent relationships from the active weapon renderer
     * with an identity fast-path so repeated render frames incur zero allocations.
     */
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

    /** Records a single bone name (or small batch) without allocating wrappers when already present. */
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

    /**
     * Left-multiplies the active view-space orbit camera transform (pan + uniform zoom +
     * pitch/yaw rotation around {@link #DEFAULT_ORBIT_PIVOT_Z}) onto {@code poseStack}
     * with zero heap allocations.
     */
    public static void applyFreeOrbitTransform(PoseStack poseStack) {
        applyFreeOrbitTransform(poseStack, DEFAULT_ORBIT_PIVOT_Z);
    }

    public static void applyFreeOrbitTransform(PoseStack poseStack, float pivotZ) {
        if (!active || !viewOrbitMode || poseStack == null) {
            return;
        }
        ORBIT_QUAT_SCRATCH.identity()
                .rotateX((float) Math.toRadians(pitchDeg))
                .rotateY((float) Math.toRadians(yawDeg));

        ORBIT_MAT_SCRATCH.identity()
                .translate(panX, panY, pivotZ)
                .scale(zoom)
                .rotate(ORBIT_QUAT_SCRATCH)
                .translate(0f, 0f, -pivotZ);

        PoseStack.Pose last = poseStack.last();
        ORBIT_MAT_SCRATCH.mul(last.pose(), ORBIT_RES_SCRATCH);
        last.pose().set(ORBIT_RES_SCRATCH);

        ORBIT_ROT3_SCRATCH.set(ORBIT_QUAT_SCRATCH);
        ORBIT_ROT3_SCRATCH.mul(last.normal(), ORBIT_NRM_RES_SCRATCH);
        last.normal().set(ORBIT_NRM_RES_SCRATCH);
    }

    /**
     * Builds the currently edited {@link CharmTransform} for the specified mount type,
     * substituting the live draft while editing matching mount types.
     */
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
