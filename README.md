# TML-Fork

面向 Minecraft `1.20.1`（Forge）的 TaCZ 高精度三角网格模型、材质、特效与数据驱动扩展模组（当前版本 **`1.0.9`**），基于 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader) 的 `1.20.1` 分支独立维护。原作者为 VellEagle；本仓库为独立二次开发分支，不代表上游官方项目。

> **Minecraft 1.21.1 NeoForge 版本**请切换至 [`1.21.1`](../../tree/1.21.1) 分支。
>
> **配置参考与配套工具**：请阅读 **[TML-Fork 使用与配置参考](docs/GUNPACK_GUIDE.md)** 与 **[特效与材质配置参考](docs/FX_GUIDE.md)**，配套脚本见 **[`tools/`](tools/README.md)**。

## 环境兼容

- **Minecraft**：`1.20.1`
- **Forge**：`47.x`（推荐 `47.4.10` 或以上）
- **TaCZ**：`1.1.7` ~ `1.2.0-hotfix2`（推荐 `1.2.0-hotfix2`）
- **LRTactical**（可选）：`0.4.3` ~ `0.4.4`（用于近战/投掷物网格扩展）
- **可选模组兼容**：Oculus 光影、Embeddium、Accelerated Rendering、GeckoLib 4（资源过滤保护）、Brainlayers 拼豆模组（软兼容）

## 主要功能

- **高精度网格与渲染优化**：支持骨骼级 `poly_mesh`（含可选平滑法线 `smooth_normals`、`.tmesh` 磁盘预烘焙缓存 `PolyMeshDiskCache` 与权重蒙皮 `WeightedPolyMesh`）、单 VBO 批绘（`BatchDrawSession`）、异步贴图与模型预热、原生 `.png`/`.jpg` 贴图加载、自有枪包自适应贴图缩放配置、第三方枪包隔离保护以及 Oculus / Iris 光影兼容（含原版手持物品阴影 GPU 路由与法线符号修正）。
- **材质与着色器扩展**：逐骨独立贴图与发光滚动层（`glow` 支持 `additive` / `translucent` / `opaque`）、星流叠加层、自发光呼吸层、光照上限压制、通用 PBR 表面材质（`surface_material` / `GunSurfacePlan`，支持 `flipbook` 序列帧、双层流动、流场 `flowmap`、清漆/虹彩/菲涅尔层、`material_v2` 球谐与单次 ToneMapping 门控及 `gun_hologram` 全息着色器）、跨格式帧缓冲兼容层（`FramebufferCompatLayer`）、检视溶解效果（`dissolve`）、屏幕空间折射以及 Oculus 光影下的发光骨骼合批优化。
- **数据驱动特效系统**：支持公告板粒子、光束、运动拖尾（`ribbon`）与 3D 网格粒子（`mesh_vertices`/`vertices_ref` 顶点池复用），内置生命周期曲线、序列帧、独立动画 `step` 阶跃插值、阻力/吸引子、皮肤与 NBT 过滤、近战第一人称投影锁定（`held_projection_match`）及按需 HDR 泛光后处理，详见 **[docs/FX_GUIDE.md](docs/FX_GUIDE.md)**。
- **外观改装、外挂皮肤、3D 挂件与拼豆兼容**：武器多皮肤（含瞄具联动换皮、逐皮肤机瞄视角骨覆盖、第一人称骨骼偏移、跨形态皮肤卡共用与创意模式去重）、**独立外挂皮肤扩展包（`tml_skin_addons/*.json`，支持可选 `"display"` 外部异形模型展示路由）**、全武器物理摆动挂饰与可动玩偶（自动按骨骼层级追踪枪身动画骨骼防悬空、双面半透明挂件渲染、**增强版游戏内实时 3D 挂件编辑器**——围绕挂点 `28x` 无级对数缩放、一键微距聚焦、实战 1P 自动左停靠与折叠防遮挡、1:1 透视跟手平移与滑条滚轮微调、战术风格图鉴筛选及生存模式背包筛选）、**Brainlayers 拼豆作品（`brainlayers:bead_artwork`）软兼容挂件渲染**（面剔除 3D 挤出网格、金属挂环居中、2-DOF 阻尼摆锤物理与光影兼容）、3D 终结击杀特效（KillFX，支持多通道贴图、空间冲击扭曲与原版死亡白烟粒子自动屏蔽）与 HUD 击杀图标（KillIcon，全面支持枪械、近战与投掷物槽位）。
- **兼容性与稳定性增强**：**GeckoLib 4 资源重载过滤器**（按包来源过滤 `tacz_resources` / `gunpack.meta.json` 内的 Bedrock 网格与动画文件，避免 GeckoLib 解析冲突）、**TaCZ Addon 兼容**（`liberateAttachment` 等配件改装增强下的配件拆解防刷保护）、通用改装视角回退（`getRefitAttachmentViewPath` 缺失配件视角锚点时自动回退至 `AttachmentType.NONE`）、近战 `Z` 键冲突优先级防护、纯原版无光影 12 纹理槽位越界防护、缺包轻量占位兜底机制、上游冲突早期检测及可选 Mixin 门控。
- **进阶玩法支持**：数据驱动蓄力多弹种武器引擎（含可选 `enable_tracer` 曳光开关、插地箭矢防滑移插值锁定、元素区域效果与带耐久上限的 3D 可回收弹药）、可选第一人称原版玩家手臂（兼容 Steve/Alex/YSM）双段骨骼对位与相机骨轨驱动（`native_rig`）、腰射连发与切枪拉栓上膛参数、双持原生骨架动画控制（支持左右错峰独立换弹 `v7` 协议、三轨换弹音频、TaCZ 扩容弹匣双侧容量比例换算、`dropAllAmmo` 卸弹同步清零与弹药配件伤害倍率保留，并提供默认关闭的 `external_ammo_hooks` 兼容开关、零反射 `DualWieldCompatApi` 与 `DualWieldLuaApi` 扩展接口）、第一人称独立视野（`first_person_fov`）、纯 JSON 武器扩展（`tml_mode_switch` / `tml_pve_pvp_switch` 双轴模式切换与 `ammo_pool_key`、`tml_kill_evolution` 击杀阶段进化、`tml_projectile` 弹跳榴弹/能量球、`tml_auto_recharge` 扩容弹匣上限与 HUD 同步、`tml_homing_missile` 弯曲追踪导弹、`tml_gravity_grab` 重力牵引、`tml_chain_lightning`、`tml_minigun_spinup`、`tml_bounded_recoil`）、数据驱动近战双形态切换（`tml_mode_switch`）与近战充能/范围/冲刺技能（`tml_melee_skill` / `tml_melee_whirlwind` / `tml_melee_rush` / `tml_melee_lifesteal`，支持自由改绑），以及游戏内模组配置界面（`Mod -> TML-Fork -> 配置`）。

