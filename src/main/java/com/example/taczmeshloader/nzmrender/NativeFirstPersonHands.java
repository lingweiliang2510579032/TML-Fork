package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.util.RenderHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;

/** Uses the same TaCZ -> RenderArmEvent -> YSM arm entry point as functional hand bones. */
final class NativeFirstPersonHands {
    private static final MethodHandle RENDER_ARM_5;

    static {
        MethodHandle mh = null;
        try {
            mh = MethodHandles.publicLookup().findStatic(
                    RenderHelper.class,
                    "renderFirstPersonArm",
                    MethodType.methodType(void.class, LocalPlayer.class, HumanoidArm.class, PoseStack.class, int.class, MultiBufferSource.class)
            );
        } catch (Throwable ignored) {
            // TaCZ 1.1.7 / 1.1.8 only has the 4-argument overload, which already writes to mc.renderBuffers().bufferSource().
        }
        RENDER_ARM_5 = mh;
    }

    private NativeFirstPersonHands() {}

    static Matrix4f handTransform(Matrix4f frame, String skin, String mode, boolean left) {
        throw new IllegalStateException("Explicit native calibration is required");
    }

    static Matrix4f handTransform(Matrix4f frame, String skin, boolean left, float weight) {
        throw new IllegalStateException("Explicit native calibration is required");
    }

    static void render(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier, int light,
                       String skin, float weight) {
        throw new IllegalStateException("Explicit native calibration is required");
    }

    static void render(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier, int light, String skin,
                       float shotgunWeight, NativeCalibration calibration) {
        render(leftBase, rightBase, carrier, light, skin, shotgunWeight, calibration,
                false, 0f, 0f, ScorpionState.Target.NONE, false);
    }

    static void render(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier, int light, String skin,
                       float shotgunWeight, NativeCalibration calibration,
                       boolean activeInspect, float inspectSeconds, float inspectDuration) {
        render(leftBase, rightBase, carrier, light, skin, shotgunWeight, calibration,
                activeInspect, inspectSeconds, inspectDuration, ScorpionState.Target.NONE, false);
    }

    static void render(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier, int light, String skin,
                       float shotgunWeight, NativeCalibration calibration,
                       boolean activeInspect, float inspectSeconds, float inspectDuration,
                       ScorpionState.Target reloadKind, boolean captureHandDepth) {
        render(leftBase, rightBase, carrier, light, skin, shotgunWeight, calibration,
                null, null, activeInspect, inspectSeconds, inspectDuration, reloadKind, captureHandDepth);
    }

    static void render(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier, int light, String skin,
                       float shotgunWeight, NativeCalibration calibration,
                       String leftSocket, String rightSocket,
                       boolean activeInspect, float inspectSeconds, float inspectDuration,
                       ScorpionState.Target reloadKind, boolean captureHandDepth) {
        render(leftBase, rightBase, carrier, light, skin, shotgunWeight, calibration,
                leftSocket, rightSocket, activeInspect, inspectSeconds, inspectDuration,
                reloadKind == ScorpionState.Target.LEFT, reloadKind == ScorpionState.Target.RIGHT, captureHandDepth);
    }

    static void render(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier, int light, String skin,
                       float shotgunWeight, NativeCalibration calibration,
                       String leftSocket, String rightSocket,
                       boolean activeInspect, float inspectSeconds, float inspectDuration,
                       boolean reloadLeft, boolean reloadRight, boolean captureHandDepth) {
        Objects.requireNonNull(calibration, "calibration");
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        draw(leftBase, carrier, HumanoidArm.LEFT, "b_LeftHand", leftSocket, light, skin, shotgunWeight, calibration,
                activeInspect, inspectSeconds, inspectDuration, reloadLeft, captureHandDepth);
        draw(rightBase, carrier, HumanoidArm.RIGHT, "b_RightHand", rightSocket, light, skin, shotgunWeight, calibration,
                activeInspect, inspectSeconds, inspectDuration, reloadRight, captureHandDepth);
    }

