# 修改声明（MC 1.21.1 NeoForge 分支）

本分支是 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader)（`1.21.1` 分支）的独立修改维护版本（当前版本 **`1.0.9`**），原作者为 VellEagle。Minecraft `1.20.1` Forge 对应版本位于 [`main`](../../tree/main) 分支。

## 主要修改内容

### `1.0.9`（2027-01-02）

- **同步通用渲染管线、全量 HDR 泛光后处理与无光影安全加固**：
  - 完整对齐 4 级 HDR 泛光后处理管线（`BloomPostProcessor`、`BloomRenderMixin`、`BloomSourceRequest` 与 `shaders/post`、`shaders/program`）及跨格式帧缓冲兼容层（`FramebufferCompatLayer`），根治 Iris 光影异构附件拷贝 `GL 1282` 报错；
  - 同步扩展 `GunSurfacePlan` / `GunSurfacePass` / `gun_source_surface`（流场 `flowmap`、细节法线、清漆、虹彩、菲涅尔、`material_v2` 球谐/微片闪点/四区迷彩/单次 ToneMapping 门控）与独立全息着色器 `gun_hologram`，将 `Sampler0..10` 归一化至槽位 `0..10` 并保护无 Iris 12 槽位上限与裸纹理绑定恢复；同步 `FxIndependentAnimation` `lerp_mode: "step"` 与 `MeshyRenderTypes.glowTranslucent` 统一顶点布局。
- **同步第一人称玩家手臂骨骼对位、3D 挂件编辑器重构、外部 `display` 路由与玩法扩展**：
  - 新增 `engine/rig/`（驱动玩家自身 MC 手臂的双段骨骼对位与 6-DoF 相机骨轨驱动）；
  - 重构 `CharmEditorSession` / `CharmEditorScreen` / `CharmRenderer` 并补齐 `CharmEditorRefitMixin`（围绕挂点 `0.20x ~ 28.0x` 对数无级缩放、`F` 键/双击视口一键微距聚焦、实战 1P 自动左停靠与折叠面板、1:1 透视跟手平移、滑条悬停滚轮微调）；
  - 新增外挂皮肤包外部 `display` 路由（`AddonGunDisplayRouter`、`TimelessApiAddonDisplayMixin`、`AnimateGeoItemRendererAddonMixin`）、`tml_pve_pvp_switch` 双轴模式切换（`GunExtPvePvpKey`）、`ammo_pool_key` 与 `tml_kill_evolution`（基于 `TmlItemData` `CustomData` 组件）；
  - 同步 `KillFxDeathPoofMixin` 原版死亡白烟屏蔽、多通道召唤贴图、逐骨扭转及 `killfx_distortion` 空间扭曲着色器，更新版本至 `1.0.9`。

### `1.0.8`（2026-12-31）

- **同步蓄力武器可选曳光与插地箭矢防滑移修复**：
  - `ChargeWeaponConfig.AmmoSpec` 新增 `enable_tracer`（默认 `false`）并经 `ChargeArrowData` 同步，客户端 `ChargeTracerMixin` 默认隐藏细长曳光柱并保留 3D 箭体与粒子；
  - 插地锁定双端调用 `setOldPosAndRot()` 并由 `ChargeArrowLerpMixin`（适配 `1.21.1` 6 参 `Entity#lerpTo`）拦截插地期间的客户端位置插值。

### `1.0.7`（2026-12-29）

- **同步 `.tmesh` / `poly_mesh` 存根校验与防空壳护盾**：
  - 在 `PolyMesh.bakeGeometry()` 增加空对象、`__tmesh_ref` 未解析存根与缺失 `positions`/`uvs`/`polys` 数组校验，防止极端状态下静默烘焙出零顶点空壳；
  - 在 `LrPolyMeshModel`（`hasPolyMesh()`、`loadPolyMesh()`、`loadSubModel()`）统一校验 `hasAnyMesh()`，无有效三角网格时及时清理并回退，与 `1.20.1` Forge 分支（`1.0.7`）保持版本与防御一致性同步。

### `1.0.6`（2026-12-28）

