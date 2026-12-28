package com.example.taczmeshloader.nzmrender;

import com.tacz.guns.api.client.other.IThirdPersonAnimation;
import com.tacz.guns.api.client.other.ThirdPersonManager;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Opt-in paired shooting hands; uses TaCZ's existing hold/aim pitch and yaw magnitude. */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class NativeDualHandAnimation implements IThirdPersonAnimation {
    public static final String ID = "tml_dual_wield";

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> ThirdPersonManager.register(ID, new NativeDualHandAnimation()));
    }

    @Override
    public void animateGunHold(LivingEntity entity, ModelPart rightArm, ModelPart leftArm,
                               ModelPart body, ModelPart head) {
        poseParallelDualWield(rightArm, leftArm, head, -1.38F, 0.04F, 0.04F);
    }

    @Override
    public void animateGunAim(LivingEntity entity, ModelPart rightArm, ModelPart leftArm,
                              ModelPart body, ModelPart head, float aimProgress) {
        poseParallelDualWield(rightArm, leftArm, head, -1.48F, 0.05F, 0.03F);
    }

    private static void poseParallelDualWield(ModelPart rightArm, ModelPart leftArm, ModelPart head,
                                              float xOffset, float yInward, float zOutward) {
        rightArm.xRot = head.xRot + xOffset;
        leftArm.xRot = head.xRot + xOffset;
        rightArm.yRot = head.yRot - yInward;
        leftArm.yRot = head.yRot + yInward;
        rightArm.zRot = zOutward;
        leftArm.zRot = -zOutward;
    }
}
