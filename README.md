# TML-Fork

面向 Minecraft `1.20.1`（Forge）的 TaCZ 高精度三角网格模型、材质、特效与数据驱动扩展模组（当前版本 **`1.0.2`**），基于 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader) 的 `1.20.1` 分支独立维护。原作者为 VellEagle；本仓库为独立二次开发分支，不代表上游官方项目。

> **Minecraft 1.21.1 NeoForge 版本**请切换至 [`1.21.1`](../../tree/1.21.1) 分支。
>
> **枪包制作教程与配套工具**：请阅读 **[TML-Fork 枪包制作与配置指南](docs/GUNPACK_GUIDE.md)**，并可直接选用 **[`tools/` 通用制作与优化脚本](tools/README.md)**。

## 环境兼容

- **Minecraft**：`1.20.1`
- **Forge**：`47.x`（推荐 `47.4.10` 或以上）
- **TaCZ**：`1.1.7` ~ `1.2.0-hotfix`（推荐 `1.2.0-hotfix`）
- **LRTactical**（可选）：`0.4.3` ~ `0.4.4`（用于近战/投掷物网格扩展）
- **可选模组兼容**：Oculus 光影、Embeddium、Accelerated Rendering、GeckoLib 4（资源过滤保护）、Brainlayers 拼豆模组（软兼容）

## 主要功能

- **高精度网格与渲染优化**：支持骨骼级 `poly_mesh`（含可选平滑法线 `smooth_normals` 与权重蒙皮）、单 VBO 动态光照渲染、异步贴图与模型预热、原生 `.png`/`.jpg` 贴图加载、自有枪包自适应贴图缩放配置、第三方枪包隔离保护以及 Oculus 光影兼容。
- **材质与着色器扩展**：逐骨独立贴图与发光滚动层、星流叠加层、自发光呼吸层、光照上限压制、通用 PBR 表面材质（`surface_material`）、检视溶解效果（`dissolve`）、屏幕空间折射以及 Oculus 光影下的发光骨骼合批优化。
- **数据驱动特效系统**：支持公告板粒子、光束、运动拖尾与 3D 网格粒子，内置生命周期曲线、序列帧、阻力/吸引子、皮肤与 NBT 过滤及按需 HDR 泛光后处理。
- **外观改装、3D 挂件与拼豆兼容**：武器多皮肤（含瞄具联动换皮、逐皮肤机瞄视角骨覆盖与第一人称骨骼偏移）、全武器物理摆动挂饰与可动玩偶（自动按骨骼层级追踪枪身动画骨骼防悬空、双面半透明挂件渲染、游戏内实时 3D 挂件编辑器、战术风格图鉴筛选及生存模式背包筛选）、**Brainlayers 拼豆作品（`brainlayers:bead_artwork`）软兼容挂件渲染**（面剔除 3D 挤出网格、金属挂环居中、2-DOF 阻尼摆锤物理与光影兼容）、3D 终结击杀特效（KillFX）与 HUD 击杀图标（KillIcon）。
- **兼容性与稳定性增强**：**GeckoLib 4 资源重载过滤器**（按包来源过滤 `tacz_resources` / `gunpack.meta.json` 内的 Bedrock 网格与动画文件，避免 GeckoLib 解析冲突）、**TaCZ Addon 兼容**（`liberateAttachment` 等配件改装增强下的配件拆解防刷保护）、通用改装视角回退（`getRefitAttachmentViewPath` 缺失配件视角锚点时自动回退至 `AttachmentType.NONE`）、上游冲突早期检测及可选 Mixin 门控。
- **进阶玩法支持**：数据驱动蓄力多弹种武器引擎（含元素区域效果与带耐久上限的 3D 可回收弹药）、腰射连发与切枪拉栓上膛参数、双持原生骨架动画控制（支持左右错峰独立换弹 `v7` 协议、三轨换弹音频、TaCZ 扩容弹匣双侧容量比例换算、`dropAllAmmo` 卸弹同步清零与弹药配件伤害倍率保留，并提供默认关闭的 `external_ammo_hooks` 兼容开关、零反射 `DualWieldCompatApi` 与 `DualWieldLuaApi` 扩展接口）、第一人称 FOV 调节、数据驱动近战双形态按键切换（`tml_mode_switch`）与近战充能/范围技能（含墙面与地面空间撕裂 `void_rift` / 斩痕裂隙 `cleave_crater` 着地特效、`ground_impact_style` 刀痕样式与不透明深度发光 `glow.opaque`），以及游戏内模组配置界面（`Mod -> TML-Fork -> 配置`）。

## 配套枪包制作与优化脚本

仓库 [`tools/`](tools/README.md) 目录附带面向创作者的通用 Python / Blender 脚本（零特定武器硬编码，开箱即用）：

- `tools/obj_to_polymesh.py`：OBJ 网格转 `poly_mesh` `_geo.json` 并支持注入参照枪模板；
- `tools/blender_export_polymesh.py`：Blender 3.6 / 4.x 一键按对象名导出多骨骼 `poly_mesh`；
- `tools/optimize_gunpack.py`：超大枪包体积诊断、重复贴图去重、贴图分辨率封顶与法线重归一化、安全 PNG→JPG 与 `_geo.json` 紧凑化；
- `tools/validate_and_pack.py`：枪包全量静态体检、双份音效同步与一键规范 `.zip` 打包。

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
