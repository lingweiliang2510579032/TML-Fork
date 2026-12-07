#!/usr/bin/env python3
"""
通用 OBJ 网格 -> TML-Fork poly_mesh (_geo.json) 转换与模板注入脚本
====================================================================

用途：
  将从 Blender / Blockbench / 3ds Max 等建模软件导出的 .obj 模型文件，
  转换为 TML-Fork 可直接渲染的 Bedrock poly_mesh 模型 JSON（*_geo.json）。

特点：
  - 纯 Python 3 标准库实现，无需安装第三方依赖。
  - 支持按 OBJ 对象名（o）或组名（g）自动拆分为多个骨骼，也支持合并到单个指定骨骼。
  - 支持 --template 参数，把转换好的网格直接注入到参照枪 *_geo.json 中，
    完整保留 root / idle_view / iron_view / lefthand_pos / righthand_pos / extras 等配置。
  - 自动执行顶点 / 法线 / UV 索引去重与坐标精度整理，减小最终 JSON 体积。

创作者使用前需自行替换的参数：
  - --input     你的 .obj 模型文件路径（必填）
  - --output    输出的 *_geo.json 文件路径（必填）
  - --template  可选：参照枪或已有枪械的 *_geo.json 路径（强烈推荐，用于保留定位骨）
  - --bone      可选：不按组拆分时，将整份模型合并写入该骨骼名（例如 gun）
  - --axis      坐标系转换：yup（默认，适合 Blender 默认导出的 OBJ）/ zup / raw
  - --scale     缩放倍率（默认 16.0，即 1 格 = 16 Bedrock 像素；若导出前已是像素单位请填 1.0）
  - --flip-v    若进游戏发现贴图上下颠倒，加上此参数翻转 UV 的 V 轴

使用示例：
  1) 将多部件 OBJ 注入参照枪模板（物体/组名需与模板骨骼名一致，如 gun、bolt、magazine）：
     python tools/obj_to_polymesh.py ^
       --input ./models/my_rifle.obj ^
       --template ./ref/reference_rifle_geo.json ^
       --output ./my_gunpack/assets/mypack/geo_models/gun/my_rifle_geo.json ^
       --strip-cubes

  2) 无模板从零生成单骨骼模型：
     python tools/obj_to_polymesh.py ^
       --input ./models/my_rifle.obj ^
       --output ./my_gunpack/assets/mypack/geo_models/gun/my_rifle_geo.json ^
       --bone gun --identifier geometry.my_rifle --tex-size 1024 1024
"""

from __future__ import annotations

import argparse
import copy
import json
import math
import os
import sys
from collections import defaultdict
from typing import Dict, List, Optional, Tuple


# ============================================================================
# 创作者默认参数区（不通过命令行传参时使用，可按需修改）
# ============================================================================
DEFAULT_SCALE = 16.0
DEFAULT_AXIS = "yup"          # 可选: "yup" | "zup" | "raw"
DEFAULT_OFFSET = (0.0, 0.0, 0.0)
DEFAULT_POS_DECIMALS = 4
DEFAULT_UV_DECIMALS = 5
DEFAULT_NORM_DECIMALS = 4
DEFAULT_TEX_WIDTH = 1024
DEFAULT_TEX_HEIGHT = 1024
DEFAULT_PARENT_BONE = "gun"


def _round_vec(vec: Tuple[float, ...], decimals: int) -> Tuple[float, ...]:
    out = []
    for v in vec:
        r = round(float(v), decimals)
        if r == 0.0:
            r = 0.0  # 消除 -0.0
        out.append(r)
    return tuple(out)


def _transform_pos(
    x: float, y: float, z: float, axis: str, scale: float, offset: Tuple[float, float, float]
) -> Tuple[float, float, float]:
    if axis == "zup":
        tx, ty, tz = x, z, -y
    else:
        # "yup" 与 "raw" 均保持 XYZ 轴顺序
        tx, ty, tz = x, y, z
    return (tx * scale + offset[0], ty * scale + offset[1], tz * scale + offset[2])


