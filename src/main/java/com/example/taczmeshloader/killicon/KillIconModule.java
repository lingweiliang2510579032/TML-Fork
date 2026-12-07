package com.example.taczmeshloader.killicon;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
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
 * Integration module for the standalone data-driven Kill Icon ({@code tml/killicons}) subsystem.
 */
public final class KillIconModule {

    private static final AtomicBoolean PACKET_REGISTERED = new AtomicBoolean(false);
    private static final AtomicBoolean COMMON_INITIALIZED = new AtomicBoolean(false);
    private static final AtomicBoolean CLIENT_INITIALIZED = new AtomicBoolean(false);

    private static volatile SimpleChannel registeredChannel;

    private KillIconModule() {}

    public static void registerPackets(SimpleChannel channel, int id) {
        if (channel != null && PACKET_REGISTERED.compareAndSet(false, true)) {
            registeredChannel = channel;
            channel.registerMessage(
                    id,
                    TriggerKillIconS2CPacket.class,
                    TriggerKillIconS2CPacket::encode,
                    TriggerKillIconS2CPacket::decode,
                    TriggerKillIconS2CPacket::handle,
                    Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        }
        initCommon();
    }

    public static void initCommon() {
        if (!COMMON_INITIALIZED.compareAndSet(false, true)) return;
        MinecraftForge.EVENT_BUS.register(CommonEvents.INSTANCE);
        KillIconRegistry.reloadFromGunpacks();
    }

    public static void initClient() {
        initCommon();
        if (!CLIENT_INITIALIZED.compareAndSet(false, true)) return;
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientRegistrar::init);
    }

    public static void sendToPlayer(ServerPlayer player, TriggerKillIconS2CPacket packet) {
        SimpleChannel ch = registeredChannel;
        if (ch != null && player != null && packet != null) {
            ch.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    private static final class CommonEvents {
        static final CommonEvents INSTANCE = new CommonEvents();

        @SubscribeEvent
        public void onAddReloadListeners(AddReloadListenerEvent event) {
            event.addListener((ResourceManagerReloadListener) KillIconRegistry::reloadServerDatapack);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientRegistrar {
        static void init() {
            IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
            modBus.addListener((RegisterClientReloadListenersEvent event) ->
                    event.registerReloadListener(KillIconRegistry.createClientReloadListener()));
            modBus.addListener((RegisterGuiOverlaysEvent event) ->
                    KillIconHudOverlay.onRegisterGuiOverlays(event));

            MinecraftForge.EVENT_BUS.register(ClientForgeEvents.INSTANCE);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientForgeEvents {
        static final ClientForgeEvents INSTANCE = new ClientForgeEvents();

        @SubscribeEvent
        public void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            KillIconHudOverlay.clear();
        }
    }
}
