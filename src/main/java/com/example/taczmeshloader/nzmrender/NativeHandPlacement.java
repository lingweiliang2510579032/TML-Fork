package com.example.taczmeshloader.nzmrender;

import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import net.minecraft.client.model.ArmedModel;
import net.minecraft.world.entity.HumanoidArm;
import org.joml.Matrix4f;

import java.util.List;

/** Moves whole weapon rigs to the currently posed player hands; source local bones stay untouched. */
final class NativeHandPlacement {
    private final PoseStack scratch = new PoseStack();
    private final Matrix4f leftHand = new Matrix4f(), rightHand = new Matrix4f();
    private final Matrix4f host = new Matrix4f(), inverseCurrent = new Matrix4f();
    private final Matrix4f inverseSource = new Matrix4f();
    private final Matrix4f left = new Matrix4f(), right = new Matrix4f();

    boolean place(ArmedModel model, HumanoidArm current, List<BedrockPart> hostPath,
                  NativePresentation p, NativeSkeletalMesh carrier, NativePresentation.HandCalibration calibration) {
        var hands = p.thirdPersonHands;
        if (model == null || hands == null || calibration == null
                || hostPath == null || hostPath.isEmpty()) return false;
        itemHand(model, HumanoidArm.LEFT, leftHand);
        itemHand(model, HumanoidArm.RIGHT, rightHand);
        hostTransform(hostPath, hands.hostScale(), host);
        inverseCurrent.set(current == HumanoidArm.LEFT ? leftHand : rightHand).mul(host).invert();
        placeSide(leftHand, calibration.left(), carrier.boneWorld(hands.leftBone()),
                carrier.boneWorld(p.leftSocket), left);
        placeSide(rightHand, calibration.right(), carrier.boneWorld(hands.rightBone()),
                carrier.boneWorld(p.rightSocket), right);
        return true;
    }

    private final NativePairedHandTransform itemFrames = new NativePairedHandTransform();
    boolean placeItemFrames(PoseStack stack, Matrix4f[] targets, NativePresentation p,
                            NativeSkeletalMesh carrier, NativePresentation.HandCalibration calibration) {
        var hands = p.thirdPersonHands;
        if (targets == null || targets.length != 2 || hands == null || calibration == null) return false;
        if (!itemFrames.place(stack.last().pose(), targets[0], targets[1], calibration.left(), calibration.right(),
                carrier.boneWorld(hands.leftBone()), carrier.boneWorld(hands.rightBone()),
                carrier.boneWorld(p.leftSocket), carrier.boneWorld(p.rightSocket))) return false;
        left.set(itemFrames.left()); right.set(itemFrames.right()); return true;
    }
    Matrix4f left() { return left; }
    Matrix4f right() { return right; }

    private void placeSide(Matrix4f target, Matrix4f calibration, Matrix4f sourceHand,
                           Matrix4f attachment, Matrix4f out) {
        // Per-side true barrel/sight calibration removes source wrist roll before native relative motion.
        inverseSource.set(sourceHand).invert();
        out.set(inverseCurrent).mul(target).mul(calibration).mul(inverseSource).mul(attachment);
    }

    void itemHand(ArmedModel model, HumanoidArm side, Matrix4f out) {
        scratch.last().pose().identity();
        scratch.last().normal().identity();
        model.translateToHand(side, scratch);
        out.set(scratch.last().pose()).rotateX(-(float) Math.PI / 2).rotateY((float) Math.PI)
                .translate(side == HumanoidArm.LEFT ? -1f / 16 : 1f / 16, .125f, -.625f);
    }

    /** Actual modern_kinetic_gun builtin/entity item offset plus TaCZ's third-person wrapper. */
    static void hostTransform(List<BedrockPart> path, float scale, Matrix4f out) {
        out.identity().translate(0, 1.5f, 0).scale(-1, -1, 1).translate(0, 1.5f, 0);
        for (int i = path.size() - 1; i >= 0; i--) {
            BedrockPart part = path.get(i);
            out.rotateX(-part.xRot).rotateY(-part.yRot).rotateZ(-part.zRot);
            out.translate(-part.x * scale / 16,
                    (part.getParent() == null ? 1.5f - part.y / 16 : -part.y / 16) * scale,
                    -part.z * scale / 16);
        }
        out.translate(0, -1.5f, 0).translate(0, 1.5f, 0).scale(scale).translate(0, -1.5f, 0);
    }
/*107:SHADOW_ADAPTER:Place:BEGIN*/
    boolean place(ArmedModel model, HumanoidArm current, List<BedrockPart> hostPath,
                  NativePresentation p, NativeShadowPose carrier, NativePresentation.HandCalibration calibration) {
        var hands = p.thirdPersonHands;
        if (model == null || hands == null || calibration == null
                || hostPath == null || hostPath.isEmpty()) return false;
        itemHand(model, HumanoidArm.LEFT, leftHand);
        itemHand(model, HumanoidArm.RIGHT, rightHand);
        hostTransform(hostPath, hands.hostScale(), host);
        inverseCurrent.set(current == HumanoidArm.LEFT ? leftHand : rightHand).mul(host).invert();
        placeSide(leftHand, calibration.left(), carrier.boneWorld(hands.leftBone()),
                carrier.boneWorld(p.leftSocket), left);
        placeSide(rightHand, calibration.right(), carrier.boneWorld(hands.rightBone()),
                carrier.boneWorld(p.rightSocket), right);
        return true;
    }
/*107:SHADOW_ADAPTER:Place:END*//*107:SHADOW_ADAPTER:ItemFrames:BEGIN*/
    boolean placeItemFrames(PoseStack stack, Matrix4f[] targets, NativePresentation p,
                            NativeShadowPose carrier, NativePresentation.HandCalibration calibration) {
        var hands = p.thirdPersonHands;
        if (targets == null || targets.length != 2 || hands == null || calibration == null) return false;
        if (!itemFrames.place(stack.last().pose(), targets[0], targets[1], calibration.left(), calibration.right(),
                carrier.boneWorld(hands.leftBone()), carrier.boneWorld(hands.rightBone()),
                carrier.boneWorld(p.leftSocket), carrier.boneWorld(p.rightSocket))) return false;
        left.set(itemFrames.left()); right.set(itemFrames.right()); return true;
    }
/*107:SHADOW_ADAPTER:ItemFrames:END*/}
