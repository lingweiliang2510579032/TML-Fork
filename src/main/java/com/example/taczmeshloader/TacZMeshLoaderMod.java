package com.example.taczmeshloader;

import com.mojang.logging.LogUtils;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

@Mod(TacZMeshLoaderMod.MOD_ID)
public class TacZMeshLoaderMod {

    public static final String MOD_ID = "taczmeshloader";
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 运行时兼容的 TaCZ 版本范围说明。 */
    public static final String TACZ_COMPAT_RANGE = "1.1.7 ~ 1.2.x";

    public TacZMeshLoaderMod() {
        com.example.taczmeshloader.util.TmlUpstreamConflictDetector.checkAndFailOnConstruct();

        LOGGER.info("[TacZMeshLoader] Initialized.");
        String selfVer = com.example.taczmeshloader.util.TmlUpstreamConflictDetector.getSelfVersionSafe("unknown");
        LOGGER.info("[TML-Fork] 版本 {} 启动：本分支基于原版 TacZ Mesh Loader 二次开发并保留原版基础加载功能；与原版不可同时安装，请按需二选一使用。",
                selfVer);

        // TaCZ 版本自检：接受 1.1.7 / 1.1.8* / 1.2.*（含 1.2.0-hotfix），仅在缺失或不在已知兼容范围时提示。
        try {
            net.minecraftforge.fml.ModContainer tc =
                    net.minecraftforge.fml.ModList.get().getModContainerById("tacz").orElse(null);
            String tv = (tc == null) ? "<未安装>" : tc.getModInfo().getVersion().toString();
            LOGGER.info("[TacZMeshLoader] TaCZ 版本 = {}（兼容范围 {}）", tv, TACZ_COMPAT_RANGE);
            boolean supported = tc != null && (tv.startsWith("1.1.7") || tv.startsWith("1.1.8") || tv.startsWith("1.2."));
            if (!supported) {
                LOGGER.warn("[TacZMeshLoader] TaCZ 版本 {} 不在已知兼容范围 {} 内，部分特性可能无法按预期工作",
                        tv, TACZ_COMPAT_RANGE);
            }
        } catch (Throwable th) {
            LOGGER.warn("[TacZMeshLoader] TaCZ 版本自检失败: {}", th.toString());
        }

        // 网络通道（皮肤选择 C2S；两端都要注册）
        com.example.taczmeshloader.network.GunSkinNetwork.register();

        // 自带物品与创造分类（皮肤卡；内容从枪包数据现算，零品牌硬编码）
        // 客户端配置（生成 config/taczmeshloader-client.toml）：目前用于星流叠加层开关
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(
                net.minecraftforge.fml.config.ModConfig.Type.CLIENT,
                com.example.taczmeshloader.config.TmlClientConfig.SPEC);
        // 通用配置（生成 config/taczmeshloader-common.toml）：目前用于终结特效击杀触发间隔等玩法开关
        net.minecraftforge.fml.ModLoadingContext.get().registerConfig(
                net.minecraftforge.fml.config.ModConfig.Type.COMMON,
                com.example.taczmeshloader.config.TmlCommonConfig.SPEC);

        com.example.taczmeshloader.item.ModItems.ITEMS.register(FMLJavaModLoadingContext.get().getModEventBus());
        com.example.taczmeshloader.item.ModItems.TABS.register(FMLJavaModLoadingContext.get().getModEventBus());

        MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.bow.ChargeArrowZoneManager.class);
        MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.bow.ChargeWeaponServer.class);
        MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.gunext.GunExtServer.class);
        if (net.minecraftforge.fml.ModList.get().isLoaded("lrtactical")) {
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.LrMeleeSkillServer.class);
        }

        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> ClientInit::register);
    }

    private static final class ClientInit {
        private static void register() {
            FMLJavaModLoadingContext.get().getModEventBus()
                    .addListener(com.example.taczmeshloader.tacz.TaczMeshyIntegration::onClientSetup);
            LOGGER.info("[TacZMeshLoader] Registered TacZ client setup listener.");

            // Frame-level translucent batch flush so multiple dropped weapons flush once per frame.
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.render.MeshyBatchFlushHandler.class);
            LOGGER.info("[TacZMeshLoader] Registered batch flush handler.");

            // Invalidate cached VBOs when shader packs toggle to keep shadow normals consistent.
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.render.ShaderStateTracker.class);
            LOGGER.info("[TacZMeshLoader] Registered shader state tracker.");

            com.example.taczmeshloader.killfx.KillFxModule.initClient();
            com.example.taczmeshloader.killicon.KillIconModule.initClient();
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.bow.client.ChargeWeaponClient.class);
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.gunext.client.GunExtClient.class);
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.gunext.client.GunExtWorldVfxRenderer.class);
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.client.FirstPersonFovClient.class);
            MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.client.audio.FirstPersonWeaponAudioTracker.class);
            if (net.minecraftforge.fml.ModList.get().isLoaded("lrtactical")) {
                MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.LrMeleeModeSwitchClient.class);
                MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.LrMeleeSkillClient.class);
                MinecraftForge.EVENT_BUS.register(com.example.taczmeshloader.lrtactical.MeleeSkillVfxRenderer.class);
                FMLJavaModLoadingContext.get().getModEventBus()
                        .addListener(com.example.taczmeshloader.lrtactical.LrMeleeSkillHudOverlay::onRegisterGuiOverlays);
                FMLJavaModLoadingContext.get().getModEventBus()
                        .addListener(com.example.taczmeshloader.lrtactical.LrMeleeRushKey::onRegisterKeyMappings);
            }
            FMLJavaModLoadingContext.get().getModEventBus()
                    .addListener(com.example.taczmeshloader.bow.client.ChargeWeaponHudOverlay::onRegisterGuiOverlays);
            FMLJavaModLoadingContext.get().getModEventBus()
                    .addListener(com.example.taczmeshloader.gunext.client.GunExtHudOverlay::onRegisterGuiOverlays);
            FMLJavaModLoadingContext.get().getModEventBus()
                    .addListener(com.example.taczmeshloader.gunext.client.GunExtPvePvpKey::onRegisterKeyMappings);

            net.minecraftforge.fml.ModLoadingContext.get().registerExtensionPoint(
                    net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new net.minecraftforge.client.ConfigScreenHandler.ConfigScreenFactory(
                            (mc, parent) -> new com.example.taczmeshloader.config.TmlConfigScreen(parent)));
            LOGGER.info("[TacZMeshLoader] Registered Forge mod config screen.");
        }
    }
}
