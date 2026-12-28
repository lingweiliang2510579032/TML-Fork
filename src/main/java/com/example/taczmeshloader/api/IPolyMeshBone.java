package com.example.taczmeshloader.api;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import org.joml.Quaternionf;

import javax.annotation.Nullable;
import java.util.List;

/**
 * MeshyLoader のボーン抽象インターフェース。
 *
 * BedrockPart を直接ラップするため、外部から意識する必要はない。
 */
public interface IPolyMeshBone {

    String getName();

    float getPivotX();
    float getPivotY();
    float getPivotZ();

    float getRotX();
    float getRotY();
    float getRotZ();

    default float getScaleX() { return 1f; }
    default float getScaleY() { return 1f; }
    default float getScaleZ() { return 1f; }

    default float getOffsetX() { return 0f; }
    default float getOffsetY() { return 0f; }
    default float getOffsetZ() { return 0f; }

    @Nullable
    default Quaternionf getAdditionalQuaternion() { return null; }

    boolean isVisible();

    /** illuminated サフィックス付きボーンはフルブライト描画される */
    default boolean isIlluminated() { return false; }

    List<? extends IPolyMeshBone> getChildren();

    /**
     * このボーンのトランスフォームを PoseStack に適用する。
     * SBW の BedrockBone.translateAndRotateAndScale() を委譲するためにオーバーライドすること。
     */
    default void applyTransform(PoseStack poseStack) {
        poseStack.translate(getOffsetX() + getPivotX() / 16.0, getOffsetY() + getPivotY() / 16.0, getOffsetZ() + getPivotZ() / 16.0);
        if (getRotZ() != 0f) poseStack.mulPose(Axis.ZP.rotation(getRotZ()));
        if (getRotY() != 0f) poseStack.mulPose(Axis.YP.rotation(getRotY()));
        if (getRotX() != 0f) poseStack.mulPose(Axis.XP.rotation(getRotX()));
        Quaternionf addQ = getAdditionalQuaternion();
        if (addQ != null) poseStack.mulPose(addQ);
        float sx = getScaleX(), sy = getScaleY(), sz = getScaleZ();
        if (sx != 1f || sy != 1f || sz != 1f) poseStack.scale(sx, sy, sz);
    }

    /** Zero-allocation version using caller-owned scratch quaternion when supported. */
    default void applyTransformZeroAlloc(PoseStack poseStack, Quaternionf scratchQuat) {
        poseStack.translate(getOffsetX() + getPivotX() / 16.0, getOffsetY() + getPivotY() / 16.0, getOffsetZ() + getPivotZ() / 16.0);
        if (getRotZ() != 0f) poseStack.mulPose(scratchQuat.rotationZ(getRotZ()));
        if (getRotY() != 0f) poseStack.mulPose(scratchQuat.rotationY(getRotY()));
        if (getRotX() != 0f) poseStack.mulPose(scratchQuat.rotationX(getRotX()));
        Quaternionf addQ = getAdditionalQuaternion();
        if (addQ != null) poseStack.mulPose(addQ);
        float sx = getScaleX(), sy = getScaleY(), sz = getScaleZ();
        if (sx != 1f || sy != 1f || sz != 1f) poseStack.scale(sx, sy, sz);
    }
}
