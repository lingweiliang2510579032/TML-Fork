package com.example.taczmeshloader;

import com.example.taczmeshloader.bow.ChargeArrowZoneManager;
import com.example.taczmeshloader.bow.ChargeWeaponNetwork;
import com.example.taczmeshloader.bow.ChargeWeaponServer;
import com.example.taczmeshloader.bow.client.ChargeWeaponClient;
import com.example.taczmeshloader.bow.client.ChargeWeaponHudOverlay;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmRefitScreenHook;
import com.example.taczmeshloader.charm.ManageGunCharmPayload;
import com.example.taczmeshloader.charm.UpdateGunCharmTransformPayload;
import com.example.taczmeshloader.charm.WeaponCharmItem;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.MeleeSkinScreen;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.killfx.KillFxCardItem;
import com.example.taczmeshloader.killfx.KillFxHudOverlay;
import com.example.taczmeshloader.killfx.KillFxRegistry;
import com.example.taczmeshloader.killfx.KillFxServerHandler;
import com.example.taczmeshloader.killfx.KillFxWorldRenderer;
import com.example.taczmeshloader.killfx.ManageWeaponKillFxPayload;
import com.example.taczmeshloader.killfx.TriggerKillFxPayload;
import com.example.taczmeshloader.killicon.KillIconCardItem;
import com.example.taczmeshloader.killicon.KillIconHudOverlay;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import com.example.taczmeshloader.killicon.KillIconServerHandler;
import com.example.taczmeshloader.killicon.ManageWeaponKillIconPayload;
import com.example.taczmeshloader.killicon.TriggerKillIconPayload;
import com.example.taczmeshloader.network.SecondaryFirePayload;
import com.example.taczmeshloader.network.SetGunSkinPayload;
import com.example.taczmeshloader.scorpion.ScorpionNetwork;
import com.example.taczmeshloader.render.FxPresetRegistry;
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
        NeoForge.EVENT_BUS.addListener(KillIconRegistry::onAddReloadListeners);
        NeoForge.EVENT_BUS.register(KillIconServerHandler.INSTANCE);
        NeoForge.EVENT_BUS.addListener(KillFxRegistry::onAddReloadListeners);
        NeoForge.EVENT_BUS.register(KillFxServerHandler.INSTANCE);
        KillFxRegistry.reloadFromGunpacks();
        NeoForge.EVENT_BUS.register(ChargeWeaponServer.class);
        NeoForge.EVENT_BUS.register(ChargeArrowZoneManager.class);
        NeoForge.EVENT_BUS.register(com.example.taczmeshloader.gunext.GunExtServer.class);
        if (net.neoforged.fml.ModList.get().isLoaded("lrtactical")) {
            NeoForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.LrMeleeSkillServer.class);
        }

        if (FMLLoader.getDist() == Dist.CLIENT) {
            modEventBus.addListener(TaczMeshyIntegration::onClientSetup);
            modEventBus.addListener(CharmCatalog::onRegisterClientReloadListeners);
            modEventBus.addListener(GunSkinCatalog::onRegisterClientReloadListeners);
            modEventBus.addListener(KillIconRegistry::onRegisterClientReloadListeners);
            modEventBus.addListener(KillFxRegistry::onRegisterClientReloadListeners);
            modEventBus.addListener(FxPresetRegistry::onRegisterClientReloadListeners);
            modEventBus.addListener(WeaponCharmItem.ClientRender::registerClientExtensions);
            modEventBus.addListener(SkinCardItem.ClientRender::registerClientExtensions);
            modEventBus.addListener(KillFxCardItem.ClientRender::registerClientExtensions);
            modEventBus.addListener(KillIconCardItem.ClientRender::registerClientExtensions);
            modEventBus.addListener(KillIconHudOverlay::onRegisterGuiLayers);
            modEventBus.addListener(KillFxHudOverlay::onRegisterGuiLayers);
            modEventBus.addListener(KillFxWorldRenderer::onRegisterShaders);
            modEventBus.addListener(ChargeWeaponHudOverlay::onRegisterGuiLayers);
            modEventBus.addListener(com.example.taczmeshloader.gunext.client.GunExtHudOverlay::onRegisterGuiLayers);
            modEventBus.addListener(com.example.taczmeshloader.gunext.client.GunExtPvePvpKey::onRegisterKeyMappings);
            if (net.neoforged.fml.ModList.get().isLoaded("lrtactical")) {
                modEventBus.addListener(com.example.taczmeshloader.lrtactical.LrMeleeSkillHudOverlay::onRegisterGuiLayers);
                modEventBus.addListener(com.example.taczmeshloader.lrtactical.LrMeleeRushKey::onRegisterKeyMappings);
            }
            LOGGER.info("[TML-Fork] Registered TacZ client setup, charm/skin/killicon catalogs, HUD layers & item renderers.");

            NeoForge.EVENT_BUS.register(MeshyBatchFlushHandler.class);
            NeoForge.EVENT_BUS.register(ShaderStateTracker.class);
            NeoForge.EVENT_BUS.addListener(WeaponCharmItem.ClientRender::onClientTick);
            NeoForge.EVENT_BUS.addListener(CharmRefitScreenHook::onScreenInit);
            NeoForge.EVENT_BUS.addListener(CharmRefitScreenHook::onScreenRender);
            NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, MeleeSkinScreen::onKey);
            NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.HIGH, com.example.taczmeshloader.client.FirstPersonFovClient::onComputeHandFov);
            NeoForge.EVENT_BUS.addListener(KillIconHudOverlay::onClientLogout);
            NeoForge.EVENT_BUS.addListener(KillFxHudOverlay::onClientLogout);
            NeoForge.EVENT_BUS.register(KillFxWorldRenderer.INSTANCE);
            NeoForge.EVENT_BUS.register(ChargeWeaponClient.class);
            NeoForge.EVENT_BUS.register(com.example.taczmeshloader.gunext.client.GunExtClient.class);
            NeoForge.EVENT_BUS.register(com.example.taczmeshloader.gunext.client.GunExtWorldVfxRenderer.class);
            NeoForge.EVENT_BUS.register(com.example.taczmeshloader.client.audio.FirstPersonWeaponAudioTracker.class);
            if (net.neoforged.fml.ModList.get().isLoaded("lrtactical")) {
                NeoForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.LrMeleeModeSwitchClient.class);
                NeoForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.LrMeleeSkillClient.class);
                NeoForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.MeleeSkillVfxRenderer.class);
            }
            container.registerExtensionPoint(
                    net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
                    (mc, parent) -> new com.example.taczmeshloader.config.TmlConfigScreen(parent));
            LOGGER.info("[TML-Fork] Registered unified refit UI hook, melee refit keybind, batch flush handler & shader state tracker.");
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
        registrar.playToServer(
                SetGunSkinPayload.TYPE,
                SetGunSkinPayload.STREAM_CODEC,
                SetGunSkinPayload::handle
        );
        registrar.playToServer(
                ManageWeaponKillIconPayload.TYPE,
                ManageWeaponKillIconPayload.STREAM_CODEC,
                ManageWeaponKillIconPayload::handle
        );
        registrar.playToClient(
                TriggerKillIconPayload.TYPE,
                TriggerKillIconPayload.STREAM_CODEC,
                TriggerKillIconPayload::handle
        );
        registrar.playToServer(
                ManageWeaponKillFxPayload.TYPE,
                ManageWeaponKillFxPayload.STREAM_CODEC,
                ManageWeaponKillFxPayload::handle
        );
        registrar.playToClient(
                TriggerKillFxPayload.TYPE,
                TriggerKillFxPayload.STREAM_CODEC,
                TriggerKillFxPayload::handle
        );
        registrar.playToServer(
                SecondaryFirePayload.TYPE,
                SecondaryFirePayload.STREAM_CODEC,
                SecondaryFirePayload::handle
        );
        ChargeWeaponNetwork.register(registrar);
        ScorpionNetwork.registerPayloads(registrar);
        com.example.taczmeshloader.gunext.GunExtNetwork.register(registrar);
        if (net.neoforged.fml.ModList.get().isLoaded("lrtactical")) {
            com.example.taczmeshloader.lrtactical.MeleeSkillNetwork.register(registrar);
            com.example.taczmeshloader.lrtactical.MeleeModeSwitchNetwork.register(registrar);
        }
    }
}
