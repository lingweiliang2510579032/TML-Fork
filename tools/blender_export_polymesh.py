#!/usr/bin/env python3
"""
通用 Blender -> TML-Fork poly_mesh (_geo.json) 一键导出脚本
==========================================================

适用版本：Blender 3.6 / 4.x

使用方式 A（直接在 Blender 界面运行）：
  1. 在 Blender 中对齐并拆好零件，把每个零件的对象名改为对应的 TaCZ 骨骼名
     （例如 gun、bolt、magazine、sight 等）。
  2. 打开 Blender 顶部「脚本（Scripting）」工作区，载入本脚本。
  3. 修改下方「创作者配置区」里的 OUTPUT_PATH（以及可选 TEMPLATE_GEO_PATH / COLLECTION_NAME）。
  4. 选中要导出的网格对象（或填写 COLLECTION_NAME），点击「运行脚本」。

使用方式 B（命令行无头批量导出）：
  blender -b <project.blend> -P tools/blender_export_polymesh.py -- ^
    --output <pack_dir>/assets/<namespace>/geo_models/gun/<id>_geo.json ^
    --template <template_geo.json> ^
    --collection <collection> ^
    --strip-cubes
"""

from __future__ import annotations

import argparse
import copy
import json
import math
import os
import sys
from typing import Dict, List, Optional, Tuple

try:
    import bpy  # type: ignore
except ImportError:
    print("[提示] 本脚本需在 Blender 内置 Python 环境中运行（脚本工作区或 blender -b -P ...）。")
    sys.exit(1)


# ============================================================================
# 创作者配置区（在 Blender 界面直接点「运行脚本」时，请先修改以下参数）
# ============================================================================
# [必填] 输出的 *_geo.json 路径（留空时需通过命令行 --output 传入）
OUTPUT_PATH = ""

# [可选] 参照枪 *_geo.json 路径；填写后会保留其中的定位骨（idle_view / iron_view / 手部挂点等）与 extras
TEMPLATE_GEO_PATH = ""

# [可选] 只导出指定集合内的全部网格对象；留空则导出当前在视图中选中的网格对象
COLLECTION_NAME = ""

# [可选] 是否删除模板骨骼上原有的方块 cubes（默认 False，与 --strip-cubes 参数保持一致）
STRIP_CUBES = False

# [可选] 坐标缩放倍率：Blender 默认 1 单位 = 1 格 = 16 Bedrock 像素；若已在像素尺度建模请改为 1.0
SCALE = 16.0

# [可选] 坐标系换算："zup_to_yup"（Blender 默认 Z 向上 -> Bedrock Y 向上）或 "raw"（不旋转轴）
AXIS_MODE = "zup_to_yup"

# [可选] 缩放后附加的 Bedrock 像素偏移量 (X, Y, Z)
PIXEL_OFFSET = (0.0, 0.0, 0.0)

# [可选] 进游戏如果贴图上下颠倒，将此项改为 True
FLIP_V = False

# [可选] 导出逐顶点平滑法线（曲面光影更圆润）
SMOOTH_NORMALS = False

# [可选] 物体未匹配到模板骨骼时，新建骨骼默认挂载的父骨
DEFAULT_PARENT_BONE = "gun"

# [可选] 坐标与 UV 保留小数位数（适当取整可大幅减小 JSON 体积且肉眼无差异）
POS_DECIMALS = 4
UV_DECIMALS = 5
NORM_DECIMALS = 4

# [可选] 无模板模式下的几何体名与贴图尺寸
DEFAULT_IDENTIFIER = "geometry.custom_gun"
DEFAULT_TEX_WIDTH = 1024
DEFAULT_TEX_HEIGHT = 1024


def _round_vec(vec: Tuple[float, ...], decimals: int) -> Tuple[float, ...]:
    out = []
    for v in vec:
        r = round(float(v), decimals)
        if r == 0.0:
            r = 0.0
        out.append(r)
    return tuple(out)


def _convert_point(
    x: float, y: float, z: float, axis_mode: str, scale: float, offset: Tuple[float, float, float]
) -> Tuple[float, float, float]:
    if axis_mode == "zup_to_yup":
        tx, ty, tz = x, z, -y
    else:
        tx, ty, tz = x, y, z
    return (tx * scale + offset[0], ty * scale + offset[1], tz * scale + offset[2])


def _convert_normal(nx: float, ny: float, nz: float, axis_mode: str) -> Tuple[float, float, float]:
    if axis_mode == "zup_to_yup":
        tx, ty, tz = nx, nz, -ny
    else:
        tx, ty, tz = nx, ny, nz
    length = math.sqrt(tx * tx + ty * ty + tz * tz)
    if length > 1e-8:
        return (tx / length, ty / length, tz / length)
    return (0.0, 1.0, 0.0)


