# 修改声明

本仓库是 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader)（Minecraft 1.20.1 Forge 分支）的独立修改维护版本（当前版本 **`1.0.7`**），原作者为 VellEagle。Minecraft `1.21.1` NeoForge 对应修改维护在 [`1.21.1`](../../tree/1.21.1) 分支。

## 主要修改内容（截至 2026-12-29）

- **1.0.7 热修复**：
  - **修复 `.tmesh` 热启动缓存与资源重载多模组顺序竞态导致的近战/换肤模型隐形与报错**：`GunSkinReloadHook.invalidateAllCaches()` 在清空 `PolyMesh` 预烘焙缓存（`BAKE_CACHE`）时同步清理 `LrPolyMeshInjector`（`GEO_JSON_CACHE`）与 `GeoMeshProbe` 缓存，避免因 `taczmeshloader` 先于 `lrtactical` 执行重载清理而留下失去顶点映射的 `.tmesh` 存根（stub）。
  - **残桩检测与防空壳兜底**：`PolyMeshDiskCache` 新增 `hasUnresolvedStub()`，`LrPolyMeshInjector` / `GeoMeshProbe` / `LrPolyMeshModel` 遇到未解析 `.tmesh` 存根或空网格时自动逐出存根并回退读取原始 `_geo.json`，`PolyMesh.bake()` 对缺失几何数组的存根显式报错拒绝静默烘焙零顶点空壳，且 `hasPolyMesh()` / `loadThirdPersonHand()` / `loadPolyMesh()` 统一校验 `hasAnyPolyMeshes()`。

- **1.0.6 紧急修复**：
  - **修复 GPU 阴影预准备着色器行尾漂移导致的严重掉帧**：补强 `.gitattributes` 锁定文本文件 `eol=lf`（保留批处理 CRLF 与二进制规则），重新按 LF 打包全部着色器资源，修复此前 Windows `core.autocrlf=true` 将 `shadow_prepare/{skin.vert,filter.vert,encode.geom}` 转为 CRLF 后击穿 `NativeShadowGpuRoute` SHA-256 校验、迫使原生骨骼武器回退 CPU 蒙皮阴影的问题。
  - **`NativeShadowGpuRoute.checkFiles()` 行尾防御加固**：计算 `shadow_prepare` 着色器 SHA-256 前先将 `\r\n` 规范化为 `\n`（不放宽任何实质内容篡改校验），避免跨平台行尾差异再次导致 GPU 阴影路由失效。

- **1.0.5 修复与兼容增强**：
  - **附件 `poly_mesh` 9 参渲染桥接兼容性修复**：将 `BedrockAttachmentModelMixin` 优先级提前至 `900`，避免被同时安装且在 `HEAD` 取消 9 参 `BedrockAttachmentModel.render(...)` 的第三方扩展模组（如 `taczexpands`）抢先拦截，并通过线程局部上下文向 `TaczPolyMeshAttachmentModel` 完整透传 `alpha` 与自定义 `MultiBufferSource`（非主缓冲自动回退即时绘制，兼容 TaCZ `1.1.7` ~ `1.2.0-hotfix2`）。
  - **顶点染色与 `glow.tint`/`glow.alpha` 钳制防溢出**：在 `PolyMeshModel`、`PolyMesh` 与 `WeightedPolyMesh` 统一将 RGB 染色与透明度钳制到 `[0, 1]`，修复取值 `> 1.0` 时原版 `VertexConsumer` 字节打包取模回绕导致偏色发蓝以及光影/原版表现不一致的问题。

- **1.0.4 新增与完善**：
  - 优化近战主动技能 HUD 配色与部分光影渲染兼容性；精简重构公开配置参考（[docs/GUNPACK_GUIDE.md](docs/GUNPACK_GUIDE.md)），新增特效与材质配置参考（[docs/FX_GUIDE.md](docs/FX_GUIDE.md)）。
  - 公开源码仓库维持不含测试脚手架与本地压测类的纯净状态。

