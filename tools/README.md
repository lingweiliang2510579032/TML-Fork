# TML-Fork `tools/` 脚本说明

本目录提供与模组资源格式配套的通用 Python / Blender 命令行脚本，具体配置字段见 [TML-Fork 使用与配置参考](../docs/GUNPACK_GUIDE.md)。

| 脚本 | 运行环境 | 用途 |
|---|---|---|
| [obj_to_polymesh.py](obj_to_polymesh.py) | Python 3.9+ | 将 `.obj` 转换为 `poly_mesh` `_geo.json` |
| [blender_export_polymesh.py](blender_export_polymesh.py) | Blender 3.6 / 4.x | 按对象名导出多骨骼 `poly_mesh` `_geo.json` |
| [optimize_gunpack.py](optimize_gunpack.py) | Python 3.9+（可选 `Pillow`、`ffmpeg`） | 资源包体积分析与批量处理 |
| [validate_and_pack.py](validate_and_pack.py) | Python 3.9+（可选 `Pillow`） | 静态校验与 `.zip` 打包 |

## 调用语法

```bash
# OBJ 转换
python tools/obj_to_polymesh.py --input <model.obj> --output <out_geo.json> [--template <template_geo.json>] [--bone <bone>] [--axis yup|zup|raw] [--scale 16.0] [--offset X Y Z] [--flip-v] [--smooth-normals] [--strip-cubes]

# Blender 导出
blender -b <project.blend> -P tools/blender_export_polymesh.py -- --output <out_geo.json> [--template <template_geo.json>] [--collection <collection>] [--axis zup_to_yup|raw] [--scale 16.0] [--flip-v] [--smooth-normals] [--strip-cubes]

# 体积分析与处理
python tools/optimize_gunpack.py --input <src_pack_dir> --dry-run
python tools/optimize_gunpack.py --input <src_pack_dir> --output <out_pack_dir> [--all]

# 校验与打包
python tools/validate_and_pack.py --input <pack_dir> --check-only
python tools/validate_and_pack.py --input <pack_dir> --output <archive>.zip [--sync-sounds] [--allow-warnings]
```

## 常用参数说明

| 参数 | 适用脚本 | 功能 |
|---|---|---|
| `--input` / `--output` | 全部（Blender 导出仅 `--output`） | 输入源路径与输出目标路径 |
| `--template` | `obj_to_polymesh` / `blender_export_polymesh` | 注入参照 `_geo.json`，保留定位骨骼与 `extras` 等既有配置 |
| `--bone` | `obj_to_polymesh` | 不按 OBJ 组拆分时，将整份模型合并写入指定骨骼 |
| `--collection` | `blender_export_polymesh` | 仅导出指定集合内的网格对象（缺省导出选中对象） |
| `--axis` / `--scale` / `--offset` | 两个导出脚本 | 坐标系换算（OBJ 默认 `yup`，Blender 默认 `zup_to_yup`）、缩放（默认 `16.0`，像素单位模型传 `1.0`）与像素偏移 |
| `--flip-v` | 两个导出脚本 | 导出时翻转 UV V 轴（`1 - v`） |
| `--smooth-normals` | 两个导出脚本 | 写入平滑法线标记（`1.20.1` `main` 分支生效，要求全三角面） |
| `--strip-cubes` | 两个导出脚本 | 移除被替换骨骼上原有的方块 `cubes` |
| `--dry-run` | `optimize_gunpack` | 仅打印体积统计与待处理清单，不写入文件 |
| `--all` | `optimize_gunpack` | 启用脚本默认批处理项（输出至 `--output` 新目录，不改动源目录） |
| `--check-only` | `validate_and_pack` | 仅执行静态校验（JSON/BOM/路径/引用/音效/贴图解码），不生成 `.zip` |
| `--sync-sounds` | `validate_and_pack` | 自动同步 `assets/<namespace>/tacz_sounds/` 与包根 `tacz_sounds/` 的 `.ogg` 文件 |
| `--allow-warnings` | `validate_and_pack` | 兼容保留参数（当前版本警告默认不阻断打包） |
