# TML-Fork (MC 1.21.1 NeoForge)

面向 Minecraft `1.21.1`（NeoForge）的 TaCZ 高精度三角网格模型与挂件系统扩展模组（当前版本 **`1.0.0`**），基于 [VellEagle/TacZMeshLoader](https://github.com/VellEagle/TacZMeshLoader) 的 `1.21.1` 分支独立维护。原作者为 VellEagle；本仓库为独立二次开发分支，不代表上游官方项目。

> **Minecraft 1.20.1 Forge 版本**请切换至 [`main`](../../tree/main) 分支。

## 环境兼容

- **Minecraft**：`1.21.1`
- **NeoForge**：`21.1.x`（构建基准 `21.1.233`）
- **TaCZ**：官方 NeoForge `1.2.0` 及以上
- **LRTactical**（可选）：`1.21.1` 移植版
- **可选模组兼容**：Iris 光影、Accelerated Rendering、GeckoLib 4（资源过滤保护）、Brainlayers 拼豆模组（软兼容）

## 主要功能

- **高精度网格与渲染底座**：继承上游 `1.21.1` 官方 TaCZ `1.2.0` 适配（`MultiBufferSource` 管线、`IrisCompat`、`MeshyBuffers`、Accelerated Rendering 及 TSO 兼容），扩展 `IPolyMeshBone` / `PolyMeshModel` 骨骼姿态捕获（`SocketPoseProvider`）。
- **武器挂饰 / 玩偶系统与 3D 挂件编辑器**：
  - 数据驱动 `tml/charms/*.json` 扫描与双端 `CustomPacketPayload` 网络同步（`ManageGunCharmPayload`、`UpdateGunCharmTransformPayload`），基于 `DataComponents.CUSTOM_DATA`（`TmlItemData`）无注册表耦合存取；
  - 接入 TaCZ 改装界面（Z 键），内置战术风格挂件选择器（`CharmPickerScreen`，含分类/类型/搜索与生存模式背包筛选）及实时 3D 挂件编辑器（`CharmEditorScreen`，360° 自由视口、XYZ Gizmo、7 轴精细调节、镜像、物理预设、动画预览与 JSON 导出）；
  - 支持 `TaczPolyMeshGunModel`（常规与 AR 路径）及原版/第三方 `BedrockGunModel`（`BedrockGunModelCharmMixin`）。
- **Brainlayers 拼豆模组软兼容**：零编译期依赖支持 `brainlayers:bead_artwork`，自动裁剪外围空边距、兼容 `int[]` 与旧版 `byte[]` 像素、面剔除 3D 挤出网格、金属挂环顶行自适应居中、2-DOF 阻尼摆锤物理及 `entityCutoutNoCull` 光影兼容渲染。
- **GeckoLib 4 资源重载兼容**：`TmlMixinConfigPlugin`（按 `LoadingModList` 与字节码探测器门控可选 Mixin，不阻断核心 TaCZ Mixin）配合 `GeckoLibResourceFilter` / `GeckoLibCacheMixin`，按包来源（`tacz_resources` / `gunpack.meta.json`）过滤 Bedrock 网格与动画文件。

## 从源码构建

需要 **JDK 21**，Gradle Wrapper 版本为 `8.14`。依赖由 `build.gradle.kts` 从官方 Maven / CurseMaven / JitPack 自动解析。

```powershell
.\gradlew.bat build --no-daemon
# 产物位于 build/libs/TML-Fork-neoforge-1.21.1-1.0.0.jar
```

## 许可协议

本仓库代码采用 **GPL-3.0-only** 开源协议，完整条款见 [LICENSE.txt](LICENSE.txt)。保留原作者版权与贡献者声明（[CREDITS.txt](CREDITS.txt)），主要变更说明见 [MODIFICATIONS.md](MODIFICATIONS.md)，第三方依赖说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
