package com.example.taczmeshloader.killfx;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Integration module for the data-driven KillFX subsystem.
 * Wire {@link #registerPackets(SimpleChannel, int)} in network setup and {@link #initClient()} in client setup.
 */
public final class KillFxModule {

    private static final AtomicBoolean PACKET_REGISTERED = new AtomicBoolean(false);
    private static final AtomicBoolean COMMON_INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean CLIENT_INITIALIZED = new AtomicBoolean(false);

    private static volatile SimpleChannel registeredChannel;

    private KillFxModule() {}

    /** Registers KillFX S2C packet on the shared mod channel and ensures common listeners are active. */
    public static void registerPackets(SimpleChannel channel, int id) {
        if (channel != null && PACKET_REGISTERED.compareAndSet(false, true)) {
            registeredChannel = channel;
            channel.registerMessage(
                    id,
                    TriggerKillFxS2CPacket.class,
                    TriggerKillFxS2CPacket::encode,
                    TriggerKillFxS2CPacket::decode,
                    TriggerKillFxS2CPacket::handle,
                    Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        }
        initCommon();
    }

    /** Registers server/common Forge listeners and loads gunpack KillFX metadata. */
    public static void initCommon() {
        if (!COMMON_INITIALIZED.compareAndSet(false, true)) return;
        MinecraftForge.EVENT_BUS.register(KillFxServerHandler.INSTANCE);
        MinecraftForge.EVENT_BUS.register(CommonEvents.INSTANCE);
        KillFxRegistry.reloadFromGunpacks();
    }

    /** Registers client reload listeners, dedicated shaders, HUD overlay, and world renderer. */
    public static void initClient() {
        initCommon();
        if (!CLIENT_INITIALIZED.compareAndSet(false, true)) return;
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientRegistrar::init);
    }

    public static void sendToPlayer(ServerPlayer player, TriggerKillFxS2CPacket packet) {
        SimpleChannel ch = registeredChannel;
        if (ch != null && player != null && packet != null) {
            ch.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    private static final class CommonEvents {
        static final CommonEvents INSTANCE = new CommonEvents();

        @SubscribeEvent
        public void onAddReloadListeners(AddReloadListenerEvent event) {
            event.addListener((ResourceManagerReloadListener) KillFxRegistry::reloadServerDatapack);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientRegistrar {
        static void init() {
            KillFxRegistry.setClientReloadHook(() -> {
                KillFxWorldRenderer.clearAssetCaches();
                KillFxCardItem.clearClientIconCache();
                KillFxWorldRenderer.INSTANCE.scheduleBackgroundPrewarm();
            });

            IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
            modBus.addListener((RegisterClientReloadListenersEvent event) ->
                    event.registerReloadListener(KillFxRegistry.createClientReloadListener()));
            modBus.addListener((RegisterGuiOverlaysEvent event) ->
                    KillFxHudOverlay.onRegisterGuiOverlays(event));
            modBus.addListener((RegisterShadersEvent event) ->
                    KillFxWorldRenderer.onRegisterShaders(event));

            MinecraftForge.EVENT_BUS.register(KillFxWorldRenderer.INSTANCE);
            MinecraftForge.EVENT_BUS.register(ClientForgeEvents.INSTANCE);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientForgeEvents {
        static final ClientForgeEvents INSTANCE = new ClientForgeEvents();

        @SubscribeEvent
        public void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            KillFxHudOverlay.clear();
        }
    }
}