- **同步修复 GPU 阴影预准备着色器行尾漂移与校验加固**：
  - 新增 `.gitattributes` 锁定文本文件 `eol=lf`（保留批处理 CRLF 与二进制规则），重新按 LF 打包全部着色器资源，修复 Windows `core.autocrlf=true` 将 `shadow_prepare/{skin.vert,filter.vert,encode.geom}` 转为 CRLF 后击穿 `NativeShadowGpuRoute` SHA-256 校验、导致回退 CPU 蒙皮阴影的问题。
  - 在 `NativeShadowGpuRoute.checkFiles()` 计算着色器 SHA-256 前先将 `\r\n` 规范化为 `\n`（不放宽任何实质内容篡改校验），与 `1.20.1` Forge 分支（`1.0.6`）保持版本与修复同步。

### `1.0.5`（2026-12-28）

- **同步顶点染色钳制修复，防 `glow.tint` / `glow.alpha` 字节打包溢出**：
  - 在 `PolyMesh.packArgb`（供 `PolyMesh` 与 `WeightedPolyMesh` 共用）及 `PolyMeshModel`（`readRgb`、`registerSkinGlowTint`、`glow.alpha`）统一将通道钳制至 `[0, 1]`，修复取值 `> 1.0` 时 `ARGB` 移位跨通道污染与回绕变色问题，确保光影与原版表现一致。
  - 与 `1.20.1` Forge 分支（`1.0.5`）保持版本同步（本分支 `TaczPolyMeshAttachmentModel` 本身已直接覆写 9 参 `render(...)` 并透传 `alpha` / `MultiBufferSource`）。

### `1.0.4`（2026-12-28）

- **同步非实验性渲染/玩法扩展并完善公开配置参考**：
  - 同步 `.tmesh` 磁盘预烘焙缓存（`PolyMeshDiskCache`）、粒子网格 VBO 缓存（`FxMeshVboCache`）、权重蒙皮网格（`WeightedPolyMesh` / `WeightedSkin`）、原版手持物品阴影 GPU 路由（`NativeVanillaHeldItemShadowMixin`）与 Iris 扩展顶点格式法线修正（`PolyMesh` / `OculusStateGuard`）；
  - 同步 `FxPreHandDepth` / `FxHeldDepth` / `FxSceneCapture` / `BloomPostProcessor` 渲染管线稳定性修复（含防误清主 FBO `GL_DRAW_BUFFER0`）；
  - 同步独立外挂皮肤扩展包（`TmlSkinAddonRegistry`）、近战换模/主动技能/冲刺按键与吸血系统（`MeleeModeRegistry` / `MeleeSkillRegistry` / `LrMeleeRushKey` / `MeleeLifestealRegistry` / `LrMelee*Mixin`）、第一人称手部视野过渡（`FirstPersonFovClient`）以及武器扩展物理（`gunext/` 含 `GunExtBouncePhysics` / `GunExtHomingPhysics` 与 `GunExt*Mixin`）；
  - 更新 `build.gradle.kts`、`META-INF/neoforge.mods.toml`（版本升至 `1.0.4` 并规范署名）、中英文语言键（近战主动技能/冲刺就绪），精简重构公开配置参考（[docs/GUNPACK_GUIDE.md](docs/GUNPACK_GUIDE.md)）与特效与材质配置参考（[docs/FX_GUIDE.md](docs/FX_GUIDE.md)）；
  - 公开分支维持纯净发布策略，不含任何测试脚手架或实验性纹理压缩类。

### `1.0.3`（2026-12-24）

- **跨形态皮肤共用、投掷物击杀图标与充能扩容同步**：
  - 投掷物支持改装击杀图标槽位（`KillIconCardItem` / `KillIconServerHandler` / `ManageWeaponKillIconPayload`）；
  - 沿 `tml_mode_switch` 配对支持跨形态皮肤卡共用与创意模式标签页去重；
  - `tml_auto_recharge` 充能武器装配通用扩容弹匣后自动同步上限与 HUD 充能格数。

### `1.0.2`（2026-12-22）

