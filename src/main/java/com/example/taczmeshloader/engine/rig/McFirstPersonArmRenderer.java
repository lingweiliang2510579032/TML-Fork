package com.example.taczmeshloader.engine.rig;

import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.compat.oculus.OculusCompat;
import com.tacz.guns.util.RenderHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Renders strictly the player's own Minecraft first-person arms (Steve / Alex slim / YSM skin)
 * via TaCZ's {@link RenderHelper#renderFirstPersonArm} entry point using IK-solved matrices from
 * {@link TwoBoneArmIkSolver}. External glove or arm meshes are never rendered here.
 */
@OnlyIn(Dist.CLIENT)
public final class McFirstPersonArmRenderer {
    private static final MethodHandle RENDER_ARM_5 = resolveRenderArm5();
    private final TwoBoneArmIkSolver solver = new TwoBoneArmIkSolver();
    private final TwoBoneArmIkSolver.SolvedArm solvedLeft = new TwoBoneArmIkSolver.SolvedArm();
    private final TwoBoneArmIkSolver.SolvedArm solvedRight = new TwoBoneArmIkSolver.SolvedArm();
    private final PoseStack scratchPose = new PoseStack();
    private final Vector3f poleScratch = new Vector3f();
    private final Matrix4f fkScratch = new Matrix4f();

    private static @Nullable MethodHandle resolveRenderArm5() {
        try {
            return MethodHandles.publicLookup().findStatic(
                    RenderHelper.class,
                    "renderFirstPersonArm",
                    MethodType.methodType(void.class, LocalPlayer.class, HumanoidArm.class,
                            PoseStack.class, int.class, MultiBufferSource.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Evaluates 2-bone IK from source view-space hand/forearm transforms and renders the player's
     * own MC arms directly. Skips cleanly in GUI previews and shadow passes.
     */
    public boolean renderArms(@Nullable Matrix4f leftHandView, @Nullable Matrix4f leftForeArmView,
                              @Nullable Matrix4f rightHandView, @Nullable Matrix4f rightForeArmView,
                              RigBoneProfile profile, int packedLight,
                              @Nullable MultiBufferSource buffers,
                              @Nullable TwoBoneArmIkSolver.SegmentedMcArmHook segmentedHook) {
        if (!profile.enabled || ScreenRenderTracker.isRenderingScreen() || OculusCompat.isRenderShadow()) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !mc.options.getCameraType().isFirstPerson()) {
            return false;
        }
        float aspect = (mc.getWindow() != null && mc.getWindow().getHeight() > 0)
                ? (float) mc.getWindow().getWidth() / mc.getWindow().getHeight() : 1.7778f;
        float fov = profile.viewModelFov > 0f ? profile.viewModelFov : 70f;
        boolean drewAny = false;

        if (leftHandView != null && profile.hasLeftArmBones()) {
            if (profile.isFkArmMode()) {
                drawFkPlayerArm(player, HumanoidArm.LEFT, leftHandView, profile, packedLight, buffers);
                drewAny = true;
            } else {
                Vector3f pole = leftForeArmView != null ? leftForeArmView.getTranslation(poleScratch) : null;
                if (solver.solveMcArmPose(leftHandView, pole, profile, true, aspect, fov, solvedLeft)) {
                    if (segmentedHook == null || !segmentedHook.renderSegmentedArm(solvedLeft.upperPose, solvedLeft.forePose, true, packedLight)) {
                        drawPlayerArm(player, HumanoidArm.LEFT, solvedLeft.forePose, packedLight, buffers);
                    }
                    drewAny = true;
                }
            }
        }
        if (rightHandView != null && profile.hasRightArmBones()) {
            if (profile.isFkArmMode()) {
                drawFkPlayerArm(player, HumanoidArm.RIGHT, rightHandView, profile, packedLight, buffers);
                drewAny = true;
            } else {
                Vector3f pole = rightForeArmView != null ? rightForeArmView.getTranslation(poleScratch) : null;
                if (solver.solveMcArmPose(rightHandView, pole, profile, false, aspect, fov, solvedRight)) {
                    if (segmentedHook == null || !segmentedHook.renderSegmentedArm(solvedRight.upperPose, solvedRight.forePose, false, packedLight)) {
                        drawPlayerArm(player, HumanoidArm.RIGHT, solvedRight.forePose, packedLight, buffers);
                    }
                    drewAny = true;
                }
            }
        }
        return drewAny;
    }

    /** Matches Bedrock/TaCZ hand-socket convention (180-deg Z flip) with optional uniform arm scale. */
    private void drawFkPlayerArm(LocalPlayer player, HumanoidArm side, Matrix4f handBoneWorld,
                                 RigBoneProfile profile, int packedLight,
                                 @Nullable MultiBufferSource overrideBuffers) {
        fkScratch.set(handBoneWorld).rotateZ((float) Math.PI);
        if (profile.armScale != 1.0f) {
            fkScratch.scale(profile.armScale);
        }
        drawPlayerArm(player, side, fkScratch, packedLight, overrideBuffers);
    }

    private void drawPlayerArm(LocalPlayer player, HumanoidArm side, Matrix4f pose,
                               int packedLight, @Nullable MultiBufferSource overrideBuffers) {
        scratchPose.last().pose().set(pose);
        pose.normal(scratchPose.last().normal());
        Minecraft mc = Minecraft.getInstance();
        MultiBufferSource target = overrideBuffers != null ? overrideBuffers : mc.renderBuffers().bufferSource();
        if (RENDER_ARM_5 != null) {
            try {
                RENDER_ARM_5.invokeExact(player, side, scratchPose, packedLight, target);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new RuntimeException(t);
            }
        } else {
            RenderHelper.renderFirstPersonArm(player, side, scratchPose, packedLight);
        }
        if (target instanceof MultiBufferSource.BufferSource bs) {
            if (!MeshyBuffers.endOculusBatch(bs)) {
                bs.endBatch();
            }
        }
    }
}
