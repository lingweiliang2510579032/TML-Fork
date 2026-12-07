# TML-Fork 枪包制作与优化工具箱

本目录提供一套**纯通用、开箱即用**的 Python / Blender 辅助脚本，覆盖「模型导出 → 枪包瘦身 → 体检打包」全流程。所有脚本均不包含任何特定武器硬编码，需要由创作者自行填写的路径与参数均通过命令行参数或脚本顶部配置区清晰标出。

> 详细原理与完整枪包制作流程请先阅读 **[TML-Fork 枪包制作与配置指南](../docs/GUNPACK_GUIDE.md)**。

---

## 脚本一览

| 脚本 | 依赖 | 主要用途 |
|---|---|---|
| [obj_to_polymesh.py](obj_to_polymesh.py) | Python 3.9+（纯标准库） | 将 Wavefront `.obj` 转换为 `poly_mesh` `_geo.json`，支持注入已有参照枪模板 |
| [blender_export_polymesh.py](blender_export_polymesh.py) | Blender 3.6 / 4.x | 在 Blender 中直接按物体名对应骨骼名一键导出 `_geo.json`（支持界面运行与命令行无头导出） |
| [optimize_gunpack.py](optimize_gunpack.py) | Python 3.9+（可选 `Pillow`、`ffmpeg`） | A+B+C 三级级联瘦身：诊断、重复图去重、主力/次要分级分辨率封顶与 `_n` 法线重归一化、安全 PNG→JPG、`_geo.json` 紧凑化、原生动画 `.json.gz` 压缩与跨 JSON 防断链自检 |
| [validate_and_pack.py](validate_and_pack.py) | Python 3.9+（可选 `Pillow`） | 枪包静态体检（JSON/BOM/`.json.gz`/贴图解码/跨 JSON 引用/索引/音效对齐）与一键规范打包 `.zip` |

### 可选依赖安装

若需使用 `optimize_gunpack.py` 的贴图缩放、法线重归一化与 PNG→JPG 功能，先安装 Pillow：

```bash
pip install Pillow
```

若需同时压缩 `.ogg` 音效，请确保本机已安装 `ffmpeg` 并加入系统 PATH。

---

## 常用一键命令速查（请将尖括号内的路径替换为你自己的路径）

### 1. OBJ 模型转 `poly_mesh` 并注入参照枪模板

```bash
python tools/obj_to_polymesh.py \
  --input <你的模型.obj> \
  --template <参照枪_geo.json> \
  --output <你的枪包>/assets/<命名空间>/geo_models/gun/<枪名>_geo.json \
  --strip-cubes
```

- 如果进游戏后贴图上下颠倒，加上 `--flip-v`。
- 如果希望曲面更圆润，加上 `--smooth-normals`。
- 如果 OBJ 导出前没有拆分组，想全部合并到 `gun` 骨骼，加上 `--bone gun`。

### 2. 从 Blender 直接导出 `poly_mesh`

- **界面运行**：在 Blender「脚本（Scripting）」工作区打开 `tools/blender_export_polymesh.py`，修改顶部的 `OUTPUT_PATH`（必填）与 `TEMPLATE_GEO_PATH` / `COLLECTION_NAME`（可选），点击运行。
- **命令行批量导出**：

```bash
blender -b <你的工程.blend> -P tools/blender_export_polymesh.py -- \
  --output <你的枪包>/assets/<命名空间>/geo_models/gun/<枪名>_geo.json \
  --template <参照枪_geo.json> \
  --collection <集合名> \
  --strip-cubes
```

### 3. 枪包过大时一键分析与安全瘦身

先预览体积分布与未引用贴图（不写入任何文件）：

```bash
python tools/optimize_gunpack.py --input <源枪包目录> --dry-run
```

执行推荐的一键安全瘦身（输出到新目录，绝不改动源目录）：

```bash
python tools/optimize_gunpack.py \
  --input <源枪包目录> \
  --output <优化后枪包目录> \
  --all
```

> `--all` 等效于 `--dedupe-textures --compact-geo --max-tex-size 1024 --secondary-tex-size 512 --png-to-jpg --gzip-native-json`：自动保护 `display/` 主贴图、透明贴图、labPBR 伴生组与 UI 图标不被误转 `.jpg`，对缩放后的 `_n.png` 法线图执行向量单位重归一化，将原生动画无损 GZIP 为 `.json.gz`（兼避 GeckoLib 4 全局扫描冲突），并在末尾自动完成全包跨 JSON 零断链校验。

### 4. 发布前静态体检并打包为规范 `.zip`

```bash
python tools/validate_and_pack.py \
  --input <优化后枪包目录> \
  --output <发布文件名>.zip \
  --sync-sounds
```
