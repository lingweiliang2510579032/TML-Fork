#!/usr/bin/env python3
"""
通用 TML-Fork / TaCZ 枪包静态体检与一键规范打包 (.zip) 脚本
==========================================================

用途：
  在发布枪包或放入游戏测试前，一键检查常见低级错误并输出结构规范的高压缩率 .zip：
    - 校验 gunpack.meta.json 与 assets/<ns>/gunpack_info.json
    - 扫描全部 .json 与 .json.gz（支持无损 GZIP 原生网格与动画）是否合法无 BOM
    - 检查命名空间与资源路径是否全小写且无非法字符
    - 检查枪械 display JSON 是否填写 "model_type": "mesh"、模型与贴图是否存在
    - 检查 LRTactical 近战 display 是否填写 "state_machine"
    - 检查 *_geo.json 的 poly_mesh 索引范围、smooth_normals 三角面要求及 cubes 必填 "uv"
    - 全包跨 JSON 贴图与原生资源引用完整性审计（0 断链），并在安装 Pillow 时逐张校验贴图可解码
    - 检查包根 tacz_sounds/ 与 assets/<ns>/tacz_sounds/ 双份音效是否对齐（支持 --sync-sounds 自动补齐）
    - 打包时顶层直接放 gunpack.meta.json / assets/ / data/ / tacz_sounds/，自动剔除 .bak/.tmp 等杂物

特点：
  纯 Python 3 标准库实现，零外部依赖。

创作者使用前需自行替换的参数：
  - --input   待检查/打包的枪包目录路径（必填）
  - --output  输出的 .zip 路径（仅体检时可改用 --check-only）

使用示例：
  1) 仅做枪包体检（不打包）：
     python tools/validate_and_pack.py --input <pack_dir> --check-only

  2) 体检通过后打包为 .zip（顺带对齐双份音效）：
     python tools/validate_and_pack.py --input <pack_dir> --output <archive>.zip --sync-sounds
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import os
import re
import shutil
import sys
import zipfile
from typing import Any, Dict, List, Set, Tuple

try:
    from PIL import Image  # type: ignore

    HAS_PILLOW = True
except ImportError:
    HAS_PILLOW = False

VALID_RL_PATH = re.compile(r"^[a-z0-9_./-]+$")
VALID_NS = re.compile(r"^[a-z0-9_.-]+$")
ALLOWED_EXTS = {".json", ".gz", ".lua", ".ogg", ".png", ".jpg", ".jpeg", ".mcmeta"}
IGNORED_DIR_NAMES = {"__pycache__", ".git", ".vscode", ".idea", "_work"}
IGNORED_SUFFIXES = (".bak", ".tmp", ".log", ".psd", ".blend", ".blend1", ".obj", ".fbx", ".mtl")
IMAGE_EXTS = (".png", ".jpg", ".jpeg")
BUILTIN_NAMESPACES = {"tacz", "minecraft", "lrtactical", "taczmeshloader"}


def iter_strings(obj: Any):
    if isinstance(obj, str):
        yield obj
    elif isinstance(obj, list):
        for item in obj:
            yield from iter_strings(item)
    elif isinstance(obj, dict):
        for v in obj.values():
            yield from iter_strings(v)


def rel_posix(path: str, root: str) -> str:
    return os.path.relpath(path, root).replace("\\", "/")


def is_ignored_file(rel: str) -> bool:
    parts = rel.split("/")
    for p in parts[:-1]:
        if p in IGNORED_DIR_NAMES or p.startswith("."):
            return True
    name = parts[-1].lower()
    if name in ("readme.md", "thumbs.db", ".ds_store"):
        return True
    if any(name.endswith(suf) for suf in IGNORED_SUFFIXES) or ".bak" in name:
        return True
    return False


def resolve_tex_exists(pack_root: str, raw: str) -> bool:
    raw = raw.strip()
    if ":" not in raw:
        return False
    ns, path = raw.split(":", 1)
    if ns in ("tacz", "minecraft", "lrtactical", "taczmeshloader"):
        return True  # 内置模组贴图，默认放行
    path = path.lstrip("/")
    candidates = []
    low = path.lower()
    if path.startswith("textures/"):
        if low.endswith(IMAGE_EXTS):
            candidates.append(f"assets/{ns}/{path}")
        else:
            for ext in IMAGE_EXTS:
                candidates.append(f"assets/{ns}/{path}{ext}")
    else:
        if low.endswith(IMAGE_EXTS):
            candidates.append(f"assets/{ns}/textures/{path}")
        else:
            for ext in IMAGE_EXTS:
                candidates.append(f"assets/{ns}/textures/{path}{ext}")
    return any(os.path.isfile(os.path.join(pack_root, c.replace("/", os.sep))) for c in candidates)


def resolve_geo_exists(pack_root: str, raw: str) -> bool:
    raw = raw.strip()
    if ":" not in raw:
        return False
    ns, path = raw.split(":", 1)
    if ns in ("tacz", "lrtactical"):
        return True
    path = path.lstrip("/")
    if not path.startswith("geo_models/"):
        path = "geo_models/" + path
    if not path.endswith(".json"):
        path = path + ".json"
    return os.path.isfile(os.path.join(pack_root, "assets", ns, path.replace("/", os.sep)))


def sync_sounds(pack_root: str, namespaces: List[str]) -> int:
    copied = 0
    root_sounds = os.path.join(pack_root, "tacz_sounds")
    for ns in namespaces:
        ns_sounds = os.path.join(pack_root, "assets", ns, "tacz_sounds")
        if os.path.isdir(ns_sounds):
            for dp, _, fns in os.walk(ns_sounds):
                for fn in fns:
                    if not fn.lower().endswith(".ogg"):
                        continue
                    src = os.path.join(dp, fn)
                    rel = os.path.relpath(src, ns_sounds)
                    dst = os.path.join(root_sounds, rel)
                    if not os.path.isfile(dst) or os.path.getsize(dst) != os.path.getsize(src):
                        os.makedirs(os.path.dirname(dst), exist_ok=True)
                        shutil.copy2(src, dst)
                        copied += 1
        if os.path.isdir(root_sounds) and len(namespaces) == 1:
            for dp, _, fns in os.walk(root_sounds):
                for fn in fns:
                    if not fn.lower().endswith(".ogg"):
                        continue
                    src = os.path.join(dp, fn)
                    rel = os.path.relpath(src, root_sounds)
                    dst = os.path.join(ns_sounds, rel)
                    if not os.path.isfile(dst):
                        os.makedirs(os.path.dirname(dst), exist_ok=True)
                        shutil.copy2(src, dst)
                        copied += 1
    return copied


def validate_gunpack(pack_root: str) -> Tuple[List[str], List[str]]:
    errors: List[str] = []
    warnings: List[str] = []

    meta_path = os.path.join(pack_root, "gunpack.meta.json")
    if not os.path.isfile(meta_path):
        errors.append("缺少顶层必填文件 gunpack.meta.json")
    else:
        try:
            raw = open(meta_path, "rb").read()
            if raw.startswith(b"\xef\xbb\xbf"):
                errors.append("gunpack.meta.json 包含 UTF-8 BOM，请改存为 UTF-8 无 BOM")
            meta = json.loads(raw.decode("utf-8-sig"))
            ns = meta.get("namespace", "")
            if not isinstance(ns, str) or not VALID_NS.match(ns):
                errors.append(f"gunpack.meta.json 的 namespace 不合法: {ns!r}")
        except Exception as e:
            errors.append(f"gunpack.meta.json 解析失败: {e}")

    assets_dir = os.path.join(pack_root, "assets")
    namespaces: List[str] = []
    if os.path.isdir(assets_dir):
        for entry in sorted(os.listdir(assets_dir)):
            full = os.path.join(assets_dir, entry)
            if os.path.isdir(full):
                namespaces.append(entry)
                if not VALID_NS.match(entry):
                    errors.append(f"assets/{entry} 命名空间包含大写或非法字符")
                info_p = os.path.join(full, "gunpack_info.json")
                if not os.path.isfile(info_p):
                    warnings.append(f"缺少 assets/{entry}/gunpack_info.json（配件台可能显示异常）")
    else:
        errors.append("缺少 assets/ 目录")

    # 扫描所有文件：路径小写、JSON 合法性、BOM、geo/display 契约
    for dp, _, fns in os.walk(pack_root):
        for fn in fns:
            fp = os.path.join(dp, fn)
            rel = rel_posix(fp, pack_root)
            if is_ignored_file(rel):
                warnings.append(f"检测到开发期杂物文件（打包时将自动排除）: {rel}")
                continue

            if rel.startswith(("assets/", "data/")):
                parts = rel.split("/", 2)
                if len(parts) == 3 and not VALID_RL_PATH.match(parts[2]):
                    errors.append(f"资源路径包含大写或非法字符: {rel}")

            # 校验 .json.gz 无损压缩网格/动画文件
            if fn.lower().endswith(".json.gz"):
                try:
                    with gzip.open(fp, "rt", encoding="utf-8") as gzf:
                        json.load(gzf)
                except Exception as e:
                    errors.append(f".json.gz 解压或 JSON 解析失败 ({rel}): {e}")
                continue

            # 若安装了 Pillow，顺带验证每张贴图均可完整解码无损坏
            if fn.lower().endswith(IMAGE_EXTS) and HAS_PILLOW:
                try:
                    with Image.open(fp) as im:
                        im.load()
                except Exception as e:
                    errors.append(f"贴图损坏或无法解码 ({rel}): {e}")
                continue

            if not fn.lower().endswith(".json"):
                continue

            raw_bytes = open(fp, "rb").read()
            if raw_bytes.startswith(b"\xef\xbb\xbf"):
                errors.append(f"JSON 含 UTF-8 BOM: {rel}")
            try:
                data = json.loads(raw_bytes.decode("utf-8-sig"))
            except Exception as e:
                errors.append(f"JSON 语法错误 ({rel}): {e}")
                continue

            # 校验枪械 display
            if "/display/guns/" in rel and isinstance(data, dict):
                if data.get("model_type") != "mesh" and data.get("model_type") != "rig":
                    warnings.append(f"{rel} 未设置 \"model_type\": \"mesh\"（将按方块模型加载）")
                m = data.get("model")
                if isinstance(m, str) and not resolve_geo_exists(pack_root, m):
                    errors.append(f"{rel} 引用的模型不存在: {m}")
                tex = data.get("texture")
                if isinstance(tex, str):
                    if tex.lower().endswith((".jpg", ".jpeg")):
                        errors.append(f"{rel} 主贴图不能使用 .jpg（TaCZ display 强制按 .png 解析）: {tex}")
                    elif not resolve_tex_exists(pack_root, tex):
                        errors.append(f"{rel} 引用的贴图不存在: {tex}")

            # 校验近战 display
            if "/display/melee/" in rel and isinstance(data, dict):
                if not data.get("state_machine"):
                    errors.append(f"{rel} 缺少必填字段 state_machine（LRTactical 启动会报错）")

            # 校验 geo 模型
            if "/geo_models/" in rel and isinstance(data, dict):
                geoms = data.get("minecraft:geometry")
                if isinstance(geoms, list) and geoms:
                    for bone in geoms[0].get("bones", []):
                        if not isinstance(bone, dict):
                            continue
                        bname = bone.get("name", "<unnamed>")
                        for c_idx, cube in enumerate(bone.get("cubes", [])):
                            if isinstance(cube, dict) and "uv" not in cube:
                                errors.append(f"{rel} 骨骼 '{bname}' 的 cubes[{c_idx}] 缺少必填字段 uv")
                        pm = bone.get("poly_mesh")
                        if isinstance(pm, dict):
                            pos = pm.get("positions", [])
                            nrm = pm.get("normals", [])
                            uvs = pm.get("uvs", [])
                            polys = pm.get("polys", [])
                            smooth = bool(pm.get("smooth_normals", False))
                            if not nrm:
                                errors.append(f"{rel} 骨骼 '{bname}' 的 poly_mesh.normals 为空（至少需 1 个法线）")
                            for p_idx, poly in enumerate(polys):
                                if smooth and len(poly) != 3:
                                    errors.append(f"{rel} 骨骼 '{bname}' 启用 smooth_normals 但 polys[{p_idx}] 不是三角面")
                                    break
                                for v in poly:
                                    if len(v) < 3 or not (0 <= v[0] < len(pos) and 0 <= v[1] < len(nrm) and 0 <= v[2] < len(uvs)):
                                        errors.append(f"{rel} 骨骼 '{bname}' 的 polys[{p_idx}] 索引越界: {v}")
                                        break
                                else:
                                    continue
                                break
                extras = data.get("extras")
                if isinstance(extras, dict) and isinstance(extras.get("skins"), list):
                    for sk in extras["skins"]:
                        if isinstance(sk, dict) and isinstance(sk.get("texture"), str):
                            if not resolve_tex_exists(pack_root, sk["texture"]):
                                errors.append(f"{rel} 皮肤 '{sk.get('id', '?')}' 引用的贴图不存在: {sk['texture']}")

            # 跨 JSON 显式资源引用完整性审计（贴图 .png/.jpg/.jpeg 与原生 .json/.json.gz）
            if rel.startswith("assets/"):
                for s in iter_strings(data):
                    base = s.split("#", 1)[0].strip()
                    if ":" not in base or " " in base:
                        continue
                    rns, rpath = base.split(":", 1)
                    if rns in BUILTIN_NAMESPACES or not rpath:
                        continue
                    rlow = rpath.lower()
                    if rlow.endswith(IMAGE_EXTS):
                        if not resolve_tex_exists(pack_root, base):
                            errors.append(f"{rel} 引用的贴图文件不存在（跨 JSON 断链）: {base}")
                    elif ("/nzm_presentations/" in rel or "/native_materials/" in rel) and rlow.endswith((".json", ".json.gz")):
                        target_fp = os.path.join(pack_root, "assets", rns, rpath.replace("/", os.sep))
                        if not os.path.isfile(target_fp):
                            errors.append(f"{rel} 引用的原生资源不存在（跨 JSON 断链）: {base}")

    # 校验双份音效对齐
    root_sounds = os.path.join(pack_root, "tacz_sounds")
    root_ogg: Set[str] = set()
    if os.path.isdir(root_sounds):
        for dp, _, fns in os.walk(root_sounds):
            for fn in fns:
                if fn.lower().endswith(".ogg"):
                    root_ogg.add(rel_posix(os.path.join(dp, fn), root_sounds))

    ns_ogg: Set[str] = set()
    for ns in namespaces:
        ns_sounds = os.path.join(pack_root, "assets", ns, "tacz_sounds")
        if os.path.isdir(ns_sounds):
            for dp, _, fns in os.walk(ns_sounds):
                for fn in fns:
                    if fn.lower().endswith(".ogg"):
                        ns_ogg.add(rel_posix(os.path.join(dp, fn), ns_sounds))

    missing_in_root = sorted(ns_ogg - root_ogg)
    if missing_in_root:
        warnings.append(
            f"包根 tacz_sounds/ 缺少 {len(missing_in_root)} 个音效（可加 --sync-sounds 自动同步），例如: {missing_in_root[0]}"
        )
    missing_in_ns = sorted(root_ogg - ns_ogg)
    if missing_in_ns:
        warnings.append(
            f"assets/<namespace>/tacz_sounds/ 缺少 {len(missing_in_ns)} 个音效（单命名空间可加 --sync-sounds 自动补齐），例如: {missing_in_ns[0]}"
        )

    return errors, warnings


def build_zip(pack_root: str, output_zip: str) -> Tuple[int, int, str]:
    out_dir = os.path.dirname(os.path.abspath(output_zip))
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)

    file_list: List[Tuple[str, str]] = []
    for dp, _, fns in os.walk(pack_root):
        for fn in sorted(fns):
            fp = os.path.join(dp, fn)
            rel = rel_posix(fp, pack_root)
            if is_ignored_file(rel):
                continue
            ext = os.path.splitext(fn)[1].lower()
            if ext not in ALLOWED_EXTS:
                continue
            file_list.append((fp, rel))
    file_list.sort(key=lambda item: item[1])

    with zipfile.ZipFile(output_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for fp, rel in file_list:
            zf.write(fp, arcname=rel)

    with zipfile.ZipFile(output_zip, "r") as zf:
        bad = zf.testzip()
        if bad is not None:
            raise RuntimeError(f"生成的 ZIP 校验损坏: {bad}")

    size = os.path.getsize(output_zip)
    sha = hashlib.sha256(open(output_zip, "rb").read()).hexdigest()
    return len(file_list), size, sha


def main() -> int:
    parser = argparse.ArgumentParser(
        description="TML-Fork / TaCZ 枪包静态体检与一键规范打包 (.zip) 工具。"
    )
    parser.add_argument("--input", "-i", required=True, help="枪包源目录路径")
    parser.add_argument("--output", "-o", default="", help="输出 .zip 路径（--check-only 时可不填）")
    parser.add_argument("--check-only", action="store_true", help="仅做静态体检，不打包")
    parser.add_argument("--sync-sounds", action="store_true", help="自动同步 assets/<ns>/tacz_sounds/ 与包根 tacz_sounds/")
    parser.add_argument("--allow-warnings", action="store_true", help="兼容保留参数（当前版本警告默认不阻断打包）")

    args = parser.parse_args()
    if not os.path.isdir(args.input):
        print(f"[错误] 枪包目录不存在: {args.input}", file=sys.stderr)
        return 1

    if args.sync_sounds:
        assets_dir = os.path.join(args.input, "assets")
        ns_list = [d for d in os.listdir(assets_dir) if os.path.isdir(os.path.join(assets_dir, d))] if os.path.isdir(assets_dir) else []
        synced = sync_sounds(args.input, ns_list)
        if synced:
            print(f"[同步] 已自动对齐 {synced} 个双份音效文件。")

    errors, warnings = validate_gunpack(args.input)
    print(f"=== 枪包体检结果: {len(errors)} 错误, {len(warnings)} 警告 ===")
    for w in warnings:
        print(f"  [警告] {w}")
    for e in errors:
        print(f"  [错误] {e}")

    if errors:
        print("[失败] 请先修复上述错误再打包。", file=sys.stderr)
        return 1

    if args.check_only:
        print("[通过] 枪包体检全部通过。")
        return 0

    if not args.output:
        print("[错误] 打包模式请提供 --output <输出.zip 路径>，或使用 --check-only 仅体检。", file=sys.stderr)
        return 1

    count, size, sha = build_zip(args.input, args.output)
    print(f"[完成] 已打包 {args.output}")
    print(f"  条目数: {count}")
    print(f"  体积:   {size / (1024.0 * 1024.0):.2f} MB ({size:,} B)")
    print(f"  SHA256: {sha}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
