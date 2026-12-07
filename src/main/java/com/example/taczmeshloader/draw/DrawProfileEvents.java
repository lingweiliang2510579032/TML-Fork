package com.example.taczmeshloader.draw;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraft.server.level.ServerPlayer;
@Mod.EventBusSubscriber(modid="taczmeshloader")
public final class DrawProfileEvents {
 @SubscribeEvent public static void reload(AddReloadListenerEvent e){e.addListener(new DrawProfileRegistry());}
 @SubscribeEvent public static void sync(OnDatapackSyncEvent e){if(e.getPlayer()!=null)DrawProfileNetwork.sync(e.getPlayer());else e.getPlayerList().getPlayers().forEach(DrawProfileNetwork::sync);}
 @SubscribeEvent public static void startTracking(PlayerEvent.StartTracking e){if(e.getEntity() instanceof ServerPlayer watcher&&e.getTarget() instanceof ServerPlayer target)DrawProfileServer.startTracking(watcher,target);}
 @SubscribeEvent public static void stopTracking(PlayerEvent.StopTracking e){if(e.getEntity() instanceof ServerPlayer watcher&&e.getTarget() instanceof ServerPlayer target)DrawProfileServer.stopTracking(watcher,target);}
 @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p)DrawProfileServer.logout(p);}
 @SubscribeEvent public static void tick(net.minecraftforge.event.TickEvent.ServerTickEvent e){if(e.phase==net.minecraftforge.event.TickEvent.Phase.END){net.minecraft.server.MinecraftServer s=net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();if(s!=null)DrawIdentitySync.tick(s);}}
 @SubscribeEvent public static void stop(ServerStoppedEvent e){DrawProfileServer.clearSelections();DrawProfileRegistry.clear();DrawIdentitySync.clear();DrawProfileServer.clearTracking();}
}
