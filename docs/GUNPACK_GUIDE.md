# TML-Fork 使用与配置参考

本文档列出 **TML-Fork**（面向 TaCZ / LRTactical）的环境要求、目录位置、公开配置字段契约与最小语法骨架。发光、溶解、表面材质与发射器字段详见 [特效与材质配置参考](FX_GUIDE.md)。

---

## 目录

- [1. 环境与目录约定](#1-环境与目录约定)
- [2. 网格模型接入](#2-网格模型接入)
- [3. 骨骼命名与逐骨字段](#3-骨骼命名与逐骨字段)
- [4. 顶层 `extras` 字段](#4-顶层-extras-字段)
- [5. 多皮肤、外挂皮肤包与配方契约](#5-多皮肤外挂皮肤包与配方契约)
- [6. 挂饰 / 玩偶、终结特效与击杀图标](#6-挂饰--玩偶终结特效与击杀图标)
- [7. `script_param` 与 LRTactical 扩展字段](#7-script_param-与-lrtactical-扩展字段)
- [8. 资源格式、打包与加载验收](#8-资源格式打包与加载验收)
- [9. 模组配置项](#9-模组配置项)

---

## 1. 环境与目录约定

### 1.1 运行环境

| 组件 | `1.20.1`（`main` 分支） | `1.21.1`（`1.21.1` 分支） |
|---|---|---|
| 加载器 | Forge `47.x`（推荐 `47.4.10+`） | NeoForge `21.1.x` |
| TaCZ | `1.1.7` ~ `1.2.0-hotfix2` | 官方 NeoForge `1.2.0+` |
| TML-Fork | `1.0.9`（`reobfJar` 产物） | `1.0.9` |
| LRTactical（可选） | `0.4.3` ~ `0.4.4` | `0.4.4` / `1.2.1.1` 移植版 |
| 光影（可选） | Oculus `1.8.0` 及兼容版 | Iris 及兼容版 |

> `mods/` 目录中仅保留一份 `taczmeshloader` 模组文件。

### 1.2 资源包目录骨架

置于 `tacz/<pack_dir>/`；打包 `.zip` 时顶层直接存放 `gunpack.meta.json`、`assets/`、`data/`、`tacz_sounds/`。`<namespace>` 与文件名须为全小写字母、数字和下划线。

```text
<pack_dir>/
├─ gunpack.meta.json                          # 必填：{ "namespace": "<namespace>" }
├─ assets/<namespace>/
│  ├─ gunpack_info.json                       # 包元数据（version / name / desc / license / authors / date）
│  ├─ display/{guns,attachments,melee,throwable}/<id>_display.json
│  ├─ geo_models/{gun,attachment,melee,throwable}/<id>_geo.json
│  ├─ animations/<id>.animation.json
│  ├─ textures/{gun,attachment,fx,charm,killfx,killicon}/...
│  ├─ lang/{zh_cn,en_us}.json
│  ├─ tacz_sounds/<sound_dir>/*.ogg
│  ├─ tml/{charms,killfx,killicons}/<id>.json
│  └─ tml_skin_addons/<id>.json
├─ data/<namespace>/
│  ├─ index/{guns,melee,throwable}/<id>.json
│  ├─ data/{guns,melee,throwable}/<id>_data.json
│  ├─ recipes/{gun,melee,skin,charm,killfx,killicon}/<id>.json
│  └─ tacz_tags/attachments/allow_attachments/<id>.json
└─ tacz_sounds/<sound_dir>/*.ogg              # 与 assets/<namespace>/tacz_sounds/ 同步
```

### 1.3 清单注册、元数据、标签与语言键串联

- `gunpack.meta.json`：`{ "namespace": "<namespace>" }`（全小写字母、数字、下划线）。
- `assets/<namespace>/gunpack_info.json`：`{ "version": "1.0.0", "name": "<lang_key>", "desc": "<lang_key>", "license": "<license>", "authors": ["<author>"], "date": "YYYY-MM-DD" }`（`name` / `desc` 支持语言键或直接文本）。
- **枪械索引 `data/<namespace>/index/guns/<id>.json`**（串联 `display`、`data`、分类与语言键）：
  ```json
  {
    "name": "<namespace>.gun.<id>.name",
    "display": "<namespace>:<id>_display",
    "data": "<namespace>:<id>_data",
    "tooltip": "<namespace>.gun.<id>.desc",
    "type": "<rifle|pistol|sniper|shotgun|smg|mg|rpg>"
  }
  ```
- **近战索引 `data/<namespace>/index/melee/<id>.json`**：同样使用 `name`、`display`、`data`、`type`（如 `"melee"`），扩展字段 `tml_mode_switch` / `tml_melee_skill` 等直接写在根节点。
- **配件白名单标签 `data/<namespace>/tacz_tags/attachments/allow_attachments/<id>.json`**：控制该枪械允许装配的配件 ID 或标签（如 `{ "values": ["#tacz:scope", "<namespace>:<att_id>"] }`）。
- **语言文件 `assets/<namespace>/lang/{zh_cn,en_us}.json`**：将包名、武器 `name`/`tooltip`、皮肤 `name`、挂件 `display_name_key`、终结特效 `display_name_key`、击杀图标 `display_name_key` 对应的键映射为显示文本。

### 1.4 加载生效范围

- `data/` 数值、配方、语言：`/tacz reload`
- 贴图与 `.ogg` 音效：`F3 + T`（必要时 `/tacz reload`）
- `_geo.json` 结构、皮肤表、新增 `tml/*` 定义：重启客户端

---

## 2. 网格模型接入

### 2.1 `display` 入口

在 `assets/<namespace>/display/guns/<id>_display.json` 中设置 `"model_type": "mesh"`（`texture` / `hud` / `slot` 由 TaCZ 转换器解析为 `textures/<path>.png`）：

```json
{
  "model_type": "mesh",
  "model": "<namespace>:gun/<id>_geo",
  "texture": "<namespace>:gun/uv/<texture>",
  "hud": "<namespace>:gun/hud/<texture>",
  "slot": "<namespace>:gun/slot/<texture>",
  "animation": "<namespace>:<id>"
}
```

### 2.2 坐标系、常用定位骨骼与动画串联

- 单位为 Bedrock 像素（`1 格 = 16 px`），`positions` 与骨骼 `pivot` 均为模型空间绝对像素坐标。
- 若同一 `_geo.json` 混用方块 `cubes`，每个 cube 须包含 `"uv"` 字段。
- 内部固定启用 `FLIP_UV_V = true`（`bakedV = 1.0 - v`：`normalized_uvs: true` 时输入 `v = 0` 对应翻转后 `1.0` 底边，`v = 1` 对应顶边；若与导出工具 UV 原点相反，可配合导出参数 `--flip-v` 预先取 `1 - v`）。
- 使用 `main` 分支导出脚本时：`obj_to_polymesh.py` 默认 `--axis yup`（另可选 `zup`/`raw`）、`--scale 16.0`；`blender_export_polymesh.py` 默认 `--axis zup_to_yup`（另可选 `raw`）、`--scale 16.0`（已是像素单位时传 `1.0`）。
- **常用骨骼与定位点**：`root`（根骨）、`idle_view`（腰射视角）、`iron_view`（机瞄视角）、`lefthand_pos` / `righthand_pos`（手部定位）、`gun`（主枪身）、`muzzle_flash`（枪口）、`shell`（抛壳点）、`bolt`（枪栓）、`magazine` / `additional_magazine`（主/副弹匣）。
- **动画关联**：枪械 `display.animation`（`<namespace>:<id>`）对应 `assets/<namespace>/animations/<id>.animation.json`，可配合 `use_default_animation` 指定 TaCZ 内置动作回退；近战 `display` 则通过 `state_machine` 绑定状态机。

```json
{
  "poly_mesh": {
    "normalized_uvs": true,
    "positions": [[0, 0, 0]],
    "normals": [[0, 1, 0]],
    "uvs": [[0, 0]],
    "polys": [[[0, 0, 0], [0, 0, 0], [0, 0, 0]]]
  }
}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `positions` | 是 | 嵌套数组 `[[x, y, z], ...]` |
| `normals` | 是 | 嵌套数组 `[[nx, ny, nz], ...]`（须为有限非零向量，索引不可越界） |
| `uvs` | 是 | 嵌套数组 `[[u, v], ...]`（支持超 `[0, 1]` 平铺） |
| `normalized_uvs` | 否 | 布尔；`true` 时按 `0.0 ~ 1.0` 归一化 UV 读取 |
| `polys` | 是 | 顶点三元组顺序固定为 `[顶点索引, 法线索引, UV索引]` |
| `smooth_normals` | 否 | 布尔 / `false`；`true` 时启用逐顶点平滑法线且要求全为三角面（**仅 `1.20.1` `main` 分支支持**，`1.21.1` 保持默认平面着色） |

---

## 3. 骨骼命名与逐骨字段

### 3.1 特殊骨骼名

| 名称特征 | 行为 |
|---|---|
| 包含 `translucent`（忽略大小写） | 半透明通道；挂件模型上自动走双面半透明无剔除通道 |
| 以 `_illuminated` 结尾 | 强制满亮度渲染（继承至子骨） |
| `ocular` / `ocular_sight` / `ocular_scope` / `ocular_ring` / `division*` | TaCZ 瞄具镜孔、外圈与开镜分划骨骼约定 |
| `magazine` / `additional_magazine` | 联动换弹弹匣显隐 |

### 3.2 逐骨扩展字段

| 字段 | 写法与用途 |
|---|---|
| `texture` | 字符串或 `{ "<skin_id>": "<texture>", "default": "<texture>" }`（与 `surface_material` 互斥） |
| `glow` | 布尔或 `{ "blend", "opaque", "speed_u", "speed_v", "alpha", "tint" }`，详见 [FX_GUIDE.md](FX_GUIDE.md#1-骨骼级渲染字段) |
| `starflow` | `true` 时叠加顶层/皮肤 `starflow` 层 |
| `skins` | `["<skin_id>", ...]`；限定仅在指定皮肤显示 |
| `nbt_match` | `{ "key": "<nbt_key>", "values": ["<value>"], "default_when_missing": false }`；按 NBT 显隐 |
| `inspect_hide` | `true` 时配合顶层 `extras.inspect_hide` 仅隐藏本骨网格（不影响子骨） |
| `scale` | `[x, y, z]` 静态缩放（`<= 0.0001` 会连带隐藏整棵子树） |
| `surface_material` | 表面材质配置，详见 [FX_GUIDE.md](FX_GUIDE.md#31-枪械骨骼-surface_material) |

---

## 4. 顶层 `extras` 字段

配置于 `_geo.json` 根节点 `"extras": { ... }`：

| 字段 | 子字段 / 默认值 | 用途 |
|---|---|---|
| `first_person_fov` | 浮点（`20.0 ~ 90.0`） | 第一人称独立视野 |
| `held_projection_match` | 布尔 | 近战启用 `first_person_fov` 时配合使用，使 `follow_bone: true` 特效与手部投影保持对齐 |
| `light_limit` | `sky`（`-1`）、`block`（`-1`）、`keep`（`0.0`） | 天空光/方块光上限（`0..15`，`-1` 不限）与超出保留比例 |
| `emissive` | 见 [FX_GUIDE.md](FX_GUIDE.md#21-emissive-与-starflow) | 整枪全亮叠加层 |
| `starflow` | 见 [FX_GUIDE.md](FX_GUIDE.md#21-emissive-与-starflow) | 流动叠加层 |
| `inspect_hide` | `from`（`1.4`）、`to`（`6.2`） | 检视隐藏时间窗（秒）；可被 `dissolve.layers[].replaces_inspect_hide` 替代 |
| `reload_eject` | `action`、`from`、`to`、`velocity`（`[vx, vy, vz]`） | 换弹动作指定区间抛壳 |
| `shot_fx` | `enabled`、`muzzle_bone`、`aim_threshold`（`0.5`）、`hip_particle`、`hip_count`（`24`）、`hip_speed`（`0.35`）、`chain_particle`、`chain_spacing`（`0.35`）、`chain_waves`（`4`）、`chain_range`（`96.0`）、`chain_jitter`（`0.06`） | 原版粒子开火链 |
| `fx` | `enabled`、`mesh_vertices`、`emitters` | 发射器系统，见 [FX_GUIDE.md](FX_GUIDE.md#4-数据驱动发射器-extrasfxemitters) |
| `dissolve` | `enabled`、`layers[]` | 检视溶解与网格描边，见 [FX_GUIDE.md](FX_GUIDE.md#22-dissolve检视溶解与网格描边) |
| `surface` | `{ "skins": { "<skin_id>": {...} } }` | LRTactical 近战表面材质，见 [FX_GUIDE.md](FX_GUIDE.md#33-近战-extrassurface) |
| `native_rig` | `enabled`（`false`）、`arm_mode`、`left_upper_arm_bone`/`left_forearm_bone`/`left_hand_bone`、`right_upper_arm_bone`/`right_forearm_bone`/`right_hand_bone`、`left_shoulder_anchor`/`right_shoulder_anchor`、`upper_arm_length`/`forearm_length`、`arm_scale`、`camera_bone`、`camera_pos_scale`/`camera_rot_scale`、`viewmodel_fov`/`viewmodel_near`、`disable_default_bob`/`disable_default_sprint_lean`/`disable_default_crouch_offset` | 可选第一人称玩家自身 MC 手臂（兼容 Steve / Alex / YSM）双段骨骼对位与相机骨轨驱动 |

---

## 5. 多皮肤、外挂皮肤包与配方契约

### 5.1 `extras.skins`

- 第 1 项为默认原皮（推荐 `id` 为 `"base"`）；总数 `>= 2` 时启用改装界面（`Z` 键）皮肤槽。
- 经 `tml_mode_switch` 配对的双形态武器支持跨形态共用皮肤卡并在创造页签自动去重。

| 字段 | 位置 / 必填 | 用途 |
|---|---|---|
| `skin_nbt_key` / `skin_group` / `skin_sort` | `extras` 顶层 / 否 | NBT 键（默认 `MeshSkin`）、创造栏分组与排序 |
| `id` / `texture` | `skins[]` / 是 | 皮肤 ID 与主贴图 |
| `name` / `icon` / `slot` / `sort` | `skins[]` / 否 | 显示名/语言键、皮肤卡图标、武器槽位图、排序 |
| `emissive` / `starflow` | `skins[]` / 否 | 逐皮肤覆写参数 |
| `model` / `third_person_hand_models` / `display_model` | `skins[]` / 否 | 近战换模模型覆盖 |

### 5.2 配件联动换皮与瞄具扩展

配件 `_geo.json` 的 `extras.skins[]` 使用与主枪相同的 `id` 即可跟随主枪切皮。瞄具在 `extras` 中额外支持：

- `ads_body`：设为 `"show"` 时开镜保留镜孔外镜体渲染（不影响镜内分划）。
- `ads_starflow`：布尔；设为 `true` 时开镜保留镜孔外星流叠加（可在 `skins[]` 中逐皮覆盖）。
- `ads_sound`：`{ "open": "<sound>", "close": "<sound>" }`。

### 5.3 外挂皮肤包（`assets/<namespace>/tml_skin_addons/<id>.json`）

```json
{
  "target_weapon": "<target_ns>:<weapon_id>",
  "target_geo": "<target_ns>:<geo_path>",
  "skins": [
    {
      "id": "<skin_id>",
      "name": "<name>",
      "texture": "<namespace>:<texture_path>",
      "icon": "<namespace>:<texture_path>",
      "slot": "<namespace>:<texture_path>",
      "display": "<namespace>:<display_id>",
      "rush_vfx_color": "#38D6FF"
    }
  ],
  "bone_textures": { "<skin_id>": { "<bone>": "<namespace>:<texture_path>" } },
  "glow_tints": { "<skin_id>": { "<bone>": [1.0, 1.0, 1.0] } },
  "surface": {},
  "fx_emitters": []
}
```

### 5.4 工作台配方契约（`data/<namespace>/recipes/<type>/<id>.json`）

统一使用 `type: "tacz:gun_smith_table_crafting"` 与 `result.type: "custom"`：

```json
{
  "type": "tacz:gun_smith_table_crafting",
  "materials": [
    { "item": { "item": "minecraft:<item_id>" }, "count": 1 }
  ],
  "result": {
    "type": "custom",
    "group": "taczmeshloader:<skin|charm|killfx|killicon>",
    "item": {
      "item": "taczmeshloader:<item_id>",
      "count": 1,
      "nbt": { "<nbt_key>": "<value>" }
    }
  }
}
```

| 类别 | `result.group` | `result.item.item` | `result.item.nbt` |
|---|---|---|---|
| 皮肤卡 | `taczmeshloader:skin` | `taczmeshloader:skin_card` | `{ "GunId": "<ns>:<id>", "Skin": "<skin_id>" }` |
| 挂件 / 玩偶 | `taczmeshloader:charm` | `taczmeshloader:weapon_charm` | `{ "CharmId": "<ns>:<id>" }` |
| 终结特效卡 | `taczmeshloader:killfx` | `taczmeshloader:killfx_card` | `{ "KillFxId": "<ns>:<id>" }` |
| 击杀图标卡 | `taczmeshloader:killicon` | `taczmeshloader:killicon_card` | `{ "KillIconId": "<ns>:<id>" }` |

> `1.21.1` 配方数量字段使用 `"count"`（另带旧大写 `"Count"` 自动规范化兼容）；`1.20.1` 遵循对应版本 TaCZ 配方格式。`materials[].item` 亦可使用 `{ "tag": "<namespace>:<tag>" }`。

---

## 6. 挂饰 / 玩偶、终结特效与击杀图标

### 6.1 挂饰 / 玩偶（`assets/<namespace>/tml/charms/<id>.json`）

- 武器默认提供挂件槽位、图鉴与游戏内 3D 挂件编辑器（支持围绕挂件实时 3D 挂点的 `0.20x ~ 28.0x` 对数无级缩放、`F` 键/双击视口/「聚焦」按钮微距特写、「实战1P」自动左停靠防遮挡与 `Tab`/`H` 折叠面板、1:1 透视平移、滑条悬停滚轮微调、5 档物理模式、骨骼切换与导出 `charm_socket` / `doll_socket` JSON）。
- 显式指定或关闭挂点：在武器 `extras` 写 `charm_socket` / `doll_socket`（子字段：`bone`、`offset` `[x,y,z]`、`rotation_deg` `[x,y,z]`、`scale`、以及按皮肤覆写的 `skin_overrides: { "<skin_id>": { "bone", "offset", "rotation_deg", "scale" } }`；关闭写 `{ "disabled": true }`）。
- 模型朝向约定：背侧插销 `-X`、正面 `+X`、上方 `+Y`。

| 字段 | 默认值 / 用途 |
|---|---|
| `display_name_key` / `category` | 显示名语言键 / 分类标识（默认命名空间小写） |
| `mount_type` | `"pendant"`（默认）或 `"doll"`（优先读 `doll_socket`） |
| `icon` / `texture` / `emissive_texture` | 简写自动补 `textures/` 与 `.png` |
| `model` / `animation` | 简写分别自动补 `geo/` + `.geo.json` 与 `animations/` + `.animation.json` |
| `idle_animation` / `fire_animation` / `reload_animation` / `inspect_animation` / `draw_animation` | 对应状态动画剪辑名 |
| `scale` / `hide_in_ads` / `compatible_tags` | 缩放、开镜隐藏（`false`）、武器标签白名单（`[]` 不限） |
| `spring_chain` | `root_bone`、`bones`（均须与挂件 `model` 中真实骨骼名一致）、`gravity`（`-14.0`）、`stiffness`（`42.0`）、`damping`（`7.5`）、`cone_limit_deg`（`12.0`）、`parent_velocity_scale`（`1.0`）、`reset_distance`（`2.0`）、`planar_limit`（`true`）、`planar_normal`（`[1,0,0]`）、`planar_offset`（`-0.02`） |

> `*_animation` 字段取值须与 `animation` JSON 文件中定义的动画剪辑名一致；若仅使用静态挂件，省略 `animation` 与 `*_animation` 即可。

### 6.2 终结特效（`assets/<namespace>/tml/killfx/<id>.json`）

扫描 `display/guns` 与 `display/melee`（或其对应 `_geo.json` 的 `extras`）：设置 `"killfx_slot": true` 启用槽位。核心字段：

- 顶层：`display_name_key`、`icon`、`sound`、`sound_volume`、`sound_pitch`、`suppress_vanilla_corpse`（终结特效活跃期间自动抑制原版死亡白烟粒子）、`distortion`（屏幕空间冲击扭曲：`strength`/`falloff`/`speed`/`duration_sec`）、`variants`（按皮肤覆写 `texture` / `emissive_texture` / `hud_banner_texture` / `sound`）。
- `trigger`：`rules`（可选 `"boss"`、`"elite"`、`"streak"`、`"last_hostile_in_radius"`、`"any"` / `"always"`，默认 `["boss", "elite", "last_hostile_in_radius"]`）、`last_hostile_radius`（`24.0`）、`streak_count`（`0`）、`streak_window_ticks`（`100`）、`cooldown_ticks`（`100`）、`broadcast_radius`（`48.0`）、`elite_min_health`（`40.0`）、`boss_min_health`（`150.0`）、`singleplayer_only`（`false`）。
- `summon_model`：`geo`、`texture`、`emissive_texture`、`animation`、`clip`（`"lastkill"`）、`duration_sec`（`2.5`）、`scale`（`1.0`）、`y_offset`（`0.0`）、`face_killer`（`true`）、`vfx_profile`（可选多通道贴图 `mask_tex`/`dissolve_tex`/`twist_tex`/`wave_tex`/`motion_vector_tex`、软粒子 `soft_particle_fade`、菲涅尔与序列帧）及逐骨 `bones.<bone>`（支持 `twist_scale`/`twist_axis`/`twist_speed`、`uv_scroll`、`hdr_scale`）。

### 6.3 击杀图标（`assets/<namespace>/tml/killicons/<id>.json`）

扫描 `display/guns`、`display/melee`、`display/throwable`（或其对应 `_geo.json` 的 `extras`）：设置 `"killicon_slot": true` 启用槽位；投掷物命中击杀仅触发击杀图标，不触发 3D 终结特效。

| 字段 | 默认值 / 用途 |
|---|---|
| `display_name_key` / `icon` | 显示名语言键 / 卡片图标 |
| `texture` / `headshot_texture` / `streak_textures` | 普通 / 爆头 / 多杀 `{ "<count>": "<texture>" }` 贴图 |
| `width` / `height` / `y_percent` / `duration_sec` | `84` / `64` / `0.82` / `2.2`（`duration_sec` 范围 `0.2..10.0`） |
| `sound` / `sound_volume` / `sound_pitch` | 音效 ID / `0.8` / `1.0` |
| `compatible_tags` / `variants` | 标签限制 / 按皮肤覆写 |

### 6.4 音效路径与引用格式契约

- 音频文件统一为 `.ogg`（Ogg Vorbis），建议在包根 `tacz_sounds/<subpath>.ogg` 与 `assets/<namespace>/tacz_sounds/<subpath>.ogg` 两处同步放置。
- 所有 JSON 音效字段（`display.sounds.*`、`ads_sound.*`、`tml/killfx`、`tml/killicons`、`script_param` 与近战 `index` 中的 `sound*`）一律填写 **`<namespace>:<subpath>`**，**省略 `tacz_sounds/` 前缀与 `.ogg` 后缀**。

---

## 7. `script_param` 与 LRTactical 扩展字段

### 7.1 枪械 `data/guns/<id>_data.json` → `script_param`

直接由 `GunExtConfig` / `ChargeWeaponConfig` 从 `script_param` 读取，**无需额外声明 `script` 或 `type` 字段**。

| 键名 | 核心子字段与默认值 |
|---|---|
| `hip_auto_shoot` | 布尔；腰射长按连发、开镜单发 |
| `draw_bolt_feed_time` | 浮点（秒）；切枪上膛完成时刻 |
| `tml_charge_weapon` | `skin_nbt_key`（`"MeshSkin"`）、`ammo_nbt_key`（`"TmlActiveAmmo"`）、`charge_time_sec`（`0.70`）、`min_charge_ratio`（`0.12`）、`cooldown_sec`（`0.30`）、`switch_cooldown_sec`（`0.38`）、`hud_charge_style`（`"bar"`/`"bow_arc"`）、`hud_arc_color`（`"#30FCE2"`）、`hud_crosshair_bars`（`false`）、`damage_curve`（`min` `7.0`/`max` `34.0`/`headshot_multiplier` `2.2`）、`speed_curve`（`1.1`/`4.5`）、`gravity_curve`（`0.06`/`0.013`）、`spread_curve`（`1.5`/`0.06`）、`sounds`（`charge`/`charge_aim`/`full_charge`/`switch_ammo`/`reload`/`equip`）、`skins`（`fan_mode`/`shot_count`/`spread_deg`/`consume_per_arrow`/`damage_scale` 及 `sounds`）、`ammo_types[]`（必填 `id`；支持 `enable_tracer`（布尔，默认 `false`，关闭细长曳光柱并保留 3D 箭体与粒子）、`name_key`/`hud_color`/`tracer_color`/`arrow_variant`/`damage_scale`/`speed_scale`/`gravity_scale`/`pierce`/`armor_ignore`/`shoot_sound`/`impact_sound`/`trail_particle`/`recoverable`/`max_recover_count`/`max_recover_per_shot`/`recover_lifetime_ticks`/`recover_from_entities` 与 `effect`：`type` 取 `normal`/`penetrate`/`explosion`/`burn`/`ice`/`venom` 及对应 `radius`/`delay_ticks`/`duration_ticks`/`aoe_damage`/`tick_damage`/`knockback`/`fire_seconds`/`freeze_ticks`/`poison_ticks` 等） |
| `tml_mode_switch` | `next_id`、`hidden_in_creative`（`false`）、`cooldown_ticks`（`12`）、`hint_key`（`""`）、`save_mode_ammo`（`true`）、`ammo_pool_key`（`""`）、`sound` |
| `tml_pve_pvp_switch`（别名 `tml_alt_mode_switch`） | 子字段同 `tml_mode_switch`；由独立按键 `key.taczmeshloader.pve_pvp_switch` 触发第二维双模式切换 |
| `tml_kill_evolution` | `nbt_key`（`"TmlKillEvoCount"`）、`stage_nbt_key`（`"TmlKillEvoStage"`）、`thresholds`（`[0,3,6,9]`）、`reset_on_death`（`true`）、`sync_mode_switch`（`true`）、`boss_kill_weight`（`1`）、`players_only`（`false`）、`decay_ticks`（`0`，`0` 不衰减）、`stage_sound`、`stage_hint_key`（配合骨骼/材质/特效 `nbt_match` 实现按击杀阶段切换表现） |
| `tml_projectile` | `mode`（`"bounce_grenade"`/`"energy_orb"`）、`gravity_scale`（榴弹 `1.0`/能量球 `0.0`）、`bounce_wall_rate`（`0.55`）、`bounce_ground_rate`（`0.35`）、`max_bounces`（`4`）、`fuse_ticks`（`36`）、`post_bounce_fuse_ticks`（`0`）、`explode_on_impact`、`explosion_damage`（`18.0`）、`explosion_radius`（`3.5`）、`explosion_knockback`（`0.45`）、`break_blocks`（`false`）、`self_damage`、`hold_to_throw`（`false`）、`orb_color`/`rgb_color`、`orb_scale`（`0.34`）、`sound_bounce`/`sound_explode`/`sound_hold_start` |
| `tml_auto_recharge` | `max_charges`（`5`）、`recharge_ticks`（`95`）、`disable_manual_reload`（`true`）、`disable_auto_reload`（`true`）、`recharge_in_inventory`（`true`）、`hud_color`（`0x38D6FF`）、`sound_ready` |
| `tml_minigun_spinup` | `spinup_ticks`（`13`）、`spindown_ticks`（`20`）、`keep_warm_on_rmb`（`true`）、`disable_ads`（`true`）、`allow_lmb_spinup`（`true`）、`spin_bone`、`spin_axis`（`"z"`）/`spin_axis_vec`、`spin_deg_per_sec`（`1440`）、`warm_spin_deg_per_sec`、`show_hud_bar`（`true`）、`warm_loop_ticks`（`14`）、`sound_spinup`/`sound_warm_loop`/`sound_spindown` |
| `tml_bounded_recoil` | `pitch_first`（`0.65`）、`pitch_step`（`0.24`）、`pitch_max`（`1.25`）、`pitch_jitter`（`0.06`）、`yaw_step`（`0.16`）、`yaw_max`（`0.56`）、`direction_change_shots`（`6`）、`crouch_scale`（`0.80`）、`recover_delay_ms`（`80`）、`attack_speed`（`42.0`）、`recover_speed`（`14.0`） |
| `tml_chain_lightning` | `cooldown_ticks`（`7`）、`max_chains`（`4`）、`chain_radius`（`5.5`）、`damage_ratio`（`0.60`）、`decay`（`0.75`）、`non_player_only`（`true`）、`beam_color`（`[0.35,0.80,1.0]`）、`beam_width`（`0.12`）、`beam_duration_ticks`（`6`）、`direct_beam`（`false`）、`sound` |
| `tml_homing_missile` | `max_missiles`（`5`）、`recharge_ticks`（`140`）、`lock_range`（`30.0`）、`lock_angle_deg`（`14.0`）、`lock_ticks`（`10`）、`fire_interval_ticks`（`10`）、`speed`（`1.35`）、`turn_rate_deg`（`14.0`）、`damage`（`19.0`）、`explosion_radius`（`2.5`）、`break_blocks`（`false`）、`disable_ads`（`true`）、`toggle_mode`（`false`）、`max_lock_targets`（`1`）、`hud_color`/`locked_color`、`scan_size`（`88`）、`sweep_deg_per_sec`（`-300.0`）、`sticky_red_lock`（`false`）、`scan_base_texture`/`scan_sweep_texture`/`target_locking_texture`/`target_locked_texture`、`hint_empty_key`、`sound_lock`/`sound_locked`/`sound_fire`/`sound_explode` |
| `tml_gravity_grab` | `range`（`9.5`）、`max_width`（`1.4`）、`max_height`（`2.4`）、`max_health`（`120.0`）、`exclude_boss`（`true`）、`hold_distance`（`2.8`）、`pull_speed`（`0.42`）、`max_break_distance`（`14.0`）、`los_grace_ticks`（`10`）、`cooldown_ticks`（`10`）、`disable_ads`（`true`）、`throw_on_lmb`（`false`）、`passive_aim_lock`（`false`）、`pull_ticks`（`12`）、`max_hold_ticks`（`100`）、`throw_speed`（`2.1`）、`throw_line_damage`（`16.0`）、`throw_line_range`（`18.0`）、`throw_impact_damage`（`24.0`）、`throw_aoe_radius`（`3.5`）、`show_hud_bar`（`true`）、`hud_color`/`beam_color`、`too_large_hint_key`/`no_target_hint_key`、`sound_*` |

### 7.2 LRTactical 近战与投掷物

- `LrPolyMeshInjector` 自动探测 `assets/<namespace>/geo_models/{melee,throwable}/*.json` 中的 `poly_mesh` 并注入，**无需在近战/投掷物 `display` 中填写 `"model_type": "mesh"`**；近战 `display` JSON 须含 `"state_machine"` 字段（如 `"lrtactical:default_melee_state_machine"`）；投掷物支持 `"killicon_slot": true`（仅触发击杀图标）。
- 启用 `first_person_fov` 的近战模型建议同时开启 `held_projection_match: true`；需写深度的全亮刃芯使用 `glow.opaque: true`。
- 近战 `index/melee/<id>.json` 根节点支持以下扩展（默认按键说明见右列）：

| 键名 | 触发方式 | 核心子字段与默认值 |
|---|---|---|
| `tml_mode_switch` | TaCZ 切换开火模式键（默认 `G`） | `next_id`、`hidden_in_creative`（`false`）、`cooldown_ticks`（最低钳制 `4`）、`hint_key`（`""`） |
| `tml_melee_skill` | 满能量时 LRTactical 特殊攻击（右键，自动将 `attack_right` 切为 `attack_booming`） | `max_energy`（`100`）、`segments`（`3`）、`passive_per_sec`（`0`）、`decay_per_sec`（`0`）、`decay_delay_ticks`（`24`）、`ready_decay_delay_ticks`（`-1`）、`gain_on_left_swing`（`0`）、`gain_on_hit`（`15`）、`gain_on_kill`（`25`）、`trigger_delay_ticks`（`10`）、`cooldown_ticks`（`28`）、`aoe_radius`（`6.0`）、`aoe_damage_multiplier`（`3.0`）、`aoe_knockback`（`1.5`）、`aoe_heal_per_hit`/`aoe_max_heal`（`0`）、`sound`、`ready_hint_key`/`trigger_hint_key`、`hud`（`texture`/`tex_w`/`tex_h`/`anchor`/`scale`/`offset_*`/`*_rect`/`*_offset`）、`vfx`（`ring_color`/`core_color`/`ring_radius`/`duration_ticks`/`impact_forward_offset`/`ground_crack_radius`/`ground_crack_count`/`ground_slash_length`/`ground_slash_width`/`ground_impact_style`/`fissure_duration_ticks`/`forward_wave`/`burst_texture`/`lightning_texture`） |
| `tml_melee_whirlwind` | 特殊攻击触发 | `delay_ticks`（`10`）、`cooldown_ticks`（`26`）、`speed`（`0.90`）、`life_ticks`（`36`）、`hit_radius`（`2.0`）、`damage`（`16.0`）、`knockback`（`0.55`）、`hit_interval_ticks`（`6`）、`lifesteal_ratio`（`0.12`）、`max_heal_per_hit`（`2.5`）、`visual_radius`（`0.95`）、`color`/`core_color`、`sound`/`burst_texture`/`lightning_texture` |
| `tml_melee_rush` | 可改绑键 `key.taczmeshloader.melee_skill`（默认鼠标侧键 4） | `cooldown_ticks`（`100`）、`pre_delay_ticks`（`0`）、`duration_ticks`（`6`）、`end_ticks`（`5`）、`speed`（`1.65`）、`upward_boost`（`0.08`）、`max_distance`（`9.5`）、`damage`（`32.0`）、`pvp_damage_scale`（`0.25`）、`knockback`（`0.7`）、`hit_width`（`2.0`）、`hit_height`（`2.0`）、`hit_forward`（`2.2`）、`animation_input`（`"melee_rush"`）、`sound`、`hud`（`icon`/`ready_key`）、`vfx`（`color`/`core_color`/`duration_ticks`/`skin_colors`） |
| `tml_melee_lifesteal` | 命中被动 | `ratio`、`max_heal_per_hit`、`cooldown_ticks`、`non_player_only`、`hostile_only`、`particle` |

---

## 8. 资源格式、打包与加载验收

- `display` JSON 引用的 `texture` / `hud` / `slot` 须为 `.png`；含透明通道及 `_n` / `_s` / `_orm` / `_rma` / `_arm` / 噪声 / 扭曲遮罩须保持 `.png`。
- TML-Fork 解析的其它贴图字段可引用 `.jpg` / `.jpeg`（须写完整路径 `<namespace>:textures/<path>.jpg`）。
- `nzm_presentations/` 引用的原生动画 JSON 支持 `.json.gz`（TaCZ `*.animation.json` 保持 `.json`）。
- 打包 `.zip` 顶层须直接包含 `gunpack.meta.json`、`assets/`、`data/`、`tacz_sounds/`；JSON 须为无 BOM UTF-8；音效为 `.ogg` 且两处 `tacz_sounds/` 同步；不将模组 `.jar` 打入枪包 `.zip`。
- `main` 分支 [`tools/`](../tools/README.md) 目录提供通用 CLI 脚本入口。

### 8.1 加载验收与日志定位前缀

将包目录放入 `tacz/<pack_dir>/` 或将 `.zip` 放入 `tacz/` 后重启客户端，逐项确认：
- **模型与贴图**：创造栏可取出物品，第一/第三人称与槽位图标显示正常（无方块回退、无紫黑格）。
- **特效与材质**：触发对应动作/开火/换肤/溶解条件，确认粒子/发光/材质切换生效。
- **音效**：开火、换弹、模式切换与击杀提示可正常播放。
- **配方**：在枪械工作台对应页签（含 `skin` / `charm` / `killfx` / `killicon`）可检索并合成。

若某模块未生效，可在游戏日志 `logs/latest.log` 中检索以下真实前缀定位原因：

| 模块 | 日志前缀 |
|---|---|
| 模组启动 / 通用状态 | `[TML-Fork]`、`[TacZMeshLoader]` |
| 近战/投掷物网格注入 | `[MeshyLoader]` |
| 外挂皮肤包 | `[TmlSkinAddon]` |
| 挂饰 / 玩偶 | `[TML CharmCatalog]`、`[TML CharmRenderer]` |
| 终结特效 / 击杀图标 | `[KillFx]`、`[KillIcon]` |
| 蓄力武器 | `[TML ChargeWeapon]` |
| 溶解 / 近战表面 / 泛光 / 深度场景 | `[MeshDissolve]`、`[MeleeSurface]`、`[BloomPost]`、`[FXScene]` |
| GeckoLib 资源过滤 | `[TML GeckoLibCompat]` |

---

## 9. 模组配置项

### `1.20.1`（`main` 分支，支持游戏内配置界面或直接编辑 `.toml`）

- `config/taczmeshloader-client.toml`：
  - `starflow.enabled`（布尔，默认 `true`）
  - `aim.cycle_zoom_on_aim_key`（布尔，默认 `false`）
  - `knife_marks.duration_seconds`（整数，默认 `90`，范围 `0..600`）
  - `texture_quality.enabled`（布尔，默认 `true`，仅作用于自有命名空间）
  - `texture_quality.max_resolution`（整数，默认 `0` 自动，`>= 256` 强制上限，范围 `0..4096`；JVM 参数 `-Dtml.maxTextureSize=<值>`，门槛 `>= 128`）
- `config/taczmeshloader-common.toml`：
  - `killfx.kills_per_trigger`（整数，默认 `3`，范围 `0..10000`）
  - `killfx.always_trigger_on_boss`（布尔，默认 `true`）
  - `killfx.cooldown_ticks_override`（整数，默认 `-1`，范围 `-1..12000`）
  - `projectile_effects.explosion_destroy_blocks`（布尔，默认 `false`）
  - `projectile_effects.burn_ignite_blocks`（布尔，默认 `false`）

### `1.21.1`（`1.21.1` 分支，直接编辑 `.properties`）

- `config/taczmeshloader-client.properties`：`arMode`、`arModeWithShaders`、`arForScopes`、`renderMeshShadows`、`debugStats`、`starflowEnabled`、`knifeMarkDurationSeconds`、`aimCycleZoom`。
- `config/taczmeshloader-common.properties`：`explosion_destroy_blocks`、`burn_ignite_blocks`、`kills_per_trigger`、`always_trigger_on_boss`、`cooldown_ticks_override`。
