package com.example.taczmeshloader.nzmrender;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderPlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The player renderer owns this scope; stack NBT and cached animation state cannot invent a holder. */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class NativeRenderHolder {
    private static RenderPlayerEvent.Pre active;

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforePlayer(RenderPlayerEvent.Pre event) {
        active = event;
    }

    @SubscribeEvent(receiveCanceled = true)
    public static void afterPlayer(RenderPlayerEvent.Post event) {
        // Nested renders fail closed instead of restoring a stale outer owner.
        active = null;
    }

    @SubscribeEvent
    public static void afterLevel(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            active = null;
        }
    }

    static Player current(PoseStack stack, ItemDisplayContext context) {
        if (context.firstPerson()) return Minecraft.getInstance().player;
        if (context != ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                && context != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND) return null;
        // A later handler at the same priority may cancel Pre after our subscriber ran.
        return active != null && !active.isCanceled() && active.getPoseStack() == stack ? active.getEntity() : null;
    }

    static net.minecraft.client.model.ArmedModel hands(PoseStack stack, ItemDisplayContext context) {
        return !context.firstPerson() && current(stack, context) != null ? active.getRenderer().getModel() : null;
    }

    private NativeRenderHolder() {}
}