def _transform_norm(nx: float, ny: float, nz: float, axis: str) -> Tuple[float, float, float]:
    if axis == "zup":
        tx, ty, tz = nx, nz, -ny
    else:
        tx, ty, tz = nx, ny, nz
    length = math.sqrt(tx * tx + ty * ty + tz * tz)
    if length > 1e-8:
        return (tx / length, ty / length, tz / length)
    return (0.0, 1.0, 0.0)


def parse_obj(obj_path: str, merge_bone: Optional[str]) -> Tuple[
    List[Tuple[float, float, float]],
    List[Tuple[float, float]],
    List[Tuple[float, float, float]],
    Dict[str, List[List[Tuple[int, Optional[int], Optional[int]]]]],
]:
    """解析 Wavefront OBJ，返回全局顶点/UV/法线表及按骨骼分组的面列表。"""
    positions: List[Tuple[float, float, float]] = []
    uvs: List[Tuple[float, float]] = []
    normals: List[Tuple[float, float, float]] = []
    groups: Dict[str, List[List[Tuple[int, Optional[int], Optional[int]]]]] = defaultdict(list)

    current_group = merge_bone if merge_bone else "gun"

    with open(obj_path, "r", encoding="utf-8", errors="replace") as f:
        for line_no, raw_line in enumerate(f, start=1):
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split()
            tag = parts[0]

            if tag == "v" and len(parts) >= 4:
                positions.append((float(parts[1]), float(parts[2]), float(parts[3])))
            elif tag == "vt" and len(parts) >= 3:
                uvs.append((float(parts[1]), float(parts[2])))
            elif tag == "vn" and len(parts) >= 4:
                normals.append((float(parts[1]), float(parts[2]), float(parts[3])))
            elif tag in ("o", "g") and len(parts) >= 2 and not merge_bone:
                name = parts[1].strip()
                if name:
                    current_group = name
            elif tag == "f" and len(parts) >= 4:
                face_verts: List[Tuple[int, Optional[int], Optional[int]]] = []
                for token in parts[1:]:
                    sub = token.split("/")
                    vi = int(sub[0])
                    vi = vi - 1 if vi > 0 else len(positions) + vi

                    ti: Optional[int] = None
                    if len(sub) >= 2 and sub[1]:
                        ti_raw = int(sub[1])
                        ti = ti_raw - 1 if ti_raw > 0 else len(uvs) + ti_raw

                    ni: Optional[int] = None
                    if len(sub) >= 3 and sub[2]:
                        ni_raw = int(sub[2])
                        ni = ni_raw - 1 if ni_raw > 0 else len(normals) + ni_raw

                    if vi < 0 or vi >= len(positions):
                        raise ValueError(f"OBJ 第 {line_no} 行顶点索引越界: {token}")
                    face_verts.append((vi, ti, ni))

                # 统一按三角扇拆分为三角面（兼容平面着色与 smooth_normals 平滑着色）
                v0 = face_verts[0]
                for i in range(1, len(face_verts) - 1):
                    groups[current_group].append([v0, face_verts[i], face_verts[i + 1]])

    return positions, uvs, normals, groups


def build_polymesh_dict(
    raw_positions: List[Tuple[float, float, float]],
    raw_uvs: List[Tuple[float, float]],
    raw_normals: List[Tuple[float, float, float]],
    faces: List[List[Tuple[int, Optional[int], Optional[int]]]],
    *,
    axis: str,
    scale: float,
    offset: Tuple[float, float, float],
    flip_v: bool,
    smooth_normals: bool,
    pos_decimals: int,
    uv_decimals: int,
    norm_decimals: int,
) -> dict:
    """将单个骨骼的面列表去重并编码为 TML-Fork poly_mesh 对象。"""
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

    default_norm = (0.0, 1.0, 0.0)
    default_uv = (0.0, 0.0)

    for tri in faces:
        poly_indices: List[List[int]] = []
        for vi, ti, ni in tri:
            px, py, pz = raw_positions[vi]
            p_idx = add_pos(_transform_pos(px, py, pz, axis, scale, offset))

            if ti is not None and 0 <= ti < len(raw_uvs):
                u, v = raw_uvs[ti]
                if flip_v:
                    v = 1.0 - v
                uv_idx = add_uv((u, v))
            else:
                uv_idx = add_uv(default_uv)

            if ni is not None and 0 <= ni < len(raw_normals):
                nx, ny, nz = raw_normals[ni]
                n_idx = add_norm(_transform_norm(nx, ny, nz, axis))
            else:
                n_idx = add_norm(default_norm)

            # TML-Fork PolyMesh.java 索引顺序固定为 [posIdx, normIdx, uvIdx]
            poly_indices.append([p_idx, n_idx, uv_idx])

        # 跳过退化三角形（任意两个顶点索引重合）
        if (
            poly_indices[0][0] != poly_indices[1][0]
            and poly_indices[1][0] != poly_indices[2][0]
            and poly_indices[0][0] != poly_indices[2][0]
        ):
            out_polys.append(poly_indices)

    if not out_normals:
        out_normals.append([0.0, 1.0, 0.0])
    if not out_uvs:
        out_uvs.append([0.0, 0.0])

    result = {
        "normalized_uvs": True,
        "positions": out_positions,
        "normals": out_normals,
        "uvs": out_uvs,
        "polys": out_polys,
    }
    if smooth_normals:
        result["smooth_normals"] = True
    return result