    static boolean renderInspection(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier,
                                    int light, String skin, float shotgunWeight, NativeCalibration calibration,
                                    String leftSocket, String rightSocket) {
        return renderInspection(leftBase, rightBase, carrier, light, skin, shotgunWeight, calibration,
                leftSocket, rightSocket, false, 0f, 0f, false);
    }

    static boolean renderInspection(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier,
                                    int light, String skin, float shotgunWeight, NativeCalibration calibration,
                                    String leftSocket, String rightSocket,
                                    boolean activeInspect, float inspectSeconds, float inspectDuration) {
        return renderInspection(leftBase, rightBase, carrier, light, skin, shotgunWeight, calibration,
                leftSocket, rightSocket, activeInspect, inspectSeconds, inspectDuration, false);
    }

    static boolean renderInspection(Matrix4f leftBase, Matrix4f rightBase, NativeSkeletalMesh carrier,
                                    int light, String skin, float shotgunWeight, NativeCalibration calibration,
                                    String leftSocket, String rightSocket,
                                    boolean activeInspect, float inspectSeconds, float inspectDuration,
                                    boolean captureHandDepth) {
        Objects.requireNonNull(calibration, "calibration");
        if (!calibration.hasInspectionGrip(skin, shotgunWeight)) return false;
        if (Minecraft.getInstance().player == null) return true;
        drawInspection(leftBase, carrier, HumanoidArm.LEFT, leftSocket, light, skin, shotgunWeight, calibration,
                activeInspect, inspectSeconds, inspectDuration, captureHandDepth);
        drawInspection(rightBase, carrier, HumanoidArm.RIGHT, rightSocket, light, skin, shotgunWeight, calibration,
                activeInspect, inspectSeconds, inspectDuration, captureHandDepth);
        return true;
    }

    static Matrix4f currentModelView() {
        try {
            Matrix4f mv = RenderSystem.getModelViewMatrix();
            if (mv != null && mv.isFinite() && Math.abs(mv.determinant3x3()) > 1e-6f) {
                return new Matrix4f(mv);
            }
        } catch (Throwable ignored) {
            // Headless unit tests run without a GL render system.
        }
        return new Matrix4f();
    }

    static Matrix4f toViewSpace(Matrix4f poseSpace, Matrix4f modelView) {
        if (poseSpace == null) return null;
        if (modelView == null || !modelView.isFinite() || Math.abs(modelView.determinant3x3()) <= 1e-6f) {
            return new Matrix4f(poseSpace);
        }
        Matrix4f out = new Matrix4f(modelView).mul(poseSpace);
        return out.isFinite() ? out : new Matrix4f(poseSpace);
    }

    static Matrix4f fromViewSpace(Matrix4f viewSpace, Matrix4f modelView) {
        if (viewSpace == null) return null;
        if (modelView == null || !modelView.isFinite() || Math.abs(modelView.determinant3x3()) <= 1e-6f) {
            return new Matrix4f(viewSpace);
        }
        Matrix4f inv = new Matrix4f(modelView).invert();
        if (!inv.isFinite()) return new Matrix4f(viewSpace);
        Matrix4f out = inv.mul(viewSpace);
        return out.isFinite() ? out : new Matrix4f(viewSpace);
    }