## 配套脚本

仓库 [`tools/`](tools/README.md) 目录附带通用 Python / Blender 命令行脚本：

- `tools/obj_to_polymesh.py`：OBJ 转 `poly_mesh` `_geo.json`；
- `tools/blender_export_polymesh.py`：Blender 3.6 / 4.x 导出多骨骼 `poly_mesh` `_geo.json`；
- `tools/optimize_gunpack.py`：资源包体积分析与批量处理；
- `tools/validate_and_pack.py`：静态校验与 `.zip` 打包。

## 从源码构建

需要 **JDK 17**，Gradle Wrapper 版本为 `8.8`。

### 1. 准备本地编译依赖

本仓库不分发第三方模组 `.jar`。请按 `build.gradle` 中的版本坐标，将对应文件放入项目根目录的 `libs/` 或 `compile_deps/` 文件夹：

- `tacz-forge-1.20.1-1.2.0-hotfix.jar`
- `lrtactical-forge-1.20.1-0.4.4.jar`
- `oculus-1.8.0.jar`
- `embeddium-0.3.31.jar`
- `ysm-2.6.5.jar`
- `luaj-core-3.0.8-figura.jar`
- `luaj-jse-3.0.8-figura.jar`
- `MixinExtras-0.3.6.jar`

（`SimpleBedrockModel 2.6.2`、`JEI API`、`Accelerated Rendering` 与 `Mixin` 会由 Gradle 自动从远程仓库解析。）

### 2. 执行构建

Windows PowerShell：

```powershell
.\gradlew.bat compileJava reobfJar --no-daemon
```

Linux / macOS：

```bash
./gradlew compileJava reobfJar --no-daemon
```

构建产物位于 `build/libs/`，请使用经过 `reobfJar` 处理的 `.jar` 文件投入游戏运行。

## 许可协议

本仓库代码采用 **GPL-3.0-only** 开源协议，完整条款见 [LICENSE.txt](LICENSE.txt)。保留原作者版权与贡献者声明（[CREDITS.txt](CREDITS.txt)），主要变更说明见 [MODIFICATIONS.md](MODIFICATIONS.md)，第三方依赖说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