def _extract_mesh_polymesh(
    obj,
    depsgraph,
    *,
    axis_mode: str,
    scale: float,
    offset: Tuple[float, float, float],
    flip_v: bool,
    smooth_normals: bool,
    pos_decimals: int,
    uv_decimals: int,
    norm_decimals: int,
) -> dict:
    eval_obj = obj.evaluated_get(depsgraph)
    mesh = eval_obj.to_mesh()
    try:
        mesh.calc_loop_triangles()
        world_mat = eval_obj.matrix_world
        normal_mat = world_mat.to_3x3().inverted_safe().transposed()
        uv_layer = mesh.uv_layers.active.data if mesh.uv_layers.active else None

        pos_map: Dict[Tuple[float, float, float], int] = {}
        uv_map: Dict[Tuple[float, float], int] = {}
        norm_map: Dict[Tuple[float, float, float], int] = {}

        out_positions: List[List[float]] = []
        out_uvs: List[List[float]] = []
        out_normals: List[List[float]] = []
        out_polys: List[List[List[int]]] = []

        def add_pos(p: Tuple[float, float, float]) -> int:
            key = _round_vec(p, pos_decimals)
            idx = pos_map.get(key)
            if idx is None:
                idx = len(out_positions)
                pos_map[key] = idx
                out_positions.append(list(key))
            return idx

        def add_uv(uv: Tuple[float, float]) -> int:
            key = _round_vec(uv, uv_decimals)
            idx = uv_map.get(key)
            if idx is None:
                idx = len(out_uvs)
                uv_map[key] = idx
                out_uvs.append(list(key))
            return idx

        def add_norm(n: Tuple[float, float, float]) -> int:
            key = _round_vec(n, norm_decimals)
            idx = norm_map.get(key)
            if idx is None:
                idx = len(out_normals)
                norm_map[key] = idx
                out_normals.append(list(key))
            return idx

        for tri in mesh.loop_triangles:
            tri_poly: List[List[int]] = []
            for vert_idx, loop_idx in zip(tri.vertices, tri.loops):
                co = world_mat @ mesh.vertices[vert_idx].co
                p_idx = add_pos(_convert_point(co.x, co.y, co.z, axis_mode, scale, offset))

                if uv_layer is not None:
                    uv_co = uv_layer[loop_idx].uv
                    u = float(uv_co.x)
                    v = 1.0 - float(uv_co.y) if flip_v else float(uv_co.y)
                    uv_idx = add_uv((u, v))
                else:
                    uv_idx = add_uv((0.0, 0.0))

                if smooth_normals:
                    raw_n = mesh.loops[loop_idx].normal
                else:
                    raw_n = tri.normal
                wn = normal_mat @ raw_n
                n_idx = add_norm(_convert_normal(wn.x, wn.y, wn.z, axis_mode))

                # TML-Fork PolyMesh 索引顺序：[posIdx, normIdx, uvIdx]
                tri_poly.append([p_idx, n_idx, uv_idx])

            if (
                tri_poly[0][0] != tri_poly[1][0]
                and tri_poly[1][0] != tri_poly[2][0]
                and tri_poly[0][0] != tri_poly[2][0]
            ):
                out_polys.append(tri_poly)

        if not out_normals:
            out_normals.append([0.0, 1.0, 0.0])
        if not out_uvs:
            out_uvs.append([0.0, 0.0])

        pm = {
            "normalized_uvs": True,
            "positions": out_positions,
            "normals": out_normals,
            "uvs": out_uvs,
            "polys": out_polys,
        }
        if smooth_normals:
            pm["smooth_normals"] = True
        return pm
    finally:
        eval_obj.to_mesh_clear()


def _parse_cli_args() -> argparse.Namespace:
    argv = sys.argv[sys.argv.index("--") + 1 :] if "--" in sys.argv else []
    parser = argparse.ArgumentParser(description="从 Blender 导出 TML-Fork poly_mesh *_geo.json")
    parser.add_argument("--output", "-o", default=OUTPUT_PATH, help="输出 *_geo.json 路径")
    parser.add_argument("--template", "-t", default=TEMPLATE_GEO_PATH, help="可选参照 *_geo.json 路径")
    parser.add_argument("--collection", "-c", default=COLLECTION_NAME, help="可选集合名（不填则导出选中物体）")
    parser.add_argument("--scale", type=float, default=SCALE, help="缩放倍率（默认 16.0）")
    parser.add_argument("--axis", choices=("zup_to_yup", "raw"), default=AXIS_MODE, help="坐标轴换算方式")
    parser.add_argument("--offset", type=float, nargs=3, default=list(PIXEL_OFFSET), metavar=("X", "Y", "Z"))
    parser.add_argument("--flip-v", action="store_true", default=FLIP_V, help="翻转 UV V 轴")
    parser.add_argument("--smooth-normals", action="store_true", default=SMOOTH_NORMALS, help="平滑法线")
    parser.add_argument("--strip-cubes", action="store_true", default=STRIP_CUBES, help="移除替换骨上的旧 cubes")
    parser.add_argument("--default-parent", default=DEFAULT_PARENT_BONE, help="新建骨骼的默认父骨名")
    parser.add_argument("--identifier", default=DEFAULT_IDENTIFIER, help="无模板时的 identifier")
    parser.add_argument("--pretty", action="store_true", help="格式化缩进输出 JSON")
    return parser.parse_args(argv)