- **双持第三方兼容扩展接口（默认全关，零玩法改动）**：
  - `NativeDualControl`：`external_ammo_hooks` 新增 5 个默认 `false` 的可选开关：`respect_consume_ammo`、`sync_external_ammo_delta`、`sync_external_rpm`、`sync_external_reload_speed`、`lua_ammo_api`。
  - `ScorpionItems` / `ScorpionState` / `ScorpionServer` / `ScorpionScope`：支持非投影窗口的原生弹量增减差值同步（`applyExternalDelta`）与免耗弹放行，严格钳制单侧弹容并避让换弹侧。
  - `ScorpionConfig` / `ScorpionGunDataMixin`：支持按比例同步外部射速修改（联合读取 `AbstractGunItem.getRPM`、`RpmModifier.ID` 与注册 Provider，绕过 `1200 RPM` 钳制，仅允许派生 `interval_ms`）。
  - `ScorpionState` / `ScorpionServer`：支持同步双换弹与左右独立交错换弹的起换时长缩放与运行期时间轴推进（`shiftActiveReloadClock`，不改动 `startedAt` 以保持客户端音轨连贯）。
  - `DualWieldCompatApi`（新增）与 `DualWieldLuaApi` / `ScorpionScriptMixin`：提供零反射 Java Provider 注册与受控 Lua 扩展方法（`tmlIsDualManaged`、`tmlGetDualMode`、`tmlGetDualAmmo`、`tmlGetDualCapacity`、`tmlIsDualReloading`、`tmlRefundDualAmmo`、`tmlGetDualRpmScale`、`tmlGetDualReloadTimeScale`、`tmlSetDualReloadTimeScale`、`tmlAdvanceDualReload`）。
- **构建与元数据更新**：
  - 更新 `build.gradle.kts` 与 `META-INF/neoforge.mods.toml` 版本至 `1.0.2`。

### `1.0.1`（2026-12-20）

- **原生双持武器错峰独立换弹与扩容弹匣/弹药配件适配**：
  - `ScorpionState` / `NativeControlPackets`（协议升级至 `v7`）/ `ScorpionEventTimes` / `ScorpionClientView` / `ScorpionClient`：新增左右侧独立换弹时间轴（`splitReload`、`leftReload*`、`rightReload*`），支持单侧打空换弹期间另一侧继续射击并独立触发二次换弹，HUD 同步显示「双侧独立换弹」状态。
  - `ScorpionServer` / `ScorpionConfig` / `ScorpionAmmoMixin` / `ScorpionScriptMixin`：
    - 支持通过 `AttachmentDataUtils.getAmmoCountWithAttachment` 按 TaCZ 扩容弹匣比例动态换算双侧弹容量（`scaleCapacity` / `effectiveRules` / `effectiveReloadRules`）；
    - 拦截 `AbstractGunItem#dropAllAmmo` 并在 NeoForge 1.21.1 上通过 `TmlItemData.updateTag` 同步清零双侧弹药，避免改装卸弹后残留虚空子弹；
    - 保留弹药配件对距衰伤害表（`damageAdjust`）的等比倍率缩放；
    - 适配 NeoForge `NeoForge.EVENT_BUS.post(new GunReloadEvent(..., LogicalSide.SERVER)).isCanceled()` 取消语义，归零托管换弹的射击冷却门控以消除换弹延迟。
  - `NativeGunModel` / `NativeFirstPersonHands` / `ScorpionNativeAudio`：新增 `overlaySplitReload` 左右侧双轨换弹动画叠加、`ReloadTrack` 三轨独立音频路由（`syncReload` / `leftReload` / `rightReload`）以及左右手独立换弹姿态参数。
- **改装界面视角回退保护**：
  - `TaczPolyMeshGunModel` 覆写 `getRefitAttachmentViewPath(AttachmentType)`，当武器未定义特定配件视角锚点时自动回退至 `AttachmentType.NONE`，修复第三方模组（如 TaCZ Addon 开启 `liberateAttachment`）打开配件改装时的视角异常。
- **构建与元数据更新**：
  - 更新 `build.gradle.kts` 产物名为 `TML-Fork-neoforge-1.21.1-1.0.1.jar`，更新 `META-INF/neoforge.mods.toml` 版本号与功能描述。

### `1.0.0`（2026-12-17 – 2026-12-18）

