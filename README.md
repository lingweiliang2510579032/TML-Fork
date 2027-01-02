# TML-Fork (MC 1.21.1 NeoForge)

面向 Minecraft `1.21.1`（NeoForge）的 TaCZ 高精度三角网格模型、原生骨骼武器渲染与挂件系统扩展模组（当前版本 **`1.0.9`**），基于 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader) 的 `1.21.1` 分支独立维护，与 `1.20.1` Forge 版（`main` 分支）保持核心功能对齐。原作者为 VellEagle；本仓库为独立二次开发分支，不代表上游官方项目。

> **Minecraft 1.20.1 Forge 版本**请切换至 [`main`](../../tree/main) 分支。
>
> **配置参考**：请阅读 **[TML-Fork 使用与配置参考](docs/GUNPACK_GUIDE.md)** 与 **[特效与材质配置参考](docs/FX_GUIDE.md)**。

## 环境兼容

- **Minecraft**：`1.21.1`
- **NeoForge**：`21.1.x`（构建基准 `21.1.233`）
- **TaCZ**：官方 NeoForge `1.2.0` 及以上
- **LRTactical**（可选）：`0.4.4` 与 `1.2.1.1` 移植版双版本兼容
- **可选模组兼容**：Iris 光影、Accelerated Rendering、TaCZ Addon（`liberateAttachment` 等改装增强）、GeckoLib 4（资源过滤保护）、Brainlayers 拼豆模组（软兼容）

## 主要功能

- **高精度网格与渲染底座**：继承上游 `1.21.1` 官方 TaCZ `1.2.0` 适配（`MultiBufferSource` 管线、`IrisCompat`、`MeshyBuffers`、Accelerated Rendering 及 TSO 兼容），扩展 `IPolyMeshBone` / `PolyMeshModel` 骨骼姿态捕获（`SocketPoseProvider`）、TaCZ 改装视角回退（无配件镜头锚点时自动回退至主改装视角 `AttachmentType.NONE`）以及透明/水体材质深度渲染修复。
- **武器挂饰 / 玩偶系统与 3D 挂件编辑器**：
  - 数据驱动 `tml/charms/*.json` 扫描与双端 `CustomPacketPayload` 网络同步（`ManageGunCharmPayload`、`UpdateGunCharmTransformPayload`），基于 `DataComponents.CUSTOM_DATA`（`TmlItemData`）无注册表耦合存取；
  - 接入 TaCZ 改装界面（Z 键），内置战术风格挂件选择器（`CharmPickerScreen`，含分类/类型/搜索与生存模式背包筛选）及增强版实时 3D 挂件编辑器（`CharmEditorScreen`，围绕挂点 `0.20x ~ 28.0x` 对数无级缩放、`F` 键/双击视口一键微距聚焦、实战 1P 自动左停靠与面板折叠防遮挡、1:1 透视跟手平移、滑条悬停滚轮微调、XYZ Gizmo、镜像、物理预设、动画预览与 JSON 导出）；
  - 支持 `TaczPolyMeshGunModel`（常规与 AR 路径）、`NativeGunModel` 原生双持武器及原版/第三方 `BedrockGunModel`（`BedrockGunModelCharmMixin`）。
- **原生骨骼双持武器渲染、控制、音频与特效管线（`NativeGunModel` / `scorpion` / `nzmfx`）**：
  - 完整移植原生双持武器骨骼驱动、第一人称与第三人称手臂融合校正、原生检视/彩蛋材质时间线、粒子与音频事件总线；
  - 支持单侧自动换弹与**左右错峰独立换弹**（协议版本 `v7`：任意一侧打空换弹期间另一侧可继续射击并在打空或手动按 R 后各自独立启动换弹、双轨音频与独立手臂动画叠加）；
  - 支持 TaCZ 扩容弹匣比例换算双侧容量、改装/卸弹同步清零双侧弹药，以及弹药配件伤害倍率等比保留；
  - 新增默认关闭的双持第三方兼容开关（`external_ammo_hooks`：`respect_consume_ammo`、`sync_external_ammo_delta`、`sync_external_rpm`、`sync_external_reload_speed`、`lua_ammo_api`）、零反射公共接口 `DualWieldCompatApi` 与 Lua 扩展接口（`DualWieldLuaApi`）；
  - 提供可扩展的高精度三角网格与数据驱动枪包/刀包运行时适配与渲染优化。
