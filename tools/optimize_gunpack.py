#!/usr/bin/env python3
"""
通用 TML-Fork / TaCZ 枪包体积瘦身与性能优化脚本
================================================

用途：
  针对体积过大（例如 200 MB ~ 500 MB+）的网格枪包，提供一套安全、可预览、
  无损或近无损的综合瘦身方案：
    1. 体积结构诊断与最大文件排行（--dry-run 即可查看，不写入任何文件）。
    2. 扫描未被任何 JSON 引用的孤立贴图（默认仅列出，显式传 --prune-unused 才删除）。
    3. 按 SHA-256 去重完全相同的贴图并自动重写引用（--dedupe-textures）。
    4. 按上限等比缩小超大贴图，并对 _n.png 法线贴图自动重新单位归一化（--max-tex-size）。
    5. 安全将 TML-Fork 管辖的纯不透明大 PNG 转为高质量 4:4:4 JPEG，并自动把对应引用
       改写为 TML-Fork 原生识别的完整路径 "<ns>:textures/.../<name>.jpg"（--png-to-jpg）。
       * 自动保护 display/ 引用的贴图、带透明通道贴图、labPBR 伴生组、法线/通道图与 UI 图标，
         绝不破坏 TaCZ 原生加载与光影表现。
    6. 对其余保留的 PNG 执行无损压缩（仅确实变小时替换）。
    7. 对 *_geo.json 的 poly_mesh 执行坐标精度整理、顶点/法线/UV 索引去重与紧凑化（--compact-geo）。
    8. 检查双份 tacz_sounds/ 音效并可选调用本机 ffmpeg 重编码压缩（--optimize-audio）。

环境依赖：
  - 基础功能（体积诊断、重复贴图去重、未引用贴图扫描、_geo.json 紧凑化）：仅需 Python 3.9+ 标准库。
  - 贴图缩放、法线重归一化、PNG 优化与 PNG->JPG 转换：需安装 Pillow（pip install Pillow）。
  - 可选音频重编码（--optimize-audio）：需系统 PATH 中存在 ffmpeg。

创作者使用前需自行替换的参数：
  - --input   你的源枪包文件夹路径（必填，不会被修改）
  - --output  优化后输出的新枪包文件夹路径（--dry-run 模式下可不填）

常用命令示例：
  1) 先预览体积大头与预计优化项（不修改任何文件）：
     python tools/optimize_gunpack.py --input ./my_gunpack --dry-run

  2) 一键执行推荐综合瘦身并输出到新目录：
     python tools/optimize_gunpack.py --input ./my_gunpack --output ./my_gunpack_opt --all

  3) 精细控制贴图上限与 JPEG 品质：
     python tools/optimize_gunpack.py ^
       --input ./my_gunpack --output ./my_gunpack_opt ^
       --dedupe-textures --compact-geo --max-tex-size 1024 ^
       --png-to-jpg --jpg-quality 92 --jpg-min-kb 150
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import math
import os
import re
import shutil
import subprocess
import sys
from collections import defaultdict
from typing import Any, Dict, List, Optional, Set, Tuple

try:
    from PIL import Image, ImageFile  # type: ignore

    ImageFile.MAXBLOCK = max(getattr(ImageFile, "MAXBLOCK", 65536), 8 * 1024 * 1024)
    HAS_PILLOW = True
except ImportError:
    HAS_PILLOW = False


# ============================================================================
# 创作者默认参数区（可通过命令行覆盖）
# ============================================================================
DEFAULT_MAX_TEX_SIZE = 1024     # 超大贴图单边像素上限（0 表示不缩放）
DEFAULT_JPG_QUALITY = 92        # JPEG 质量（建议 90 ~ 95，配合 4:4:4 几乎无肉眼色差）
DEFAULT_JPG_MIN_KB = 150        # 仅大于该体积（KB）的不透明 PNG 才尝试转 JPG
DEFAULT_POS_DECIMALS = 4        # poly_mesh 顶点坐标小数位
DEFAULT_UV_DECIMALS = 5         # poly_mesh UV 小数位
DEFAULT_NORM_DECIMALS = 4       # poly_mesh 法线小数位
DEFAULT_AUDIO_QUALITY = 4       # ffmpeg libvorbis 品质（-q:a，建议 3 ~ 5）

RL_PATTERN = re.compile(r"^[a-z0-9_.-]+:[a-z0-9_./-]+$")
PROTECTED_PATH_HINTS = ("/hud/", "/slot/", "/gui/", "/icon", "/flash/", "/crosshair")
PROTECTED_STEM_SUFFIXES = (
    "_n",
    "_s",
    "_orm",
    "_rma",
    "_arm",
    "_normal",
    "_roughness",
    "_metallic",
    "_ao",
    "_mask",
    "_alpha",
)
NORMAL_STEM_SUFFIXES = ("_n", "_normal")
IMAGE_EXTS = (".png", ".jpg", ".jpeg")


def fmt_mb(num_bytes: int) -> str:
    return f"{num_bytes / (1024.0 * 1024.0):.2f} MB"


def rel_posix(path: str, root: str) -> str:
    return os.path.relpath(path, root).replace("\\", "/")


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def strip_json_comments(raw: str) -> str:
    out: List[str] = []
    in_str = False
    in_line = False
    in_block = False
    i = 0
    n = len(raw)
    while i < n:
        c = raw[i]
        nxt = raw[i + 1] if i + 1 < n else ""
        if in_line:
            if c == "\n":
                in_line = False
                out.append(c)
            i += 1
            continue
        if in_block:
            if c == "*" and nxt == "/":
                in_block = False
                i += 2
            else:
                i += 1
            continue
        if in_str:
            out.append(c)
            if c == "\\" and i + 1 < n:
                out.append(raw[i + 1])
                i += 2
                continue
            if c == '"':
                in_str = False
            i += 1
            continue
        if c == '"':
            in_str = True
            out.append(c)
            i += 1
            continue
        if c == "/" and nxt == "/":
            in_line = True
            i += 2
            continue
        if c == "/" and nxt == "*":
            in_block = True
            i += 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def load_json_lenient(path: str) -> Optional[Any]:
    try:
        text = open(path, "r", encoding="utf-8-sig").read()
        return json.loads(strip_json_comments(text))
    except Exception:
        return None


def iter_strings(obj: Any):
    if isinstance(obj, str):
        yield obj
    elif isinstance(obj, list):
        for item in obj:
            yield from iter_strings(item)
    elif isinstance(obj, dict):
        for v in obj.values():
            yield from iter_strings(v)


def rewrite_strings(obj: Any, replacer) -> Tuple[Any, int]:
    if isinstance(obj, str):
        new_val = replacer(obj)
        return (new_val, 1 if new_val != obj else 0)
    if isinstance(obj, list):
        changed = 0
        out_list = []
        for item in obj:
            nv, c = rewrite_strings(item, replacer)
            out_list.append(nv)
            changed += c
        return out_list, changed
    if isinstance(obj, dict):
        changed = 0
        out_dict = {}
        for k, v in obj.items():
            nv, c = rewrite_strings(v, replacer)
            out_dict[k] = nv
            changed += c
        return out_dict, changed
    return obj, 0


def parse_tex_rel_from_string(s: str, existing_textures: Set[str]) -> Optional[str]:
    """将 JSON 中的贴图引用字符串解析为包内相对路径 assets/<ns>/textures/..."""
    s = s.strip()
    if not RL_PATTERN.match(s):
        return None
    ns, path = s.split(":", 1)
    path = path.lstrip("/")
    if not path:
        return None

    candidates: List[str] = []
    lower = path.lower()
    if path.startswith("textures/"):
        if lower.endswith(IMAGE_EXTS):
            candidates.append(f"assets/{ns}/{path}")
        else:
            for ext in IMAGE_EXTS:
                candidates.append(f"assets/{ns}/{path}{ext}")
    else:
        if lower.endswith(IMAGE_EXTS):
            candidates.append(f"assets/{ns}/textures/{path}")
        else:
            for ext in IMAGE_EXTS:
                candidates.append(f"assets/{ns}/textures/{path}{ext}")

    for cand in candidates:
        if cand in existing_textures:
            return cand
    return None


def tex_rel_to_full_rl(rel_tex: str) -> str:
    """assets/<ns>/textures/foo/bar.jpg -> <ns>:textures/foo/bar.jpg"""
    parts = rel_tex.split("/", 2)
    return f"{parts[1]}:{parts[2]}"


def tex_rel_to_short_id(rel_tex: str) -> str:
    """assets/<ns>/textures/foo/bar.png -> <ns>:foo/bar"""
    parts = rel_tex.split("/", 3)
    ns = parts[1]
    sub = parts[3]
    stem, _ = os.path.splitext(sub)
    return f"{ns}:{stem}"


def analyze_pack(pack_root: str) -> Tuple[int, Dict[str, Tuple[int, int]], List[Tuple[int, str]]]:
    total = 0
    by_ext: Dict[str, List[int]] = defaultdict(lambda: [0, 0])
    all_files: List[Tuple[int, str]] = []
    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            fp = os.path.join(dp, fn)
            sz = os.path.getsize(fp)
            total += sz
            ext = os.path.splitext(fn)[1].lower() or "(无后缀)"
            by_ext[ext][0] += 1
            by_ext[ext][1] += sz
            all_files.append((sz, rel_posix(fp, pack_root)))
    all_files.sort(reverse=True)
    return total, {k: (v[0], v[1]) for k, v in by_ext.items()}, all_files


def collect_pack_textures_and_refs(pack_root: str) -> Tuple[
    Set[str],
    Dict[str, Set[str]],
    Set[str],
    Set[str],
]:
    """扫描全包贴图与所有 JSON 的引用关系，区分 TaCZ 原生 display 保护图与 TML 管辖图。"""
    existing_textures: Set[str] = set()
    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            rel = rel_posix(os.path.join(dp, fn), pack_root)
            if rel.startswith("assets/") and "/textures/" in rel and rel.lower().endswith(IMAGE_EXTS):
                existing_textures.add(rel)

    refs_by_tex: Dict[str, Set[str]] = defaultdict(set)
    display_protected: Set[str] = set()
    tml_referenced: Set[str] = set()

    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            if not fn.lower().endswith(".json"):
                continue
            fp = os.path.join(dp, fn)
            rel_json = rel_posix(fp, pack_root)
            data = load_json_lenient(fp)
            if data is None:
                continue

            is_tml_json = (
                "/geo_models/" in rel_json
                or "/tml/" in rel_json
                or "/nzm_presentations/" in rel_json
                or "/native_materials/" in rel_json
            )
            for s in iter_strings(data):
                tex_rel = parse_tex_rel_from_string(s, existing_textures)
                if tex_rel is None:
                    continue
                refs_by_tex[tex_rel].add(rel_json)
                if is_tml_json:
                    tml_referenced.add(tex_rel)
                else:
                    # 凡是被 display/、models/、data/ 等非 TML 专用 JSON 引用的贴图均保护为 PNG
                    display_protected.add(tex_rel)

    # 自动关联并保护 labPBR 伴生贴图（_n.png / _s.png）
    for tex_rel in list(refs_by_tex.keys()):
        stem, ext = os.path.splitext(tex_rel)
        if ext.lower() != ".png":
            continue
        for suffix in ("_n.png", "_s.png"):
            comp = stem + suffix
            if comp in existing_textures:
                refs_by_tex[comp].add(f"<labPBR:{tex_rel}>")
                display_protected.add(tex_rel)
                display_protected.add(comp)

    return existing_textures, refs_by_tex, display_protected, tml_referenced


def is_normal_map(rel_tex: str) -> bool:
    stem = os.path.splitext(os.path.basename(rel_tex))[0].lower()
    return any(stem.endswith(suf) for suf in NORMAL_STEM_SUFFIXES)


def is_protected_from_resize(rel_tex: str) -> bool:
    low = rel_tex.lower()
    return any(hint in low for hint in PROTECTED_PATH_HINTS)


def is_protected_from_jpg(rel_tex: str, display_protected: Set[str], tml_referenced: Set[str]) -> bool:
    low = rel_tex.lower()
    if not low.endswith(".png"):
        return True
    if rel_tex in display_protected:
        return True
    if rel_tex not in tml_referenced:
        return True
    if any(hint in low for hint in PROTECTED_PATH_HINTS):
        return True
    stem = os.path.splitext(os.path.basename(rel_tex))[0].lower()
    if any(stem.endswith(suf) for suf in PROTECTED_STEM_SUFFIXES):
        return True
    return False


def renormalize_normal_image(img: "Image.Image") -> "Image.Image":
    """对缩放后的切线空间法线贴图执行 RGB 向量单位重归一化，保留 Alpha 通道。"""
    has_alpha = img.mode in ("RGBA", "LA")
    work = img.convert("RGBA" if has_alpha else "RGB")
    pixels = list(work.get_flattened_data() if hasattr(work, "get_flattened_data") else work.getdata())
    fixed = []
    for px in pixels:
        r, g, b = px[0], px[1], px[2]
        nx = (r / 255.0) * 2.0 - 1.0
        ny = (g / 255.0) * 2.0 - 1.0
        nz = (b / 255.0) * 2.0 - 1.0
        length = math.sqrt(nx * nx + ny * ny + nz * nz)
        if length > 1e-6:
            nx /= length
            ny /= length
            nz /= length
        else:
            nx, ny, nz = 0.0, 0.0, 1.0
        nr = max(0, min(255, int(round((nx * 0.5 + 0.5) * 255.0))))
        ng = max(0, min(255, int(round((ny * 0.5 + 0.5) * 255.0))))
        nb = max(0, min(255, int(round((nz * 0.5 + 0.5) * 255.0))))
        if has_alpha:
            fixed.append((nr, ng, nb, px[3]))
        else:
            fixed.append((nr, ng, nb))
    out = Image.new(work.mode, work.size)
    out.putdata(fixed)
    return out


def encode_jpeg_bytes(img: "Image.Image", quality: int) -> bytes:
    """将图片编码为高质量 4:4:4 JPEG，自动按分辨率放宽 MAXBLOCK 避免大图溢出。"""
    rgb = img.convert("RGB")
    w, h = rgb.size
    ImageFile.MAXBLOCK = max(getattr(ImageFile, "MAXBLOCK", 65536), w * h * 4)
    buf = io.BytesIO()
    try:
        rgb.save(buf, format="JPEG", quality=quality, subsampling=0, optimize=True)
    except OSError:
        buf = io.BytesIO()
        rgb.save(buf, format="JPEG", quality=quality, subsampling=0, optimize=False)
    return buf.getvalue()


def image_is_fully_opaque(img: "Image.Image") -> bool:
    if img.mode in ("RGB", "L"):
        return True
    rgba = img.convert("RGBA")
    alpha_band = rgba.getchannel("A")
    lo, _ = alpha_band.getextrema()
    return lo == 255


def compact_polymesh_in_place(pm: dict, pos_dec: int, uv_dec: int, norm_dec: int) -> bool:
    """对单个 poly_mesh 对象执行坐标取整、顶点/法线/UV 去重并重映射 polys 索引。"""
    if not isinstance(pm, dict):
        return False
    positions = pm.get("positions")
    normals = pm.get("normals")
    uvs = pm.get("uvs")
    polys = pm.get("polys")
    if not (isinstance(positions, list) and isinstance(normals, list) and isinstance(uvs, list) and isinstance(polys, list)):
        return False

    def round_item(vals: List[float], dec: int) -> Tuple[float, ...]:
        res = []
        for v in vals:
            r = round(float(v), dec)
            res.append(0.0 if r == 0.0 else r)
        return tuple(res)

    pos_map: Dict[Tuple[float, ...], int] = {}
    norm_map: Dict[Tuple[float, ...], int] = {}
    uv_map: Dict[Tuple[float, ...], int] = {}
    new_pos: List[List[float]] = []
    new_norm: List[List[float]] = []
    new_uv: List[List[float]] = []

    pos_remap: Dict[int, int] = {}
    norm_remap: Dict[int, int] = {}
    uv_remap: Dict[int, int] = {}

    new_polys: List[List[List[int]]] = []
    for poly in polys:
        if not isinstance(poly, list) or len(poly) < 3:
            continue
        np_poly = []
        valid = True
        for vert in poly:
            if not isinstance(vert, list) or len(vert) < 3:
                valid = False
                break
            pi, ni, ui = int(vert[0]), int(vert[1]), int(vert[2])
            if not (0 <= pi < len(positions) and 0 <= ni < len(normals) and 0 <= ui < len(uvs)):
                valid = False
                break

            if pi not in pos_remap:
                pk = round_item(positions[pi], pos_dec)
                if pk not in pos_map:
                    pos_map[pk] = len(new_pos)
                    new_pos.append(list(pk))
                pos_remap[pi] = pos_map[pk]

            if ni not in norm_remap:
                nk = round_item(normals[ni], norm_dec)
                if nk not in norm_map:
                    norm_map[nk] = len(new_norm)
                    new_norm.append(list(nk))
                norm_remap[ni] = norm_map[nk]

            if ui not in uv_remap:
                uk = round_item(uvs[ui], uv_dec)
                if uk not in uv_map:
                    uv_map[uk] = len(new_uv)
                    new_uv.append(list(uk))
                uv_remap[ui] = uv_map[uk]

            np_poly.append([pos_remap[pi], norm_remap[ni], uv_remap[ui]])
        if valid:
            new_polys.append(np_poly)

    if not new_norm:
        new_norm.append([0.0, 1.0, 0.0])
    if not new_uv:
        new_uv.append([0.0, 0.0])

    pm["positions"] = new_pos
    pm["normals"] = new_norm
    pm["uvs"] = new_uv
    pm["polys"] = new_polys
    return True


def compact_geo_files(pack_root: str, pos_dec: int, uv_dec: int, norm_dec: int) -> Tuple[int, int]:
    files_changed = 0
    bytes_saved = 0
    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            if not fn.lower().endswith(".json"):
                continue
            fp = os.path.join(dp, fn)
            rel = rel_posix(fp, pack_root)
            if "/geo_models/" not in rel and "/tml/" not in rel:
                continue
            data = load_json_lenient(fp)
            if not isinstance(data, dict) or "minecraft:geometry" not in data:
                continue
            geoms = data.get("minecraft:geometry")
            if not isinstance(geoms, list):
                continue

            touched = False
            for geom in geoms:
                if not isinstance(geom, dict):
                    continue
                for bone in geom.get("bones", []):
                    if not isinstance(bone, dict):
                        continue
                    if "poly_mesh" in bone and isinstance(bone["poly_mesh"], dict):
                        pm = bone["poly_mesh"]
                        # 跳过带蒙皮权重的网格以免改变顶点索引与权重数组一一对应关系
                        if "skin" not in pm and "weighted_batches" not in pm:
                            touched |= compact_polymesh_in_place(pm, pos_dec, uv_dec, norm_dec)

            orig_size = os.path.getsize(fp)
            serialized = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
            if touched or len(serialized) < orig_size:
                with open(fp, "wb") as f:
                    f.write(serialized)
                files_changed += 1
                bytes_saved += orig_size - len(serialized)
    return files_changed, bytes_saved


def rewrite_json_texture_refs(pack_root: str, replacements: Dict[str, str], restrict_to_tml: bool) -> int:
    """将 JSON 中的旧贴图路径替换为新贴图路径。"""
    if not replacements:
        return 0
    existing_keys = set(replacements.keys())
    total_edits = 0

    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            if not fn.lower().endswith(".json"):
                continue
            fp = os.path.join(dp, fn)
            rel_json = rel_posix(fp, pack_root)
            is_tml_json = (
                "/geo_models/" in rel_json
                or "/tml/" in rel_json
                or "/nzm_presentations/" in rel_json
                or "/native_materials/" in rel_json
            )
            if restrict_to_tml and not is_tml_json:
                continue

            data = load_json_lenient(fp)
            if data is None:
                continue

            def _replace(s: str) -> str:
                matched = parse_tex_rel_from_string(s, existing_keys)
                if matched is None:
                    return s
                new_rel = replacements[matched]
                if new_rel.lower().endswith((".jpg", ".jpeg")):
                    # TML-Fork 加载 JPG 时要求完整资源路径 "<ns>:textures/.../<name>.jpg"
                    return tex_rel_to_full_rl(new_rel)
                # 保留同扩展名 PNG：按原写法风格（完整路径或短 ID）回写
                if ":textures/" in s:
                    return tex_rel_to_full_rl(new_rel)
                return tex_rel_to_short_id(new_rel)

            new_data, count = rewrite_strings(data, _replace)
            if count > 0:
                with open(fp, "w", encoding="utf-8", newline="\n") as f:
                    json.dump(new_data, f, ensure_ascii=False, separators=(",", ":"))
                total_edits += count
    return total_edits


def optimize_audio_files(pack_root: str, quality: int) -> Tuple[int, int]:
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        print("[跳过] 未检测到 ffmpeg，跳过 --optimize-audio 音频重编码。")
        return 0, 0

    # 先找出主目录 assets/<ns>/tacz_sounds 下的 .ogg，再同步到包根 tacz_sounds/
    converted = 0
    saved = 0
    ogg_files: List[str] = []
    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            if fn.lower().endswith(".ogg"):
                rel = rel_posix(os.path.join(dp, fn), pack_root)
                if rel.startswith("assets/") and "/tacz_sounds/" in rel:
                    ogg_files.append(os.path.join(dp, fn))

    for fp in ogg_files:
        orig_sz = os.path.getsize(fp)
        tmp_out = fp + ".opt.ogg"
        cmd = [
            ffmpeg,
            "-y",
            "-loglevel",
            "error",
            "-i",
            fp,
            "-ar",
            "44100",
            "-c:a",
            "libvorbis",
            "-q:a",
            str(quality),
            tmp_out,
        ]
        res = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        if res.returncode == 0 and os.path.isfile(tmp_out):
            new_sz = os.path.getsize(tmp_out)
            if new_sz < orig_sz * 0.95:
                os.replace(tmp_out, fp)
                converted += 1
                saved += orig_sz - new_sz
                # 同步覆盖包根 tacz_sounds/ 对应文件
                rel = rel_posix(fp, pack_root)
                sub = rel.split("/tacz_sounds/", 1)[1]
                root_copy = os.path.join(pack_root, "tacz_sounds", sub.replace("/", os.sep))
                if os.path.isfile(root_copy):
                    saved += max(0, os.path.getsize(root_copy) - new_sz)
                    shutil.copy2(fp, root_copy)
            else:
                os.remove(tmp_out)
        elif os.path.isfile(tmp_out):
            os.remove(tmp_out)
    return converted, saved


def main() -> int:
    parser = argparse.ArgumentParser(
        description="TML-Fork / TaCZ 枪包体积诊断、贴图瘦身、法线归一化与网格紧凑化工具。"
    )
    parser.add_argument("--input", "-i", required=True, help="源枪包目录路径（只读，不被改动）")
    parser.add_argument("--output", "-o", default="", help="优化后输出目录路径（非 --dry-run 时必填）")
    parser.add_argument("--dry-run", action="store_true", help="仅分析体积构成与可优化项，不写入任何文件")
    parser.add_argument(
        "--all",
        action="store_true",
        help="一键启用推荐安全优化：--dedupe-textures + --compact-geo + --max-tex-size 1024 + --png-to-jpg",
    )
    parser.add_argument("--dedupe-textures", action="store_true", help="合并完全相同的重复贴图并重写 JSON 引用")
    parser.add_argument("--prune-unused", action="store_true", help="删除未被任何 JSON 引用的孤立贴图（慎用，建议先 --dry-run 检查）")
    parser.add_argument(
        "--max-tex-size",
        type=int,
        default=0,
        help="非 UI 贴图最大单边分辨率（如 1024；0=不缩放，法线图自动重归一化）",
    )
    parser.add_argument(
        "--png-to-jpg",
        action="store_true",
        help="将 TML 管辖的纯不透明大 PNG 转为高质量 4:4:4 JPEG，并自动更新完整引用路径",
    )
    parser.add_argument("--jpg-quality", type=int, default=DEFAULT_JPG_QUALITY, help=f"JPEG 品质（默认 {DEFAULT_JPG_QUALITY}）")
    parser.add_argument("--jpg-min-kb", type=int, default=DEFAULT_JPG_MIN_KB, help=f"PNG 转 JPG 最小文件门槛 KB（默认 {DEFAULT_JPG_MIN_KB}）")
    parser.add_argument("--compact-geo", action="store_true", help="整理 *_geo.json 坐标精度、去重顶点索引并紧凑序列化")
    parser.add_argument("--pos-decimals", type=int, default=DEFAULT_POS_DECIMALS)
    parser.add_argument("--uv-decimals", type=int, default=DEFAULT_UV_DECIMALS)
    parser.add_argument("--norm-decimals", type=int, default=DEFAULT_NORM_DECIMALS)
    parser.add_argument("--optimize-audio", action="store_true", help="调用 ffmpeg 统一 44.1kHz 压缩 .ogg 音效")
    parser.add_argument("--audio-quality", type=int, default=DEFAULT_AUDIO_QUALITY, help=f"Vorbis 品质 0~10（默认 {DEFAULT_AUDIO_QUALITY}）")

    args = parser.parse_args()

    if args.all:
        args.dedupe_textures = True
        args.compact_geo = True
        args.png_to_jpg = True
        if args.max_tex_size <= 0:
            args.max_tex_size = DEFAULT_MAX_TEX_SIZE

    if not os.path.isdir(args.input):
        print(f"[错误] 源枪包目录不存在: {args.input}", file=sys.stderr)
        return 1

    before_total, by_ext, largest = analyze_pack(args.input)
    print(f"=== 源枪包体积诊断: {args.input} ===")
    print(f"总大小: {fmt_mb(before_total)} ({before_total:,} B)")
    for ext, (cnt, sz) in sorted(by_ext.items(), key=lambda kv: kv[1][1], reverse=True):
        pct = (sz / before_total * 100.0) if before_total else 0.0
        print(f"  {ext:<10} {cnt:>5} 个   {fmt_mb(sz):>10} ({pct:5.1f}%)")
    print("体积最大 Top 10 文件:")
    for sz, rel in largest[:10]:
        print(f"  {fmt_mb(sz):>10}  {rel}")

    existing_tex, refs_by_tex, display_protected, tml_referenced = collect_pack_textures_and_refs(args.input)
    unused_tex = sorted(t for t in existing_tex if t not in refs_by_tex)
    unused_bytes = sum(os.path.getsize(os.path.join(args.input, t.replace("/", os.sep))) for t in unused_tex)
    print(f"\n贴图引用扫描: 共 {len(existing_tex)} 张贴图，未引用孤立贴图 {len(unused_tex)} 张（{fmt_mb(unused_bytes)}）")
    if unused_tex:
        for t in unused_tex[:10]:
            print(f"  [未引用] {t}")
        if len(unused_tex) > 10:
            print(f"  ... 其余 {len(unused_tex) - 10} 张")

    if args.dry_run:
        print("\n[dry-run 完成] 未修改或写入任何文件。如需执行优化，请指定 --output 并去掉 --dry-run。")
        return 0

    if not args.output:
        print("[错误] 执行优化必须指定 --output <输出目录>（本工具不会原地覆盖源目录）。", file=sys.stderr)
        return 1

    abs_in = os.path.abspath(args.input)
    abs_out = os.path.abspath(args.output)
    if abs_in == abs_out or abs_out.startswith(abs_in + os.sep):
        print("[错误] --output 不能与 --input 相同，也不能位于源目录内部。", file=sys.stderr)
        return 1

    if os.path.exists(abs_out):
        shutil.rmtree(abs_out)
    shutil.copytree(abs_in, abs_out)
    print(f"\n已复制源枪包到工作输出目录: {abs_out}")

    # 1) 清理未引用贴图（仅显式开启 --prune-unused）
    if args.prune_unused and unused_tex:
        for rel in unused_tex:
            fp = os.path.join(abs_out, rel.replace("/", os.sep))
            if os.path.isfile(fp):
                os.remove(fp)
        print(f"  [1/5] 清理未引用贴图: 删除 {len(unused_tex)} 张（省 {fmt_mb(unused_bytes)}）")

    # 2) 重复贴图去重
    if args.dedupe_textures:
        existing_tex, refs_by_tex, _, _ = collect_pack_textures_and_refs(abs_out)
        by_hash_ext: Dict[Tuple[str, str], List[str]] = defaultdict(list)
        for rel in sorted(existing_tex):
            fp = os.path.join(abs_out, rel.replace("/", os.sep))
            if not os.path.isfile(fp):
                continue
            ext = os.path.splitext(rel)[1].lower()
            by_hash_ext[(sha256_file(fp), ext)].append(rel)

        dedupe_map: Dict[str, str] = {}
        dedupe_saved = 0
        for (_, _), group in by_hash_ext.items():
            if len(group) < 2:
                continue
            group.sort(key=lambda r: (len(r), r))
            canonical = group[0]
            for dup in group[1:]:
                # 跳过 labPBR 伴生图避免拆散同名配对
                stem = os.path.splitext(os.path.basename(dup))[0].lower()
                if stem.endswith(("_n", "_s")):
                    continue
                dedupe_map[dup] = canonical
        if dedupe_map:
            edits = rewrite_json_texture_refs(abs_out, dedupe_map, restrict_to_tml=False)
            for dup in dedupe_map:
                fp = os.path.join(abs_out, dup.replace("/", os.sep))
                if os.path.isfile(fp):
                    dedupe_saved += os.path.getsize(fp)
                    os.remove(fp)
            print(f"  [2/5] 重复贴图去重: 合并 {len(dedupe_map)} 张重复图，重写 {edits} 处引用（省 {fmt_mb(dedupe_saved)}）")
        else:
            print("  [2/5] 重复贴图去重: 未发现可合并的重复贴图")

    # 3) 贴图分辨率封顶 + 法线重归一化 + 安全 PNG->JPG + 无损 PNG 优化
    need_image_ops = args.max_tex_size > 0 or args.png_to_jpg
    if need_image_ops and not HAS_PILLOW:
        print("  [提示] 未安装 Pillow，跳过贴图缩放与 PNG->JPG 转换（可运行 pip install Pillow 安装）。")
    elif need_image_ops and HAS_PILLOW:
        existing_tex, refs_by_tex, display_protected, tml_referenced = collect_pack_textures_and_refs(abs_out)
        resized_cnt = 0
        norm_renorm_cnt = 0
        jpg_map: Dict[str, str] = {}
        jpg_saved = 0
        png_opt_saved = 0

        for rel in sorted(existing_tex):
            fp = os.path.join(abs_out, rel.replace("/", os.sep))
            if not os.path.isfile(fp):
                continue
            orig_sz = os.path.getsize(fp)
            try:
                with Image.open(fp) as im:
                    im.load()
                    work = im.copy()
            except Exception:
                continue

            did_resize = False
            if args.max_tex_size > 0 and not is_protected_from_resize(rel):
                w, h = work.size
                if max(w, h) > args.max_tex_size:
                    ratio = args.max_tex_size / float(max(w, h))
                    nw = max(1, int(round(w * ratio)))
                    nh = max(1, int(round(h * ratio)))
                    work = work.resize((nw, nh), Image.Resampling.LANCZOS)
                    did_resize = True
                    resized_cnt += 1
                    if is_normal_map(rel):
                        work = renormalize_normal_image(work)
                        norm_renorm_cnt += 1

            # 检查是否满足安全 PNG -> JPG 条件
            can_jpg = (
                args.png_to_jpg
                and not is_protected_from_jpg(rel, display_protected, tml_referenced)
                and (orig_sz >= args.jpg_min_kb * 1024 or did_resize)
                and image_is_fully_opaque(work)
            )
            if can_jpg:
                jpg_bytes = encode_jpeg_bytes(work, args.jpg_quality)
                # 同样比较缩放后 PNG 大小，确保 JPG 确实更小
                png_buf = io.BytesIO()
                work.save(png_buf, format="PNG", optimize=True)
                png_bytes = png_buf.getvalue()
                if len(jpg_bytes) < len(png_bytes) * 0.92:
                    new_rel = os.path.splitext(rel)[0] + ".jpg"
                    new_fp = os.path.join(abs_out, new_rel.replace("/", os.sep))
                    with open(new_fp, "wb") as f:
                        f.write(jpg_bytes)
                    os.remove(fp)
                    jpg_map[rel] = new_rel
                    jpg_saved += orig_sz - len(jpg_bytes)
                    continue

            # 保留原格式并执行无损压缩（或写回缩放后的图）
            if rel.lower().endswith(".png"):
                png_buf = io.BytesIO()
                work.save(png_buf, format="PNG", optimize=True)
                png_bytes = png_buf.getvalue()
                if did_resize or len(png_bytes) < orig_sz:
                    with open(fp, "wb") as f:
                        f.write(png_bytes)
                    png_opt_saved += orig_sz - len(png_bytes)
            elif did_resize:
                jpg_bytes = encode_jpeg_bytes(work, args.jpg_quality)
                with open(fp, "wb") as f:
                    f.write(jpg_bytes)
                png_opt_saved += orig_sz - len(jpg_bytes)

        jpg_ref_edits = rewrite_json_texture_refs(abs_out, jpg_map, restrict_to_tml=True) if jpg_map else 0
        print(
            f"  [3/5] 贴图优化: 缩放 {resized_cnt} 张（含 {norm_renorm_cnt} 张法线重归一化），"
            f"安全转 JPG {len(jpg_map)} 张（重写 {jpg_ref_edits} 处引用，省 {fmt_mb(jpg_saved)}），"
            f"PNG/其他优化省 {fmt_mb(png_opt_saved)}"
        )

    # 4) _geo.json 紧凑化
    if args.compact_geo:
        geo_cnt, geo_saved = compact_geo_files(
            abs_out, args.pos_decimals, args.uv_decimals, args.norm_decimals
        )
        print(f"  [4/5] 网格模型紧凑化: 处理 {geo_cnt} 份 geo JSON（省 {fmt_mb(geo_saved)}）")

    # 5) 音频可选压缩
    if args.optimize_audio:
        aud_cnt, aud_saved = optimize_audio_files(abs_out, args.audio_quality)
        print(f"  [5/5] 音效优化: 压缩 {aud_cnt} 段音频（省 {fmt_mb(aud_saved)}）")

    after_total, _, _ = analyze_pack(abs_out)
    saved_total = before_total - after_total
    ratio_pct = (saved_total / before_total * 100.0) if before_total else 0.0
    print("\n=== 优化汇总 ===")
    print(f"优化前: {fmt_mb(before_total)} ({before_total:,} B)")
    print(f"优化后: {fmt_mb(after_total)} ({after_total:,} B)")
    print(f"共节省: {fmt_mb(saved_total)} (-{ratio_pct:.1f}%)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