def _default_skeleton(identifier: str) -> dict:
    return {
        "format_version": "1.12.0",
        "minecraft:geometry": [
            {
                "description": {
                    "identifier": identifier,
                    "texture_width": DEFAULT_TEX_WIDTH,
                    "texture_height": DEFAULT_TEX_HEIGHT,
                    "visible_bounds_width": 6,
                    "visible_bounds_height": 3,
                    "visible_bounds_offset": [0, 0.5, 0],
                },
                "bones": [
                    {"name": "root", "pivot": [0, 8, 8]},
                    {"name": "idle_view", "parent": "root", "pivot": [0, 11.5, 16]},
                    {"name": "iron_view", "parent": "root", "pivot": [0, 10.6, 13]},
                    {"name": "lefthand_pos", "parent": "root", "pivot": [-2, 6, 4]},
                    {"name": "righthand_pos", "parent": "root", "pivot": [2, 6, 10]},
                    {"name": "gun", "parent": "root", "pivot": [0, 8, 8]},
                    {"name": "muzzle_flash", "parent": "gun", "pivot": [0, 8.5, -10]},
                    {"name": "shell", "parent": "gun", "pivot": [1.0, 8.5, 5.0]},
                    {"name": "bolt", "parent": "gun", "pivot": [0, 8.5, 5.0]},
                    {"name": "magazine", "parent": "gun", "pivot": [0, 5.5, 6.0]},
                ],
            }
        ],
    }


def main() -> int:
    args = _parse_cli_args()
    if not args.output:
        print("[错误] 请先在脚本顶部填写 OUTPUT_PATH，或在命令行传入 --output <输出路径>。", file=sys.stderr)
        return 1

    if args.collection:
        col = bpy.data.collections.get(args.collection)
        if col is None:
            print(f"[错误] 找不到名为 '{args.collection}' 的 Blender 集合。", file=sys.stderr)
            return 1
        mesh_objects = [o for o in col.all_objects if o.type == "MESH"]
    else:
        mesh_objects = [o for o in bpy.context.selected_objects if o.type == "MESH"]

    if not mesh_objects:
        print("[错误] 未找到任何待导出的网格对象，请先选中物体或指定 --collection。", file=sys.stderr)
        return 1

    if args.template:
        with open(args.template, "r", encoding="utf-8-sig") as f:
            geo_root = copy.deepcopy(json.load(f))
    else:
        geo_root = _default_skeleton(args.identifier)

    bones = geo_root["minecraft:geometry"][0].setdefault("bones", [])
    bone_by_name = {b.get("name"): b for b in bones if isinstance(b, dict) and "name" in b}
    depsgraph = bpy.context.evaluated_depsgraph_get()
    offset = (args.offset[0], args.offset[1], args.offset[2])

    total_tris = 0
    for obj in mesh_objects:
        bone_name = obj.name.strip()
        pm = _extract_mesh_polymesh(
            obj,
            depsgraph,
            axis_mode=args.axis,
            scale=args.scale,
            offset=offset,
            flip_v=args.flip_v,
            smooth_normals=args.smooth_normals,
            pos_decimals=POS_DECIMALS,
            uv_decimals=UV_DECIMALS,
            norm_decimals=NORM_DECIMALS,
        )
        if not pm["polys"]:
            print(f"  - 跳过空网格对象: {bone_name}")
            continue

        target_bone = bone_by_name.get(bone_name)
        if target_bone is None:
            loc = obj.matrix_world.translation
            pivot = list(_round_vec(_convert_point(loc.x, loc.y, loc.z, args.axis, args.scale, offset), POS_DECIMALS))
            parent = args.default_parent if args.default_parent in bone_by_name else "root"
            target_bone = {"name": bone_name, "parent": parent, "pivot": pivot}
            bones.append(target_bone)
            bone_by_name[bone_name] = target_bone
            print(f"  + 新增骨骼 '{bone_name}' (父骨: {parent}, pivot: {pivot})")

        target_bone["poly_mesh"] = pm
        if args.strip_cubes and "cubes" in target_bone:
            del target_bone["cubes"]
        total_tris += len(pm["polys"])
        print(f"  ✓ 导出骨骼 '{bone_name}': {len(pm['positions'])} 顶点, {len(pm['polys'])} 三角面")

    out_dir = os.path.dirname(os.path.abspath(args.output))
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)
    with open(args.output, "w", encoding="utf-8", newline="\n") as f:
        if args.pretty:
            json.dump(geo_root, f, ensure_ascii=False, indent=2)
        else:
            json.dump(geo_root, f, ensure_ascii=False, separators=(",", ":"))

    print(f"[完成] 已导出 {args.output}（共 {len(mesh_objects)} 个对象, {total_tris} 三角面）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
