package com.example.taczmeshloader.client;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.util.TmlDebug;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Locale;

/**
 * Pre-populates {@link CreativeModeTabs} shortly after client tag sync when entering
 * a Creative-mode world, avoiding the first-press 'E' inventory stutter.
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = TacZMeshLoaderMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class CreativeTabWarmup {

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static int delayTicks = -1;
    private static int retriesLeft = 0;

    private CreativeTabWarmup() {}

    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        if (event.getUpdateCause() == TagsUpdatedEvent.UpdateCause.CLIENT_PACKET_RECEIVED) {
            delayTicks = 2;
            retriesLeft = 40;
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        delayTicks = -1;
        retriesLeft = 0;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || delayTicks < 0) return;
        if (delayTicks > 0) {
            delayTicks--;
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null
                || mc.player.connection == null || mc.gameMode == null) {
            if (--retriesLeft <= 0) {
                delayTicks = -1;
            }
            return;
        }
        delayTicks = -1;
        retriesLeft = 0;
        if (!mc.gameMode.hasInfiniteItems()) {
            return;
        }
        try {
            long start = System.nanoTime();
            boolean opTab = mc.player.canUseGameMasterBlocks() && mc.options.operatorItemsTab().get();
            boolean rebuilt = CreativeModeTabs.tryRebuildTabContents(
                    mc.player.connection.enabledFeatures(),
                    opTab,
                    mc.player.level().registryAccess()
            );
            if (TmlDebug.ENABLED && rebuilt) {
                LOG.info("[CreativeWarmup] Pre-rebuilt creative tabs in {} ms",
                        String.format(Locale.ROOT, "%.1f", (System.nanoTime() - start) / 1e6));
            }
        } catch (Throwable ignored) {
        }
    }
}
