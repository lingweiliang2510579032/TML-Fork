# TML-Fork 特效与材质配置参考

本文档列出 **TML-Fork** 支持的发光、溶解、表面材质与数据驱动粒子/拖尾的完整配置位置、字段名称、类型、默认值与核心行为契约，供创作者按需实现同等能力。

> 返回主参考：[TML-Fork 使用与配置参考](GUNPACK_GUIDE.md)

---

## 目录

- [1. 骨骼级渲染字段](#1-骨骼级渲染字段)
- [2. 顶层叠加层与溶解（`emissive` / `starflow` / `dissolve`）](#2-顶层叠加层与溶解emissive--starflow--dissolve)
- [3. 表面材质配置](#3-表面材质配置)
  - [3.1 枪械骨骼 `surface_material`](#31-枪械骨骼-surface_material)
  - [3.2 UV 动画字段](#32-uv-动画字段)
  - [3.3 近战 `extras.surface`](#33-近战-extrassurface)
- [4. 数据驱动发射器 `extras.fx.emitters`](#4-数据驱动发射器-extrasfxemitters)
  - [4.1 基础、触发与过滤字段](#41-基础触发与过滤字段)
  - [4.2 形态、运动、单位与曲线格式](#42-形态运动单位与曲线格式)
  - [4.3 `ribbon` / `beam` / `mesh` 专用字段](#43-ribbon--beam--mesh-专用字段)
  - [4.4 外挂皮肤包 `fx_emitters` 作用域](#44-外挂皮肤包-fx_emitters-作用域)
  - [4.5 最小语法骨架](#45-最小语法骨架)

---

## 1. 骨骼级渲染字段

配置于 `_geo.json` 的 `minecraft:geometry[0].bones[]` 单个骨骼对象上（与 `name`、`pivot`、`poly_mesh` 同级）：

- `texture`：字符串 `<namespace>:<path>`，或映射 `{ "<skin_id>": "<namespace>:<path>", "default": "<namespace>:<path>" }`。
- `glow`：布尔 `true`（**需与骨骼 `texture` 配合生效**），或包含下列字段的对象：

| 字段 | 类型 / 默认值 | 用途与渲染契约 |
|---|---|---|
| `blend`（别名 `blend_mode` / `mode`） | 字符串；缺省按 `alpha < 0.999 ? "translucent" : "opaque"` | 枪械路径混合模式。`1.20.1` 支持 `"additive"`/`"add"`、`"translucent"`/`"alpha"`/`"blend"`、`"opaque"`/`"cutout"`/`"solid"`（亦接受骨骼顶层 `glow_blend`/`blend_mode`/`blend` 及 `glow.additive`/`glow.translucent` 布尔别名）；`1.21.1` 支持 `"additive"`/`"add"`、`"translucent"`/`"alpha"`/`"blend"`、`"opaque"`/`"solid"` |
| `opaque` | 布尔 / `false` | 设为 `true` 时使用不透明全亮且写深度的 `glow_opaque` 通道（`additive` 与 `translucent` 不写深度） |
| `speed_u` / `speed_v` | 浮点 / `0.0` | UV 滚动速度（单位：UV/秒） |
| `alpha` | 浮点 / `1.0` | 透明度/亮度乘数 |
| `tint` | `[r, g, b]` 或 `{ "<skin_id>": [r, g, b] }` / 白色 | RGB 染色乘数 |

> LRTactical 近战骨骼渲染（`LrBoneTexturePass`）仅按 `glow.opaque` 区分 `glow_opaque` 与默认加法 `glow`，不读取 `glow.blend`。`glow.opaque` 参与深度写入，适合实心全亮核心部件；未写 `opaque` 的发光体在阴影通道会被跳过。

---

## 2. 顶层叠加层与溶解（`emissive` / `starflow` / `dissolve`）

配置于 `_geo.json` 根节点 `extras` 下。

### 2.1 `emissive` 与 `starflow`

可在 `extras.skins[].emissive` / `starflow` 中按皮肤覆写：

| 配置项 | 子字段与默认值 | 用途 |
|---|---|---|
| `emissive` | `enabled`（`true`）、`texture`（`""`）、`tint`（`[1,1,1]`）、`alpha`（`1.0`）、`pulse_hz`（`0.0`）、`pulse_amount`（`0.0`） | 整枪全亮加法叠加层（需提供 `texture`，黑色像素不叠加）；`pulse_hz > 0` 时按频率呼吸 |
| `starflow` | `enabled`（`true`）、`texture`（`""`）、`speed_u`（`0.02`）、`speed_v`（`0.0`）、`scale_u`（`1.0`）、`scale_v`（`1.0`）、`tint`（`[1,1,1]`）、`alpha`（`1.0`） | 流动叠加层（需提供 `texture`，且仅作用于标有 `"starflow": true` 的骨骼） |

### 2.2 `dissolve`（检视溶解与网格描边）

结构为 `extras.dissolve: { "enabled": true, "layers": [ { ... } ] }`。每层 `layers[]` 核心字段：

| 字段 | 类型 / 默认值 | 用途 |
|---|---|---|
| `enabled` / `id` | 布尔 `true` / 字符串 `"layer_<idx>"` | 启用开关与层标识 |
| `mode` | `"planar_ceil_sweep"`（默认）/ `"cloud_mask"` | 溶解算法：平面扫掠或噪声遮罩溶解 |
| `sub_mode` | `"keep_below"`（默认）/ `"hide_below"` / `"masked_appear"` / `"masked_keep"` | 阈值前后保留/隐藏语义 |
| `bones` | 字符串数组 | 参与该溶解层的骨骼名列表 |
| `curve` / `default_value` | 曲线 / 浮点 `1.0` | 随动画进度求值的溶解值曲线与默认回退值 |
| `always_active` / `active_window` | 布尔 `false` / `[from, to]` | 常驻生效或限定时间窗（秒） |
| `hide_outside_fp_inspect` | 布尔 / `false` | 非第一人称检视时隐藏该层 |
| `replaces_inspect_hide` | 布尔 / `false` | 设为 `true` 时替代旧版 `extras.inspect_hide` 对对应骨骼的整骨隐藏 |
| `fully_hidden_below` / `fully_hidden_above` | 可选浮点 | 低于/高于阈值时直接跳过渲染 |
| `edge_width` / `alpha_cutoff` | 浮点 `0.05` / `0.3333` | 溶解边缘宽度与剔除阈值 |
| `ceil_value` / `ceil_strength` / `ceil_pow` | `50.0`（`cloud_mask` 为 `300.0`）/ `2.0` / `2.0` | 边缘亮度上限、强度与指数 |
| `pattern_speed` / `uv_transform` | `0.1` / `[1, 1, 0, 0]` | 噪声滚动速度与 UV 缩放偏移 `[su, sv, ou, ov]` |
| `sweep_source` / `sweep_plane` / `clamp_coord` | `"model_pos"`（或 `"uv0"`）/ `[0, 0, 0, 0]` / `true` | 扫掠坐标源、平面方程与范围钳制 |
| `mask_channel` | `0..3` 或 `"r"`/`"g"`/`"b"`/`"a"` | 遮罩贴图采样通道 |
| `noise_texture` / `mask_texture` / `edge_noise_1` / `edge_noise_2` / `aux_mask_texture` | 贴图路径 | 各阶段噪声与遮罩贴图（简写自动补 `textures/` 与 `.png`；`cloud_mask` 模式需提供对应噪声/遮罩图；涉及数值采样的遮罩/噪声图须保持 `.png`） |
| `edge_color` / `edge_color_2` / `skin_colors` | RGB 数组 / `{ "<skin_id>": { "edge_color", "edge_color_2" } }` | 默认与逐皮肤边缘色 |
| `grid_glow` | 对象：`enabled`（`true`）、`curve`、`color`、`tile_scale`（`4.0`）、`tile_texture`、`grad_texture`、`edge_texture` | 全息网格描边叠加层 |

---

## 3. 表面材质配置

### 3.1 枪械骨骼 `surface_material`

配置于骨骼对象上。**互斥契约**：`surface_material` 与旧版骨骼级 `"texture"` 不能同时出现在同一骨骼上（防止双路径覆盖冲突），贴图统一放在 `surface_material.textures`。

**贴图路径与格式规则**：简写 ID（如 `<namespace>:<path>`）会自动补全 `textures/` 前缀与 `.png` 后缀；若已包含 `textures/` 且以 `.png`/`.jpg`/`.jpeg` 结尾则原样使用。法线（`normal`）、粗糙度/打包图（`roughness`/`orm`/`rma`/`arm`）、金属度、AO 及透明通道贴图须保持无损 `.png`；纯不透明漫反射图可使用 `.jpg`。Oculus/Iris labPBR 同名伴生图（`_n.png` / `_s.png`）要求对应主贴图为 `.png`。

| `textures` 键名（含别名） | 槽位 | 用途 |
|---|---|---|
| `diffuse` / `albedo` / `base` / `base_color` / `color` | `Sampler0` | 基础颜色贴图 |
| `normal` / `normal_map` | `Sampler1` | 切线空间法线贴图 |
| `roughness` / `orm` / `rma` / `arm` / `packed` | `Sampler2` | 粗糙度或打包通道图 |
| `metallic` / `metalness` | `Sampler3` | 金属度贴图 |
| `ao` / `occlusion` / `ambient_occlusion` | `Sampler4` | 环境光遮蔽贴图 |
| `emissive` / `emission` / `glow` | `Sampler5` | 自发光贴图 |
| `flow` / `secondary` / `dual_flow` / `dual_flow_texture` | `Sampler7` | 双层流动第二纹理 |
| `flowmap` / `flow_map` | `Sampler8` | 方向流场贴图（RG 向量编码） |
| `detail_normal` / `detail_normal_map` | `Sampler9` | 微表面细节法线贴图 |
| `env_map` / `env_cubemap` / `ibl` / `reflection_map` | `Sampler10` | 可选环境反射贴图（缺省时自动使用内置零采样器程序化工作室反射） |

常用标量与开关（位于 `surface_material` 或其子对象 `pbr` 中）：

| 字段 | 类型 / 默认值 | 用途 |
|---|---|---|
| `enabled` | 布尔 / `true` | 开关表面材质接管 |
| `alpha_mode` | `"opaque"` / `"mask"`(`"cutout"`) / `"blend"`(`"translucent"`) | 决定不透明、镂空剔除或 Alpha 混合渲染管线 |
| `alpha_cutoff` | 浮点 / `0.1` | 镂空剔除阈值（`alpha_mode: "mask"` 时生效） |
| `roughness` / `metallic` | 浮点 / 无贴图时 `0.5`、`0.0` | 粗糙度与金属度乘数 |
| `ao_strength` / `specular` | 浮点 / `1.0`、`0.5` | AO 强度与镜面系数 |
| `base_color`（别名 `tint`） | `[r, g, b, a]` | 基础染色乘数 |
| `emissive_color`（别名 `emissive_tint`）/ `emissive_intensity` | `[1, 1, 1]` / `1.0` | 自发光颜色与强度 |
| `packed_orm` | 布尔 / 使用 `orm`/`rma`/`arm`/`packed` 时自动为 `true` | 启用通道打包采样 |
| `roughness_channel` / `metallic_channel` / `ao_channel` | `0..3` 或 `"r"`/`"g"`/`"b"`/`"a"` | 打包图通道映射（`packed_orm: true` 时默认 `ao=0(R)`、`roughness=1(G)`、`metallic=2(B)`；非打包时均为 `0`） |
| `normal_scale` / `normal_flip_y` | 浮点 `1.0` / 布尔 `false` | 法线强度与绿通道翻转（`false` 为 OpenGL Y+，`true` 翻转为 DirectX Y- 兼容） |
| `animate_emissive_only` | 布尔 / `false` | 仅对自发光层应用 UV 动画 |
| `depth_write` / `depth_bias` | 布尔 / 浮点 `0.0` | 深度写入开关与裁剪空间微深度偏置 |
| `lod_bias` / `tone_mapping` | 浮点 `0.0` / `"aces"`\|`"shoulder"`\|`"linear"` | 纹理采样 LOD 偏置与色调映射模式 |
| `clearcoat` / `iridescence` / `fresnel_rim` / `reverse_fresnel` | 可选对象 | 清漆高光层、薄膜虹彩层、正向边缘菲涅尔与反向边缘淡出 |
| `hologram` | 可选对象 | 切换至 `gun_hologram` 全息投影着色器（支持 `scanline_*`、`glitch_*`、`edge_aa`、`fresnel_fade`、`lod_bias`） |
| `material_v2` | 可选对象 | 扩展 PBR 控制（`one_pass_linear_hdr` 单次线性 HDR/光影直通、`sh9_ibl` 三阶球谐漫反射、`glint_params` 微片闪点、`camo_weights`/`camo_col0..3` 四区迷彩混合） |
| `bloom` | 布尔或浮点 `0.0..1.0` | 材质级自发光 HDR 泛光强度（`1.20.1` 与 `1.21.1` 双端支持，自动经 `FramebufferCompatLayer` 适配光影 FBO 格式） |
| `skins` | `{ "<skin_id>": { "<slot>": "<texture>" } }` | 按皮肤覆写贴图槽 |

### 3.2 UV 动画字段

位于 `surface_material.uv_animation`（兼容直接放在 `surface_material` 根下）：

- `scroll`：`enabled`（`true`）、`speed_u` / `speed_v`（兼容 `[u, v]`）、`offset_u` / `offset_v`。
- `flipbook`：`enabled`（`true`）、`cols`（`>= 1`）、`rows`（`>= 1`）、`fps`（`>= 0`）、`total_frames`（缺省取 `cols * rows`；末尾含空白格时显式指定有效帧数）。
- `dual_flow`：`enabled`（`true`）、`texture`、`speed_u2` / `speed_v2`（别名 `speed_u` / `speed_v`）、`scale`（或 `scale_u` / `scale_v`，默认 `1.0`）、`weight`（别名 `blend_weight`，默认 `0.5`）、`mode`（`"interference"` / `"mix"` / `"add"` / `"multiply"`）、`target`（`"auto"` / `"diffuse"` / `"emissive"` / `"both"`）。

### 3.3 近战 `extras.surface`

位于 LRTactical 近战 `_geo.json` 的 `extras.surface.skins.<skin_id>`（或 `tml_skin_addons/*.json` 的 `surface` 段）。

**贴图路径规则**：`texture_d` / `texture_n` / `texture_s` / `texture_em` 直接经 `ResourceLocation.tryParse` 读取，**必须填写完整资源路径**（含 `textures/` 前缀与扩展名，如 `<namespace>:textures/<path>.png`）。

| 字段 | 必填 | 默认值 / 用途 |
|---|---|---|
| `texture_d` / `texture_n` / `texture_s` / `texture_em` | 是 | 漫反射、法线、高光、自发光完整 `ResourceLocation` |
| `color_b` / `color_r` / `color_flash` | 是 | RGB 颜色数组 |
| `global` | 否 | `1.0`（范围 `0..200`） |
| `flash_interval` / `flash_pulse` | 否 | `1.0` / `0.0` |
| `roughness_multiply` / `roughness_power` / `metallic` / `specular` | 否 | 粗糙度/金属度/高光参数（`roughness_power` 默认 `1.0`、`metallic` 默认 `1.0`、`specular` 默认 `0.4`） |
| `ambient_min` / `ambient_max` / `direct_min` / `direct_max` / `exposure` | 否 | 默认 `0.16` / `0.30`、`0.28` / `0.75` 与曝光 `1.0` |
| `tone_map`（别名 `tonemap_curve`） | 否 | `"max_channel"`（默认）或 `"filmic_highlight"`（别名 `"filmic_shoulder"` / `"shoulder"`） |

---

## 4. 数据驱动发射器 `extras.fx.emitters`

配置于 `_geo.json` 根节点 `extras.fx`（需 `"enabled": true`）。

### 4.1 基础、触发与过滤字段

| 字段 | 类型 / 默认值 / 范围 | 用途 |
|---|---|---|
| `name` | 字符串 | 发射器名称 |
| `bone` | 字符串（必填） | 挂载骨骼名 |
| `texture` | 字符串（必填） | 贴图 ID（`<namespace>:<path>`，经转换器补全为资源路径） |
| `texture2` ~ `texture6` | 字符串 | 附加纹理槽 |
| `material` | 字符串 | 源材质模式（如 `raw`、`red_opacity`、`power_subuv`） |
| `type` | `"sprite"`（默认）/ `"beam"` / `"ribbon"` / `"mesh"` | 几何形态 |
| `blend` | `"additive"`（默认）/ `"alpha"` / `"opaque"` / `"cutout"` | 混合模式 |
| `trigger` | `"shot"`（默认）/ `"always"` / `"held"` / `"inspect"` / `"animation"` | 触发时机：`shot` 每次开火按 `count` 爆发；`always` 常驻按 `rate` 发射；`held` 手持循环按 `rate` 发射（**必须设 `duration > 0`**）；`inspect` 在检视动画 `at` 秒触发；`animation` 在 `animations` 匹配动作播放到 `at` 秒触发 |
| `enabled` | 布尔 / `true` | 发射器开关 |
| `count` | 整数 / `8`（`0..128`） | 单次爆发数量 |
| `rate` / `rate_limit` | 浮点 / `rate_limit` 默认 `128`（`(0, 4096]`） | 持续发射速率及上限 |
| `delay` / `duration` | 秒 / `duration` 默认 `0`（`0..10`） | 首次延迟与单轮时长 |
| `emitter_loops` / `delay_first_loop_only` | 整数 / 布尔 | 循环次数（`held` 默认 `0` 无限，其余 `1`）与仅首轮延迟标志 |
| `bursts` | `[[t, count], ...]` | 在单轮发射内指定时间点 `t`（秒）触发的额外瞬时爆发 |
| `animations` / `at` | 字符串数组 / 秒（`0..120`） | 配合 `animation` / `inspect` 触发器指定动作名与触发延迟时刻 |
| `kill_on_deactivate` / `kill_on_completed` | 布尔 | 停用或完成时是否清除存活粒子 |
| `ads` | `"show"`（默认）/ `"hide"` / `"only"` | 开镜可见性过滤 |
| `skins` | 字符串数组 | 皮肤白名单（缺省全部生效） |
| `nbt_match` | `{ "key", "values", "default_when_missing" }` | 物品 NBT 过滤 |
| `bloom` / `bloom_intensity` | 布尔 / `0.0..1.0`（`bloom: true` 默认 `0.35`） | 仅对标记发射器执行 HDR 泛光后处理叠加（支持原版及 Oculus/Iris 光影联动） |
| `depth_fade_distance` | 浮点 / `0.0` | 软粒子深度淡出距离（方块，`> 0` 时读取场景深度缓冲执行软淡出） |
| `tint` / `scale` / `source_unit` | 数组 / 浮点（`source_unit` 默认 `1.0`） | 染色、缩放与外部单位系数 |

### 4.2 形态、运动、单位与曲线格式

- **坐标系与单位契约**：`offset` / `location_min` / `location_max` / `depth_fade_distance` 单位为**方块**；`size` / `size_y` / `beam.length` 单位为 **MC 像素（`16 px = 1 格`）**；`velocity` 单位为**方块/秒**；`rotation` 单位为**圈**，`rotation_rate` 单位为**圈/秒**（非弧度）。
- **曲线三种合法写法**（`FxCurveEvaluator`，时间 `t` 归一化为 `0.0 ~ 1.0`）：
  1. 简化二维数组：`[[t, v...], ...]`；
  2. 关键帧对象数组：`[{"t"|"time": <f>, "v"|"value": <f或数组>, "in_tangent": ..., "out_tangent": ..., "mode"|"interp": ...}, ...]`；
  3. 结构化对象：`{"mode"|"interp"|"type": "constant"|"step"|"linear"|"cubic"|"uniform", "value"|"v": ..., "keys"|"points": [...], "min"/"max": ... 或 "min_curve"/"max_curve": ...}`。

| 字段 | 类型 / 默认值 | 用途 |
|---|---|---|
| `life` | `[min, max]` / `[0.12, 0.2]`（`0.005..10.0` 秒） | 存活时间 |
| `size` / `size_y` / `aspect` | `[min, max]` / 浮点 `1.0` | 尺寸与长宽比 |
| `size_curve` / `size_y_curve` / `size_multiplier` | 曲线 / `[min, max]` | 尺寸随寿命变化与随机倍率 |
| `color_curve` / `color_spawn_curve` / `color_scale_min` / `color_scale_max` | 3 通道曲线 / `[r, g, b]` | 颜色曲线与出生缩放 |
| `alpha_curve` / `alpha_scale_curve` | 1 通道曲线 | 透明度曲线（另支持 `alpha_scale_curve_min/max`） |
| `rotation` / `rotation_rate` | `[min, max]` | `rotation` 单位为圈，`rotation_rate` 单位为圈/秒 |
| `subuv` / `subuv_blend` / `subuv_random` / `sub_image_curve` | `[cols, rows]` / 布尔 / 曲线 | 序列帧按**行优先**切割（`cx = frame % cols`、`cy = frame / cols`，帧号从 `0` 开始）与播放控制 |
| `offset` / `bone_space` / `follow_bone` | `[x, y, z]`（方块）/ 布尔 | 偏移、局部空间与骨骼跟随 |
| `velocity` / `velocity_min` / `velocity_max` / `velocity_life_curve` | 范围 / 曲线 | 初速与速度曲线 |
| `gravity` / `drag` / `drag_curve` / `inherit_velocity` | 浮点（`gravity` 默认 `0.6`） | 重力、阻尼与速度继承 |
| `location_min` / `location_max` / `location_curve` | `[x, y, z]` / 曲线 | 出生盒分布与位置曲线 |
| `camera_offset` / `camera_offset_curve` | 浮点 / 曲线 | 沿视线前后偏移 |
| `attractor` / `orbit` / `axis_lock` / `velocity_align` | 对象 / 字符串（`EPAL_NONE`）/ 布尔 | 吸引子、环绕、锁轴与速度朝向 |

### 4.3 `ribbon` / `beam` / `mesh` 专用字段

- **`type: "ribbon"`**（嵌套于 `ribbon: { ... }`，兼容顶层键）：

| 字段 | 默认值 | 用途 |
|---|---|---|
| `spawn_mode` | `"distance"` | `"distance"`（按位移采样）或 `"rate"`（按时间采样） |
| `life_seconds` | 同 `life[0]` | 拖尾时长（秒） |
| `width` / `half_width_ue` | 自动 | 拖尾全宽 / 半宽 |
| `tile_distance_ue` / `uv_mode` | `1.0` / `"distance"` | UV 周期与模式（`"distance"`/`"lifetime"`/`"fraction"`） |
| `taper_head` / `taper_tail` | `0.0` / `0.15` | 头尾收尖比例 |
| `min_vertex_distance` | `0.05` | 相邻采样最小间距 |
| `tessellation_step` / `max_tessellation` | `0.08` / `8`（`1..64`） | 细分步长与上限 |
| `max_points` / `max_vertices` | `128`（`2..4096`）/ `4096`（`4..65536`） | 历史点与顶点上限 |

- **`type: "beam"`**：`length`（MC 像素）、`segments`（`1..128`）。
- **`type: "mesh"`**：需提供 `mesh` 对象：
  - `basis`（必填）：3×3 坐标基矩阵数组 `[[...], [...], [...]]`；
  - `vertices` 或 `vertices_ref`（二选一）：顶点数组须为完整三角面（点数 `> 0` 且为 `3` 的倍数；常规发射器上限 `12288` 顶点，`held` 发射器上限 `32768` 顶点），每顶点为 **5 元 `[x, y, z, u, v]`** 或 **8 元 `[x, y, z, u, v, nx, ny, nz]`**；多发射器共用时可存入 `extras.fx.mesh_vertices.<key>` 顶点池并通过 `"vertices_ref": "<key>"` 引用；
  - `rotation_order`（默认 `"xyz_euler"`）、`locked_axes`（默认 `"EDVLF_None"`）、`scale_min`/`scale_max`/`scale_curve`、`rotation_min`/`rotation_max`/`rotation_rate_min`/`rotation_rate_max`（`rotation_rate_units` 支持 `"turns_per_second"`、`"deg_per_second"`、`"rad_per_second"`）。

### 4.4 外挂皮肤包 `fx_emitters` 作用域

`assets/<namespace>/tml_skin_addons/<id>.json` 中的 `fx_emitters`：未写 `skins` 时自动限定为当前扩展包注册的皮肤 ID；显式写了 `skins` 时会自动剔除 `"base"` 与空字符串。

### 4.5 最小语法骨架

```json
{
  "extras": {
    "fx": {
      "enabled": true,
      "mesh_vertices": {
        "<mesh_key>": [[0, 0, 0, 0, 0], [1, 0, 0, 1, 0], [0, 1, 0, 0, 1]]
      },
      "emitters": [
        {
          "name": "<emitter_id>",
          "bone": "<bone>",
          "texture": "<namespace>:<texture_path>",
          "type": "sprite",
          "blend": "additive",
          "trigger": "shot",
          "count": 8,
          "life": [0.1, 0.2],
          "size": [1.0, 1.0],
          "skins": ["<skin_id>"]
        }
      ]
    }
  }
}
```