- **渲染缓存、扩展武器与外观扩展（`1.0.3` – `1.0.9`）**：
  - 新增 `.tmesh` 磁盘预烘焙缓存（`PolyMeshDiskCache`）、粒子网格 VBO 缓存（`FxMeshVboCache`）、权重蒙皮网格（`WeightedPolyMesh` / `WeightedSkin`）、原版手持物品阴影 GPU 路由（`NativeVanillaHeldItemShadowMixin`）、跨格式帧缓冲兼容层（`FramebufferCompatLayer`）及完整 4 级 HDR 泛光后处理管线（`BloomPostProcessor` / `BloomRenderMixin`）；
  - 新增可选第一人称玩家自身 MC 手臂（兼容 Steve / Alex / YSM）双段骨骼对位与 6-DoF 相机骨轨驱动（`engine/rig/`）；
  - 新增独立外挂皮肤扩展包（`TmlSkinAddonRegistry`：`assets/<ns>/tml_skin_addons/*.json`，支持可选 `"display"` 外部异形皮肤展示路由 `AddonGunDisplayRouter`）、近战换模/主动技能/冲刺按键与吸血配置（`MeleeModeRegistry` / `MeleeSkillRegistry` / `LrMeleeRushKey` / `MeleeLifestealRegistry`）；
  - 新增武器数据驱动扩展物理与双轴切换（`GunExtBouncePhysics` / `GunExtHomingPhysics`、`tml_mode_switch` / `tml_pve_pvp_switch`、`tml_kill_evolution`、`tml_projectile`、`tml_auto_recharge`、`tml_minigun_spinup`）、蓄力箭矢可选曳光（`enable_tracer`）与插地防滑移锁定及改装界面第一人称手部视野平滑过渡（`FirstPersonFovClient`）；
  - 完善投掷物击杀图标槽位、跨形态皮肤共用与创意模式去重、充能武器扩容弹匣上限与 HUD 同步，配置字段详见 **[docs/FX_GUIDE.md](docs/FX_GUIDE.md)**。
- **击杀终结特效（KillFX）与击杀图标（KillIcon）系统**：
  - 完整支持数据驱动 3D 击杀终结特效配置、多通道召唤贴图与逐骨扭转、空间冲击扭曲（`killfx_distortion`）、终结特效期间原版死亡白烟粒子自动屏蔽（`KillFxDeathPoofMixin`）、改装栏位装配（`GunKillFxSlot` / `GunKillIconSlot`）、服务端触发同步与客户端世界空间渲染。
- **自定义表面材质与特色特效管线**：
  - 支持扩展 PBR 武器表面材质与全息投影着色器（`gun_source_surface` / `gun_hologram` / Dissolve / Starflow，含纯原版无光影 12 纹理槽位安全保护与独立动画 `step` 阶跃插值）、准镜切镜循环（AimCycle）、近战刀痕（KnifeMarks）以及 LRTactical 刀模 Mixin 双版本兼容。
- **Brainlayers 拼豆模组软兼容**：零编译期依赖支持 `brainlayers:bead_artwork`，自动裁剪外围空边距、兼容 `int[]` 与旧版 `byte[]` 像素、面剔除 3D 挤出网格、金属挂环顶行自适应居中、2-DOF 阻尼摆锤物理及 `entityCutoutNoCull` 光影兼容渲染。
- **GeckoLib 4 资源重载兼容**：`TmlMixinConfigPlugin`（按 `LoadingModList` 与字节码探测器门控可选 Mixin，不阻断核心 TaCZ Mixin）配合 `GeckoLibResourceFilter` / `GeckoLibCacheMixin`（通过 `ResourceManager` 包装器过滤，兼容 GeckoLib 4.9.x 全系），按包来源（`tacz_resources` / `gunpack.meta.json`）过滤 Bedrock 网格与动画文件。
- **跨版本枪包运行与转换兼容**：
  - `DrawContextMixin` + `DrawProfileCompat` 补齐 `getDrawAnimation()` / `getDrawDurationSeconds()`，避免同步切枪状态机 Lua 脚本空值崩溃；
  - 注册 `skin_card`、`killfx_card`、`killicon_card` 兼容物品与图标（保留配方与存档数据，消除缺物品报错）；
  - `UniversalPackConverterMixin` 将单文件转换 JSON 上限提升至 `128 MiB`，`LegacyItemStackUpgraderMixin` 自动将配方结果大写 `"Count"` 规范化为小写 `"count"`。

## 从源码构建

需要 **JDK 21**，Gradle Wrapper 版本为 `8.14`。依赖由 `build.gradle.kts` 从官方 Maven / CurseMaven / JitPack 自动解析。

```powershell
.\gradlew.bat build --no-daemon
# 产物位于 build/libs/TML-Fork-neoforge-1.21.1-1.0.9.jar
```

## 许可协议

本仓库代码采用 **GPL-3.0-only** 开源协议，完整条款见 [LICENSE.txt](LICENSE.txt)。保留原作者版权与贡献者声明（[CREDITS.txt](CREDITS.txt)），主要变更说明见 [MODIFICATIONS.md](MODIFICATIONS.md)，第三方依赖说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