    static Matrix4f computeInspectionPose(Matrix4f sourceBase, Matrix4f modelView, NativeSkeletalMesh carrier,
                                            boolean left, String socket, String skin, float weight,
                                            NativeCalibration calibration,
                                            boolean activeInspect, float inspectSeconds, float inspectDuration) {
        Matrix4f boneWorld = carrier.boneWorld(socket);
        if (boneWorld == null) throw new IllegalStateException("NZM carrier lacks inspection socket: " + socket);
        Matrix4f viewBase = toViewSpace(sourceBase, modelView);
        Matrix4f frame = new Matrix4f(viewBase).mul(boneWorld);
        float[] armOffset = calibration.armOffset(skin, left, weight);
        Quaternionf forearmOffset = calibration.forearmOffset(skin, left, weight);
        Matrix4f pose = calibration.inspectionTransform(frame, skin, left, weight);
        pose = alignShotgunForearm(pose, viewBase, carrier, armOffset, forearmOffset, left, weight);
        if (activeInspect) {
            Vector3f weaponPos = frame.getTranslation(new Vector3f());
            Matrix4f handBone = carrier.boneWorld(left ? "b_LeftHand" : "b_RightHand");
            if (handBone != null) {
                Vector3f handPos = viewBase.transformPosition(
                        handBone.m30(), handBone.m31(), handBone.m32(), new Vector3f());
                if (handPos.distance(weaponPos) > 0.26f) {
                    return null;
                }
            }
            pose = stabilizeArmPose(pose, armOffset, left,
                    inspectSeconds, inspectDuration, false, weaponPos, weight);
            if (pose == null) return null;
            if (inspectDuration > 0f && inspectSeconds > inspectDuration - 0.30f && handBone != null) {
                Matrix4f handFrame = new Matrix4f(viewBase).mul(handBone);
                Matrix4f normalPose = calibration.handTransform(handFrame, skin, left, weight);
                normalPose = alignShotgunForearm(normalPose, viewBase, carrier, armOffset, forearmOffset, left, weight);
                float u = smoothstep(inspectDuration - 0.30f, inspectDuration, inspectSeconds);
                pose = blendAroundContact(pose, normalPose, armOffset, u);
            }
        }
        return fromViewSpace(pose, modelView);
    }

    static Matrix4f computeHandPose(Matrix4f sourceBase, Matrix4f modelView, NativeSkeletalMesh carrier,
                                      boolean left, String bone, String weaponSocket, String skin, float shotgunWeight,
                                      NativeCalibration calibration,
                                      boolean activeInspect, float inspectSeconds, float inspectDuration,
                                      boolean singleSideReloading) {
        Matrix4f boneWorld = carrier.boneWorld(bone);
        if (boneWorld == null) throw new IllegalStateException("NZM carrier lacks hand bone: " + bone);
        Matrix4f viewBase = toViewSpace(sourceBase, modelView);
        Matrix4f frame = new Matrix4f(viewBase).mul(boneWorld);
        float[] armOffset = calibration.armOffset(skin, left, shotgunWeight);
        Quaternionf forearmOffset = calibration.forearmOffset(skin, left, shotgunWeight);
        Matrix4f transform = calibration.handTransform(frame, skin, left, shotgunWeight);
        transform = alignShotgunForearm(transform, viewBase, carrier, armOffset, forearmOffset, left, shotgunWeight);
        if (activeInspect || singleSideReloading) {
            Vector3f weaponPos = null;
            if (activeInspect && weaponSocket != null) {
                Matrix4f wBone = carrier.boneWorld(weaponSocket);
                if (wBone != null) {
                    weaponPos = viewBase.transformPosition(
                            wBone.m30(), wBone.m31(), wBone.m32(), new Vector3f());
                }
            }
            transform = stabilizeArmPose(transform, armOffset,
                    left, inspectSeconds, inspectDuration, singleSideReloading, weaponPos, shotgunWeight);
            if (transform == null) return null;
        }
        return fromViewSpace(transform, modelView);
    }

    private static void drawInspection(Matrix4f sourceBase, NativeSkeletalMesh carrier, HumanoidArm side,
                                       String socket, int light, String skin, float weight, NativeCalibration calibration,
                                       boolean activeInspect, float inspectSeconds, float inspectDuration,
                                       boolean captureHandDepth) {
        boolean left = side == HumanoidArm.LEFT;
        Matrix4f pose = computeInspectionPose(sourceBase, currentModelView(), carrier, left, socket, skin, weight,
                calibration, activeInspect, inspectSeconds, inspectDuration);
        if (pose == null) return;
        drawPose(pose, side, light, captureHandDepth);
    }

