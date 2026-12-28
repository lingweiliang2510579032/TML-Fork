package com.example.taczmeshloader.tacz;

import com.tacz.guns.api.client.other.GunModelTypeManager;
import com.example.taczmeshloader.rig.RigGunModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/**
 * TacZ と MeshyLoader の統合ヘルパー。
 *
 * <h3>MOD 開発者（MeshyLoader を組み込む側）がやること</h3>
 * FMLClientSetupEvent のリスナーに以下を追加するだけ:
 * <pre>{@code
 * modEventBus.addListener(TaczMeshyIntegration::onClientSetup);
 * }</pre>
 *
 * <h3>アドオン制作者がやること（Java 不要）</h3>
 * display JSON の "model_type" を "mesh" にするだけ。
 * モデルファイル自体は通常の TacZ gunpack と同じ場所・同じ形式でよい。
 *
 * <pre>{@code
 * // guns/display/mygun_display.json
 * {
 *   "model_type": "meshy",         // ← ここだけ変える
 *   "model": "mypack:models/gun/mygun_geo.json",
 *   "texture": "mypack:textures/gun/uv/mygun.png",
 *   "animation": "mypack:animations/mygun.animation.json"
 * }
 * }</pre>
 *
 * <h3>poly_mesh の読み込みタイミング</h3>
 * GunDisplayInstance がモデルをロードした直後に {@link TaczPolyMeshGunModel#loadPolyMesh(ResourceLocation)}
 * が呼ばれる必要がある。
 *
 * 現在の実装では GunDisplayInstance のモデルロードフローに直接フックできないため、
 * 初回レンダリング時（getGunModel() が null でなくなった後）に遅延初期化する方式を取る。
 * これは GunItemRendererWrapper を Mixin または継承でオーバーライドすることで実現できる。
 *
 * シンプルな代替案として、TacZ 側のコードが公開 API であれば
 * GunModelTypeManager のコンストラクタ BiFunction に ResourceLocation を渡す方法を使う。
 * 現状の TacZ API は (BedrockModelPOJO, BedrockVersion) -> BedrockGunModel のため、
 * ResourceLocation を取得するにはイベント or Mixin が必要。
 *
 * @see TaczPolyMeshGunModel
 */
@OnlyIn(Dist.CLIENT)
public class TaczMeshyIntegration {

    /**
     * FMLClientSetupEvent のリスナーとして登録する。
     */
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(TaczPolyMeshGunModel::register);
        event.enqueueWork(RigGunModel::register);
        event.enqueueWork(com.example.taczmeshloader.nzmrender.NativeGunModel::register);
        // MeshyLoader 独自の Accelerated Rendering 対応の初期化。
        // TacZ 本体の ARCompat::init と同じタイミング（FMLClientSetupEvent）で呼ぶ。
        event.enqueueWork(com.example.taczmeshloader.compat.ar.ARCompat::init);
        // ModernFix 互換（mixin.perf.clear_mixin_classinfo 対策）
        event.enqueueWork(TaczMeshyIntegration::preloadLateMixinTargets);
        event.enqueueWork(TaczMeshyIntegration::logRenderCompatEnvironment);
    }

    private static void preloadLateMixinTargets() {
        final String[] targets = {
                "com.tacz.guns.client.model.BedrockAttachmentModel",
                "com.tacz.guns.client.model.BedrockGunModel",
                "com.tacz.guns.client.resource.GunDisplayInstance",
                "com.tacz.guns.client.resource.index.ClientAttachmentIndex",
        };
        for (String name : targets) {
            try {
                Class.forName(name, true, TaczMeshyIntegration.class.getClassLoader());
                if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    org.apache.logging.log4j.LogManager.getLogger("MeshyLoader")
                            .info("[TacZMeshLoader] Preloaded mixin target: {}", name);
                }
            } catch (Throwable t) {
                org.apache.logging.log4j.LogManager.getLogger("MeshyLoader")
                        .warn("[TacZMeshLoader] Failed to preload mixin target: {}", name, t);
            }
        }
    }

    private static void logRenderCompatEnvironment() {
        try {
            var mods = net.minecraftforge.fml.ModList.get();
            if (mods == null) return;
            final String[] watch = {
                    "oculus", "embeddium", "immediatelyfast", "acceleratedrendering",
                    "modernfix", "entity_texture_features", "geckolib", "lrtactical", "tacz_optimization"
            };
            StringBuilder present = new StringBuilder();
            for (String id : watch) {
                if (mods.isLoaded(id)) {
                    if (present.length() > 0) present.append(", ");
                    present.append(id);
                }
            }
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").info(
                    "[TML Compat] Client render environment detected: [{}]",
                    present.length() == 0 ? "vanilla" : present.toString());
        } catch (Throwable ignored) {
        }
    }
}