- **1.0.3 新增与完善**：
  - **投掷物击杀图标槽位**：手持投掷物按改装键打开专属槽位装配或卸下击杀图标卡；命中击杀时仅触发击杀图标，不触发 3D 终结特效。
  - **跨形态皮肤共用与自动去重**：支持沿 `tml_mode_switch` 配对在双形态武器间互通装配皮肤卡，创意模式标签页自动去重隐藏副形态的重复皮肤卡。
  - **充能武器扩容弹匣上限与 HUD 同步**：`tml_auto_recharge` 武器装配通用扩容弹匣后，自动同步充能上限与 HUD 充能格数，并优化改装界面第一人称手部视野平滑过渡。

- **1.0.2 新增与完善**：
  - **独立外挂皮肤扩展包与近战换模/冲刺技能**：新增 `TmlSkinAddonRegistry`（`assets/<ns>/tml_skin_addons/*.json`）与 `LrMeleeRushKey`（默认鼠标侧键、可自由改绑的冲刺技能与 HUD 状态）；修复手持近战武器按 `Z` 键与 Yes Steve Model 动画轮盘冲突的问题。
  - **渲染管线与光影性能/稳定性深度优化**：新增 `.tmesh` 磁盘预烘焙缓存（`PolyMeshDiskCache`）、粒子网格 VBO 缓存（`FxMeshVboCache`）与原版手持物品阴影 GPU 路由（`NativeVanillaHeldItemShadowMixin`）；修复 Oculus/Iris 扩展顶点格式下 `TRIANGLES` 平面法线符号反转、`FxPreHandDepth` 热路径误清主 FBO `GL_DRAW_BUFFER0` 以及多个深度格式缓存失效问题；升级 `WeightedPolyMesh` 为流式直写 VBO；增强 `LrFxSource` / `LrPolyMeshModel` 第一人称手部投影锁定（`held_projection_match`）。
  - **武器扩展物理升级**：新增 `GunExtBouncePhysics`（修复弹跳榴弹撞击实体误删并支持收紧引信）与 `GunExtHomingPhysics`（多联扇形/高抛追踪导弹与弯曲等离子尾迹）。
  - **双持第三方兼容扩展接口（默认全关，零玩法改动）**：`NativeDualControl` 的 `external_ammo_hooks` 新增 `respect_consume_ammo`、`sync_external_ammo_delta`、`sync_external_rpm`、`sync_external_reload_speed`、`lua_ammo_api`（默认均 `false`）；`ScorpionItems` / `ScorpionState` / `ScorpionServer` / `ScorpionScope` 支持原生弹量增减差值同步（`applyExternalDelta`）与免耗弹放行；`ScorpionConfig` / `ScorpionGunDataMixin` 支持按比例同步外部射速修改（联合读取 `AbstractGunItem.getRPM`、`RpmModifier.ID` 与注册 Provider，绕过 `1200 RPM` 钳制）；`ScorpionState` / `ScorpionServer` 支持同步双换弹与左右独立交错换弹的起换时长缩放与运行期时间轴推进（`shiftActiveReloadClock`，不改动 `startedAt` 以保持音轨连贯）；新增零反射公共扩展接口 `DualWieldCompatApi` 与 `DualWieldLuaApi` 扩展方法。

- **1.0.1 新增与完善**：
  - **原生双持错峰独立换弹与扩容弹匣/弹药配件适配**：`ScorpionState` / `NativeControlPackets`（协议升级至 `v7`）/ `ScorpionEventTimes` / `ScorpionClientView` / `ScorpionClient` / `ScorpionServer` / `NativeGunModel` / `NativeFirstPersonHands` / `ScorpionNativeAudio` 支持单侧打空即时起换与双侧错峰独立换弹（三轨独立换弹音频、独立手臂换弹叠加、HUD「双侧独立换弹」状态）；`ScorpionConfig` 新增 `scaleCapacity` / `effectiveRules` / `effectiveReloadRules` 按 TaCZ 扩容弹匣等比缩放双侧弹容量，`ScorpionAmmoMixin` 拦截 `dropAllAmmo` 同步清零双侧弹药防刷弹，`ScorpionScriptMixin` 保留弹药配件对 `damageAdjust` 的伤害倍率。
  - **改装界面通用视角回退**：`TaczPolyMeshGunModel` 覆写 `getRefitAttachmentViewPath(AttachmentType)`，缺失单个配件槽专属视角锚点时自动回退至总改装视角 `AttachmentType.NONE`，修复第三方配件改装视角偏出视野的问题。
  - **TaCZ Addon 兼容与拆解防刷保护**：新增 `TaczAddonCompat` 并同步更新皮肤/挂件/击杀特效/击杀图标栏位与发包校验，兼容 `liberateAttachment` 等配件改装增强并防止拆解刷物品。