    private static void draw(Matrix4f sourceBase, NativeSkeletalMesh carrier, HumanoidArm side,
                             String bone, String weaponSocket, int light, String skin, float shotgunWeight, NativeCalibration calibration,
                             boolean activeInspect, float inspectSeconds, float inspectDuration,
                             boolean singleSideReloading, boolean captureHandDepth) {
        boolean left = side == HumanoidArm.LEFT;
        Matrix4f transform = computeHandPose(sourceBase, currentModelView(), carrier, left, bone, weaponSocket, skin,
                shotgunWeight, calibration, activeInspect, inspectSeconds, inspectDuration, singleSideReloading);
        if (transform == null) return;
        // Use the rigid pose at normal 1.0 player-arm scale. Source centimetre scale positions the grip only.
        drawPose(transform, side, light, captureHandDepth);
    }

    /**
     * Tracks the source rig's animated forearm vector (b_Hand -> b_ForeArm) with an outward/downward ergonomic
     * offset in SHOTGUN mode while keeping the calibrated grip contact point (-armOffset) strictly invariant.
     * Following b_ForeArm prevents wrist bends during shotgun reloads from rolling arms across screen center.
     */
    static Matrix4f alignShotgunForearm(Matrix4f rawPose, Matrix4f sourceBase, NativeSkeletalMesh carrier,
                                        float[] armOffset, boolean left, float shotgunWeight) {
        return alignShotgunForearm(rawPose, sourceBase, carrier, armOffset, null, left, shotgunWeight);
    }

    static Matrix4f alignShotgunForearm(Matrix4f rawPose, Matrix4f sourceBase, NativeSkeletalMesh carrier,
                                        float[] armOffset, Quaternionf forearmOffset, boolean left, float shotgunWeight) {
        if (rawPose == null || sourceBase == null || carrier == null
                || !Float.isFinite(shotgunWeight) || shotgunWeight <= 0.001f) {
            return rawPose;
        }
        Matrix4f handBone = carrier.boneWorld(left ? "b_LeftHand" : "b_RightHand");
        Matrix4f forearmBone = carrier.boneWorld(left ? "b_LeftForeArm" : "b_RightForeArm");
        if (handBone == null || forearmBone == null) {
            return rawPose;
        }
        Vector3f handPos = sourceBase.transformPosition(
                handBone.m30(), handBone.m31(), handBone.m32(), new Vector3f());
        Vector3f elbowPos = sourceBase.transformPosition(
                forearmBone.m30(), forearmBone.m31(), forearmBone.m32(), new Vector3f());
        Vector3f realDir = elbowPos.sub(handPos);
        if (realDir.lengthSquared() < 1e-8f) {
            return rawPose;
        }
        realDir.normalize();

        Vector3f target = new Vector3f(
                left ? Math.min(realDir.x - 0.36f, -0.36f) : Math.max(realDir.x + 0.36f, 0.36f),
                Math.min(realDir.y - 0.18f, -0.18f),
                Math.max(realDir.z, 0.72f));
        if (target.lengthSquared() < 1e-8f) {
            return rawPose;
        }
        target.normalize();

        float w = smoothstep(0f, 1f, shotgunWeight);
        float ox = armOffset != null && armOffset.length >= 3 ? -armOffset[0] : 0f;
        float oy = armOffset != null && armOffset.length >= 3 ? -armOffset[1] : 0.75f;
        float oz = armOffset != null && armOffset.length >= 3 ? -armOffset[2] : 0f;
        Vector3f contact = rawPose.transformPosition(new Vector3f(ox, oy, oz));

        // Build level arm orientation: local -Y = target (wrist -> shoulder), local +Y = -target (forward),
        // local +Z aligned toward world +Y so the square arm cross-section sits flat beneath the receiver.
        Vector3f yAxis = new Vector3f(-target.x, -target.y, -target.z);
        Vector3f xAxis = new Vector3f(yAxis).cross(0f, 1f, 0f);
        if (xAxis.lengthSquared() < 1e-6f) {
            xAxis.set(1f, 0f, 0f);
        } else {
            xAxis.normalize();
        }
        Vector3f zAxis = new Vector3f(xAxis).cross(yAxis).normalize();
        org.joml.Matrix3f levelBasis = new org.joml.Matrix3f(
                xAxis.x, xAxis.y, xAxis.z,
                yAxis.x, yAxis.y, yAxis.z,
                zAxis.x, zAxis.y, zAxis.z);
        Quaternionf rotTarget = new Quaternionf().setFromNormalized(levelBasis).normalize();
        if (forearmOffset != null && forearmOffset.lengthSquared() > 1e-8f) {
            rotTarget.mul(forearmOffset).normalize();
        }
        Quaternionf rotOrig = rawPose.getNormalizedRotation(new Quaternionf());
        Quaternionf rotFixed = new Quaternionf(rotOrig).slerp(rotTarget, w).normalize();

        return new Matrix4f()
                .translationRotate(contact, rotFixed)
                .translate(-ox, -oy, -oz);
    }

