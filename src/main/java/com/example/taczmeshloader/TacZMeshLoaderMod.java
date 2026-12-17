package com.example.taczmeshloader;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmRefitScreenHook;
import com.example.taczmeshloader.charm.ManageGunCharmPayload;
import com.example.taczmeshloader.charm.UpdateGunCharmTransformPayload;
import com.example.taczmeshloader.charm.WeaponCharmItem;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.render.MeshyBatchFlushHandler;
import com.example.taczmeshloader.render.ShaderStateTracker;
import com.example.taczmeshloader.tacz.TaczMeshyIntegration;
import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import org.slf4j.Logger;

@Mod(TacZMeshLoaderMod.MOD_ID)
public class TacZMeshLoaderMod {

    public static final String MOD_ID = "taczmeshloader";
    private static final Logger LOGGER = LogUtils.getLogger();

    public TacZMeshLoaderMod(IEventBus modEventBus, ModContainer container) {
        LOGGER.info("[TML-Fork] Initialized (MC 1.21.1 NeoForge).");

        ModItems.ITEMS.register(modEventBus);
        ModItems.TABS.register(modEventBus);
        modEventBus.addListener(this::registerPayloads);
        NeoForge.EVENT_BUS.addListener(CharmCatalog::onAddReloadListeners);

        if (FMLLoader.getDist() == Dist.CLIENT) {
            modEventBus.addListener(TaczMeshyIntegration::onClientSetup);
            modEventBus.addListener(CharmCatalog::onRegisterClientReloadListeners);
            modEventBus.addListener(WeaponCharmItem.ClientRender::registerClientExtensions);
            LOGGER.info("[TML-Fork] Registered TacZ client setup, charm catalog & item renderer.");

            NeoForge.EVENT_BUS.register(MeshyBatchFlushHandler.class);
            NeoForge.EVENT_BUS.register(ShaderStateTracker.class);
            NeoForge.EVENT_BUS.addListener(WeaponCharmItem.ClientRender::onClientTick);
            NeoForge.EVENT_BUS.addListener(CharmRefitScreenHook::onScreenInit);
            NeoForge.EVENT_BUS.addListener(CharmRefitScreenHook::onScreenRender);
            LOGGER.info("[TML-Fork] Registered charm refit UI hook, batch flush handler & shader state tracker.");
        }
    }

    private void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(
                ManageGunCharmPayload.TYPE,
                ManageGunCharmPayload.STREAM_CODEC,
                ManageGunCharmPayload::handle
        );
        registrar.playToServer(
                UpdateGunCharmTransformPayload.TYPE,
                UpdateGunCharmTransformPayload.STREAM_CODEC,
                UpdateGunCharmTransformPayload::handle
        );
    }
}