- **1.0.0 新增与完善**：
  - **Brainlayers 拼豆模组软兼容**：零编译期依赖支持将 `brainlayers:bead_artwork` 作为武器挂件安装，支持自动裁剪空边距、`int[]` 与旧版 `byte[]` 像素解码、面剔除 3D 挤出网格、金属挂环居中对齐、2-DOF 阻尼摆锤物理与 `entityCutoutNoCull` 光影兼容渲染，同时在挂件选择器与改装栏支持物品渲染、尺寸提示和搜索筛选。
  - **GeckoLib 4 资源重载兼容**：新增 `GeckoLibResourceFilter`、`GeckoLibCacheMixin` 与 `TmlMixinConfigPlugin` 门控，按包来源（`tacz_resources` / `gunpack.meta.json`）过滤 Bedrock 网格与动画文件，避免 GeckoLib 解析冲突。
  - **枪包归属与配置增强**：新增自有枪包归属隔离（`TmlPackOwnership`）与自适应贴图缩放配置、第一人称 FOV 辅助、上游冲突早期检测（`TmlUpstreamConflictDetector`）及 `GunExtBulletRendererMixin`。
- **核心渲染与性能优化**：单 VBO 几何缓冲与动态光照属性、单遍骨骼姿态缓存、非第一人称视锥剔除与距离 LOD 控制、流式 Geo 探测与主菜单异步预热、兼容 TaCZ `1.1.7` ~ `1.2.0-hotfix` 与 Forge `47.x`。
- **光影与材质扩展**：完善 Oculus / Iris 光影兼容与阴影渲染保护、原生 `.jpg`/`.jpeg` 贴图解码、光照上限压制（`light_limit`）、自发光与星流流动层（`emissive` / `starflow`）、通用 PBR 表面材质着色器（`surface_material`）、网格溶解着色器（`dissolve`）以及屏幕空间折射材质支持。
- **数据驱动视觉特效**：内置粒子、光束、拖尾与网格发射器（`fx.emitters`），支持生命周期曲线、SubUV 序列帧、阻力/吸引子、按需 HDR 泛光后处理以及皮肤/NBT 条件过滤。
- **武器个性化与 3D 挂件编辑器**：多皮肤与配件联动换皮（含逐皮肤机瞄视角骨覆盖与第一人称手部偏移）、全武器通用挂饰与玩偶挂载（含层级感知枪身动画骨骼追踪防悬空与双面半透明挂件渲染）、游戏内实时 3D 挂件编辑器（360° 视口/坐标轴 Gizmo/7 轴滑条/物理与预设持久化）、战术风格图鉴筛选（含生存模式仅显示背包持有）、3D 终结击杀特效（`killfx`）与 HUD 击杀图标（`killicon`），自动接入 TaCZ 改装界面与配件工作台页签。
- **玩法与外设扩展**：数据驱动蓄力多弹种武器引擎（含快速连点输入缓冲、多发齐射、元素区域效果、3D 可回收弹药及自定义蓄力 HUD）、腰射连发开关、手动拉栓切枪自动上膛、LRTactical 近战/投掷物网格注入与发光骨骼合批、数据驱动近战双形态按键切换（`tml_mode_switch`）及充能/范围技能特效（含墙地双用 `void_rift` 空间撕裂 / `cleave_crater` 斩痕裂隙着地特效与 `glow.opaque`）、双持原生骨架动画控制及游戏内 Forge 模组配置界面。
- **合规与文档**：保留完整 GPL-3.0-only 许可与原作者版权声明，附带公开配置参考（[docs/GUNPACK_GUIDE.md](docs/GUNPACK_GUIDE.md)）及特效与材质配置参考（[docs/FX_GUIDE.md](docs/FX_GUIDE.md)）。