    static Matrix4f blendAroundContact(Matrix4f fromPose, Matrix4f toPose, float[] armOffset, float u) {
        if (u <= 0f) return fromPose;
        if (u >= 1f) return toPose;
        float ox = armOffset != null && armOffset.length >= 3 ? -armOffset[0] : 0f;
        float oy = armOffset != null && armOffset.length >= 3 ? -armOffset[1] : 0.75f;
        float oz = armOffset != null && armOffset.length >= 3 ? -armOffset[2] : 0f;
        Vector3f cFrom = fromPose.transformPosition(new Vector3f(ox, oy, oz));
        Vector3f cTo = toPose.transformPosition(new Vector3f(ox, oy, oz));
        Vector3f contact = cFrom.lerp(cTo, u);
        Quaternionf rFrom = fromPose.getNormalizedRotation(new Quaternionf());
        Quaternionf rTo = toPose.getNormalizedRotation(new Quaternionf());
        Quaternionf rot = rFrom.slerp(rTo, u).normalize();
        return new Matrix4f()
                .translationRotate(contact, rot)
                .translate(-ox, -oy, -oz);
    }

    private static Matrix4f stabilizeArmPose(Matrix4f rawPose, float[] armOffset, boolean left,
                                             float seconds, float duration, boolean singleSideReload,
                                             Vector3f weaponPos, float shotgunWeight) {
        float ox = armOffset != null && armOffset.length >= 3 ? -armOffset[0] : 0f;
        float oy = armOffset != null && armOffset.length >= 3 ? -armOffset[1] : 0.75f;
        float oz = armOffset != null && armOffset.length >= 3 ? -armOffset[2] : 0f;
        Vector3f wrist = rawPose.transformPosition(new Vector3f(ox, oy, oz));
        Minecraft mc = Minecraft.getInstance();
        float aspect = (mc != null && mc.getWindow() != null && mc.getWindow().getHeight() > 0)
                ? Math.max(1.7778f, (float) mc.getWindow().getWidth() / mc.getWindow().getHeight())
                : 1.7778f;
        float tanY = (float) Math.tan(Math.toRadians(22.5));
        float tanX = tanY * aspect;
        float wristNdcY = wrist.y / Math.max(0.05f, -wrist.z * tanY);

        if (singleSideReload) {
            // Cull single-side reloading arm once wrist drops cleanly past bottom screen border (-1.20 NDC Y).
            if (wrist.z > -0.10f || wristNdcY < -1.20f) {
                return null;
            }
        } else {
            // Cull detached arms during doll handoff or when dropped behind/far below the first-person lens.
            if ((weaponPos != null && wrist.distance(weaponPos) > 0.26f)
                    || wrist.z > 0.22f
                    || (wrist.y < -0.48f && wristNdcY < -1.6f)) {
                return null;
            }
        }

        Vector3f shRaw = rawPose.transformPosition(new Vector3f(ox, 0f, oz));
        Quaternionf rotOrig = rawPose.getNormalizedRotation(new Quaternionf());
        boolean capVisible = anyCapCornerVisible(rawPose, armOffset, tanX, tanY);
        boolean need = shotgunWeight >= 0.5f
                ? capVisible
                : (capVisible || shRaw.z < 0.18f || shRaw.y > wrist.y - 0.10f);
        if (!need) return rawPose;

        float safeX = left ? Math.min(wrist.x - 0.22f, -0.48f) : Math.max(wrist.x + 0.22f, 0.48f);
        Vector3f safeSh = new Vector3f(
                safeX,
                Math.min(-0.72f, wrist.y - 0.56f),
                Math.max(0.24f, wrist.z + 0.65f));
        Vector3f curAxis = rotOrig.transform(new Vector3f(0f, -1f, 0f)).normalize();
        Vector3f safeDir = safeSh.sub(wrist).normalize();
        Quaternionf swing = new Quaternionf().rotationTo(curAxis, safeDir);

        float blend;
        float bOut = 1f;
        if (singleSideReload) {
            blend = 1f;
        } else {
            float bIn = smoothstep(0f, 0.12f, seconds);
            bOut = duration > 0f ? smoothstep(0f, 0.90f, duration - seconds) : 1f;
            blend = bIn * bOut;
        }

        float tx = -ox, ty = -oy, tz = -oz;
        Quaternionf rotFix = new Quaternionf().slerp(swing, blend).mul(rotOrig).normalize();
        Matrix4f candidate = new Matrix4f().translationRotate(wrist, rotFix).translate(tx, ty, tz);
        if (anyCapCornerVisible(candidate, armOffset, tanX, tanY)) {
            float lo = blend, hi = 1.0f;
            for (int iter = 0; iter < 14; iter++) {
                float mid = 0.5f * (lo + hi);
                Quaternionf rm = new Quaternionf().slerp(swing, mid).mul(rotOrig).normalize();
                Matrix4f cm = new Matrix4f().translationRotate(wrist, rm).translate(tx, ty, tz);
                if (!anyCapCornerVisible(cm, armOffset, tanX, tanY)) hi = mid;
                else lo = mid;
            }
            float finalBlend = singleSideReload ? hi : (blend + (hi - blend) * bOut);
            Quaternionf rf = new Quaternionf().slerp(swing, finalBlend).mul(rotOrig).normalize();
            candidate = new Matrix4f().translationRotate(wrist, rf).translate(tx, ty, tz);
        }
        return candidate;
    }

