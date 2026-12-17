# 修改声明

本仓库是 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader)（Minecraft 1.20.1 Forge 分支）的独立修改维护版本（当前版本 **`1.0.0`**），原作者为 VellEagle。Minecraft `1.21.1` NeoForge 对应修改维护在 [`1.21.1`](../../tree/1.21.1) 分支。

## 主要修改内容（截至 2026-12-17）

- **1.0.0 新增与完善**：
  - **Brainlayers 拼豆模组软兼容**：零编译期依赖支持将 `brainlayers:bead_artwork` 作为武器挂件安装，支持自动裁剪空边距、`int[]` 与旧版 `byte[]` 像素解码、面剔除 3D 挤出网格、金属挂环居中对齐、2-DOF 阻尼摆锤物理与 `entityCutoutNoCull` 光影兼容渲染，同时在挂件选择器与改装栏支持物品渲染、尺寸提示和搜索筛选。
  - **GeckoLib 4 资源重载兼容**：新增 `GeckoLibResourceFilter`、`GeckoLibCacheMixin` 与 `TmlMixinConfigPlugin` 门控，按包来源（`tacz_resources` / `gunpack.meta.json`）过滤 Bedrock 网格与动画文件，避免 GeckoLib 解析冲突。
  - **枪包归属与配置增强**：新增自有枪包归属隔离（`TmlPackOwnership`）与自适应贴图缩放配置、第一人称 FOV 辅助、上游冲突早期检测（`TmlUpstreamConflictDetector`）及 `GunExtBulletRendererMixin`。
- **核心渲染与性能优化**：单 VBO 几何缓冲与动态光照属性、单遍骨骼姿态缓存、非第一人称视锥剔除与距离 LOD 控制、流式 Geo 探测与主菜单异步预热、兼容 TaCZ `1.1.7` ~ `1.2.0-hotfix` 与 Forge `47.x`。
- **光影与材质扩展**：完善 Oculus / Iris 光影兼容与阴影渲染保护、原生 `.jpg`/`.jpeg` 贴图解码、光照上限压制（`light_limit`）、自发光与星流流动层（`emissive` / `starflow`）、通用 PBR 表面材质着色器（`surface_material`）、网格溶解着色器（`dissolve`）以及屏幕空间折射材质支持。
- **数据驱动视觉特效**：内置粒子、光束、拖尾与网格发射器（`fx.emitters`），支持生命周期曲线、SubUV 序列帧、阻力/吸引子、按需 HDR 泛光后处理以及皮肤/NBT 条件过滤。
- **武器个性化与 3D 挂件编辑器**：多皮肤与配件联动换皮（含逐皮肤机瞄视角骨覆盖与第一人称手部偏移）、全武器通用挂饰与玩偶挂载（含层级感知枪身动画骨骼追踪防悬空与双面半透明挂件渲染）、游戏内实时 3D 挂件编辑器（360° 视口/坐标轴 Gizmo/7 轴滑条/物理与预设持久化）、战术风格图鉴筛选（含生存模式仅显示背包持有）、3D 终结击杀特效（`killfx`）与 HUD 击杀图标（`killicon`），自动接入 TaCZ 改装界面与配件工作台页签。
- **玩法与外设扩展**：数据驱动蓄力多弹种武器引擎（含快速连点输入缓冲、多发齐射、元素区域效果、3D 可回收弹药及自定义蓄力 HUD）、腰射连发开关、手动拉栓切枪自动上膛、LRTactical 近战/投掷物网格注入与发光骨骼合批、数据驱动近战双形态按键切换（`tml_mode_switch`）及充能/范围技能特效（含墙地双用 `void_rift` 空间撕裂 / `cleave_crater` 斩痕裂隙着地特效与 `glow.opaque`）、双持原生骨架动画控制及游戏内 Forge 模组配置界面。
- **合规与文档**：保留完整 GPL-3.0-only 许可与原作者版权声明，附带面向枪包创作者的完整使用教程（[docs/GUNPACK_GUIDE.md](docs/GUNPACK_GUIDE.md)）。
