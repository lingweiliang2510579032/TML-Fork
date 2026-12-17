# 修改声明（MC 1.21.1 NeoForge 分支）

本分支是 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader)（`1.21.1` 分支）的独立修改维护版本（当前版本 **`1.0.0`**），原作者为 VellEagle。Minecraft `1.20.1` Forge 对应版本位于 [`main`](../../tree/main) 分支。

## 主要修改内容（截至 2026-12-17）

- **挂件与玩偶系统移植（适配 NeoForge 1.21.1 + 官方 TaCZ 1.2.0）**：
  - 新增 `TmlItemData`（`DataComponents.CUSTOM_DATA` 桥接）、`WeaponIdHelper`、`ModItems`（`weapon_charm` 物品与创造栏页签）、`CharmDefinition`、`CharmCatalog`、`CharmSocketConfig`、`CharmTransform`、`CharmLogic`、`CharmPresetStore`、`CharmUiStyle`。
  - 新增 NeoForge `CustomPacketPayload` 同步包 `ManageGunCharmPayload` 与 `UpdateGunCharmTransformPayload`。
  - 新增客户端界面与渲染：`WeaponCharmItem`（`RegisterClientExtensionsEvent` 自定义图标渲染与异步解码）、`GunCharmSlot`、`CharmRefitScreenHook`、`CharmPickerScreen`、`CharmEditorSession`、`CharmEditorScreen`、`CharmRenderer`（含 `IrisCompat` 与 `MeshyBuffers` 适配）及中英文语言文件。
  - 接线 `IPolyMeshBone`、`PolyMeshModel`（新增 `SocketPoseProvider`、`beginFrame()`、`computeBonePose` 与 `renderAllPolyMeshesConsumer`）、`TaczPolyMeshGunModel`（常规与 AR 路径）、`BedrockGunModelCharmMixin`、`CharmEditorCameraMixin` 与 `TacZMeshLoaderMod`。
- **Brainlayers 拼豆模组软兼容**：
  - 新增 `BrainlayersCharmCompat`（零编译期依赖，反射读取调色板并带 16 色回退表）与 `BrainlayersBeadClient`（面剔除 3D 挤出网格、金属挂环顶行自适应居中对齐、`entityCutoutNoCull` 光影兼容渲染）。
- **GeckoLib 4 资源重载兼容与 Mixin 门控**：
  - 新增 `GeckoLibResourceFilter`、`GeckoLibCacheMixin` 与 `TmlMixinConfigPlugin`（核心 TaCZ Mixin 默认放行，可选/版本特定 Mixin 通过 `LoadingModList` 与字节码探测安全门控）。
- **合规与构建元数据**：
  - 更新 `build.gradle.kts` 产物名为 `TML-Fork-neoforge-1.21.1-1.0.0.jar`，更新 `META-INF/neoforge.mods.toml`（`GPL-3.0-only`、`tacz` 双端依赖 `side="BOTH"`），并附带 `LICENSE.txt`、`CREDITS.txt` 与 `THIRD_PARTY_NOTICES.md`。