    private static boolean anyCapCornerVisible(Matrix4f pose, float[] armOffset, float tanX, float tanY) {
        Vector3f p = new Vector3f();
        float ox = armOffset != null && armOffset.length >= 3 ? -armOffset[0] : 0f;
        float oz = armOffset != null && armOffset.length >= 3 ? -armOffset[2] : 0f;
        for (int i = 0; i < 4; i++) {
            float cx = ox + ((i & 1) == 0 ? 0.14f : -0.14f);
            float cz = oz + ((i & 2) == 0 ? 0.14f : -0.14f);
            pose.transformPosition(cx, 0f, cz, p);
            if (p.z < -0.05f
                    && Math.abs(p.x / (-p.z * tanX)) <= 1.02f
                    && Math.abs(p.y / (-p.z * tanY)) <= 1.02f) {
                return true;
            }
        }
        return false;
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (edge1 <= edge0) return x >= edge1 ? 1f : 0f;
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    private static void drawPose(Matrix4f transform, HumanoidArm side, int light, boolean captureHandDepth) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        PoseStack hand = new PoseStack();
        hand.last().pose().set(transform);
        transform.normal(hand.last().normal());
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        MultiBufferSource targetSource = (captureHandDepth && RENDER_ARM_5 != null)
                ? NativeLatePass.beginHandDepthTee(buffers)
                : buffers;
        try {
            if (RENDER_ARM_5 != null) {
                try {
                    RENDER_ARM_5.invokeExact(mc.player, side, hand, light, targetSource);
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new RuntimeException(t);
                }
            } else {
                RenderHelper.renderFirstPersonArm(mc.player, side, hand, light);
            }
        } finally {
            if (targetSource != buffers) {
                NativeLatePass.endHandDepthTee();
            }
        }
        buffers.endBatch();
    }
}
