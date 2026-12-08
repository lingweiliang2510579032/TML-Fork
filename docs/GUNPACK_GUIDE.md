# TML-Fork 枪包制作与配置指南

本指南面向希望手工制作 **TaCZ 高精度三角网格（Mesh）枪包** 的创作者。你不需要懂 Java 或模组开发，只要会基本的 3D 建模（Blender / Blockbench）和 JSON 编辑，就可以按本指南从零做出一套能够正常进游戏使用的网格枪包，并按需开启皮肤、自发光、粒子特效、武器挂饰、终结击杀特效、击杀图标及蓄力多弹种武器等扩展能力。

---

## 目录

- [第 1 章：开始之前（环境与工作原理）](#第-1-章开始之前环境与工作原理)
- [第 2 章：从零搭出第一把可运行的网格枪](#第-2-章从零搭出第一把可运行的网格枪)
- [第 3 章：手工制作、对齐与导出 `poly_mesh` 模型](#第-3-章手工制作对齐与导出-poly_mesh-模型)
- [第 4 章：骨骼级扩展标记（贴图、发光、换皮、PBR 材质）](#第-4-章骨骼级扩展标记贴图发光换皮pbr-材质)
- [第 5 章：模型顶层 `extras` 视觉与特效配置](#第-5-章模型顶层-extras-视觉与特效配置)
- [第 6 章：多皮肤系统、瞄具联动换皮与工作台皮肤卡](#第-6-章多皮肤系统瞄具联动换皮与工作台皮肤卡)
- [第 7 章：武器挂饰、终结击杀特效与击杀图标](#第-7-章武器挂饰终结击杀特效与击杀图标)
- [第 8 章：进阶玩法配置与近战 / 投掷物支持](#第-8-章进阶玩法配置与近战--投掷物支持)
- [第 9 章：枪包过大时的体积瘦身与性能优化实战](#第-9-章枪包过大时的体积瘦身与性能优化实战)
- [第 10 章：打包发布规范、游戏内配置与常见问题排查](#第-10-章打包发布规范游戏内配置与常见问题排查)

---

## 第 1 章：开始之前（环境与工作原理）

### 1.1 运行环境要求

| 组件 | 要求版本 | 说明 |
|---|---|---|
| Minecraft | `1.20.1` | 仅支持 1.20.1 |
| Forge | `47.x`（建议 `47.4.10` 或以上） | 常规 Forge 客户端与服务端 |
| **TaCZ（永恒枪械工坊：零）** | `1.1.7` ~ `1.2.0-hotfix` | 推荐使用 `1.2.0-hotfix`；不兼容 `1.1.6` 及更早版本 |
| **TML-Fork** | `0.1.35` | 需安装经过重混淆构建的正式 `.jar` 产物（通用挂件与 3D 编辑器需 `0.1.34+`，近战墙地空间撕裂着地特效需 `0.1.35+`） |
| LRTactical（可选） | `0.4.3` ~ `0.4.4` | 仅当制作近战武器或投掷物网格扩展包时需要 |
| Oculus 光影（可选） | `1.8.0` 及兼容版本 | 用于开启光影及 labPBR 质感 |

> **重要提醒**：游戏目录的 `mods/` 文件夹中**只能放一份** `taczmeshloader` 模组文件。如果同时放了原版 TaCZ Mesh Loader 与 TML-Fork，或放了两个不同版本的 `.jar`，Forge 启动时会只加载其中一个，导致你修改的内容看似没有生效。

### 1.2 TaCZ 与 TML-Fork 各自负责什么

制作和排错时，先分清两者的边界会省去大量时间：

- **TaCZ 本体**：负责枪械物品注册、合成配方、射击与换弹逻辑、动画状态机、视角定位（`idle_view` / `iron_view`）、手部位置、配件系统与常规音效。
- **TML-Fork**：负责读取骨骼上的 `poly_mesh` 任意三角网格、GPU 缓冲缓存、光影兼容、皮肤/挂饰/终结特效/击杀图标系统，以及模型中通过 `extras` 声明的材质、粒子与玩法扩展。
- **你的枪包**：存放全部模型、贴图、动画、音效与 JSON 参数。TML-Fork 是纯数据驱动的通用前置，无需修改模组代码即可实现单把枪的专属效果。

### 1.3 方块模型与网格模型可以混用

TaCZ 默认渲染每个骨骼里的 `cubes`（方块集合），而开启 TML-Fork 网格模式后，每个骨骼可以额外携带 `poly_mesh`（任意三角面或四边面网格）。两者**互不排斥**——你可以在枪身使用精细的 `poly_mesh`，同时把隐藏定位骨或部分配件保留为普通 `cubes`。

### 1.4 修改文件后何时热重载、何时重启游戏

| 修改的内容 | 是否需要重启游戏 | 推荐刷新方式 |
|---|---|---|
| 枪械数值 `data/`、配方 `recipes/`、语言 `lang/` | 通常不需要 | 游戏内执行 `/tacz reload` |
| 贴图 `.png` / `.jpg`、普通音效 `.ogg` | 通常不需要 | 按 `F3 + T` 重载资源包，必要时再执行 `/tacz reload` |
| 网格模型 `_geo.json` 结构、皮肤表、新增挂饰/击杀特效定义 | **建议完整重启客户端** | 重启游戏以确保模型缓存、预热索引与物品栏列表全部刷新 |

---

## 第 2 章：从零搭出第一把可运行的网格枪

不要一上来就堆满特效。最稳妥的办法是先用一套最小文件结构把枪在游戏里正常刷出来、能开枪、能换弹，然后再逐步加皮肤、发光和粒子。

### 2.1 标准枪包目录结构

把你的枪包文件夹放到游戏实例的 `tacz/<你的枪包文件夹>/` 下即可进行开发测试（打包成 `.zip` 时，压缩包顶层直接放下面这四个一级条目，**不要外面多套一层文件夹**）：

```text
my_gunpack/
├─ gunpack.meta.json                                 # 枪包元信息（必填）
├─ assets/
│  └─ mypack/                                        # 你的命名空间（全小写字母、数字、下划线）
│     ├─ gunpack_info.json                           # 枪包名称、作者、版本信息（必填）
│     ├─ display/
│     │  ├─ guns/
│     │  │  └─ my_rifle_display.json                 # 枪械显示配置（此处开启 mesh 模式）
│     │  └─ attachments/
│     │     └─ my_scope_display.json                 # 配件显示配置（可选）
│     ├─ geo_models/
│     │  ├─ gun/
│     │  │  └─ my_rifle_geo.json                     # 枪械网格模型（poly_mesh + extras）
│     │  └─ attachment/
│     │     └─ my_scope_geo.json                     # 配件网格模型（可选）
│     ├─ animations/
│     │  └─ my_rifle.animation.json                  # 枪械动画文件
│     ├─ textures/
│     │  └─ gun/
│     │     ├─ uv/
│     │     │  ├─ my_rifle.png                       # 枪身主贴图（支持 .png 或 .jpg）
│     │     │  ├─ my_rifle_n.png                     # 可选：法线贴图（labPBR）
│     │     │  └─ my_rifle_s.png                     # 可选：光滑度/金属度贴图（labPBR）
│     │     ├─ slot/
│     │     │  └─ my_rifle.png                       # 背包与快捷栏槽位图标（建议 256x128 等常见比例）
│     │     └─ hud/
│     │        └─ my_rifle.png                       # 右下角 HUD 剪影图标
│     ├─ lang/
│     │  └─ zh_cn.json                               # 中文名称与描述
│     ├─ tacz_sounds/
│     │  └─ my_rifle/
│     │     ├─ shoot.ogg                             # 枪械音效（Ogg Vorbis 格式）
│     │     └─ reload.ogg
│     └─ tml/                                        # TML-Fork 扩展定义目录（按需创建）
│        ├─ charms/                                  # 武器挂饰定义 *.json
│        ├─ killfx/                                  # 终结击杀特效定义 *.json
│        └─ killicons/                               # 击杀图标定义 *.json
├─ data/
│  └─ mypack/
│     ├─ index/
│     │  └─ guns/
│     │     └─ my_rifle.json                         # 枪械注册索引
│     ├─ data/
│     │  └─ guns/
│     │     └─ my_rifle_data.json                    # 枪械战斗数值
│     ├─ recipes/
│     │  └─ gun/
│     │     └─ my_rifle.json                         # 枪械工作台合成配方
│     └─ tacz_tags/
│        └─ attachments/
│           └─ allow_attachments/
│              └─ my_rifle.json                      # 允许安装的配件列表
└─ tacz_sounds/                                      # 建议在包根目录同步保留一份相同音效
   └─ my_rifle/
      ├─ shoot.ogg
      └─ reload.ogg
```

> **提示**：命名空间（上例中的 `mypack`）与所有文件名请严格使用**全小写英文字母、数字和下划线**，避免空格和大写字母，否则 Minecraft 的 `ResourceLocation` 会直接报错。

### 2.2 最小可运行文件模板

以下所有 JSON 均为严格合法格式，你可以直接复制并把 `mypack`、`my_rifle` 替换为自己的命名空间和武器名。

#### 1) `gunpack.meta.json`

```json
{
  "namespace": "mypack"
}
```

#### 2) `assets/mypack/gunpack_info.json`

```json
{
  "version": "1.0.0",
  "name": "mypack.pack.name",
  "desc": "mypack.pack.desc",
  "license": "All Rights Reserved",
  "authors": ["YourName"],
  "date": "2026-12-07"
}
```

#### 3) `assets/mypack/lang/zh_cn.json`

```json
{
  "mypack.pack.name": "示例网格枪包",
  "mypack.pack.desc": "基于 TML-Fork 制作的自定义网格枪包",
  "mypack.gun.my_rifle.name": "示例突击步枪",
  "mypack.gun.my_rifle.desc": "使用 poly_mesh 网格渲染的突击步枪"
}
```

#### 4) `data/mypack/index/guns/my_rifle.json`

```json
{
  "name": "mypack.gun.my_rifle.name",
  "display": "mypack:my_rifle_display",
  "data": "mypack:my_rifle_data",
  "tooltip": "mypack.gun.my_rifle.desc",
  "type": "rifle"
}
```

#### 5) `data/mypack/data/guns/my_rifle_data.json`

```json
{
  "ammo": "tacz:556x45",
  "ammo_amount": 30,
  "bolt": "closed_bolt",
  "rpm": 650,
  "bullet": {
    "life": 0.8,
    "bullet_amount": 1,
    "damage": 7.5,
    "tracer_count_interval": 0,
    "extra_damage": {
      "armor_ignore": 0.25,
      "head_shot_multiplier": 1.75,
      "damage_adjust": [
        { "distance": 30, "damage": 7.5 },
        { "distance": 80, "damage": 5.5 },
        { "distance": "infinite", "damage": 4.0 }
      ]
    },
    "speed": 260,
    "gravity": 0.0245,
    "knockback": 0,
    "friction": 0.01,
    "ignite": false,
    "pierce": 1
  },
  "reload": {
    "type": "magazine",
    "feed": {
      "empty": 1.8,
      "tactical": 1.4
    },
    "cooldown": {
      "empty": 2.4,
      "tactical": 1.9
    }
  },
  "draw_time": 0.55,
  "put_away_time": 0.35,
  "aim_time": 0.2,
  "sprint_time": 0.2,
  "fire_mode": ["auto", "semi"],
  "recoil": {
    "pitch": [
      { "time": 0, "value": [0.4, 0.4] },
      { "time": 0.25, "value": [0.4, 0.4] },
      { "time": 0.45, "value": [-0.1, -0.1] },
      { "time": 0.65, "value": [0, 0] }
    ],
    "yaw": [
      { "time": 0, "value": [-0.2, 0.2] },
      { "time": 0.35, "value": [0, 0] }
    ]
  },
  "inaccuracy": {
    "stand": 3.5,
    "move": 5.0,
    "sneak": 2.5,
    "lie": 1.5,
    "aim": 0.15
  }
}
```

#### 6) `assets/mypack/display/guns/my_rifle_display.json`（关键：开启 `mesh`）

```json
{
  "model_type": "mesh",
  "model": "mypack:gun/my_rifle_geo",
  "texture": "mypack:gun/uv/my_rifle",
  "hud": "mypack:gun/hud/my_rifle",
  "slot": "mypack:gun/slot/my_rifle",
  "animation": "mypack:my_rifle",
  "use_default_animation": "rifle",
  "third_person_animation": "default",
  "transform": {
    "scale": {
      "thirdperson": [0.6, 0.6, 0.6],
      "ground": [0.6, 0.6, 0.6],
      "fixed": [1.2, 1.2, 1.2]
    }
  },
  "muzzle_flash": {
    "texture": "tacz:flash/common_muzzle_flash",
    "scale": 0.75
  },
  "shell": {
    "initial_velocity": [5, 2, 1],
    "random_velocity": [1, 1, 0.25],
    "acceleration": [0.0, -10, 0.0],
    "angular_velocity": [360, -1200, 90],
    "living_time": 1.0
  },
  "sounds": {
    "shoot": "mypack:my_rifle/shoot",
    "shoot_3p": "mypack:my_rifle/shoot",
    "reload_empty": "mypack:my_rifle/reload",
    "reload_tactical": "mypack:my_rifle/reload",
    "dry_fire": "tacz:dry_fire",
    "fire_select": "tacz:fire_select"
  },
  "offhand_show": {
    "pos": [1, 19, 4],
    "rotate": [0, 0, 50],
    "scale": [0.5, 0.5, 0.5]
  },
  "hotbar_show": {
    "0": {
      "pos": [-1, 19, 3],
      "rotate": [-180, 0, 130],
      "scale": [0.5, 0.5, 0.5]
    }
  }
}
```

> **最关键的一行**：`"model_type": "mesh"`。如果不写这一行，TaCZ 会按默认方块模型加载器处理，完全忽略骨骼里的 `poly_mesh` 数据。

#### 7) `assets/mypack/geo_models/gun/my_rifle_geo.json`（最小骨架与 `poly_mesh` 结构）

```json
{
  "format_version": "1.12.0",
  "minecraft:geometry": [
    {
      "description": {
        "identifier": "geometry.my_rifle",
        "texture_width": 1024,
        "texture_height": 1024,
        "visible_bounds_width": 6,
        "visible_bounds_height": 3,
        "visible_bounds_offset": [0, 0.5, 0]
      },
      "bones": [
        { "name": "root", "pivot": [0, 8, 8] },
        { "name": "idle_view", "parent": "root", "pivot": [0, 11.5, 16] },
        { "name": "iron_view", "parent": "root", "pivot": [0, 10.6, 13] },
        { "name": "lefthand_pos", "parent": "root", "pivot": [-2, 6, 4] },
        { "name": "righthand_pos", "parent": "root", "pivot": [2, 6, 10] },
        {
          "name": "gun",
          "parent": "root",
          "pivot": [0, 8, 8],
          "poly_mesh": {
            "normalized_uvs": true,
            "positions": [
              [-1.0, 7.0, 2.0],
              [1.0, 7.0, 2.0],
              [1.0, 9.0, 2.0],
              [-1.0, 9.0, 2.0]
            ],
            "normals": [
              [0.0, 0.0, -1.0]
            ],
            "uvs": [
              [0.0, 0.0],
              [1.0, 0.0],
              [1.0, 1.0],
              [0.0, 1.0]
            ],
            "polys": [
              [[0, 0, 0], [1, 0, 1], [2, 0, 2]],
              [[0, 0, 0], [2, 0, 2], [3, 0, 3]]
            ]
          }
        },
        { "name": "muzzle_flash", "parent": "gun", "pivot": [0, 8.5, -10] },
        { "name": "shell", "parent": "gun", "pivot": [1.0, 8.5, 5.0] },
        { "name": "bolt", "parent": "gun", "pivot": [0, 8.5, 5.0] },
        { "name": "magazine", "parent": "gun", "pivot": [0, 5.5, 6.0] }
      ]
    }
  ]
}
```

### 2.3 进游戏做首次验证

1. 将准备好的 `my_gunpack` 文件夹放入游戏目录的 `tacz/` 下。
2. 启动游戏，进入单人创造模式世界。
3. 打开创造模式物品栏的 TaCZ 枪械分页，找到你的枪并取出。
4. 检查四件事：手持第一人称看得到模型、按左键能开枪并有声音、按右键能进入机瞄、按 `R` 能触发换弹动画。

只要这四步全部正常，你的网格枪包骨架就已经跑通了。

---

## 第 3 章：手工制作、对齐与导出 `poly_mesh` 模型

### 3.1 推荐的建模与对齐流程（Blender + Blockbench）

手工做网格枪最怕**大小不对、方向反了、拿在手里歪斜**。最省力的标准做法是以 **TaCZ 官方自带枪** 作为参照：

1. **取一把同类官方参照枪**：从 TaCZ 默认枪包的 `assets/tacz/geo_models/gun/` 中选一把与你目标武器同类型的模型（步枪参考 `ak47_geo.json` 或 `m4a1_geo.json`，狙击枪参考 `ai_awp_geo.json`），用 **Blockbench** 打开后导出为 `.obj` 作为参照体。
2. **在 Blender 中导入参照枪与你的模型**：按 **朝向 → 大小 → 位置** 的顺序对齐，千万不要打乱顺序：
   - **朝向**：与参照枪枪口方向一致、枪身竖直不倾斜。
   - **大小**：将你的模型等比缩放，让枪身总长、握把粗细、瞄具导轨高度与参照枪基本一致。
   - **位置**：优先让**右手握把、扳机、枪口轴线、机瞄瞄准线**与参照枪贴合。
   - 对齐完成后在 Blender 中按 `Ctrl + A` 应用全部变换（位置、旋转、缩放），确保最终缩放为 `[1, 1, 1]`。
3. **拆分活动部件**：把需要独立运动的零件按骨骼拆分成独立对象：
   - 静止枪身主体 → `gun`
   - 弹匣 → `magazine`（如需要换弹时出现第二弹匣则拆 `additional_magazine`）
   - 枪栓 / 抛壳窗盖 → `bolt`
   - 扳机 / 保险 / 枪管等其他活动件 → 按对应动画骨骼名拆分
   - 若打算做独立瞄具配件，把瞄具单独拆出做成配件模型，不要留在裸枪主体里。
4. **导出网格数据写入 `_geo.json`**：把每个部件的顶点、法线、UV、三角面写入对应骨骼的 `poly_mesh` 对象中（可通过 Blender Python 导出脚本或现有的 OBJ 转 Bedrock `poly_mesh` 转换工具批量生成）。

### 3.2 坐标系与 `pivot` 避坑法则

理解这两条规则能避免 90% 的“模型飞天 / 零件错位”问题：

1. **尺寸单位**：`_geo.json` 使用 Bedrock 模型像素单位，**`1 格（1 米） = 16 像素`**。
2. **`positions` 与 `pivot` 都写模型绝对像素坐标**：
   - TML-Fork 烘焙每个骨骼的 `poly_mesh` 顶点时，会自动执行 `(顶点坐标 - 本骨 pivot) / 16`（其中 Y 轴翻转），而动画骨骼层级渲染时又会把各级相对 `pivot` 逐层加回来。
   - **直接结论**：写入 `positions` 时直接写该顶点在模型空间中的绝对像素坐标；写入 `pivot` 时写该骨骼自身的旋转中心绝对像素坐标。静止状态下两者自然抵消，零件会精准停留在你建模的位置，**切勿手动给顶点再加减父骨骼偏移**。

### 3.3 `poly_mesh` 字段详解

```json
{
  "poly_mesh": {
    "normalized_uvs": true,
    "smooth_normals": false,
    "positions": [
      [-1.0, 7.0, 2.0],
      [1.0, 7.0, 2.0],
      [1.0, 9.0, 2.0]
    ],
    "normals": [
      [0.0, 0.0, -1.0]
    ],
    "uvs": [
      [0.0, 0.0],
      [1.0, 0.0],
      [1.0, 1.0]
    ],
    "polys": [
      [[0, 0, 0], [1, 0, 1], [2, 0, 2]]
    ]
  }
}
```

| 字段 | 必填 | 说明与注意事项 |
|---|---|---|
| `positions` | 是 | 嵌套数组 `[[x, y, z], ...]`，模型空间像素坐标。不能写成扁平一维数组。 |
| `normals` | 是 | 嵌套数组 `[[nx, ny, nz], ...]`。即使未开启平滑法线，解析器仍会读取该数组，**至少要提供一个有效法线**（例如 `[[0, 1, 0]]`）且索引不能越界。 |
| `uvs` | 是 | 嵌套数组 `[[u, v], ...]`。支持超过 `[0, 1]` 的平铺 UV。 |
| `normalized_uvs` | 否 | 设为 `true` 时，`uvs` 按 `0.0 ~ 1.0` 归一化坐标读取；不写或为 `false` 时，按像素坐标除以 `texture_width` / `texture_height` 计算。**强烈建议统一设为 `true`**，更不易因改贴图分辨率而错位。 |
| `polys` | 是 | 面索引列表。每个顶点三元组顺序固定为 **`[顶点索引, 法线索引, UV索引]`**——注意第 2 位是法线、第 3 位是 UV，写反会导致整把枪贴图花掉。 |
| `smooth_normals` | 否 | 默认 `false`（平面着色，支持三角面或四边面）。设为 `true` 时使用 `normals` 提供的逐顶点平滑法线，曲面光影更圆润，但**要求 `polys` 中每个面都必须是三角面（3 个顶点）**。 |

> **UV 的 V 轴方向提醒**：TML-Fork 内部开启了 `FLIP_UV_V = true`（即渲染时会把 `v` 翻转为 `1 - v`）。如果你从 Blender（UV 原点在左下角）直接导出 `u, v`，通常直接匹配；如果进游戏发现贴图**整张上下颠倒**，只需要在导出脚本中把 `v` 改成 `1.0 - v` 即可。

> **混用 `cubes` 时的必填项**：如果同一个 `_geo.json` 里保留了方块 `cubes`（例如占位方块），每个 cube **必须写 `"uv"` 字段**（如 `"uv": [0, 0]`），缺少 `"uv"` 会导致 TaCZ 加载模型时直接报错。

### 3.4 贴图格式与光影 PBR 支持

- **图片格式与 `.jpg` 路径规则**：TML-Fork 原生支持 **`.png`** 与 **`.jpg` / `.jpeg`**，但两类配置写法有明确边界，切勿混用：
  - **`display` JSON 里的主贴图（`texture` / `hud` / `slot`）**：由 TaCZ 原生转换器解析（会自动补全 `.png` 后缀），**必须保持 `.png` 格式**。
  - **TML-Fork 管理的贴图字段**（`extras.skins[].texture`、`bones[].texture`、`bones[].surface_material.textures.*`、`extras.emissive.texture`、`extras.starflow.texture`、`extras.fx.emitters[].texture`、`tml/charms/*.json`、`tml/killfx/*.json`、`tml/killicons/*.json` 等）：只要图片本身不需要透明通道，即可转为高质量 `.jpg`，并在 JSON 中写成**完整资源路径**（例如 `"mypack:textures/gun/uv/my_rifle_gold.jpg"`），显著减小枪包体积。
- **Oculus / Iris 光影 labPBR 贴图**：只需在与主贴图同目录下放置同名伴生图即可被光影识别与预热（使用 labPBR 伴生图时，对应的主贴图请保持 `.png`）：
  - 主贴图：`my_rifle.png`
  - 法线贴图：`my_rifle_n.png`
  - 高光/光滑度/金属度贴图：`my_rifle_s.png`

### 3.5 使用配套脚本一键导出 `poly_mesh`（免手写 JSON）

仓库的 [`tools/`](../tools/README.md) 目录已附带两套零硬编码通用导出脚本，创作者只需要按需替换输入/输出路径即可把模型注入参照枪 `_geo.json`：

- **路线 A：已有 `.obj` 文件（纯 Python 标准库，无需装第三方包）**：

```bash
python tools/obj_to_polymesh.py \
  --input <你的模型.obj> \
  --template <参照枪_geo.json> \
  --output <你的枪包>/assets/<命名空间>/geo_models/gun/<枪名>_geo.json \
  --strip-cubes
```

  - 常用可选参数：`--bone gun`（把整份 OBJ 合并到单骨）、`--flip-v`（进游戏贴图上下颠倒时启用）、`--smooth-normals`（开启平滑法线）、`--scale 1.0`（模型已是像素单位时使用）。

- **路线 B：在 Blender 3.6 / 4.x 内直接导出（[`tools/blender_export_polymesh.py`](../tools/blender_export_polymesh.py)）**：
  - 在 Blender 中把各部件的对象名改成对应骨骼名（如 `gun`、`bolt`、`magazine`）；
  - 在「脚本（Scripting）」工作区打开该脚本，修改顶部配置区的 `OUTPUT_PATH`（必填）与 `TEMPLATE_GEO_PATH` / `COLLECTION_NAME`（可选）后直接点击运行，或者用命令行无头批量导出：

```bash
blender -b <你的工程.blend> -P tools/blender_export_polymesh.py -- \
  --output <你的枪包>/assets/<命名空间>/geo_models/gun/<枪名>_geo.json \
  --template <参照枪_geo.json> \
  --collection <集合名> \
  --strip-cubes
```

---

## 第 4 章：骨骼级扩展标记（贴图、发光、换皮、PBR 材质）

以下字段全部直接写在 `minecraft:geometry[0].bones[]` 的**单个骨骼对象**上（与 `"name"`、`"pivot"`、`"poly_mesh"` 同级）。

### 4.1 特殊骨骼命名约定

无需额外配置，只要骨骼名符合以下约定，TML-Fork 就会自动走对应渲染通道：

| 骨骼名特征 | 生效效果 |
|---|---|
| 名称包含 `translucent`（不区分大小写） | 走半透明渲染通道（适合玻璃、全息镜片、能量罩等带半透明 Alpha 的部件；在武器挂饰与玩偶模型上会自动启用双面半透明无背面剔除渲染） |
| 名称以 `_illuminated` 结尾 | 强制满亮度渲染（不受环境明暗影响，该标志会继承给子骨骼） |
| `ocular` / `ocular_sight` / `ocular_scope` | 瞄具镜片模板区域（由 TaCZ 瞄具通道控制） |
| `ocular_ring` | 瞄具外圈区域 |
| `division` / `division_2` 等 | 瞄具分划平面（非开镜时自动隐藏，仅在开镜模板内渲染） |
| `magazine` / `additional_magazine` | 弹匣与副弹匣网格，自动联动 TaCZ 换弹显隐控制 |

### 4.2 逐骨扩展字段一览

#### 1) `"texture"`：单根骨骼独立贴图（支持按皮肤切换）

可以让某个零件（例如全息屏幕、独立发光件、特殊配件）使用单独的贴图，而不用和主枪挤在同一张 UV 里：

```json
{
  "name": "energy_core",
  "parent": "gun",
  "pivot": [0, 8, 4],
  "texture": "mypack:gun/uv/energy_core",
  "poly_mesh": { }
}
```

也可以写成对象，按当前皮肤 ID 切换不同贴图（未命中时回退 `"default"`）：

```json
{
  "name": "energy_core",
  "parent": "gun",
  "pivot": [0, 8, 4],
  "texture": {
    "base": "mypack:gun/uv/core_blue",
    "gold": "mypack:gun/uv/core_gold",
    "default": "mypack:gun/uv/core_blue"
  },
  "poly_mesh": { }
}
```

#### 2) `"glow"`：逐骨叠加发光与滚动能量条

给单个骨骼叠加一层全亮加法混合（Additive）发光，常用于呼吸灯、能量管、瞄具刻线：

```json
{
  "name": "energy_strip",
  "parent": "gun",
  "pivot": [0, 8, 0],
  "texture": "mypack:gun/uv/energy_mask",
  "glow": {
    "speed_u": -0.35,
    "speed_v": 0.0,
    "alpha": 0.65,
    "tint": {
      "base": [0.2, 0.85, 1.0],
      "gold": [1.0, 0.8, 0.25]
    }
  },
  "poly_mesh": { }
}
```

- 简单用法可以直接写 `"glow": true`。
- `speed_u` / `speed_v`：UV 滚动速度（单位：UV/秒），设为非零即可做出流光效果。
- `alpha`：亮度/透明度系数（默认 `1.0`；亮底遮罩图建议 `0.4 ~ 0.7` 防止过曝）。
- `tint`：染色 RGB，可写 `[r, g, b]` 供全皮肤共用，或按皮肤 ID 写成映射对象。

#### 3) `"starflow": true`：参与星流流动叠加层

标上 `"starflow": true` 的骨骼会在正常渲染之外，额外叠画一层在顶层 `extras.starflow`（或皮肤 `starflow`）配置的流动星空纹理。未标记的骨骼（例如透明镜片）不会叠加。

#### 4) `"skins"`：按皮肤显示/隐藏替换部件

不同皮肤拥有不同外观建模时，把专属零件挂在独立骨骼上并标明所属皮肤 ID：

```json
{
  "name": "dragon_fin",
  "parent": "gun",
  "pivot": [0, 9, 2],
  "skins": ["gold", "mythic"],
  "poly_mesh": { }
}
```

只在当前皮肤为 `gold` 或 `mythic` 时显示；未写 `"skins"` 的骨骼在所有皮肤下都会显示。

#### 5) `"nbt_match"`：按武器物品 NBT 条件显隐部件

适合根据弹种、形态或自定义 NBT 标签切换模型外观（例如复合弓根据当前选中箭头切换箭头模型）：

```json
{
  "name": "arrow_head_flame",
  "parent": "magazine",
  "pivot": [0, 8, 0],
  "nbt_match": {
    "key": "TmlChargeAmmo",
    "values": ["mypack:arrow_flame"],
    "default_when_missing": false
  },
  "poly_mesh": { }
}
```

#### 6) `"inspect_hide": true` 与 `"scale": [0, 0, 0]`

- `"inspect_hide": true`：配合顶层 `extras.inspect_hide` 的时间窗，在检视动画指定时间段内只隐藏**本骨骼自身的网格**，**不影响子骨骼**。
- `"scale": [0, 0, 0]`：设置骨骼静止默认缩放为 0（平时隐藏），动画轨道把缩放拉回 `[1, 1, 1]` 时再显现（例如检视时展开的隐藏翼片）。

> **隐藏机制重要提醒**：通过动画把骨骼缩放设为 `<= 0.0001` 或隐藏父骨骼时，会**连带隐藏整棵子树**（包含挂载其下的所有子骨骼）。因此皮肤替换件、常驻特效锚点骨，应尽量直接挂在常驻父骨（如 `gun`）下，避免被父骨连带隐藏。

#### 7) `"surface_material"`：通用 PBR 表面材质着色器

当普通漫反射 + labPBR 不够用，或者希望在**不开光影**时也有完整的法线/粗糙度/金属度/自发光/双层流动贴图表现，可以在骨骼上配置 `"surface_material"`（注意：配置了 `"surface_material"` 的骨骼**不要同时写旧版 `"texture"` 字段**）：

```json
{
  "name": "receiver_pbr",
  "parent": "gun",
  "pivot": [0, 8, 8],
  "surface_material": {
    "enabled": true,
    "alpha_mode": "opaque",
    "textures": {
      "diffuse": "mypack:gun/uv/my_rifle_albedo",
      "normal": "mypack:gun/uv/my_rifle_normal",
      "orm": "mypack:gun/uv/my_rifle_orm",
      "emissive": "mypack:gun/uv/my_rifle_emissive"
    },
    "skins": {
      "gold": {
        "diffuse": "mypack:gun/uv/my_rifle_gold_albedo",
        "emissive": "mypack:gun/uv/my_rifle_gold_emissive"
      }
    },
    "dual_flow": {
      "enabled": true,
      "texture": "mypack:gun/uv/energy_flow"
    }
  },
  "poly_mesh": { }
}
```

- `textures` 支持语义键名：`diffuse`（漫反射）、`normal`（法线）、`roughness`（独立粗糙度）或 `orm` / `rma` / `arm`（通道打包图）、`metallic`（金属度）、`ao`（环境光遮蔽）、`emissive`（自发光）、`dual_flow`（双层流动图）。
- `alpha_mode` 支持：`"opaque"`（不透明）、`"mask"` / `"cutout"`（镂空剔除）、`"blend"` / `"translucent"`（半透明混合）。

---

## 第 5 章：模型顶层 `extras` 视觉与特效配置

在 `_geo.json` 根节点（与 `"format_version"`、`"minecraft:geometry"` 同级）添加 `"extras": { ... }` 即可启用整枪级别的渲染增强与数据驱动特效。不写某一项即保持关闭，零性能开销。

### 5.1 光照上限、自发光、星流、检视隐藏与换弹抛壳

```json
{
  "format_version": "1.12.0",
  "extras": {
    "light_limit": {
      "sky": 12,
      "block": 14,
      "keep": 0.35
    },
    "emissive": {
      "enabled": true,
      "texture": "mypack:gun/uv/my_rifle_emissive",
      "tint": [0.3, 0.9, 1.0],
      "alpha": 0.85,
      "pulse_hz": 0.8,
      "pulse_amount": 0.25
    },
    "starflow": {
      "enabled": true,
      "texture": "mypack:gun/uv/starfield",
      "speed_u": 0.03,
      "speed_v": 0.015,
      "scale_u": 1.5,
      "scale_v": 1.5,
      "tint": [0.7, 0.9, 1.2],
      "alpha": 0.8
    },
    "inspect_hide": {
      "from": 1.4,
      "to": 5.8
    },
    "reload_eject": {
      "action": "reload_empty",
      "from": 1.15,
      "to": 1.35,
      "velocity": [3.5, 2.2, 0.8]
    }
  },
  "minecraft:geometry": []
}
```

| 配置项 | 用途 | 关键参数说明 |
|---|---|---|
| `light_limit` | 压制强光过曝（尤其在开启光影正对太阳时） | `sky`/`block` 为 0~15 光照上限（`-1` 不限）；`keep` 为超出部分的保留比例（`0` 硬截断，`0.35` 柔和压缩） |
| `emissive` | 全枪自发光叠加层（不依赖光影包） | `texture` 贴图路径（黑色区域不发光）；`pulse_hz` > 0 时按频率呼吸，`pulse_amount` 为 0~1 振幅 |
| `starflow` | 流动星空叠加层（仅作用于标了 `"starflow": true` 的骨骼） | `speed_u`/`speed_v` 滚动速度，`scale_u`/`scale_v` UV 缩放倍率 |
| `inspect_hide` | 检视隐藏时间窗（秒） | 检视动画进度位于 `[from, to]` 时隐藏标了 `"inspect_hide": true` 的骨骼网格 |
| `reload_eject` | 换弹拉栓时抛出真实弹壳 | 在 `action` 动画进度进入 `[from, to]` 秒区间时触发一次抛壳，`velocity` 为 `[vx, vy, vz]` 初速 |

### 5.2 简易原版粒子开火特效（`shot_fx`）

如果你想快速实现开火时枪口火花 + 沿弹道飞向命中点的粒子链，无需准备额外特效贴图，直接用 `extras.shot_fx`：

```json
"shot_fx": {
  "enabled": true,
  "muzzle_bone": "muzzle_flash",
  "aim_threshold": 0.5,
  "hip_particle": "minecraft:electric_spark",
  "hip_count": 20,
  "hip_speed": 0.35,
  "chain_particle": "minecraft:electric_spark",
  "chain_spacing": 0.4,
  "chain_waves": 3,
  "chain_range": 64.0,
  "chain_jitter": 0.05
}
```

### 5.3 数据驱动粒子、光束、拖尾与网格特效（`fx.emitters`）

对于复杂的自定义贴图粒子（枪口火焰、电弧火花、枪身常驻能量光、检视特效、剑气/光束/拖尾），在 `extras.fx.emitters` 数组中按发射器逐条声明。

#### 常用发射器字段说明

| 字段 | 类型 / 默认值 | 说明 |
|---|---|---|
| `name` | 字符串 | 发射器名称，方便辨识与引用 |
| `bone` | 字符串（必填） | 挂载骨骼名（实时读取该骨骼渲染位置） |
| `texture` | 字符串（必填） | 特效贴图 ID，例如 `mypack:fx/spark`（指向 `textures/fx/spark.png`） |
| `type` | `"sprite"` / `"beam"` / `"ribbon"` / `"mesh"` | 粒子类型：公告板面片、光束、运动拖尾或 3D 网格 |
| `blend` | `"additive"` / `"alpha"` / `"cutout"` | 混合模式；发光火花常用 `additive`，烟雾常用 `alpha` |
| `trigger` | `"shot"` / `"always"` / `"held"` / `"inspect"` / `"animation"` | 触发时机：开火爆发、常驻持续、手持周期、检视时刻、指定动画 |
| `count` / `rate` | 整数 / 浮点 | `shot` 用 `count`（单次爆发颗数）；`always`/`held` 用 `rate`（每秒颗数） |
| `life` | `[min, max]` | 粒子存活时间（秒） |
| `size` | `[min, max]` | 粒子边长（MC 像素，16 px = 1 格） |
| `size_curve` | `[[t, mult], ...]` | 随归一化寿命 `t ∈ [0, 1]` 的尺寸倍率曲线 |
| `color_curve` | `[[t, r, g, b], ...]` | 随寿命的 RGB 颜色曲线（`0.0 ~ 1.0`） |
| `alpha_curve` | `[[t, a], ...]` | 随寿命的不透明度曲线 |
| `velocity` | `[min, max]` | 随机三维初速（方块/秒） |
| `gravity` / `drag` | 浮点 | 重力加速度（方块/秒²，向下为正）与空气阻力阻尼 |
| `offset` | `[x, y, z]` | 发射点微调偏移（单位：方块） |
| `bone_space` | 布尔（默认 `false`） | 设为 `true` 时 `offset` 按骨骼局部坐标系解释，推荐与 `follow_bone` 搭配 |
| `follow_bone` | 布尔（默认 `false`） | 设为 `true` 时粒子持续跟随挂载骨骼移动（如枪身贴合光环/箭头光效） |
| `subuv` / `subuv_blend` | `[cols, rows]` / 布尔 | 序列帧贴图切割行列数与相邻帧平滑混合 |
| `ads` | `"show"` / `"hide"` / `"only"` | 开镜可见性：全显示、开镜隐藏（防挡准星）、仅开镜显示 |
| `skins` | 字符串数组 | 可选皮肤白名单，仅在指定皮肤下生效 |
| `nbt_match` | 对象 | 可选 NBT 条件匹配，结构同第 4 章骨骼级 `nbt_match` |
| `bloom` / `bloom_intensity` | 布尔 / `0.0 ~ 1.0` | 是否送入泛光后处理通道及泛光强度 |
| `animations` / `at` | 字符串数组 / 浮点 | 配合 `trigger: "animation"` 或 `"inspect"`，在指定动作与时刻（秒）触发 |

#### 可直接参考的完整 `fx.emitters` 示例（开火枪口火花 + 常驻枪身光点）

```json
"fx": {
  "enabled": true,
  "emitters": [
    {
      "name": "muzzle_sparks",
      "bone": "muzzle_flash",
      "texture": "mypack:fx/spark_glow",
      "type": "sprite",
      "blend": "additive",
      "trigger": "shot",
      "ads": "hide",
      "count": 10,
      "life": [0.08, 0.16],
      "size": [3.5, 6.0],
      "size_curve": [[0.0, 1.0], [1.0, 0.1]],
      "color_curve": [[0.0, 1.0, 0.9, 0.5], [1.0, 1.0, 0.35, 0.05]],
      "alpha_curve": [[0.0, 1.0], [0.7, 0.8], [1.0, 0.0]],
      "velocity": [0.6, 1.8],
      "gravity": 0.4,
      "drag": 2.0,
      "bloom_intensity": 0.45
    },
    {
      "name": "core_ambient_glow",
      "bone": "energy_core",
      "texture": "mypack:fx/soft_orb",
      "type": "sprite",
      "blend": "additive",
      "trigger": "always",
      "follow_bone": true,
      "bone_space": true,
      "offset": [0.0, 0.0, 0.0],
      "rate": 8.0,
      "life": [0.35, 0.55],
      "size": [2.0, 3.0],
      "color_curve": [[0.0, 0.2, 0.85, 1.0], [1.0, 0.1, 0.45, 1.0]],
      "alpha_curve": [[0.0, 0.0], [0.3, 0.7], [1.0, 0.0]],
      "gravity": 0.0,
      "skins": ["gold"],
      "bloom": true
    }
  ]
}
```

### 5.4 网格溶解与全息边缘效果（`extras.dissolve`）

如果希望在检视动画中做出“武器消散/扫描重组”效果，可在顶层配置 `extras.dissolve`，支持按时间曲线驱动的云雾遮罩溶解、平面扫掠溶解以及全息网格描边（`grid_glow`），并可按 `bones` 列表精确指定参与溶解的骨骼。

---

## 第 6 章：多皮肤系统、瞄具联动换皮与工作台皮肤卡

TML-Fork 内置完整的武器皮肤系统，支持在 **TaCZ 改装界面（默认按 `Z` 键）** 像装配件一样插拔皮肤卡，并会自动向 TaCZ 配件工作台追加一个 **「皮肤」** 页签。

### 6.1 在枪械 `_geo.json` 中声明多套皮肤

在枪械 `_geo.json` 顶层 `extras` 中添加 `skins` 数组：

- **第 1 项必须为默认原皮**（推荐 `id` 写 `"base"`）。
- 皮肤数组**至少包含 2 项**时，该武器才会在改装界面激活皮肤槽，且模组会自动在创造模式「皮肤」分页为第 2 项及之后的每套皮肤生成对应的皮肤卡物品。

```json
"extras": {
  "skin_nbt_key": "MeshSkin",
  "skin_group": "mypack",
  "skin_sort": 10,
  "skins": [
    {
      "id": "base",
      "name": "默认原皮",
      "texture": "mypack:gun/uv/my_rifle",
      "sort": 0
    },
    {
      "id": "gold",
      "name": "鎏金典藏",
      "texture": "mypack:gun/uv/my_rifle_gold",
      "icon": "mypack:gun/skin_icon/my_rifle_gold",
      "slot": "mypack:gun/slot/my_rifle_gold",
      "sort": 10,
      "emissive": {
        "texture": "mypack:gun/uv/my_rifle_gold_emissive",
        "tint": [1.0, 0.85, 0.3],
        "alpha": 0.9,
        "pulse_hz": 0.6,
        "pulse_amount": 0.2
      },
      "starflow": {
        "texture": "mypack:gun/uv/gold_stars",
        "speed_u": 0.03,
        "speed_v": 0.01,
        "tint": [1.0, 0.9, 0.5],
        "alpha": 0.75
      }
    }
  ]
}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `id` | 是 | 皮肤唯一标识，写入枪械 NBT（默认键 `MeshSkin`） |
| `name` | 否 | 显示名称（支持中文或语言键，缺省显示 `id`） |
| `texture` | 是 | 该皮肤使用的主贴图 ID |
| `icon` | 否 | 该皮肤卡物品本身的自定义图标贴图 |
| `slot` | 否 | 换上该皮肤后，武器在背包/快捷栏中显示的专属槽位图标 |
| `sort` | 否 | 皮肤在创造栏中的排序权重（越小越靠前） |
| `emissive` / `starflow` | 否 | 覆盖该皮肤专属的自发光或星流参数 |
| `skin_group` / `skin_sort` | 否 | 写在 `extras` 顶层，控制同一枪包内各武器皮肤卡在创造栏的分组与排序 |

### 6.2 瞄具与配件随主枪自动换皮

在网格瞄具的 `_geo.json` 顶层 `extras` 中写入与主枪**相同 `id`** 的 `skins[]`，安装到枪上后，主枪切皮肤时瞄具会自动跟着切换贴图与星流效果。瞄具还支持以下专属扩展字段：

```json
"extras": {
  "light_limit": { "sky": 12, "block": 14, "keep": 0.35 },
  "ads_body": "show",
  "ads_starflow": true,
  "ads_sound": {
    "open": "mypack:scope/ads_open",
    "close": "mypack:scope/ads_close"
  },
  "skins": [
    { "id": "base", "texture": "mypack:attachment/uv/my_scope", "starflow": false },
    {
      "id": "gold",
      "texture": "mypack:attachment/uv/my_scope_gold",
      "ads_starflow": true,
      "starflow": {
        "texture": "mypack:gun/uv/gold_stars",
        "speed_u": 0.025,
        "speed_v": 0.01,
        "tint": [1.0, 0.9, 0.5],
        "alpha": 0.7
      }
    }
  ]
}
```

- `ads_body`: 设为 `"show"` 时，开镜合成阶段也会在镜孔之外画出镜筒/镜体，让金属镜框更有立体感（不影响镜内分划）。
- `ads_starflow`: 设为 `true` 时，开镜画面中镜孔外的镜框也会叠加星流层（严格裁剪在镜孔外，绝不挡分划）。
- `ads_sound`: 指定开镜（`open`）与关镜（`close`）时播放的音效 ID。

### 6.3 生存模式合成皮肤卡配方

在 `data/mypack/recipes/skin/my_rifle_gold_skin.json` 写入 TaCZ 枪械工作台配方，将 `result.group` 设为 `"taczmeshloader:skin"`，配方会自动出现在 TaCZ 配件工作台的「皮肤」页签中：

```json
{
  "type": "tacz:gun_smith_table_crafting",
  "materials": [
    {
      "item": { "item": "minecraft:gold_ingot" },
      "count": 8
    },
    {
      "item": { "item": "minecraft:diamond" },
      "count": 2
    }
  ],
  "result": {
    "type": "custom",
    "group": "taczmeshloader:skin",
    "item": {
      "item": "taczmeshloader:skin_card",
      "count": 1,
      "nbt": {
        "GunId": "mypack:my_rifle",
        "Skin": "gold"
      }
    }
  }
}
```

---

## 第 7 章：武器挂饰、终结击杀特效与击杀图标

这三套外观系统同样接入了 TaCZ 的 **`Z` 键改装界面** 与 **配件工作台页签**，并且全部与枪包解耦，可以跨武器自由搭配。

### 7.1 武器挂饰与可动玩偶（Charm / Doll）

从 **TML-Fork `0.1.33` / `0.1.34`** 起，挂件系统已升级为**全武器通用挂载**与**游戏内实时 3D 编辑**，无需为每把枪逐一补写挂点即可直接使用，同时支持挂坠（`pendant`）与可动玩偶（`doll`）两种挂载模式。

#### 1) 全武器通用挂载与防悬空骨骼解析

- **默认全武器支持**：绝大多数 TaCZ 与 LRTactical 武器（含第三人称/第一人称模型）在改装界面（按 `Z`）都会自动显示挂件槽位，提供「**选挂件**」与「**调位置**」按钮。
- **防悬空骨骼层级追踪（`0.1.34`）**：若武器未显式配置挂点，TML 会按父子骨骼层级跳过静止的 `root`/辅助定位骨，优先解析会随换弹、拉栓等动作一起运动的枪身主骨，避免换弹或动作期间挂件悬空在原地。
- **可选：在枪械 `_geo.json` 的 `extras` 中显式指定或关闭挂点**：
  - 既可以单独声明 `charm_socket`（挂坠挂点）与 `doll_socket`（玩偶挂点），也可以对不同皮肤配置 `skin_overrides`；
  - 若某把特殊武器不希望出现挂件槽位，可设置 `"charm_socket": { "disabled": true }` 显式关闭。

```json
"extras": {
  "charm_socket": {
    "bone": "gun",
    "offset": [-0.08, 0.02, -0.12],
    "rotation_deg": [0.0, 0.0, 0.0],
    "scale": 1.0,
    "skin_overrides": {
      "gold": {
        "bone": "gun",
        "offset": [-0.09, 0.03, -0.12],
        "rotation_deg": [0.0, 0.0, 0.0],
        "scale": 1.1
      }
    }
  },
  "doll_socket": {
    "bone": "gun",
    "offset": [0.06, -0.12, 0.0],
    "rotation_deg": [0.0, 0.0, 0.0],
    "scale": 1.0
  }
}
```

#### 2) 独立挂件 / 玩偶包标准目录结构

挂件/玩偶可以作为独立扩展包发布（放在游戏 `tacz/` 目录下），也可以并入现有枪包中：

```text
my_charm_pack/
├── gunpack.meta.json
├── assets/
│   └── mypack/
│       ├── gunpack_info.json
│       ├── lang/
│       │   ├── zh_cn.json
│       │   └── en_us.json
│       ├── tml/
│       │   └── charms/
│       │       ├── lucky_star.json          # 挂坠定义
│       │       └── mascot_doll.json         # 玩偶定义
│       ├── geo/
│       │   └── charm/
│       │       ├── lucky_star.geo.json
│       │       └── mascot_doll.geo.json
│       ├── animations/
│       │   └── charm/
│       │       └── mascot_doll.animation.json
│       └── textures/
│           ├── pack.png
│           └── charm/
│               ├── lucky_star.png
│               ├── lucky_star_e.png         # 可选：自发光贴图
│               ├── lucky_star_icon.png      # 推荐 128×128 槽位图标
│               ├── mascot_doll.png
│               └── mascot_doll_icon.png
└── data/
    └── mypack/
        └── recipes/
            └── charm/
                ├── lucky_star.json          # 生存模式合成配方
                └── mascot_doll.json
```

#### 3) 模型朝向、UV、贴图与双面半透明子骨制作规范

1. **挂件坐标朝向约定**：
   - 将挂件/玩偶的**插销/连杆背侧朝 `-X`**（贴近并插入枪壁侧），**正面朝 `+X`**（朝向第一人称玩家外侧视角），**上方朝 `+Y`**。
   - 若导出的原始模型正面原本朝 `+Z`，可统一绕 Y 轴旋转 `-90°`：`x' = -z, y' = y, z' = x`（对几何顶点、法线、骨骼 `pivot` 与旋转动画四元数共轭同步换算）。
2. **UV 与透明贴图避坑**：
   - 遵循 Bedrock `FLIP_UV_V` 约定（`v = 1.0 - v`）；遇到超越 `[0, 1]` 边界的平铺纹理时，应按标准重复平铺（`u - floor(u)`）规范化，切勿错误镜像折叠或让单张三角面跨接缝撕裂。
   - 非透明实体材质务必保持 `Alpha = 255`；若对贴图缩放，需分离处理 RGB 与 Alpha 通道（避免透明边缘 `A = 0` 的像素把相邻有效 RGB 染黑导致模型出现黑块/空洞）。
3. **玻璃、水球、亚克力外壳、全息屏幕（双面半透明子骨）**：
   - 将所有半透明面片从实体主骨中拆出为独立子骨骼，命名为 **`<父骨名>_translucent`**（挂在对应 `<父骨名>` 下，继承父骨的 `pivot` 与骨骼动画）。
   - TML-Fork `0.1.34` 在渲染挂件时会自动对名称包含 `translucent` 的骨骼走**双面半透明无背面剔除通道（`translucentNoCull`）**，避免从侧面或内侧观看时出现单面消失或发黑穿帮。

#### 4) 创建挂件 / 玩偶定义文件（`assets/<ns>/tml/charms/<id>.json`）

- **示例 A：带物理摆动与防穿模约束的挂坠（`lucky_star.json`）**

```json
{
  "display_name_key": "charm.mypack.lucky_star.name",
  "mount_type": "pendant",
  "category": "mypack",
  "icon": "mypack:textures/charm/lucky_star_icon.png",
  "model": "mypack:geo/charm/lucky_star.geo.json",
  "texture": "mypack:textures/charm/lucky_star.png",
  "emissive_texture": "mypack:textures/charm/lucky_star_e.png",
  "scale": 1.0,
  "hide_in_ads": false,
  "spring_chain": {
    "root_bone": "charm_root",
    "bones": ["charm_link", "charm_body"],
    "gravity": -14.0,
    "stiffness": 42.0,
    "damping": 7.5,
    "cone_limit_deg": 12.0,
    "parent_velocity_scale": 1.0,
    "reset_distance": 2.0,
    "planar_limit": true,
    "planar_normal": [1.0, 0.0, 0.0],
    "planar_offset": -0.02
  },
  "compatible_tags": []
}
```

- **示例 B：带多段动画与自发光的可动玩偶（`mascot_doll.json`）**

```json
{
  "display_name_key": "charm.mypack.mascot_doll.name",
  "mount_type": "doll",
  "category": "mypack",
  "icon": "mypack:textures/charm/mascot_doll_icon.png",
  "model": "mypack:geo/charm/mascot_doll.geo.json",
  "texture": "mypack:textures/charm/mascot_doll.png",
  "emissive_texture": "mypack:textures/charm/mascot_doll_e.png",
  "animation": "mypack:animations/charm/mascot_doll.animation.json",
  "idle_animation": "idle",
  "fire_animation": "fire",
  "reload_animation": "reload",
  "inspect_animation": "inspect",
  "draw_animation": "draw",
  "scale": 1.0,
  "hide_in_ads": true,
  "compatible_tags": []
}
```

- **常用定义字段速查**：

| 字段 | 说明 |
|---|---|
| `display_name_key` | 语言文件显示名键名（如 `"charm.mypack.lucky_star.name"`） |
| `mount_type` | 挂载类型：`"pendant"`（挂坠，默认）或 `"doll"`（玩偶，优先读 `doll_socket`） |
| `category` | 图鉴筛选分类标识（默认取命名空间小写，如 `"mypack"`） |
| `icon` / `model` / `texture` | 槽位图标（推荐 `128×128`）、挂件 `_geo.json`、漫反射贴图路径（写简短文件名时会自动补齐 `textures/`、`geo/`、`animations/` 前缀） |
| `emissive_texture` | 可选：自发光贴图路径 |
| `animation` | 可选：Bedrock 骨骼动画 `.animation.json` 路径 |
| `idle_animation` / `fire_animation` / `reload_animation` / `inspect_animation` / `draw_animation` | 可选：待机、开火、换弹、检视、切枪时在挂件上自动触发的动画剪辑名 |
| `scale` / `hide_in_ads` / `compatible_tags` | 缩放倍率；开镜时是否自动隐藏；限定武器标签（空数组 `[]` 表示不限制） |
| `spring_chain` | 弹簧物理链配置：`root_bone`、`bones`、`gravity`、`stiffness`、`damping`、`cone_limit_deg`、`parent_velocity_scale`、`reset_distance`；配合 `planar_limit`（默认开启，`planar_normal: [1, 0, 0]`、`planar_offset: -0.02`）可防止挂件向枪身内部穿模 |

#### 5) 挂饰 / 玩偶生存模式合成配方（`data/<ns>/recipes/charm/<id>.json`）

- 生存模式下打开「选挂件」图鉴界面时，TML 会**自动切换为仅展示玩家背包中持有的挂件/玩偶**；创造模式下可直接浏览与装备全图鉴。
- 为每个挂件补全 TaCZ 枪械工作台配方即可在生存模式制作获取：

```json
{
  "type": "tacz:gun_smith_table_crafting",
  "materials": [
    {
      "item": { "tag": "forge:ingots/iron" },
      "count": 8
    },
    {
      "item": { "tag": "forge:ingots/gold" },
      "count": 2
    }
  ],
  "result": {
    "type": "custom",
    "group": "taczmeshloader:charm",
    "item": {
      "item": "taczmeshloader:weapon_charm",
      "Count": 1,
      "nbt": {
        "CharmId": "mypack:lucky_star"
      }
    }
  }
}
```

#### 6) 游戏内 3D 挂件编辑器与一键导出 `charm_socket` JSON

1. **实时交互微调**：在枪械改装界面点击挂件槽位旁的「**调位置**」或图鉴中的「**3D位置编辑器**」，即可直接在游戏内打开 3D 实时视口：
   - 支持 **自由360°**（左键拖拽旋转、右键拖拽平移、滚轮缩放）与 **实战1P** 视角切换，并可开关 RGB 坐标轴 Gizmo；
   - 支持循环切换武器真实挂载骨骼、**7 轴滑条与微调**（偏移 X/Y/Z、旋转 X/Y/Z、缩放）、**左右镜像**、**4 档物理模式**（自动/刚性/紧致/标准/宽松）、**开镜隐藏**、以及「试晃物理」「试播动画」实时预览。
2. **预设记忆与联机同步**：点击「**保存并同步**」后，自定义挂点会自动写入武器 NBT 同步给联机全部玩家，同时自动保存到客户端预设文件 `config/taczmeshloader/charm_presets.json`（按武器、皮肤与挂载类型记忆）。
3. **创作者一键导出配置**：调好某把枪的最佳默认挂点后，点击编辑器中的「**复制JSON**」，即可将标准的 `"charm_socket"`（或玩偶对应的 `"doll_socket"`）JSON 片段直接复制到剪贴板，粘贴进对应枪械 `_geo.json` 的 `extras` 中即可固化为该枪的出厂默认挂点。

---

### 7.2 终结击杀特效（KillFX）

#### 第一步：在枪械 `_geo.json` 的 `extras` 中开启终结特效槽

```json
"extras": {
  "killfx_slot": true
}
```

#### 第二步：创建终结特效定义 `assets/mypack/tml/killfx/thunder_strike.json`

```json
{
  "display_name_key": "killfx.mypack.thunder_strike.name",
  "icon": "mypack:textures/killfx/thunder_strike_icon.png",
  "trigger": {
    "rules": ["boss", "elite", "streak", "last_hostile"],
    "last_hostile_radius": 24.0,
    "streak_count": 3,
    "streak_window_ticks": 100,
    "cooldown_ticks": 100,
    "broadcast_radius": 48.0,
    "elite_min_health": 40.0,
    "boss_min_health": 150.0
  },
  "summon_model": {
    "geo": "mypack:geo_models/killfx/thunder_pillar_geo.json",
    "texture": "mypack:textures/killfx/thunder_pillar.png",
    "emissive_texture": "mypack:textures/killfx/thunder_pillar_emissive.png",
    "animation": "mypack:animations/thunder_pillar.animation.json",
    "clip": "lastkill",
    "duration_sec": 2.5,
    "scale": 1.0,
    "y_offset": 0.0,
    "face_killer": true
  },
  "sound": "mypack:killfx/thunder_strike",
  "sound_volume": 1.2,
  "sound_pitch": 1.0,
  "variants": {
    "gold": {
      "texture": "mypack:textures/killfx/thunder_pillar_gold.png",
      "color_scale": [1.2, 0.95, 0.4]
    }
  }
}
```

- `summon_model` 可在敌人死亡位置召唤带骨骼动画的 3D 模型，也可搭配 `emitters` 发射世界粒子。
- `variants` 允许同一终结特效根据当前武器皮肤 ID 自动变色或换贴图。

#### 第三步：终结特效卡工作台配方（可选）

使用物品 `taczmeshloader:killfx_card`，NBT 为 `{"KillFxId": "mypack:thunder_strike"}`，`result.group` 填 `"taczmeshloader:killfx"`。

---

### 7.3 击杀图标（KillIcon）

击杀图标与 3D 终结特效相互独立，可在击杀敌对目标时在屏幕下方弹出自定义击杀徽章（支持普通、爆头与多杀递增贴图）。

#### 第一步：在枪械 `_geo.json` 的 `extras` 中开启击杀图标槽

```json
"extras": {
  "killicon_slot": true
}
```

#### 第二步：创建击杀图标定义 `assets/mypack/tml/killicons/crimson_mark.json`

```json
{
  "display_name_key": "killicon.mypack.crimson_mark.name",
  "icon": "mypack:textures/killicon/crimson_mark_icon.png",
  "texture": "mypack:textures/killicon/kill_1.png",
  "headshot_texture": "mypack:textures/killicon/kill_headshot.png",
  "streak_textures": {
    "2": "mypack:textures/killicon/kill_2.png",
    "3": "mypack:textures/killicon/kill_3.png",
    "4": "mypack:textures/killicon/kill_4.png",
    "5": "mypack:textures/killicon/kill_5.png"
  },
  "width": 84,
  "height": 64,
  "y_percent": 0.82,
  "duration_sec": 2.2,
  "sound": "mypack:killicon/kill_ding",
  "sound_volume": 0.8,
  "sound_pitch": 1.0
}
```

#### 第三步：击杀图标卡工作台配方（可选）

使用物品 `taczmeshloader:killicon_card`，NBT 为 `{"KillIconId": "mypack:crimson_mark"}`，`result.group` 填 `"taczmeshloader:killicon"`。

---

## 第 8 章：进阶玩法配置与近战 / 投掷物支持

### 8.1 枪械数据 `script_param` 通用增强项

以下参数写在 **`data/<ns>/data/guns/<枪>_data.json`** 的 `"script_param"` 对象中：

#### 1) 腰射长按连发 + 开镜单发（`hip_auto_shoot`）

适合带半自动/连发差异手感的特殊武器：

```json
"script_param": {
  "hip_auto_shoot": true
}
```

#### 2) 手动拉栓武器切枪自动上膛（`draw_bolt_feed_time`）

适合掏枪动画里自带拉栓动作的手动栓动枪械。填入掏枪动画中拉栓上膛完成的时刻（单位：秒），玩家切出武器完成该时刻后会自动推弹上膛，避免切枪后再重复拉一次栓：

```json
"script_param": {
  "draw_bolt_feed_time": 0.4
}
```

### 8.2 蓄力多弹种武器引擎（复合弓等：`tml_charge_weapon`）

如果你想制作类似**现代复合弓、电磁蓄力炮**这类「按住蓄力 → 松手发射、支持随时切换多种元素弹药、普通箭矢钉地/击杀可回收且带回收耐久上限」的武器，只需在 `data/<ns>/data/guns/<武器>_data.json` 的 `script_param` 中配置 `tml_charge_weapon`：

```json
"script_param": {
  "tml_charge_weapon": {
    "charge_time_sec": 0.85,
    "cooldown_sec": 0.45,
    "hud_charge_style": "bow_arc",
    "hud_arc_color": "#30FCE2",
    "hud_crosshair_bars": true,
    "damage_curve": {
      "min": 8.0,
      "max": 34.0,
      "headshot_multiplier": 2.2
    },
    "speed_curve": { "min": 1.1, "max": 4.5 },
    "gravity_curve": { "min": 0.06, "max": 0.013 },
    "spread_curve": { "min": 1.5, "max": 0.06 },
    "sounds": {
      "charge": "mypack:my_bow/draw",
      "full_charge": "mypack:my_bow/full",
      "switch_ammo": "mypack:my_bow/switch"
    },
    "skins": {
      "triple_shot": {
        "charge_time_sec": 0.9,
        "shot_count": 3,
        "spread_deg": 4.5,
        "fan_mode": "horizontal",
        "consume_per_arrow": true,
        "damage_scale": 0.85
      }
    },
    "ammo_types": [
      {
        "id": "mypack:arrow_normal",
        "name_key": "ammo.mypack.arrow_normal.name",
        "hud_color": "#E8ECF2",
        "arrow_variant": "normal",
        "damage_scale": 1.0,
        "speed_scale": 1.0,
        "pierce": 1,
        "armor_ignore": 0.15,
        "shoot_sound": "mypack:my_bow/shoot_normal",
        "recoverable": true,
        "max_recover_count": 5,
        "max_recover_per_shot": 2,
        "recover_lifetime_ticks": 1200,
        "recover_from_entities": true,
        "effect": { "type": "normal" }
      },
      {
        "id": "mypack:arrow_explode",
        "name_key": "ammo.mypack.arrow_explode.name",
        "hud_color": "#FF6A2B",
        "arrow_variant": "explosion",
        "damage_scale": 0.9,
        "pierce": 1,
        "shoot_sound": "mypack:my_bow/shoot_explode",
        "impact_sound": "mypack:my_bow/impact_explode",
        "recoverable": false,
        "effect": {
          "type": "explosion",
          "radius": 3.8,
          "delay_ticks": 8,
          "aoe_damage": 20.0,
          "knockback": 0.7
        }
      }
    ]
  }
}
```

关键说明：
- **元素效果类型 `effect.type`**：支持 `normal`（普通）、`penetrate`（破甲贯穿与高亮）、`explosion`（延时爆炸）、`burn`（燃烧区域）、`ice`（冰霜减速与冻结）、`venom`（毒雾持续伤害）。
- **可回收弹药**：设置 `"recoverable": true` 后，箭矢命中方块会以 3D 弹体钉入表面，走近即可拾取回收；`max_recover_count` 控制单支箭最大回收次数（`0` 为不限，磨损箭会显示原版样式耐久条且禁止塞入弹药盒洗白耐久）；`max_recover_per_shot` 限制多发齐射时单次最多可回收几支；`recover_from_entities` 控制击杀目标后是否原位掉落回收。
- **HUD 样式**：`hud_charge_style` 支持 `"bar"`（横条）与 `"bow_arc"`（弯弓蓄力弧）。
- **配合模型切换箭头外观**：当前选中的弹药 ID 会保存在武器 NBT（默认键 `TmlChargeAmmo`）中，可直接使用第 4 章的骨骼 `"nbt_match"` 与第 5 章发射器的 `"nbt_match"` 实现不同箭头模型与特效自动切换。

### 8.3 搭配 LRTactical 制作近战与投掷物网格武器

安装 LRTactical 后，TML-Fork 会自动扫描并注入 `assets/<ns>/geo_models/melee/*.json` 与 `assets/<ns>/geo_models/throwable/*.json` 中的 `poly_mesh` 网格、皮肤表与粒子特效，无需在 display 中额外切换特殊模式。

> **近战制作必填项**：LRTactical 近战武器的 display JSON 中**必须填写 `"state_machine"` 字段**（例如 `"state_machine": "lrtactical:default_melee_state_machine"`），漏写会导致启动加载报错。

---

## 第 9 章：枪包过大时的体积瘦身与性能优化实战

制作高精度网格枪包时，一个包含多把武器、多套皮肤或自定义原生动画的枪包很容易不知不觉膨胀到 **200 MB ~ 500 MB 以上**，导致分享上传困难、玩家下载慢、进游戏首次加载卡顿甚至低显存机器爆显存。

推荐使用经过实践检验的 **A + B + C 三级级联瘦身法**：先做零画质损失的清理与去重，再做主力/次要分级分辨率封顶与法线保真，最后做编码级压榨（4:4:4 JPEG、PNG 压榨、原生动画 `.json.gz` 与 `_geo.json` 紧凑化）并执行全包防断链验收。这套组合拳通常能在**肉眼几乎看不出画质损失**的前提下，把整包体积缩减 **55% ~ 70%**。

### 9.1 先诊断体积构成，不要盲目压画质

动手前先看清到底是谁占了空间。直接用仓库附带的诊断脚本跑一次只读预览（不改任何文件）：

```bash
python tools/optimize_gunpack.py --input <你的枪包目录> --dry-run
```

脚本会按文件扩展名统计占比、列出体积最大的前 10 个文件，并自动扫描出未被任何 JSON 引用的孤立贴图。超大枪包的体积通常集中在以下四个大头（按占比从高到低）：

1. **高分辨率未压缩 PNG 贴图**（2K / 4K 原图、多皮肤副本、未清理的旧烘焙图）——常占总包体的 60% ~ 80%；
2. **臃肿的网格与动画 JSON**（带 15 位小数和重复顶点的 `_geo.json`，以及未压缩的逐帧原生动画 JSON）；
3. **未统一压缩的音效 `.ogg` 文件**（加上包根与 `assets/<ns>/tacz_sounds/` 双份存放，废音会成倍放大）；
4. **开发期残留的未引用贴图、备份文件或完全相同的重复副本**。

### 9.2 A 级瘦身（100% 零损耗）：清理孤立废图与重复贴图去重

这一级对画质和逻辑 **0 影响**，但常常能直接砍掉 15% ~ 30% 的无用体积：

- **清理未引用废图与废弃候选 JSON**：先用 `--dry-run` 核对未引用贴图清单，确认不是由 Lua 脚本动态拼路径读取的图后，加上 `--prune-unused` 统一清理（脚本会自动保护 `hud/`、`slot/` 以及伴生法线/高光图 `_n.png` / `_s.png`）。同时手动删掉早期测试留下的无引用候选动画或废弃皮肤配置文件。
- **SHA-256 重复贴图去重**：很多皮肤变体或配件共享了完全相同的辅助贴图或特效贴图。开启 `--dedupe-textures` 后，脚本按文件 SHA-256 自动合并内容一模一样的贴图，并同步重写包内所有 JSON 引用。

### 9.3 B 级瘦身（分级分辨率封顶 + 法线重归一化）

不要对整包所有贴图一刀切压到同一个分辨率，而应按**视觉权重分层封顶**：

| 贴图层级 | 建议最大单边分辨率 | 适用范围 |
|---|---|---|
| **主力贴图** | `1024 × 1024` | 武器主身、核心皮肤底图、第一人称近景主力法线（相比 `2048` 可省约 75% 体积与显存） |
| **次要 / 辅助 / 特效贴图** | `512 × 512` | 粒子特效（`/fx/`）、小型配件（`/attachment/`）、挂饰（`/charm/`）、次要遮罩与备用贴图 |
| **UI 与小图标** | 保持原尺寸 | `hud/`、`slot/`、`gui/`、皮肤卡与击杀图标（本来体积就很小，缩小反而发糊） |

> **法线贴图缩放避坑（极其重要）**：直接用普通图片工具缩小切线空间法线贴图（`*_n.png` / `*_normal.png`）时，插值采样会让边缘像素的 RGB 法线向量长度小于 `1.0`，进光影后表现为**接缝发黑或高光畸变**。**缩放法线图后必须将每个像素的 RGB 向量重新单位归一化**。`tools/optimize_gunpack.py` 的 `--max-tex-size` / `--secondary-tex-size` 已自动内置重归一化处理。

### 9.4 C 级瘦身（编码级压榨 + 兼容避坑）

#### 1) 巧用 TML-Fork 原生 `.jpg` 贴图（附安全边界）
一张 `1024×1024` 的纯不透明写实枪身 `.png` 通常占 `1.2 ~ 2.5 MB`，而转为 **高质量 JPEG（`quality=92~95` + `4:4:4` 无色度抽样）** 往往只有 `180 ~ 400 KB`，体积直降 **75% ~ 85%** 且细节极难分辨差异。

转换时必须严格遵守以下安全边界（`tools/optimize_gunpack.py --png-to-jpg` 已全部自动判定并同步改写引用）：

| 贴图类别 | 能否转 `.jpg` | 原因与写法要求 |
|---|---|---|
| 枪械皮肤、逐骨贴图、通用 PBR 漫反射、原生材质绑定图、纯黑底加法粒子图（**确认全不透明，Alpha 全部为 255**） | **推荐转 `.jpg`** | 在 `geo_models/`、`native_materials/`、`tml/` 等 JSON 中写成完整路径 `"mypack:textures/.../<图名>.jpg"` |
| `display/` JSON 引用的主贴图、`hud`、`slot` | **必须保留 `.png`** | TaCZ 原生 `IDisplay.converter` 会强制追加 `.png` 后缀 |
| 含半透明/镂空通道的贴图（镜片、准星、镂空护木、带透明底的特效） | **必须保留 `.png`** | JPEG 不支持 Alpha 透明通道 |
| 法线 `_n`、高光/光滑度 `_s`、打包通道图 `_orm`/`_rma`/`_arm`、遮罩 `_mask` | **必须保留 `.png`** | 有损压缩会污染数值通道，且 Oculus labPBR 要求与主图同名 `.png` 配对 |

- **特别注意跨 JSON 同步**：如果同一张贴图同时在多个 JSON（例如 `geo_models/` 与 `native_materials/`）中被引用，改后缀为 `.jpg` 时必须保证**所有引用点同步更新**，漏改任何一处都会导致模型缺材质或黑屏。
- 对必须保留的 `.png`，自动执行无损压缩（`optimize=True`；有更高需求也可用 `oxipng` 离线二次无损压榨）。

#### 2) 原生骨骼动画与网格无损压缩为 `.json.gz`（顺带规避 GeckoLib 4 冲突）
如果你的枪包使用了 TML-Fork 的原生骨架渲染路径（`nzm_presentations/` 配合 `animations/` 下的逐帧原生动作 JSON 或蒙皮网格）：

- TML-Fork 原生加载器支持直接读取 **`.json.gz`** 无损 GZIP 压缩文件（单份动作 JSON 通常可再压缩 **70% ~ 85%**，且解压后与原 JSON 逐字节完全一致）。
- **隐藏的兼容性红利**：不少玩家整合包里同时装了 **GeckoLib 4**，而 GeckoLib 4 启动时会全局扫描所有命名空间下 `assets/*/animations/*.json`。如果里面混有非 GeckoLib 格式的自定义动作 `.json`，轻则刷屏报错、重则启动崩溃。将 TML-Fork 原生动画压缩为 **`.json.gz`**（如 `"mypack:animations/dual/reload.json.gz"`）既能大幅瘦身，又能**彻底避开 GeckoLib 4 的全局 `.json` 扫描冲突**。
- 注意：TaCZ 原版动画（`*.animation.json`）仍保持 `.animation.json` 不变；`tools/optimize_gunpack.py --gzip-native-json` 会精准识别并只压缩 `nzm_presentations/` 引用的非 `*.animation.json` 原生动作文件，同时自动改写引用后缀。

#### 3) 模型减面与 `*_geo.json` 紧凑化
- **控制单把武器面数预算**：常规主武器建议控制在 **`15,000 ~ 40,000` 三角面**以内，瞄具/配件建议 **`3,000 ~ 10,000` 三角面**以内。若源模型高达十万面以上，先在 **Blender** 中删掉不可见的内部零件，再加 **精简（Decimate）修改器**（塌陷模式，保留边界与 UV，比率 `0.4 ~ 0.6`）。
- **`_geo.json` 精度整理与去重紧凑化**：在 Bedrock 像素坐标系下，顶点保留 **4 位小数**、UV 保留 **5 位小数**、法线保留 **4 位小数**，配合顶点/法线/UV 索引去重与无空格紧凑序列化（`--compact-geo`），通常可将 `_geo.json` 缩小 **40% ~ 65%**，显著加快解析速度。

#### 4) 音效 `.ogg` 体积控制
- 统一使用 **`44.1 kHz`、Ogg Vorbis 品质 `q4`（约 `112 ~ 128 kbps`）** 编码，裁剪末尾静音段，删除未被引用的废音频（双份存放下每多 1 MB 废音就占 2 MB）。
- 若本机装有 `ffmpeg`，加上 `--optimize-audio` 即可批量压制并自动同步双份目录。

### 9.5 运行时显存与帧率调优

除了压小磁盘体积，也可以兼顾玩家的运行帧率与显存占用：

- **TML-Fork 自动贴图画质档位**：玩家在 Minecraft 视频设置切换「图像品质」时，TML-Fork 会自动限制枪包贴图上传分辨率：
  - 流畅（Fast）：最大 `512 px`
  - 品质（Fancy）：开光影时 `1024 px`，不开光影 `2048 px`
  - 极佳（Fabulous）：最大 `2048 px`
  - 高级玩家还可通过 JVM 启动参数 `-Dtml.maxTextureSize=1024` 手动指定显存封顶。
- **控制特效与叠加层开销**：常驻发射器（`trigger: "always"`）的 `rate` 建议控制在 `4 ~ 15` 颗/秒；只在真正需要星流流动的皮肤骨骼上标记 `"starflow": true`，不要整枪无脑全标。

### 9.6 三级级联瘦身实战演示（自创示例枪包）

假设你刚做完一个多武器枪包 `mypack`（包含 3 把高精度网格枪、12 套 2K 皮肤与 1 套带 20 段逐帧动作的原生骨架武器），初始解压目录约 **`310 MB`**。下面演示如何用工具链一步步压到约 **`102 MB`**（累计缩减约 **67%**）：

| 阶段 | 执行操作 | 典型体积变化（示例） | 关键收益 |
|---|---|---|---|
| **初始包** | 2K 原始 PNG + 重复烘焙图 + 未压缩动画与带缩进 `_geo.json` | `~310 MB` | — |
| **A 级（零损耗）** | `--dry-run` 核对后启用 `--prune-unused --dedupe-textures` | `~230 MB`（-26%） | 清除约 65 MB 未引用废图 + 合并 ~15 MB 重复贴图 |
| **B 级（分级缩放）** | `--max-tex-size 1024 --secondary-tex-size 512` | `~155 MB`（-50%） | 主力图 2K→1K、特效/配件图→512px，法线图自动重归一化 |
| **C 级（编码压榨）** | `--png-to-jpg --jpg-quality 92 --compact-geo --gzip-native-json` | `~102 MB`（-67%） | 不透明大图转 4:4:4 JPEG，原生动画压 `.json.gz`，`_geo.json` 紧凑化 |

安装 Pillow（`pip install Pillow`）后，上面 A + B + C 三级流程只需一条一键命令即可安全完成（输出到全新 `--output` 目录，**绝不改动源目录**）：

```bash
python tools/optimize_gunpack.py \
  --input <源枪包目录> \
  --output <优化后枪包目录> \
  --all
```

> 说明：`--all` 默认开启重复图去重、主力 `1024 px` / 次要 `512 px` 分级封顶（含法线重归一化）、安全 PNG→JPG、`_geo.json` 紧凑化、原生动画 `.json.gz` 压缩及末尾全包跨 JSON 零断链校验。若经 `--dry-run` 确认孤立贴图可安全删除，可再追加 `--prune-unused`；若需更细致的参数（如调高 JPEG 品质到 `95` 或顺带压缩音效），可显式传参：

```bash
python tools/optimize_gunpack.py \
  --input <源枪包目录> \
  --output <优化后枪包目录> \
  --dedupe-textures --prune-unused \
  --max-tex-size 1024 --secondary-tex-size 512 \
  --png-to-jpg --jpg-quality 95 --jpg-min-kb 150 \
  --compact-geo --gzip-native-json \
  --optimize-audio --audio-quality 4
```

### 9.7 瘦身后防回归验收三件套

瘦身改过贴图后缀与文件结构后，**务必做完以下三步再发布**：

1. **自动化体检（跨 JSON 零断链 + 贴图可解码 + `.json.gz` 可解压）**：
   ```bash
   python tools/validate_and_pack.py --input <优化后枪包目录> --check-only
   ```
   确认输出 `0 错误` 后再打包。
2. **无光影 + 开光影双环境进游戏抽查**：
   - 切出每把武器与每套已转 `.jpg` 的皮肤，确认无紫黑格、无全黑模型；
   - 在开光影强光角度转动枪身，确认缩放并重归一化后的 `_n.png` 法线接缝自然无黑边；
   - 触发已压为 `.json.gz` 的换弹/检视等原生动作，确认播放顺畅且日志无报错。
3. **打包终验**：使用下一章的 `tools/validate_and_pack.py --output <发布包>.zip --sync-sounds` 输出最终压缩包，核对顶层结构与最终大小。

---

## 第 10 章：打包发布规范、游戏内配置与常见问题排查

### 10.1 打包 `.zip` 发布核对清单与一键打包脚本

发给玩家之前，逐条核对以下 5 项：

1. **压缩包层级正确**：直接选中 `gunpack.meta.json`、`assets/`、`data/`、`tacz_sounds/` 打包成 `.zip`。打开压缩包第一眼就应该看到 `gunpack.meta.json`，**不能多套一层同名文件夹**。
2. **文件洁净**：删除开发期的临时备份（`*.bak`）、说明草稿或未用到的工程源文件，只保留 `.json`、`.lua`、`.ogg`、`.png`、`.jpg` 等正式资源。
3. **JSON 严格合法**：统一保存为 **UTF-8（无 BOM）** 编码，不要留尾随逗号或注释，避免解析失败。
4. **音效双份一致**：`tacz_sounds/` 与 `assets/<ns>/tacz_sounds/` 保持文件一致，且音频格式为标准 Ogg Vorbis（建议 `44.1 kHz`）。
5. **独立分发前置**：不要把 `TML-Fork.jar` 塞进枪包 `.zip` 里；提醒玩家把 `.jar` 放进 `mods/`，把枪包 `.zip` 放进 `tacz/`。

你也可以直接使用配套脚本一键完成静态体检、双份音效同步与高压缩率 `.zip` 打包（纯 Python 标准库，零额外依赖）：

```bash
python tools/validate_and_pack.py \
  --input <待打包枪包目录> \
  --output <发布文件名>.zip \
  --sync-sounds
```

若只想先检查错误而不生成压缩包，把 `--output ...` 换成 `--check-only` 即可。

### 10.2 游戏内模组配置项

玩家可以打开游戏主菜单或暂停菜单的 **「Mod → TML-Fork → 配置」** 实时修改（也可直接编辑 `config/` 下对应的 `.toml` 文件）：

- **客户端配置 `config/taczmeshloader-client.toml`**：
  - `starflow.enabled`（默认 `true`）：是否开启星流流动叠加层；低配显卡可关闭省去一层全模型绘制。
  - `aim.cycle_zoom_on_aim_key`（默认 `false`）：在 TaCZ 切换式开镜模式下，单按开镜键依次循环「开镜 → 切换倍率 → 关镜」。
- **通用配置 `config/taczmeshloader-common.toml`**：
  - `killfx.kills_per_trigger`（默认 `3`）：每击杀多少名符合条件的敌人触发一次终结击杀特效（`0` 关闭，`1` 每次必触发）。
  - `killfx.always_trigger_on_boss`（默认 `true`）：击杀 Boss 是否跳过计数立即触发终结特效。
  - `killfx.cooldown_ticks_override`（默认 `-1`）：全局覆盖终结特效冷却（单位 tick，20 ticks = 1 秒；`-1` 使用各特效自身配置）。
  - `projectile_effects.explosion_destroy_blocks`（默认 `false`）：爆炸弹头是否破坏地形方块。
  - `projectile_effects.burn_ignite_blocks`（默认 `false`）：燃烧弹头是否在地面生成火焰方块。

### 10.3 高频问题排查表

| 症状 | 常见原因 | 解决办法 |
|---|---|---|
| 枪在游戏里看不见，或者仍是旧方块 | display 里漏写 `"model_type": "mesh"`，或者 `mods/` 里装了原版 TML / 多份冲突 `.jar` | 检查 `display/guns/*_display.json` 含 `"model_type": "mesh"`；清理 `mods/` 只留一份 `TML-Fork` |
| 模型呈紫黑格子 | 贴图路径写错、文件扩展名缺失或含大写字母/中文 | 检查路径全小写；确认资源位于 `assets/<ns>/textures/...` 下；修改 `geo` 贴图后重启游戏 |
| 整把枪贴图上下颠倒 | 导出工具的 UV V 轴方向与 `FLIP_UV_V` 相反 | 导出时对所有 UV 执行 `v = 1.0 - v`；同时检查 `polys` 索引顺序是否为 `[顶点, 法线, UV]` |
| 配件或皮肤替换件莫名跟着消失 | 该骨骼挂在了会被动画缩放为 0 或被隐藏的父骨骼下面 | 将替换件直接挂到常驻父骨骼（如 `gun`）下，不要挂在会整体隐藏的子树中 |
| 开镜时看不到分划，或镜体挡住准星 | 分划骨骼未命名为 `division`，或镜体没有正确划分 `ocular` | 按 TaCZ 规范建立 `ocular`、`ocular_ring`、`division` 骨骼；如需保留外镜框，在瞄具 `extras` 加 `"ads_body": "show"` |
| 开光影后枪身在阳光下惨白过曝 | 独立模型贴图缺少对应光影 PBR 衰减，直射天空光满值 `15` | 在模型 `extras` 中添加 `"light_limit": { "sky": 12, "block": 14, "keep": 0.35 }` |
| 按 `Z` 看不到皮肤槽，或皮肤卡不出现 | `extras.skins` 少于 2 套，或 JSON 语法有错（含 BOM / 尾随逗号） | 确认 `skins` 至少包含原皮 + 1 套扩展皮，校验 JSON 为无 BOM 合法格式并重启客户端 |
| 枪械或近战武器加载时崩溃 | 混用的 `cubes` 缺少 `"uv"` 字段，或 LRTactical 近战 display 缺少 `"state_machine"` | 给所有保留的占位 cube 补上 `"uv": [0, 0]`；近战 display 补全 `"state_machine"` |
| 开枪或换弹没有声音 | 音效未转为 `.ogg`，或包根 `tacz_sounds/` 缺少对应文件 | 转换为 Ogg Vorbis 编码并确保 `tacz_sounds/` 与 `assets/<ns>/tacz_sounds/` 两处均有文件 |
| 切枪或高面数模型掉帧 | 单把枪面数过高（建议常规控制在数万三角面以内），或低配机同时开启多重星流/高密度粒子 | 适度精简不可见的内部面；合理控制发射器 `count` / `rate`；低配端可在设置中关闭星流层 |
| 换弹或拉栓时武器挂件悬空在原地 | 挂点绑定在了静止的 `root` 等根骨骼上，或使用了旧版未迁移的挂件预设 | 升级至 `TML-Fork 0.1.34+`（会自动按骨骼层级追踪枪身主骨并迁移旧预设），或在 3D 编辑器中改选跟随枪身运动的骨骼 |
| 挂件的玻璃球/透明外壳缺件、单面消失或发黑 | 半透明面片未单独拆分至 `translucent` 子骨骼，或缩放贴图时损坏了不透明区域 Alpha | 将半透明部件拆分为 `<父骨名>_translucent` 子骨骼以走双面半透明渲染；非镂空材质保持 `Alpha = 255` 且缩放贴图时分离处理 RGB 与 Alpha |
