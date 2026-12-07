package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.scorpion.ScorpionClock;
import com.example.taczmeshloader.scorpion.client.ScorpionClientView;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

/** This gun owns its tick and resource lifetime; no shared FX registration is changed. */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class ScorpionFxClientHooks {
    private ScorpionFxClientHooks() {}

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            long now=ScorpionClock.nowMillis();
            NzmScorpionFx.update(ScorpionClientView.current(),now);
            NzmScorpionFx.tickRemote(now);
        }
    }

    @Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Resources {
        private Resources() {}
        @SubscribeEvent public static void register(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener((ResourceManagerReloadListener) manager -> NzmScorpionFx.reloadResources());
        }
    }
}