def build_skeleton_template(identifier: str, tex_w: int, tex_h: int) -> dict:
    """无模板时生成最小可用的 TaCZ 枪械骨架，创作者后续可在 Blockbench 微调定位骨。"""
    return {
        "format_version": "1.12.0",
        "minecraft:geometry": [
            {
                "description": {
                    "identifier": identifier,
                    "texture_width": tex_w,
                    "texture_height": tex_h,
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
    parser = argparse.ArgumentParser(
        description="将 Wavefront .obj 网格转换为 TML-Fork poly_mesh (_geo.json)，支持模板注入。"
    )
    parser.add_argument("--input", "-i", required=True, help="输入 .obj 文件路径")
    parser.add_argument("--output", "-o", required=True, help="输出 *_geo.json 文件路径")
    parser.add_argument(
        "--template",
        "-t",
        default="",
        help="可选：参照枪或现有枪械 *_geo.json 路径（保留定位骨与 extras）",
    )
    parser.add_argument(
        "--bone",
        default="",
        help="可选：忽略 OBJ 内部组名，把全部网格合并写入该骨骼名（例如 gun）",
    )
    parser.add_argument(
        "--default-parent",
        default=DEFAULT_PARENT_BONE,
        help=f"当 OBJ 组名不在模板中时，自动新建骨骼并挂在此父骨下（默认: {DEFAULT_PARENT_BONE}）",
    )
    parser.add_argument(
        "--axis",
        choices=("yup", "zup", "raw"),
        default=DEFAULT_AXIS,
        help="输入 OBJ 坐标系（yup=默认Y向上，zup=Blender原始Z向上，raw=原样不旋转）",
    )
    parser.add_argument(
        "--scale",
        type=float,
        default=DEFAULT_SCALE,
        help=f"坐标缩放倍率（默认 {DEFAULT_SCALE}，即 1 格 = 16 像素；若已是像素坐标请设 1.0）",
    )
    parser.add_argument(
        "--offset",
        type=float,
        nargs=3,
        default=list(DEFAULT_OFFSET),
        metavar=("X", "Y", "Z"),
        help="缩放后追加的 Bedrock 像素偏移量（默认 0 0 0）",
    )
    parser.add_argument(
        "--flip-v",
        action="store_true",
        help="翻转 UV 的 V 轴（v = 1 - v）。仅当进游戏发现贴图上下颠倒时启用",
    )
    parser.add_argument(
        "--smooth-normals",
        action="store_true",
        help="写入 smooth_normals: true 以启用逐顶点平滑着色",
    )
    parser.add_argument(
        "--strip-cubes",
        action="store_true",
        help="注入模板时，删除被写入 poly_mesh 的骨骼上原有的 cubes 占位方块",
    )
    parser.add_argument(
        "--identifier",
        default="geometry.custom_gun",
        help="无模板模式下的几何体 identifier（默认 geometry.custom_gun）",
    )
    parser.add_argument(
        "--tex-size",
        type=int,
        nargs=2,
        default=[DEFAULT_TEX_WIDTH, DEFAULT_TEX_HEIGHT],
        metavar=("W", "H"),
        help="无模板模式下的贴图宽高（默认 1024 1024）",
    )
    parser.add_argument("--pos-decimals", type=int, default=DEFAULT_POS_DECIMALS, help="顶点小数位数")
    parser.add_argument("--uv-decimals", type=int, default=DEFAULT_UV_DECIMALS, help="UV 小数位数")
    parser.add_argument("--norm-decimals", type=int, default=DEFAULT_NORM_DECIMALS, help="法线小数位数")
    parser.add_argument(
        "--pretty",
        action="store_true",
        help="以缩进格式化输出 JSON（默认紧凑输出以节省枪包体积）",
    )

    args = parser.parse_args()

    if not os.path.isfile(args.input):
        print(f"[错误] 找不到输入 OBJ 文件: {args.input}", file=sys.stderr)
        return 1

    merge_bone = args.bone.strip() or None
    raw_pos, raw_uv, raw_norm, groups = parse_obj(args.input, merge_bone)
    if not groups:
        print("[错误] OBJ 文件中未解析到任何有效面（f）。", file=sys.stderr)
        return 1

    if args.template:
        if not os.path.isfile(args.template):
            print(f"[错误] 找不到模板 JSON 文件: {args.template}", file=sys.stderr)
            return 1
        with open(args.template, "r", encoding="utf-8-sig") as f:
            geo_root = json.load(f)
        geo_root = copy.deepcopy(geo_root)
    else:
        geo_root = build_skeleton_template(args.identifier, args.tex_size[0], args.tex_size[1])

    geoms = geo_root.get("minecraft:geometry")
    if not isinstance(geoms, list) or not geoms:
        print("[错误] 模板 JSON 缺少有效的 minecraft:geometry 数组。", file=sys.stderr)
        return 1

    bones = geoms[0].setdefault("bones", [])
    bone_by_name = {b.get("name"): b for b in bones if isinstance(b, dict) and "name" in b}

    total_tris = 0
    total_verts = 0
    offset = (args.offset[0], args.offset[1], args.offset[2])

    for bone_name, faces in groups.items():
        if not faces:
            continue
        pm = build_polymesh_dict(
            raw_pos,
            raw_uv,
            raw_norm,
            faces,
            axis=args.axis,
            scale=args.scale,
            offset=offset,
            flip_v=args.flip_v,
            smooth_normals=args.smooth_normals,
            pos_decimals=args.pos_decimals,
            uv_decimals=args.uv_decimals,
            norm_decimals=args.norm_decimals,
        )
        if not pm["polys"]:
            continue

        target_bone = bone_by_name.get(bone_name)
        if target_bone is None:
            parent_name = args.default_parent if args.default_parent in bone_by_name else "root"
            pivot = [0.0, 0.0, 0.0]
            if parent_name in bone_by_name and "pivot" in bone_by_name[parent_name]:
                pivot = list(bone_by_name[parent_name]["pivot"])
            target_bone = {"name": bone_name, "parent": parent_name, "pivot": pivot}
            bones.append(target_bone)
            bone_by_name[bone_name] = target_bone
            print(f"  + 新增骨骼 '{bone_name}'（父骨: {parent_name}）")

        target_bone["poly_mesh"] = pm
        if args.strip_cubes and "cubes" in target_bone:
            del target_bone["cubes"]

        tri_count = len(pm["polys"])
        vert_count = len(pm["positions"])
        total_tris += tri_count
        total_verts += vert_count
        print(f"  ✓ 骨骼 '{bone_name}': {vert_count} 顶点, {tri_count} 三角面")

    out_dir = os.path.dirname(os.path.abspath(args.output))
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)

    with open(args.output, "w", encoding="utf-8", newline="\n") as f:
        if args.pretty:
            json.dump(geo_root, f, ensure_ascii=False, indent=2)
        else:
            json.dump(geo_root, f, ensure_ascii=False, separators=(",", ":"))

    size_kb = os.path.getsize(args.output) / 1024.0
    print(
        f"[完成] 已生成 {args.output}（共 {len(groups)} 组, {total_verts} 顶点, {total_tris} 三角面, {size_kb:.1f} KB）"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