- **全量 1.21.1 功能对齐（与 `1.20.1` Forge 版同步）**：
  - 完整移植原生骨骼双持武器渲染、第一/第三人称手臂姿态、控制协议、音频事件与粒子特效管线（`nzmrender` / `nzmfx` / `scorpion`），修复第一人称模型视口矩阵、手臂跟随与开火位移异常。
  - 完整移植击杀终结特效（KillFX）与击杀图标（KillIcon）系统，修复 1.21.1 世界渲染相机矩阵双重旋转（`KillFxWorldRenderer`）、改装栏位递归栈溢出（`GunKillFxSlot`）及 `canChangeDimensions` 维度检查（`KillFxServerHandler`）。
  - 完整移植自定义武器表面材质着色器（Surface / Dissolve / Starflow）、准镜切镜循环（AimCycle）、近战刀痕（KnifeMarks）与透明材质深度渲染修复。
  - 适配 LRTactical `0.4.4` 与 `1.2.1.1` 双版本刀模 Mixin 字段与构造差异。
- **挂件与玩偶系统移植（适配 NeoForge 1.21.1 + 官方 TaCZ 1.2.0）**：
  - 新增 `TmlItemData`（`DataComponents.CUSTOM_DATA` 桥接）、`WeaponIdHelper`、`ModItems`（`weapon_charm` 物品与创造栏页签）、`CharmDefinition`、`CharmCatalog`、`CharmSocketConfig`、`CharmTransform`、`CharmLogic`、`CharmPresetStore`、`CharmUiStyle`。
  - 新增 NeoForge `CustomPacketPayload` 同步包 `ManageGunCharmPayload` 与 `UpdateGunCharmTransformPayload`。
  - 新增客户端界面与渲染：`WeaponCharmItem`（`RegisterClientExtensionsEvent` 自定义图标渲染与异步解码）、`GunCharmSlot`、`CharmRefitScreenHook`、`CharmPickerScreen`、`CharmEditorSession`、`CharmEditorScreen`、`CharmRenderer`（含 `IrisCompat` 与 `MeshyBuffers` 适配）及中英文语言文件。
  - 接线 `IPolyMeshBone`、`PolyMeshModel`（新增 `SocketPoseProvider`、`beginFrame()`、`computeBonePose` 与 `renderAllPolyMeshesConsumer`）、`TaczPolyMeshGunModel`（常规与 AR 路径）、`BedrockGunModelCharmMixin`、`CharmEditorCameraMixin` 与 `TacZMeshLoaderMod`。
- **Brainlayers 拼豆模组软兼容**：
  - 新增 `BrainlayersCharmCompat`（零编译期依赖，反射读取调色板并带 16 色回退表）与 `BrainlayersBeadClient`（面剔除 3D 挤出网格、金属挂环顶行自适应居中对齐、`entityCutoutNoCull` 光影兼容渲染）。
- **GeckoLib 4 资源重载兼容与 Mixin 门控**：
  - 新增 `GeckoLibResourceFilter`（含 `FilteringResourceManager` 包装器，支持 `listResources` 与 `listResourceStacks`）、`GeckoLibCacheMixin`（在 `loadResources` 入口包装 `ResourceManager`，兼容 GeckoLib 4.9.x 全系）与 `TmlMixinConfigPlugin`（核心 TaCZ Mixin 默认放行，可选/版本特定 Mixin 通过 `LoadingModList` 与字节码探测安全门控）。
- **跨版本枪包运行与转换器兼容**：
  - 新增 `DrawProfileCompat` 与 `DrawContextMixin`：在 `GunAnimationStateContext` 补齐 `getDrawAnimation()` / `getDrawDurationSeconds()`，避免状态机 Lua 脚本 `attempt to call a nil value` 崩溃。
  - 新增 `TmlCompatCardItem` 并在 `ModItems` 注册 `skin_card`、`killfx_card`、`killicon_card` 兼容物品及对应模型/贴图/中英文语言键，消除配方与存档缺物品报错。
  - 新增通用 Mixin `UniversalPackConverterMixin`（单文件 JSON 转换上限 `16 MiB` → `128 MiB`）与 `LegacyItemStackUpgraderMixin`（自动将 `"Count"` 规范化为 `"count"`），并移除 `taczmeshloader.mixins.json` 中无效的 `refmap` 声明。
- **合规与构建元数据**：
  - 声明 `GPL-3.0-only` 协议、`tacz` 双端依赖（`side="BOTH"`），附带 `LICENSE.txt`、`CREDITS.txt` 与 `THIRD_PARTY_NOTICES.md`。
