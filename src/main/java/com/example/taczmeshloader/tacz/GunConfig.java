package com.example.taczmeshloader.tacz;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-gun presentation extras, embedded as the top-level {@code "extras"} object of a
 * gun's geo model JSON ({@code geo_models/<...>.json}).
 *
 * <p>Everything gun-specific lives in the gunpack JSON so the mod stays generic:
 * <ul>
 *   <li>{@code inspect_hide} – geo bones flagged {@code "inspect_hide": true} are
 *       suppressed while the inspect animation progress is inside {@code [from, to]}.</li>
 *   <li>{@code fx} – per-shot particles anchored to named bones during inspect
 *       (jet exhaust + missile smoke).</li>
 *   <li>{@code reload_eject} – when an action is replayed and its progress enters
 *       {@code [from, to]}, throw one real casing ({@code action}, window and
 *       {@code velocity} are all per-gun data).</li>
 *   <li>{@code rig} – native rig presentation: animation name mapping, anchor bone
 *       chain, fire stretch, per-part visibility rules.</li>
 * </ul>
 * A missing (or absent) section simply leaves the matching feature disabled.
 */
public class GunConfig implements com.example.taczmeshloader.render.dissolve.GunConfigDissolveAccess {
    private com.example.taczmeshloader.render.dissolve.MeshDissolveConfig tml$dissolveConfig;
    @Override public void tml$setDissolveConfig(com.example.taczmeshloader.render.dissolve.MeshDissolveConfig c) { this.tml$dissolveConfig = c; }
    @Override public com.example.taczmeshloader.render.dissolve.MeshDissolveConfig tml$getDissolveConfig() { return this.tml$dissolveConfig; }

    // ---- mesh path: inspect-hide window & first-person FOV ----
    public boolean hideFirstPersonArms = false;
    public float firstPersonFov = 0f;
    public boolean hasInspectHide = false;
    public float inspectHideFrom = -1f;
    public float inspectHideTo = -1f;

    // ---- mesh path: inspect particles (jet exhaust / missile smoke) ----
    public boolean fxEnabled = false;
    public float jetFrom = 2.4f, jetTo = 6.1f;
    public float jetInterval = 0.05f;
    public int jetSmokeEvery = 3;
    public String jetLeftBone = "", jetRightBone = "";
    public int jetPerBatch = 2;
    public double jetSpeed = 0.02;
    public float missileRightFrom = 4.2f, missileRightTo = 5.4f;
    public float missileLeftFrom = 4.6f, missileLeftTo = 5.8f;
    public float missileInterval = 0.04f;
    public int missileCloudEvery = 4;
    public String missileLeftBone = "", missileRightBone = "";

    // ---- rig path: presentation meta ----
    public final Map<String, String> rigActionMap = new LinkedHashMap<>();
    public final List<String> rigAnchorPath = new ArrayList<>();
    public float rigFireSeconds = -1f;
    public float rigShootSeconds = -1f;
    public final List<PartVisibility> rigParts = new ArrayList<>();

    // ---- mesh path: star-flow overlay (data-driven; geo bones flagged "starflow": true) ----
    /** 星流叠加层：关光照 additive 滚动纹理，用于"星空流动"类皮肤。仅当 geo 里有 starflow 骨骼时生效。 */
    public boolean starflowEnabled = false;
    public String starflowTexture = "";
    public float starflowSpeedU = 0.02f;
    public float starflowSpeedV = 0.0f;
    public float starflowScaleU = 1.0f;
    public float starflowScaleV = 1.0f;
    public float starflowTintR = 1.0f, starflowTintG = 1.0f, starflowTintB = 1.0f;
    public float starflowAlpha = 1.0f;

    // ---- mesh path: light limit（光照上限；-1 = 不限制）----
    /**
     * 把多边形网格吃到的天空光/方块光各自压到上限。用途：枪贴在独立纹理上渲染，
     * 光影包（Iris/Oculus 的 PBR 只认图集 sprite）拿不到我们的 _s/_n，会按"默认光滑材质"处理，
     * 于是阳光直射时整枪过曝刺眼。压住天空光上限即可从根上避免过曝，且不依赖任何光影包。
     * <p>{@code keep} = 超过上限那一截的保留比例（0 = 硬截断；0.4 = 直射 15 压到约 12 而低光不动）。</p>
     */
    public int lightSkyCap = -1;
    public int lightBlockCap = -1;
    public float lightSkyKeep = 0f;
    public float lightBlockKeep = 0f;

    // ---- mesh path: emissive overlay（自发光层，不依赖光影；UE 的 Emissive_map 对应）----
    public boolean emissiveEnabled = false;
    public String emissiveTexture = "";
    public float emissiveTintR = 1.0f, emissiveTintG = 1.0f, emissiveTintB = 1.0f;
    public float emissiveAlpha = 1.0f;
    public float emissivePulseHz = 0.0f;     // >0 时按该频率呼吸
    public float emissivePulseAmt = 0.0f;    // 呼吸幅度 0..1

    /** 皮肤表（geo extras "skins"）：id → {texture, starflow?}。id 与枪 NBT 里存的选择对应。
     *  未配置 = 只有默认皮肤（沿用 display 的 texture）。 */
    public static class Skin {
        public String id = "";
        public String texture = "";
        public boolean starflow = false;
        public String starflowTexture = "";
        public float starflowSpeedU = 0.035f;
        public float starflowSpeedV = 0.012f;
        public float[] starflowTint = {0.75f, 1.0f, 1.35f};
        public float starflowAlpha = 1.0f;
        /** 该皮肤可选的自发光层覆盖（缺省=用 geo 顶层 emissive 配置） */
        public boolean emissiveSet = false;
        public String emissiveTexture = "";
        public float emissiveTintR = 1f, emissiveTintG = 1f, emissiveTintB = 1f;
        public float emissiveAlpha = 1f;
        public float emissivePulseHz = 0f;
        public float emissivePulseAmt = 0f;
        /** 该皮肤可选的第一人称机瞄相机骨名覆盖（缺省=沿用模型默认 iron_view）。 */
        public String ironViewBone = "";
        /** 该皮肤可选的第一人称骨骼位置微调（Bedrock 单位 [dx, dy, dz]），仅在渲染时叠加并在 finally 还原。 */
        public final Map<String, float[]> bonePositionOffsets = new LinkedHashMap<>();
    }
    public final java.util.List<Skin> skins = new java.util.ArrayList<>();
    /** 存皮肤选择的 NBT 键名（默认 MeshSkin）。 */
    public String skinNbtKey = "MeshSkin";

    // ---- mesh path: shot FX (data-driven; 枪口闪电迸发 + 枪口→命中点闪电链) ----
    public boolean shotFxEnabled = false;
    public String shotFxMuzzleBone = "";
    public float shotFxAimThreshold = 0.5f;
    public String shotFxHipBurstParticle = "minecraft:electric_spark";
    public int shotFxHipBurstCount = 24;
    public double shotFxHipBurstSpeed = 0.35;
    public String shotFxChainParticle = "minecraft:electric_spark";
    public double shotFxChainSpacing = 0.35;
    public int shotFxChainWaves = 4;
    public double shotFxChainRange = 96.0;
    public double shotFxChainJitter = 0.06;

    // ---- mesh path: reload bolt-cycle shell eject ----
    public String reloadEjectAction = "";
    public float reloadEjectFrom = 0f, reloadEjectTo = 0f;
    public float reloadEjectVx = 0f, reloadEjectVy = 0f, reloadEjectVz = 0f;

    public static class Window {
        public String action = "";
        public float from;
        public float to;

        public static Window fromJson(JsonObject o) {
            Window w = new Window();
            w.action = o.get("action").getAsString();
            w.from = o.get("from").getAsFloat();
            w.to = o.get("to").getAsFloat();
            return w;
        }
    }

    public static class PartVisibility {
        public String bone = "";
        public boolean defaultHidden = false;
        public final List<Window> showWindows = new ArrayList<>();
        public final List<Window> hideWindows = new ArrayList<>();
    }

    private static float optFloat(JsonObject o, String key, float dflt) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsFloat() : dflt;
    }

    private static float fxBound(float value, float min, float max, float fallback) {
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }

    private static int optInt(JsonObject o, String key, int dflt) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsInt() : dflt;
    }

    private static String optString(JsonObject o, String key, String dflt) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : dflt;
    }

    /**
     * 读曲线数组：{@code [[t, v…], …]} → {@code float[n][1+k]}。
     * 每行首列是时间 t（0..1 归一化寿命），其余列是值（size 曲线 1 列、color 3 列、alpha 1 列）。
     * 解析后按 t 升序排序——曲线求值假定递增。
     */
    private static float[][] optCurve(JsonObject o, String key, float[][] dflt) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonArray()) return dflt;
        JsonArray rows = e.getAsJsonArray();
        java.util.List<float[]> out = new java.util.ArrayList<>();
        int width = -1;
        for (JsonElement r : rows) {
            if (!r.isJsonArray()) continue;
            JsonArray a = r.getAsJsonArray();
            if (width < 0) width = a.size();
            if (a.size() != width || width < 2) continue;
            float[] row = new float[width];
            for (int i = 0; i < width; i++) row[i] = a.get(i).getAsFloat();
            out.add(row);
        }
        if (out.isEmpty()) return dflt;
        out.sort(java.util.Comparator.comparingDouble(r -> r[0]));
        return out.toArray(new float[0][]);
    }

    private static float[][] optVectorCurve(JsonObject o, String key) {
        float[][] curve = optCurve(o, key, null);
        if (curve == null) return null;
        float last = -Float.MAX_VALUE;
        for (float[] row : curve) {
            if (row.length < 4 || row[0] <= last) return null;
            for (float value : row) if (!Float.isFinite(value)) return null;
            last = row[0];
        }
        return curve;
    }

    /** New runtime contracts must never silently fall back after malformed source data. */
    private static float[][] fxContractCurve(JsonObject o, String key, int width) {
        if (!o.has(key)) return null;
        if (!o.get(key).isJsonArray()) throw new IllegalArgumentException(key + " must be an array");
        JsonArray rows = o.getAsJsonArray(key);
        if (rows.isEmpty()) throw new IllegalArgumentException(key + " is empty");
        float[][] result = new float[rows.size()][width];
        float last = -Float.MAX_VALUE;
        for (int i = 0; i < rows.size(); i++) {
            if (!rows.get(i).isJsonArray()) throw new IllegalArgumentException(key + " row must be an array");
            JsonArray row = rows.get(i).getAsJsonArray();
            if (row.size() != width) throw new IllegalArgumentException(key + " has invalid row width");
            for (int j = 0; j < width; j++) {
                if (!row.get(j).isJsonPrimitive() || !row.get(j).getAsJsonPrimitive().isNumber())
                    throw new IllegalArgumentException(key + " values must be numeric");
                float v = row.get(j).getAsFloat();
                if (!Float.isFinite(v)) throw new IllegalArgumentException(key + " must be finite");
                result[i][j] = v;
            }
            if (result[i][0] <= last) throw new IllegalArgumentException(key + " times must increase");
            if (width == 2 && result[i][1] < 0) throw new IllegalArgumentException(key + " must be nonnegative");
            last = result[i][0];
        }
        return result;
    }

    private static void parseParts(JsonArray partsArr, GunConfig cfg) {
        if (partsArr == null) return;
        for (JsonElement el : partsArr) {
            JsonObject o = el.getAsJsonObject();
            PartVisibility p = new PartVisibility();
            p.bone = o.get("bone").getAsString();
            p.defaultHidden = o.has("default_hidden") && o.get("default_hidden").getAsBoolean();
            JsonArray show = o.getAsJsonArray("show_windows");
            if (show != null) for (JsonElement s : show) p.showWindows.add(Window.fromJson(s.getAsJsonObject()));
            JsonArray hide = o.getAsJsonArray("hide_windows");
            if (hide != null) for (JsonElement s : hide) p.hideWindows.add(Window.fromJson(s.getAsJsonObject()));
            cfg.rigParts.add(p);
        }
    }


    /**
     * Parse optional per-gun extras embedded as the top-level {@code "extras"} object
     * of a geo model JSON (single source of truth; nothing extra to mount).
     * Returns {@code null} when absent.
     */
    @Nullable
    public static GunConfig fromGeo(JsonObject geoRoot) {
        if (geoRoot == null || !geoRoot.has("extras")) return null;
        JsonElement ex = geoRoot.get("extras");
        if (ex == null || !ex.isJsonObject()) return null;
        GunConfig cfg = parse(ex.getAsJsonObject());
        if (cfg != null) cfg.tml$setDissolveConfig(com.example.taczmeshloader.render.dissolve.MeshDissolveConfig.fromGeo(geoRoot));
        return cfg;
    }

    // =====================================================================
    // fx.emitters：UE(Cascade) 粒子发射器子集（数据驱动，见 render.FxParticles）
    // =====================================================================

    /** Radial point/bone attractor configuration for FX particles. */
    public static final class FxAttractor {
        public String bone = "";
        public float[] offset = {0f, 0f, 0f};
        public boolean boneSpace = false;
        public boolean worldSpace = false;
        public float strength = 0f;
        public com.example.taczmeshloader.render.FxCurveEvaluator strengthCurve = null;
        public float radius = 0f;
        public float killRadius = 0f;
        public String falloff = "constant";
    }

    /**
     * 一个粒子发射器。字段刻意对齐 UE Cascade 的模块语义：
     * {@code sizeCurve} 对应 SizeMultiplyLife、{@code colorCurve}/{@code alphaCurve} 对应
     * ColorOverLife/AlphaOverLife、{@code life} 对应 Lifetime、{@code velocity} 对应
     * InitialVelocity（这里只做"随机三维速度"的简化）。
     * 尺寸单位是**MC 像素**（1px = 1/16 方块）——UE 的 cm 由作者换算后写进来，运行时不再猜单位。
     */
    public static final class FxEmitter {
        public com.example.taczmeshloader.render.RibbonHistory.Config ribbon;
        public com.example.taczmeshloader.render.RibbonHistory.Options ribbonOptions =
                com.example.taczmeshloader.render.RibbonHistory.Options.DEFAULT;
        public boolean ribbonRate;
        public boolean killOnCompleted;
        public String name = "";
        /** 挂载骨名（用渲染瞬间捕获的骨矩阵取世界坐标，必须与画面上同点）。 */
        public String bone = "";
        /** 贴图 id（如 demo_arsenal:attachment/uv/fx/spark），运行时过 IDisplay.converter 转文件路径。 */
        public String texture = "";
        /** additive | alpha（默认 additive：UE 特效多数是加法混合）。 */
        public String blend = "additive";
        /** Explicit source shader operation: raw, red_opacity, or power_subuv. */
        public String material = "";
        public String texture2 = "", texture3 = "", texture4 = "", texture5 = "", texture6 = "";
        public int sourceLitMode;public float sourceMaskClip=-1;
        public com.example.taczmeshloader.render.FxMesh mesh;
        public float[] colorScaleMin = {1,1,1}, colorScaleMax = {1,1,1};
        public float[][] alphaScaleCurve = null;
        public float[][] alphaScaleCurveMin = null, alphaScaleCurveMax = null;
        public org.joml.Matrix4f motionBasis;
        public com.example.taczmeshloader.render.FxPrimitiveLocation primitiveLocation;
        public com.example.taczmeshloader.render.FxAcceleration acceleration;
        public org.joml.Matrix4f motionWorldBasis;
        public boolean orderedMotion, velocityLifeWorldSpace, accelerationFirst;
        public String systemId = "";
        public String systemScope = "";
        public com.example.taczmeshloader.render.FxVelocitySeeded velocitySeeded;
        public com.example.taczmeshloader.render.FxLocationEmitter locationEmitter;
        public int axisLock;
        public com.example.taczmeshloader.render.FxOrbit orbit;
        public float[][] colorSpawnCurve, rateCurve, rateScaleCurve;
        public float sourceUnit = 1f;
        public float[] velocityMin, velocityMax, worldAccelerationMin, worldAccelerationMax;
        public float[][] sizeSamples;
        public boolean velocityAlign, sizeYFromX, subRandom;
        public float textureScale = 1f, texturePower = 1f;
        /** shot（开火瞬间爆发）| always（常驻按 rate 发射）。 */
        public String trigger = "shot";
        /** Exact animation aliases and optional skin filter for melee notifications. */
        public final java.util.List<String> animations = new java.util.ArrayList<>();
        public final java.util.List<String> skins = new java.util.ArrayList<>();
        public String nbtKey = "";
        public final java.util.Set<String> nbtValues = new java.util.LinkedHashSet<>();
        public boolean nbtDefaultWhenMissing = false;
        public boolean enabled = true;
        /** 秒；延迟不占粒子可见寿命。 */
        public float delay = 0f;
        /** Source emitter duration; zero retains a single burst. */
        public float duration = 0f;
        /** Used only by explicit held emitters: zero loops means infinite. */
        public int emitterLoops = 0;
        public boolean delayFirstLoopOnly = false;
        public float[][] bursts = null;
        /** Animation notification time (seconds), used by trigger="inspect". */
        public float at = 0f;
        /** UE rotation and angular speed are expressed in turns, not radians. */
        public float rotationMin = 0f, rotationMax = 1f;
        public float rotationRateMin = Float.NaN, rotationRateMax = Float.NaN;
        /** 静止枪口粒子跟随挂点；不等同于完整 UE 局部空间速度模拟。 */
        public boolean followBone = false;
        /** 方块/秒²；旧配置保留 0.6，新源数据可显式设 0。 */
        public float gravity = 0.6f;
        public int count = 8;               // shot：每次开火撒几个
        public float rate = 0f;             // always：每秒几个
        public float lifeMin = 0.12f, lifeMax = 0.2f;      // 秒
        public float sizeMin = 8f, sizeMax = 8f;           // MC 像素（边长）
        public float sizeYMin = -1f, sizeYMax = -1f;
        public float sizeMultiplierMin = 1f, sizeMultiplierMax = 1f;
        public float[][] sizeYCurve = null;
        public float[][] cameraOffsetCurve = null, velocityLifeCurve = null, locationCurve = null;
        public float[] locationMin, locationMax;
        public float[] orbitOffsetMin, orbitOffsetMax;
        public boolean velocityLifeAbsolute = false;
        public float cameraOffset = 0f;
        /** 尺寸随寿命倍率曲线 [t, mult] …（默认线性收小）。 */
        public float[][] sizeCurve = {{0f, 1f}, {1f, 0f}};
        /** 颜色随寿命 [t, r, g, b] …（0..1，超 1 会被夹到 1）。 */
        public float[][] colorCurve = {{0f, 1f, 1f, 1f}, {1f, 1f, 1f, 1f}};
        /** 透明度随寿命 [t, a] …。 */
        public float[][] alphaCurve = {{0f, 1f}, {1f, 0f}};
        /** 随机初速范围（方块/秒，三维同范围；UE 里是 cm/s，作者换算后写入）。 */
        public float velMin = 0f, velMax = 0f;
        /** 是否随机滚转（0=不转）。 */
        public float spinMax = 0f;
        /**
         * 发射点微调（相机空间：x=右、y=上、z=深度；枪口骨在 z 上是负向前）。
         * 用于把火线精确压到画面上看到的枪口——骨枢轴与枪管口常有几像素差。
         */
        public float offX = 0f, offY = 0f, offZ = 0f;
        /** Offsets in the captured bone frame, in blocks; legacy camera offsets remain default. */
        public boolean boneSpace = false;
        public boolean killOnDeactivate = false;
        public boolean animationSystemLifetime = false;
        public float rateLimit = 128f;
        public boolean textureSrgb = false;
        /** SubUV 序列帧：贴图按 subCols×subRows 切格，粒子按寿命推进帧号（1×1=普通单图）。 */
        public int subCols = 1, subRows = 1;
        public float[][] subImageCurve = null;
        /** 加法材质用两个加权四边形混合相邻帧。 */
        public boolean subBlend = false;
        /** 沿粒子自身轴拉伸倍率（1=方片；>1 = 细长电丝/光束状，原版枪口电丝靠它）。 */
        public float aspect = 1f;
        /** true = 开镜(ADS)时不出/不画（用户 2026-09-13：开镜第一人称不能看见枪口闪电）。 */
        public boolean hideWhenAiming = false;
        /** true = **只在**开镜(ADS)时出（对应原版"狙击模式专用枪口特效"；ads:"hide" 是腰射专用）。 */
        public boolean onlyWhenAiming = false;
        /** 发射器类型："sprite"(默认)＝面向相机的公告板；"beam"＝从枪口沿射击方向拉出的细长光带
         *  （Cascade Beam2 的几何近似；并发束数量须按 MaxBeamCount 另行映射）。 */
        public String type = "sprite";
        /** beam 专用：光带长度（px）。 */
        public float beamLength = 48f;
        /** beam 专用：分段数（分段各自用 u∈[0,1]，避免贴图 CLAMP 让平铺失效）。 */
        public int beamSegments = 5;
        public com.example.taczmeshloader.render.FxBeamRenderer.Config beam;
        /** Structured curve evaluators (constant / linear / step / cubic / uniform). */
        public com.example.taczmeshloader.render.FxCurveEvaluator sizeCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator sizeYCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator colorCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator alphaCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator alphaScaleCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator alphaScaleCurveMinEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator alphaScaleCurveMaxEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator velocityLifeCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator locationCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator cameraOffsetCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator subImageCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator colorSpawnCurveEval;
        public com.example.taczmeshloader.render.FxCurveEvaluator dragCurveEval;
        /** Velocity damping coefficient (v *= exp(-drag * dt)). */
        public float drag = 0f;
        /** Fraction of emitter/owner velocity inherited at spawn (typically 0..1). */
        public float inheritVelocity = 0f;
        /** Optional radial point/bone attractor. */
        public FxAttractor attractor;
        /** Soft-particle intersection fade distance in blocks (0 = disabled). */
        public float depthFadeDistance = 0f;
        /** Bloom submission intensity (-1 = auto, 0 = disabled, >0 = explicit). */
        public float bloomIntensity = -1f;
        public float alphaMultiplier = 1f;
        public float presetScale = 1f;
        public float meshScaleMultiplier = 1f;
        public boolean wantsCutoutOpaque = false;
    }

    /** extras.fx.emitters 解析结果（空 = 该枪没有粒子特效，运行时完全不进入）。 */
    public final java.util.List<FxEmitter> fxEmitters = new java.util.ArrayList<>();

    public com.example.taczmeshloader.render.FxIndependentAnimation independentAnimation;
    public com.example.taczmeshloader.engine.rig.RigBoneProfile nativeRig =
            com.example.taczmeshloader.engine.rig.RigBoneProfile.DISABLED;

    public static GunConfig parse(JsonObject root) {
        GunConfig cfg = new GunConfig();
        cfg.nativeRig = com.example.taczmeshloader.engine.rig.RigBoneProfile.parse(root);
        if (root.has("hide_first_person_arms") && root.get("hide_first_person_arms").isJsonPrimitive()) {
            cfg.hideFirstPersonArms = root.get("hide_first_person_arms").getAsBoolean();
        }
        if (root.has("first_person_fov") && root.get("first_person_fov").isJsonPrimitive()) {
            float fov = root.get("first_person_fov").getAsFloat();
            if (Float.isFinite(fov) && fov >= 20f && fov <= 90f) {
                cfg.firstPersonFov = fov;
            }
        }
        if (root.has("independent_animation")) cfg.independentAnimation =
                com.example.taczmeshloader.render.FxIndependentAnimation.parse(root.getAsJsonObject("independent_animation"));
        // mesh path
        if (root.has("light_limit")) {
            JsonObject ll = root.getAsJsonObject("light_limit");
            cfg.lightSkyCap = optInt(ll, "sky", -1);
            cfg.lightBlockCap = optInt(ll, "block", -1);
            cfg.lightSkyKeep = optFloat(ll, "keep", 0f);
            cfg.lightBlockKeep = optFloat(ll, "keep", 0f);
        }
        if (root.has("inspect_hide")) {
            JsonObject ih = root.getAsJsonObject("inspect_hide");
            cfg.hasInspectHide = true;
            cfg.inspectHideFrom = optFloat(ih, "from", 1.4f);
            cfg.inspectHideTo = optFloat(ih, "to", 6.2f);
            InspectAttachmentPolicy.read(cfg, root);
        }
        if (root.has("inspect_mesh_fade")) {
            com.example.taczmeshloader.render.InspectMeshFade.parse(cfg, root);
        }
        if (root.has("fx")) {
            com.example.taczmeshloader.render.GunFxDepthPolicy.parse(cfg, root);
            JsonObject fx = root.getAsJsonObject("fx");
            cfg.fxEnabled = !fx.has("enabled") || fx.get("enabled").getAsBoolean();
            if (fx.has("jets")) {
                JsonObject j = fx.getAsJsonObject("jets");
                cfg.jetFrom = optFloat(j, "from", cfg.jetFrom);
                cfg.jetTo = optFloat(j, "to", cfg.jetTo);
                cfg.jetInterval = optFloat(j, "interval", cfg.jetInterval);
                cfg.jetSmokeEvery = optInt(j, "smoke_every", cfg.jetSmokeEvery);
                cfg.jetLeftBone = optString(j, "left_bone", cfg.jetLeftBone);
                cfg.jetRightBone = optString(j, "right_bone", cfg.jetRightBone);
                cfg.jetPerBatch = optInt(j, "per_batch", cfg.jetPerBatch);
                cfg.jetSpeed = optFloat(j, "speed", (float) cfg.jetSpeed);
            }
            if (fx.has("missiles")) {
                JsonObject m = fx.getAsJsonObject("missiles");
                cfg.missileLeftBone = optString(m, "left_bone", cfg.missileLeftBone);
                cfg.missileRightBone = optString(m, "right_bone", cfg.missileRightBone);
                cfg.missileLeftFrom = optFloat(m, "left_from", cfg.missileLeftFrom);
                cfg.missileLeftTo = optFloat(m, "left_to", cfg.missileLeftTo);
                cfg.missileRightFrom = optFloat(m, "right_from", cfg.missileRightFrom);
                cfg.missileRightTo = optFloat(m, "right_to", cfg.missileRightTo);
                cfg.missileInterval = optFloat(m, "interval", cfg.missileInterval);
                cfg.missileCloudEvery = optInt(m, "cloud_every", cfg.missileCloudEvery);
            }
            // 粒子发射器（UE 特效移植 + Preset 预设展开）：extras.fx.emitters = [ {…}, … ]
            if (fx.has("emitters") && fx.get("emitters").isJsonArray()) {
                java.util.Map<String, float[][]> sharedFxVertices = null;
                if (fx.has("mesh_vertices") && fx.get("mesh_vertices").isJsonObject()) {
                    JsonObject mv = fx.getAsJsonObject("mesh_vertices");
                    sharedFxVertices = new java.util.HashMap<>(mv.size() * 2);
                    for (Map.Entry<String, JsonElement> entry : mv.entrySet()) {
                        if (entry.getValue().isJsonArray()) {
                            sharedFxVertices.put(entry.getKey(),
                                    com.example.taczmeshloader.render.FxMesh.parseVerticesArray(
                                            entry.getValue().getAsJsonArray(), 32768));
                        }
                    }
                }
                java.util.List<JsonObject> expanded = new java.util.ArrayList<>();
                for (JsonElement el : fx.getAsJsonArray("emitters")) {
                    if (!el.isJsonObject()) continue;
                    com.example.taczmeshloader.render.FxPresetRegistry.resolvePresetEmitters(
                            el.getAsJsonObject(), expanded);
                }
                for (JsonObject o : expanded) {
                    FxEmitter em = parseFxEmitter(o, sharedFxVertices);
                    if (em != null) cfg.fxEmitters.add(em);
                }
            }
        }
        // Reject only an actually referenced ambiguous source in one activation; repeated destination names are legal.
        for(int i=0;i<cfg.fxEmitters.size();i++)for(int j=i+1;j<cfg.fxEmitters.size();j++) {
            FxEmitter a=cfg.fxEmitters.get(i),b=cfg.fxEmitters.get(j);
            if(!a.enabled||!b.enabled||a.systemId.isEmpty()||!a.systemScope.equals(b.systemScope)||!a.name.equals(b.name)
                    ||!a.trigger.equals(b.trigger)||a.at+a.delay!=b.at+b.delay
                    ||(!a.animations.isEmpty()&&!b.animations.isEmpty()&&java.util.Collections.disjoint(a.animations,b.animations)))continue;
            for(FxEmitter destination:cfg.fxEmitters)if(destination.enabled&&destination.locationEmitter!=null
                    &&destination.systemScope.equals(a.systemScope)&&destination.locationEmitter.sourceEmitter.equals(a.name))
                throw new IllegalArgumentException("Ambiguous referenced source emitter in one activation: "+a.name);
        }
        // rig path
        if (root.has("rig")) {
            JsonObject rig = root.getAsJsonObject("rig");
            if (rig.has("action_map")) {
                JsonObject am = rig.getAsJsonObject("action_map");
                for (Map.Entry<String, JsonElement> e : am.entrySet()) {
                    cfg.rigActionMap.put(e.getKey(), e.getValue().getAsString());
                }
            }
            if (rig.has("anchor_path")) {
                for (JsonElement e : rig.getAsJsonArray("anchor_path")) {
                    cfg.rigAnchorPath.add(e.getAsString());
                }
            }
            cfg.rigFireSeconds = optFloat(rig, "fire_seconds", cfg.rigFireSeconds);
            cfg.rigShootSeconds = optFloat(rig, "shoot_seconds", cfg.rigShootSeconds);
            parseParts(rig.getAsJsonArray("parts"), cfg);
        }
        // skins path（皮肤表：一把枪多套贴图/星流，靠枪 NBT 选择）
        if (root.has("skins") && root.get("skins").isJsonArray()) {
            for (JsonElement el : root.getAsJsonArray("skins")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                Skin sk = new Skin();
                sk.id = optString(o, "id", "");
                sk.texture = optString(o, "texture", "");
                sk.starflow = o.has("starflow");
                if (sk.starflow && o.get("starflow").isJsonObject()) {
                    JsonObject sf = o.getAsJsonObject("starflow");
                    sk.starflowTexture = optString(sf, "texture", "");
                    sk.starflowSpeedU = optFloat(sf, "speed_u", sk.starflowSpeedU);
                    sk.starflowSpeedV = optFloat(sf, "speed_v", sk.starflowSpeedV);
                    sk.starflowAlpha = optFloat(sf, "alpha", sk.starflowAlpha);
                    if (sf.has("tint") && sf.get("tint").isJsonArray()) {
                        JsonArray t = sf.getAsJsonArray("tint");
                        if (t.size() >= 3) {
                            sk.starflowTint = new float[]{t.get(0).getAsFloat(), t.get(1).getAsFloat(), t.get(2).getAsFloat()};
                        }
                    }
                }
                if (o.has("emissive") && o.get("emissive").isJsonObject()) {
                    JsonObject em = o.getAsJsonObject("emissive");
                    sk.emissiveSet = true;
                    sk.emissiveTexture = optString(em, "texture", "");
                    sk.emissiveAlpha = optFloat(em, "alpha", 1.0f);
                    sk.emissivePulseHz = optFloat(em, "pulse_hz", 0f);
                    sk.emissivePulseAmt = optFloat(em, "pulse_amount", 0f);
                    if (em.has("tint") && em.get("tint").isJsonArray()) {
                        JsonArray t = em.getAsJsonArray("tint");
                        if (t.size() >= 3) {
                            sk.emissiveTintR = t.get(0).getAsFloat();
                            sk.emissiveTintG = t.get(1).getAsFloat();
                            sk.emissiveTintB = t.get(2).getAsFloat();
                        }
                    }
                }
                sk.ironViewBone = optString(o, "iron_view_bone", "");
                if (o.has("bone_offsets") && o.get("bone_offsets").isJsonObject()) {
                    JsonObject bo = o.getAsJsonObject("bone_offsets");
                    for (Map.Entry<String, JsonElement> be : bo.entrySet()) {
                        String bname = be.getKey();
                        if (bname == null || bname.isEmpty()) continue;
                        JsonElement val = be.getValue();
                        JsonArray arr = null;
                        if (val != null && val.isJsonArray()) {
                            arr = val.getAsJsonArray();
                        } else if (val != null && val.isJsonObject()) {
                            JsonElement posEl = val.getAsJsonObject().get("position");
                            if (posEl != null && posEl.isJsonArray()) arr = posEl.getAsJsonArray();
                        }
                        if (arr != null && arr.size() >= 3) {
                            try {
                                float dx = arr.get(0).getAsFloat();
                                float dy = arr.get(1).getAsFloat();
                                float dz = arr.get(2).getAsFloat();
                                if (Float.isFinite(dx) && Float.isFinite(dy) && Float.isFinite(dz)) {
                                    sk.bonePositionOffsets.put(bname, new float[]{dx, dy, dz});
                                }
                            } catch (RuntimeException ignored) {
                            }
                        }
                    }
                }
                if (!sk.id.isEmpty()) cfg.skins.add(sk);
            }
            cfg.skinNbtKey = optString(root, "skin_nbt_key", cfg.skinNbtKey);
        }
        // shot-fx path（开火特效：腰射枪口迸发 + 弹道闪电链；两种模式都放链）
        if (root.has("shot_fx")) {
            JsonObject sf = root.getAsJsonObject("shot_fx");
            cfg.shotFxEnabled = !sf.has("enabled") || sf.get("enabled").getAsBoolean();
            cfg.shotFxMuzzleBone = optString(sf, "muzzle_bone", cfg.shotFxMuzzleBone);
            cfg.shotFxAimThreshold = optFloat(sf, "aim_threshold", cfg.shotFxAimThreshold);
            cfg.shotFxHipBurstParticle = optString(sf, "hip_particle", cfg.shotFxHipBurstParticle);
            cfg.shotFxHipBurstCount = optInt(sf, "hip_count", cfg.shotFxHipBurstCount);
            cfg.shotFxHipBurstSpeed = optFloat(sf, "hip_speed", (float) cfg.shotFxHipBurstSpeed);
            cfg.shotFxChainParticle = optString(sf, "chain_particle", cfg.shotFxChainParticle);
            cfg.shotFxChainSpacing = optFloat(sf, "chain_spacing", (float) cfg.shotFxChainSpacing);
            cfg.shotFxChainWaves = optInt(sf, "chain_waves", cfg.shotFxChainWaves);
            cfg.shotFxChainRange = optFloat(sf, "chain_range", (float) cfg.shotFxChainRange);
            cfg.shotFxChainJitter = optFloat(sf, "chain_jitter", (float) cfg.shotFxChainJitter);
        }
        // emissive overlay path（自发光层：additive + 全亮，用 NZ 的 Emissive_map）
        if (root.has("emissive")) {
            JsonObject em = root.getAsJsonObject("emissive");
            cfg.emissiveEnabled = !em.has("enabled") || em.get("enabled").getAsBoolean();
            cfg.emissiveTexture = optString(em, "texture", "");
            cfg.emissiveAlpha = optFloat(em, "alpha", cfg.emissiveAlpha);
            cfg.emissivePulseHz = optFloat(em, "pulse_hz", cfg.emissivePulseHz);
            cfg.emissivePulseAmt = optFloat(em, "pulse_amount", cfg.emissivePulseAmt);
            if (em.has("tint") && em.get("tint").isJsonArray()) {
                JsonArray t = em.getAsJsonArray("tint");
                if (t.size() >= 3) {
                    cfg.emissiveTintR = t.get(0).getAsFloat();
                    cfg.emissiveTintG = t.get(1).getAsFloat();
                    cfg.emissiveTintB = t.get(2).getAsFloat();
                }
            }
        }
        // star-flow overlay path（皮肤"星空流动"层：geo 里标 starflow 的骨 + 一张滚动叠加贴图）
        if (root.has("starflow")) {
            JsonObject sf = root.getAsJsonObject("starflow");
            cfg.starflowEnabled = !sf.has("enabled") || sf.get("enabled").getAsBoolean();
            cfg.starflowTexture = optString(sf, "texture", "");
            cfg.starflowSpeedU = optFloat(sf, "speed_u", cfg.starflowSpeedU);
            cfg.starflowSpeedV = optFloat(sf, "speed_v", cfg.starflowSpeedV);
            cfg.starflowScaleU = optFloat(sf, "scale_u", cfg.starflowScaleU);
            cfg.starflowScaleV = optFloat(sf, "scale_v", cfg.starflowScaleV);
            cfg.starflowAlpha = optFloat(sf, "alpha", cfg.starflowAlpha);
            if (sf.has("tint") && sf.get("tint").isJsonArray()) {
                JsonArray t = sf.getAsJsonArray("tint");
                if (t.size() >= 3) {
                    cfg.starflowTintR = t.get(0).getAsFloat();
                    cfg.starflowTintG = t.get(1).getAsFloat();
                    cfg.starflowTintB = t.get(2).getAsFloat();
                }
            }
        }
        // reload eject path（空仓换弹拉栓处抛真实弹壳）
        if (root.has("reload_eject")) {
            JsonObject re = root.getAsJsonObject("reload_eject");
            cfg.reloadEjectAction = optString(re, "action", "");
            cfg.reloadEjectFrom = optFloat(re, "from", 0f);
            cfg.reloadEjectTo = optFloat(re, "to", 0f);
            if (re.has("velocity") && re.get("velocity").isJsonArray()) {
                JsonArray v = re.getAsJsonArray("velocity");
                if (v.size() >= 3) {
                    cfg.reloadEjectVx = v.get(0).getAsFloat();
                    cfg.reloadEjectVy = v.get(1).getAsFloat();
                    cfg.reloadEjectVz = v.get(2).getAsFloat();
                }
            }
        }
        return cfg;
    }
    @Nullable
    public static List<FxEmitter> parseAddonFxEmitters(
            @Nullable JsonArray emittersArray,
            @Nullable java.util.Collection<String> acceptedAddonSkinIds
    ) {
        List<FxEmitter> result = new ArrayList<>();
        if (emittersArray == null || emittersArray.isEmpty()) return result;
        java.util.Set<String> allowed = new java.util.LinkedHashSet<>();
        if (acceptedAddonSkinIds != null) {
            for (String s : acceptedAddonSkinIds) {
                if (s != null && !s.isBlank() && !"base".equals(s)) {
                    allowed.add(s);
                }
            }
        }
        for (JsonElement el : emittersArray) {
            if (el == null || !el.isJsonObject()) continue;
            try {
                FxEmitter em = parseFxEmitter(el.getAsJsonObject());
                if (em == null) continue;
                if (em.skins.isEmpty()) {
                    if (allowed.isEmpty()) continue;
                    em.skins.addAll(allowed);
                } else {
                    em.skins.removeIf(s -> s == null || s.isBlank() || "base".equals(s));
                    if (em.skins.isEmpty()) continue;
                }
                result.add(em);
            } catch (RuntimeException ignored) {
                // Skip invalid optional addon emitter without failing the base weapon.
            }
        }
        return result;
    }

    private static FxEmitter parseFxEmitter(JsonObject o) {
        return parseFxEmitter(o, null);
    }

    @Nullable
    private static FxEmitter parseFxEmitter(JsonObject o, @Nullable java.util.Map<String, float[][]> sharedFxVertices) {
        FxEmitter em = new FxEmitter();
        em.name = optString(o, "name", "");
        em.bone = optString(o, "bone", "");
        em.texture = optString(o, "texture", "");
        em.blend = optString(o, "blend", em.blend);
        em.material = optString(o, "material", "");
        // Explicit generated contract: these source graphs have no texture input.
        if (em.texture.isEmpty() && com.example.taczmeshloader.render.FxSourceSamplerContract.proceduralWhite(em.material)) {
            em.texture = "taczmeshloader:fx/procedural_white";
        }
        em.texture2 = optString(o, "texture2", "");
        em.texture3 = optString(o, "texture3", "");
        em.texture4 = optString(o, "texture4", "");
        em.texture5 = optString(o, "texture5", "");
        em.texture6 = optString(o, "texture6", "");
        String sourceLighting = optString(o, "source_lighting", "");
        em.sourceLitMode = "mc_ggx_port".equals(sourceLighting) ? 1 : "source_cooked_lit_mc_port".equals(sourceLighting) ? 2 : 0;
        if (!sourceLighting.isEmpty() && em.sourceLitMode == 0) {
            throw new IllegalArgumentException("Unknown source_lighting");
        }
        if (em.sourceLitMode != 0) {
            if (!o.has("source_mask_clip")) throw new IllegalArgumentException("source_lighting requires explicit source_mask_clip");
            em.sourceMaskClip = o.get("source_mask_clip").getAsFloat();
            if (!Float.isFinite(em.sourceMaskClip) || em.sourceMaskClip < 0 || em.sourceMaskClip > 1) {
                throw new IllegalArgumentException("Invalid source_mask_clip");
            }
            if (em.sourceLitMode == 1 && em.texture6.isEmpty()) {
                throw new IllegalArgumentException("GGX material requires sixth original texture (ShaderMask)");
            }
        }

        if ((o.has("primitive_location") || o.has("acceleration")) && o.has("motion_basis")) {
            com.example.taczmeshloader.render.FxSpawnContract.basis(o, "motion_basis");
        }
        try {
            if (o.has("mesh_rotation_rate") && !o.has("mesh")) {
                throw new IllegalArgumentException("Mesh rotation rate requires a mesh");
            }
            if (o.has("mesh")) {
                em.mesh = com.example.taczmeshloader.render.FxMesh.parse(
                        o.getAsJsonObject("mesh"),
                        "held".equals(optString(o, "trigger", "shot")),
                        o.has("mesh_rotation_rate") ? o.getAsJsonObject("mesh_rotation_rate") : null,
                        sharedFxVertices);
            }
            em.colorScaleMin = com.example.taczmeshloader.render.FxMesh.vector(o, "color_scale_min", 1f);
            em.colorScaleMax = o.has("color_scale_max")
                    ? com.example.taczmeshloader.render.FxMesh.vector(o, "color_scale_max", 1f) : em.colorScaleMin.clone();
            if (o.has("motion_basis")) em.motionBasis = com.example.taczmeshloader.render.FxMesh.parseBasis(o.getAsJsonArray("motion_basis"));
            if (o.has("velocity_min")) {
                em.velocityMin = com.example.taczmeshloader.render.FxMesh.vector(o, "velocity_min", 0f);
                em.velocityMax = com.example.taczmeshloader.render.FxMesh.vector(o, "velocity_max", 0f);
            }
            if (o.has("world_acceleration_min")) {
                em.worldAccelerationMin = com.example.taczmeshloader.render.FxMesh.vector(o, "world_acceleration_min", 0f);
                em.worldAccelerationMax = com.example.taczmeshloader.render.FxMesh.vector(o, "world_acceleration_max", 0f);
            }
        } catch (RuntimeException invalidMesh) {
            if (o.has("mesh_rotation_rate")) {
                throw new IllegalArgumentException("Invalid mesh rotation rate emitter: " + em.name, invalidMesh);
            }
            return null;
        }

        em.sizeSamples = optCurve(o, "size_samples", null);
        em.sourceUnit = fxBound(optFloat(o, "source_unit", 1f), 0.000001f, 1000f, 1f);
        em.velocityAlign = o.has("velocity_align") && o.get("velocity_align").getAsBoolean();
        em.sizeYFromX = o.has("size_y_from_x") && o.get("size_y_from_x").getAsBoolean();
        em.subRandom = o.has("subuv_random") && o.get("subuv_random").getAsBoolean();

        em.alphaScaleCurveEval = optCurveEval(o, "alpha_scale_curve", 1);
        em.alphaScaleCurve = em.alphaScaleCurveEval != null ? em.alphaScaleCurveEval.toLinearSamples(32) : null;
        em.alphaScaleCurveMinEval = optCurveEval(o, "alpha_scale_curve_min", 1);
        em.alphaScaleCurveMin = em.alphaScaleCurveMinEval != null ? em.alphaScaleCurveMinEval.toLinearSamples(32) : null;
        em.alphaScaleCurveMaxEval = optCurveEval(o, "alpha_scale_curve_max", 1);
        em.alphaScaleCurveMax = em.alphaScaleCurveMaxEval != null ? em.alphaScaleCurveMaxEval.toLinearSamples(32) : null;

        em.textureScale = fxBound(optFloat(o, "texture_scale", 1f), 0f, 256f, 1f);
        em.texturePower = fxBound(optFloat(o, "texture_power", 1f), 0.001f, 32f, 1f);
        em.trigger = optString(o, "trigger", em.trigger);
        for (String field : new String[]{"animations", "skins"}) {
            if (o.has(field) && o.get(field).isJsonArray()) {
                var values = "animations".equals(field) ? em.animations : em.skins;
                for (JsonElement value : o.getAsJsonArray(field)) {
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) values.add(value.getAsString());
                }
            }
        }
        if (o.has("nbt_match") && o.get("nbt_match").isJsonObject()) {
            JsonObject nm = o.getAsJsonObject("nbt_match");
            em.nbtKey = optString(nm, "key", "");
            if (nm.has("values") && nm.get("values").isJsonArray()) {
                for (JsonElement value : nm.getAsJsonArray("values")) {
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) em.nbtValues.add(value.getAsString());
                }
            } else if (nm.has("value") && nm.get("value").isJsonPrimitive()) {
                em.nbtValues.add(nm.get("value").getAsString());
            }
            em.nbtDefaultWhenMissing = nm.has("default_when_missing") && nm.get("default_when_missing").getAsBoolean();
        }
        em.enabled = !o.has("enabled") || o.get("enabled").getAsBoolean();
        em.followBone = o.has("follow_bone") && o.get("follow_bone").getAsBoolean();
        em.boneSpace = o.has("bone_space") && o.get("bone_space").getAsBoolean();
        em.killOnDeactivate = o.has("kill_on_deactivate") && o.get("kill_on_deactivate").getAsBoolean();
        if (o.has("animation_lifetime")) {
            String lifetime = o.get("animation_lifetime").getAsString();
            if (!"action".equals(lifetime) && !"system".equals(lifetime)) {
                throw new IllegalArgumentException("animation_lifetime must be action or system");
            }
            em.animationSystemLifetime = "system".equals(lifetime);
        }
        em.textureSrgb = o.has("texture_srgb") && o.get("texture_srgb").getAsBoolean();
        em.delay = fxBound(optFloat(o, "delay", 0f), 0f, 10f, 0f);
        em.duration = fxBound(optFloat(o, "duration", 0f), 0f, 10f, 0f);
        em.killOnCompleted = o.has("kill_on_completed") && com.example.taczmeshloader.render.FxSpawnContract.bool(o, "kill_on_completed");

        em.emitterLoops = Math.max(0, optInt(o, "emitter_loops", "held".equals(em.trigger) ? 0 : 1));
        if (o.has("kill_on_completed") && o.has("emitter_loops")) {
            float loops = com.example.taczmeshloader.render.FxSpawnContract.number(o, "emitter_loops");
            if (loops != ("held".equals(em.trigger) ? 0 : 1)) {
                throw new IllegalArgumentException("New completion supports held loops=0 and finite event loops=1");
            }
        }
        em.delayFirstLoopOnly = o.has("delay_first_loop_only") && o.get("delay_first_loop_only").getAsBoolean();
        if ("held".equals(em.trigger) && em.duration <= 0f) em.enabled = false;
        em.at = fxBound(optFloat(o, "at", 0f), 0f, 120f, 0f);
        em.bursts = optCurve(o, "bursts", null);
        if (o.has("rotation") && o.get("rotation").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("rotation");
            if (a.size() > 0) em.rotationMin = fxBound(a.get(0).getAsFloat(), -100f, 100f, 0f);
            em.rotationMax = a.size() > 1 ? fxBound(a.get(1).getAsFloat(), -100f, 100f, em.rotationMin) : em.rotationMin;
        }
        if (o.has("rotation_rate") && o.get("rotation_rate").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("rotation_rate");
            if (a.size() > 0) em.rotationRateMin = fxBound(a.get(0).getAsFloat(), -100f, 100f, 0f);
            em.rotationRateMax = a.size() > 1 ? fxBound(a.get(1).getAsFloat(), -100f, 100f, em.rotationRateMin) : em.rotationRateMin;
        }
        em.gravity = fxBound(optFloat(o, "gravity", em.gravity), -100f, 100f, 0.6f);
        if (o.has("system_id")) em.systemId = com.example.taczmeshloader.render.FxSpawnContract.string(o, "system_id");
        if (o.has("velocity_seeded")) {
            em.velocitySeeded = com.example.taczmeshloader.render.FxVelocitySeeded.parse(o.getAsJsonObject("velocity_seeded"));
            if (em.systemId.isEmpty() || em.name.isEmpty()) {
                throw new IllegalArgumentException("Seeded velocity requires system_id and emitter name");
            }
            if (o.has("velocity_min") || o.has("velocity_max") || o.has("velocity_life_curve")) {
                throw new IllegalArgumentException("Seeded velocity cannot mix legacy velocity ranges/lifetime curve");
            }
            if (!em.followBone || em.velocitySeeded.worldSpace) {
                em.motionWorldBasis = com.example.taczmeshloader.render.FxSpawnContract.basis(o, "motion_world_basis");
            }
        }
        if (o.has("location_emitter")) {
            em.locationEmitter = com.example.taczmeshloader.render.FxLocationEmitter.parse(o.getAsJsonObject("location_emitter"));
            if (em.systemId.isEmpty() || em.name.isEmpty() || em.name.equals(em.locationEmitter.sourceEmitter)) {
                throw new IllegalArgumentException("LocationEmitter requires distinct source name and explicit system_id/name");
            }
            if (o.has("primitive_location") || o.has("orbit") || !fxZeroLocation(o, "location_min")
                    || !fxZeroLocation(o, "location_max") || o.has("location_curve")) {
                throw new IllegalArgumentException("LocationEmitter combined location-module spawn ordering is unsupported");
            }
            if (em.locationEmitter.inheritVelocity && !em.followBone) {
                em.motionWorldBasis = com.example.taczmeshloader.render.FxSpawnContract.basis(o, "motion_world_basis");
            }
        }
        em.count = Math.max(0, Math.min(128, optInt(o, "count", em.count)));
        if (o.has("rate_limit")) {
            em.rateLimit = o.get("rate_limit").getAsFloat();
            if (!Float.isFinite(em.rateLimit) || em.rateLimit <= 0 || em.rateLimit > 4096) {
                throw new IllegalArgumentException("rate_limit must be finite and in (0,4096]");
            }
        }
        em.rate = fxBound(optFloat(o, "rate", em.rate), 0f, em.rateLimit, 0f);
        em.rateCurve = parseContractOrStructuredCurve(o, "rate_curve", 2);
        em.rateScaleCurve = parseContractOrStructuredCurve(o, "rate_scale_curve", 2);
        if (o.has("color_spawn_curve") && o.get("color_spawn_curve").isJsonObject()) {
            em.colorSpawnCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.parse(o.get("color_spawn_curve"), 3);
            em.colorSpawnCurve = em.colorSpawnCurveEval.toLinearSamples(32);
        } else {
            em.colorSpawnCurve = fxContractCurve(o, "color_spawn_curve", 4);
            em.colorSpawnCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.fromArray(em.colorSpawnCurve);
        }
        if ((em.rateCurve != null || em.rateScaleCurve != null || em.colorSpawnCurve != null)
                && !"shot".equals(em.trigger) && !"animation".equals(em.trigger)
                && !"inspect".equals(em.trigger) && !"held".equals(em.trigger)) {
            throw new IllegalArgumentException("emitter-time curves require shot/animation/inspect/held trigger");
        }
        if (o.has("primitive_location") || o.has("acceleration") || o.has("velocity_seeded") || o.has("location_emitter")) {
            com.example.taczmeshloader.render.FxSpawnContract.bool(o, "follow_bone");
            if ("beam".equalsIgnoreCase(optString(o, "type", "sprite"))) {
                throw new IllegalArgumentException("Primitive/acceleration beam is not supported");
            }
            if (!"shot".equals(em.trigger) && !"animation".equals(em.trigger) && !"inspect".equals(em.trigger)
                    && !"held".equals(em.trigger) && !"always".equals(em.trigger)) {
                throw new IllegalArgumentException("Unsupported primitive/acceleration trigger");
            }
        }
        if (o.has("primitive_location")) {
            if (em.motionBasis == null) throw new IllegalArgumentException("Primitive location requires motion_basis");
            em.primitiveLocation = com.example.taczmeshloader.render.FxPrimitiveLocation.parse(
                    o.getAsJsonObject("primitive_location"), em.followBone);
        }
        if (o.has("acceleration")) {
            if (o.has("world_acceleration_min") || o.has("world_acceleration_max")
                    || com.example.taczmeshloader.render.FxSpawnContract.number(o, "gravity") != 0f) {
                throw new IllegalArgumentException("New acceleration cannot combine legacy acceleration/gravity");
            }
            em.acceleration = com.example.taczmeshloader.render.FxAcceleration.parse(o.getAsJsonObject("acceleration"));
            if (!em.acceleration.worldSpace && em.motionBasis == null) {
                throw new IllegalArgumentException("Local acceleration requires motion_basis");
            }
        }
        em.axisLock = com.example.taczmeshloader.render.FxAxisLock.parse(optString(o, "axis_lock", "EPAL_NONE"));
        if (em.axisLock != 0 && (!"sprite".equals(optString(o, "type", "sprite")) || em.mesh != null || em.motionBasis == null)) {
            throw new IllegalArgumentException("axis_lock requires sprite and explicit motion_basis");
        }
        if (o.has("life") && o.get("life").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("life");
            em.lifeMin = a.get(0).getAsFloat();
            em.lifeMax = a.size() > 1 ? a.get(1).getAsFloat() : em.lifeMin;
        }
        if (o.has("size") && o.get("size").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("size");
            em.sizeMin = a.get(0).getAsFloat();
            em.sizeMax = a.size() > 1 ? a.get(1).getAsFloat() : em.sizeMin;
        }
        em.sizeCurveEval = optCurveEval(o, "size_curve", 1);
        if (em.sizeCurveEval != null) em.sizeCurve = em.sizeCurveEval.toLinearSamples(32);
        em.sizeYCurveEval = optCurveEval(o, "size_y_curve", 1);
        if (em.sizeYCurveEval != null) em.sizeYCurve = em.sizeYCurveEval.toLinearSamples(32);

        if (o.has("location_min") && o.has("location_max")) {
            em.locationMin = com.example.taczmeshloader.render.FxMesh.vector(o, "location_min", 0f);
            em.locationMax = com.example.taczmeshloader.render.FxMesh.vector(o, "location_max", 0f);
        }
        if (o.has("orbit_offset_min") && o.has("orbit_offset_max")) {
            em.orbitOffsetMin = com.example.taczmeshloader.render.FxMesh.vector(o, "orbit_offset_min", 0f);
            em.orbitOffsetMax = com.example.taczmeshloader.render.FxMesh.vector(o, "orbit_offset_max", 0f);
        }
        if (o.has("orbit")) {
            if (em.motionBasis == null || o.has("orbit_offset_min") || o.has("orbit_offset_max")) {
                throw new IllegalArgumentException("Orbit requires motion_basis and cannot mix legacy orbit_offset");
            }
            em.orbit = com.example.taczmeshloader.render.FxOrbit.parse(o.getAsJsonObject("orbit"));
            if (!"shot".equals(em.trigger) && !"animation".equals(em.trigger)
                    && !"inspect".equals(em.trigger) && !"held".equals(em.trigger)) {
                throw new IllegalArgumentException("Orbit requires scheduled trigger");
            }
            if ("held".equals(em.trigger) && em.orbit.needsUpdateEmitterTime()) {
                throw new IllegalArgumentException("Held Orbit update emitter-time curves require current loop clock");
            }
        }
        for (String key : o.keySet()) {
            if (key.startsWith("orbit_")
                    && !key.equals("orbit_offset_min") && !key.equals("orbit_offset_max")) {
                throw new IllegalArgumentException("Unsupported Orbit contract: " + key
                        + "; original update/options/chain semantics must be recovered first");
            }
        }
        em.cameraOffsetCurveEval = optCurveEval(o, "camera_offset_curve", 1);
        if (em.cameraOffsetCurveEval != null) em.cameraOffsetCurve = em.cameraOffsetCurveEval.toLinearSamples(32);

        if (o.has("velocity_life_curve") && o.get("velocity_life_curve").isJsonObject()) {
            em.velocityLifeCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.parse(o.get("velocity_life_curve"), 3);
            em.velocityLifeCurve = em.velocityLifeCurveEval.toLinearSamples(32);
        } else {
            em.velocityLifeCurve = optVectorCurve(o, "velocity_life_curve");
            em.velocityLifeCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.fromArray(em.velocityLifeCurve);
        }
        em.locationCurveEval = optCurveEval(o, "location_curve", 3);
        em.locationCurve = em.locationCurveEval != null ? em.locationCurveEval.toLinearSamples(32) : optVectorCurve(o, "location_curve");

        em.velocityLifeAbsolute = o.has("velocity_life_absolute") && o.get("velocity_life_absolute").getAsBoolean();
        if ((em.primitiveLocation != null || em.acceleration != null) && o.has("velocity_life_curve")) {
            if (!o.get("velocity_life_curve").isJsonObject()) {
                em.velocityLifeCurve = fxContractCurve(o, "velocity_life_curve", 4);
                em.velocityLifeCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.fromArray(em.velocityLifeCurve);
            }
            em.velocityLifeAbsolute = com.example.taczmeshloader.render.FxSpawnContract.bool(o, "velocity_life_absolute");
            if (em.velocityLifeAbsolute) {
                throw new IllegalArgumentException("Ordered primitive motion currently requires multiplicative velocity_life");
            }
            if (o.has("world_acceleration_min") || o.has("world_acceleration_max")
                    || com.example.taczmeshloader.render.FxSpawnContract.number(o, "gravity") != 0f) {
                throw new IllegalArgumentException("Ordered source motion cannot combine legacy acceleration/gravity");
            }
            em.velocityLifeWorldSpace = com.example.taczmeshloader.render.FxSpawnContract.bool(o, "velocity_life_world_space");
            if (com.example.taczmeshloader.render.FxSpawnContract.bool(o, "velocity_life_apply_owner_scale")) {
                throw new IllegalArgumentException("Velocity life owner scale is unsupported");
            }
            if (!em.followBone || em.velocityLifeWorldSpace) {
                em.motionWorldBasis = com.example.taczmeshloader.render.FxSpawnContract.basis(o, "motion_world_basis");
            }
            if (em.acceleration != null) {
                if (!o.has("motion_update_order") || !o.get("motion_update_order").isJsonArray()) {
                    throw new IllegalArgumentException("Ordered motion requires motion_update_order");
                }
                JsonArray order = o.getAsJsonArray("motion_update_order");
                if (order.size() != 2 || !order.get(0).isJsonPrimitive() || !order.get(1).isJsonPrimitive()
                        || !order.get(0).getAsJsonPrimitive().isString() || !order.get(1).getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("motion_update_order must contain two module names");
                }
                String first = order.get(0).getAsString(), second = order.get(1).getAsString();
                em.accelerationFirst = "acceleration".equals(first) && "velocity_life".equals(second);
                if (!em.accelerationFirst && !("velocity_life".equals(first) && "acceleration".equals(second))) {
                    throw new IllegalArgumentException("Unsupported motion_update_order");
                }
            }
            em.orderedMotion = true;
        }
        if (o.has("size_multiplier") && o.get("size_multiplier").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("size_multiplier");
            if (a.size() > 0) em.sizeMultiplierMin = fxBound(a.get(0).getAsFloat(), 0f, 100f, 1f);
            em.sizeMultiplierMax = a.size() > 1 ? fxBound(a.get(1).getAsFloat(), 0f, 100f, em.sizeMultiplierMin) : em.sizeMultiplierMin;
        }
        em.cameraOffset = fxBound(optFloat(o, "camera_offset", 0f), -10f, 10f, 0f);
        if (o.has("size_y") && o.get("size_y").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("size_y");
            if (a.size() > 0) em.sizeYMin = fxBound(a.get(0).getAsFloat(), 0f, 1000f, 0f);
            em.sizeYMax = a.size() > 1 ? fxBound(a.get(1).getAsFloat(), 0f, 1000f, em.sizeYMin) : em.sizeYMin;
        }
        em.colorCurveEval = optCurveEval(o, "color_curve", 3);
        if (em.colorCurveEval != null) em.colorCurve = em.colorCurveEval.toLinearSamples(32);
        em.alphaCurveEval = optCurveEval(o, "alpha_curve", 1);
        if (em.alphaCurveEval != null) em.alphaCurve = em.alphaCurveEval.toLinearSamples(32);
        em.subImageCurveEval = optCurveEval(o, "sub_image_curve", 1);
        if (em.subImageCurveEval != null) em.subImageCurve = em.subImageCurveEval.toLinearSamples(32);
        em.subBlend = o.has("subuv_blend") && o.get("subuv_blend").getAsBoolean();
        if (o.has("velocity") && o.get("velocity").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("velocity");
            em.velMin = a.get(0).getAsFloat();
            em.velMax = a.size() > 1 ? a.get(1).getAsFloat() : em.velMin;
        }
        em.spinMax = optFloat(o, "spin", em.spinMax);
        em.aspect = Math.max(0.05f, optFloat(o, "aspect", em.aspect));
        if (o.has("subuv") && o.get("subuv").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("subuv");
            if (a.size() >= 2) {
                em.subCols = Math.max(1, Math.min(16, a.get(0).getAsInt()));
                em.subRows = Math.max(1, Math.min(16, a.get(1).getAsInt()));
            }
        }

        applyPresetScaleAndTint(o, em);
        parsePhysicsModules(o, em);

        em.type = optString(o, "type", "sprite");
        if (o.has("length")) em.beamLength = (float) o.get("length").getAsDouble();
        if (o.has("segments")) em.beamSegments = Math.max(1, Math.min(128, o.get("segments").getAsInt()));
        em.lifeMin = fxBound(em.lifeMin, 0.005f, 10f, 0.12f);
        em.lifeMax = fxBound(em.lifeMax, em.lifeMin, 10f, em.lifeMin);

        if ("ribbon".equals(em.type)) {
            parseFxRibbon(o, em);
        } else if ("beam".equalsIgnoreCase(em.type)) {
            em.beam = com.example.taczmeshloader.render.FxBeamRenderer.Config.parse(
                    o, em.beamLength, em.beamSegments, em.presetScale);
        }

        em.depthFadeDistance = fxBound(optFloat(o, "depth_fade_distance", 0f), 0f, 256f, 0f);
        if (o.has("bloom_intensity") && o.get("bloom_intensity").isJsonPrimitive()) {
            em.bloomIntensity = fxBound(o.get("bloom_intensity").getAsFloat(), 0f, 1f, 0f);
        } else if (o.has("bloom") && o.get("bloom").isJsonPrimitive()) {
            em.bloomIntensity = o.get("bloom").getAsBoolean() ? 0.35f : 0f;
        }
        em.wantsCutoutOpaque = "opaque".equalsIgnoreCase(em.blend)
                || "cutout".equalsIgnoreCase(em.blend)
                || "masked".equalsIgnoreCase(em.blend)
                || em.sourceLitMode != 0
                || "ui_card_masked".equals(em.material)
                || "raw_opaque_alpha".equals(em.material);

        String adsMode = optString(o, "ads", "show");
        em.hideWhenAiming = "hide".equalsIgnoreCase(adsMode);
        em.onlyWhenAiming = "only".equalsIgnoreCase(adsMode);
        if (o.has("offset") && o.get("offset").isJsonArray()) {
            JsonArray a = o.getAsJsonArray("offset");
            if (a.size() >= 3) {
                em.offX = a.get(0).getAsFloat();
                em.offY = a.get(1).getAsFloat();
                em.offZ = a.get(2).getAsFloat();
            }
        }
        em.systemScope = em.systemId + "\u0000" + em.bone + ":"
                + Float.floatToIntBits(em.offX) + ":" + Float.floatToIntBits(em.offY) + ":" + Float.floatToIntBits(em.offZ);
        return (!em.bone.isEmpty() && !em.texture.isEmpty()) ? em : null;
    }

    private static com.example.taczmeshloader.render.FxCurveEvaluator optCurveEval(JsonObject o, String key, int channels) {
        if (!o.has(key) || o.get(key).isJsonNull()) return null;
        return com.example.taczmeshloader.render.FxCurveEvaluator.parse(o.get(key), channels);
    }

    private static float[][] parseContractOrStructuredCurve(JsonObject o, String key, int width) {
        if (!o.has(key)) return null;
        if (o.get(key).isJsonObject()) {
            return com.example.taczmeshloader.render.FxCurveEvaluator.parse(o.get(key), width - 1).toLinearSamples(32);
        }
        return fxContractCurve(o, key, width);
    }

    private static void applyPresetScaleAndTint(JsonObject o, FxEmitter em) {
        float scale = 1f;
        if (o.has("preset_scale") && o.get("preset_scale").isJsonPrimitive()) {
            scale *= fxBound(o.get("preset_scale").getAsFloat(), 0f, 100f, 1f);
        }
        if (o.has("scale") && o.get("scale").isJsonPrimitive()) {
            scale *= fxBound(o.get("scale").getAsFloat(), 0f, 100f, 1f);
        }
        em.presetScale = scale;
        em.sizeMultiplierMin *= scale;
        em.sizeMultiplierMax *= scale;
        em.meshScaleMultiplier = scale;

        for (String key : new String[]{"preset_tint", "tint"}) {
            if (o.has(key) && o.get(key).isJsonArray()) {
                JsonArray ta = o.getAsJsonArray(key);
                for (int c = 0; c < Math.min(3, ta.size()); c++) {
                    float f = fxBound(ta.get(c).getAsFloat(), 0f, 100f, 1f);
                    em.colorScaleMin[c] *= f;
                    if (em.colorScaleMax != em.colorScaleMin) {
                        em.colorScaleMax[c] *= f;
                    }
                }
                if (ta.size() >= 4) {
                    em.alphaMultiplier *= fxBound(ta.get(3).getAsFloat(), 0f, 100f, 1f);
                }
            }
        }
    }

    private static void parsePhysicsModules(JsonObject o, FxEmitter em) {
        if (o.has("drag")) {
            JsonElement dEl = o.get("drag");
            if (dEl.isJsonPrimitive() && dEl.getAsJsonPrimitive().isNumber()) {
                em.drag = fxBound(dEl.getAsFloat(), 0f, 100f, 0f);
            } else if (!dEl.isJsonNull()) {
                em.dragCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.parse(dEl, 1);
            }
        }
        if (o.has("drag_curve") && !o.get("drag_curve").isJsonNull()) {
            em.dragCurveEval = com.example.taczmeshloader.render.FxCurveEvaluator.parse(o.get("drag_curve"), 1);
        }
        if (o.has("inherit_velocity") && o.get("inherit_velocity").isJsonPrimitive()) {
            em.inheritVelocity = fxBound(o.get("inherit_velocity").getAsFloat(), -4f, 4f, 0f);
        }
        JsonObject a = null;
        if (o.has("attractor") && o.get("attractor").isJsonObject()) {
            a = o.getAsJsonObject("attractor");
        } else if (o.has("radial_attract") && o.get("radial_attract").isJsonObject()) {
            a = o.getAsJsonObject("radial_attract");
        }
        if (a != null) {
            FxAttractor attr = new FxAttractor();
            attr.bone = optString(a, "bone", "");
            attr.boneSpace = a.has("bone_space") && a.get("bone_space").getAsBoolean();
            attr.worldSpace = a.has("world_space") && a.get("world_space").getAsBoolean();
            if (a.has("offset") && a.get("offset").isJsonArray()) {
                JsonArray off = a.getAsJsonArray("offset");
                for (int i = 0; i < Math.min(3, off.size()); i++) {
                    float v = off.get(i).getAsFloat();
                    attr.offset[i] = Float.isFinite(v) ? v : 0f;
                }
            }
            if (a.has("strength")) {
                JsonElement sEl = a.get("strength");
                if (sEl.isJsonPrimitive() && sEl.getAsJsonPrimitive().isNumber()) {
                    attr.strength = fxBound(sEl.getAsFloat(), -1000f, 1000f, 0f);
                } else if (!sEl.isJsonNull()) {
                    attr.strengthCurve = com.example.taczmeshloader.render.FxCurveEvaluator.parse(sEl, 1);
                    attr.strength = 1f;
                }
            }
            if (a.has("strength_curve") && !a.get("strength_curve").isJsonNull()) {
                attr.strengthCurve = com.example.taczmeshloader.render.FxCurveEvaluator.parse(a.get("strength_curve"), 1);
                if (attr.strength == 0f) attr.strength = 1f;
            }
            attr.radius = fxBound(optFloat(a, "radius", 0f), 0f, 256f, 0f);
            attr.killRadius = fxBound(optFloat(a, "kill_radius", 0f), 0f, 64f, 0f);
            attr.falloff = optString(a, "falloff", "constant").toLowerCase(java.util.Locale.ROOT);
            em.attractor = attr;
        }
    }

    private static void parseFxRibbon(JsonObject o, FxEmitter em) {
        JsonObject r = o.has("ribbon") && o.get("ribbon").isJsonObject() ? o.getAsJsonObject("ribbon") : null;
        boolean strictContract = r != null && (r.has("emission_mode") || r.has("source_mode"));
        if (strictContract) {
            try {
                java.util.Set<String> ribbonKeys = java.util.Set.of(
                        "emission_mode", "source_mode", "spawn_mode", "sample_space", "render_axis",
                        "interpolation", "tangent_recalculation_every_frame", "source_unit", "unit_scalar_ue",
                        "spawn_per_unit", "life_seconds", "half_width_ue", "tile_distance_ue",
                        "max_frame_distance_ue", "distance_tessellation_step_ue", "tangent_tessellation_scalar",
                        "max_tessellation", "tangent_diff_scale", "max_points", "max_samples_per_step",
                        "max_vertices", "spawn_initial", "kill_on_deactivate");
                for (String key : r.keySet()) {
                    if (!ribbonKeys.contains(key)) throw new IllegalArgumentException("Unsupported ribbon field: " + key);
                }
                String mode = r.has("emission_mode") ? com.example.taczmeshloader.render.FxSpawnContract.string(r, "emission_mode")
                        : r.has("spawn_mode") ? com.example.taczmeshloader.render.FxSpawnContract.string(r, "spawn_mode") : "distance";
                if (r.has("emission_mode") && r.has("spawn_mode")
                        && !mode.equals(com.example.taczmeshloader.render.FxSpawnContract.string(r, "spawn_mode"))) {
                    throw new IllegalArgumentException("Conflicting ribbon mode aliases");
                }
                String sourceMode = r.has("source_mode") ? com.example.taczmeshloader.render.FxSpawnContract.string(r, "source_mode")
                        : em.locationEmitter == null ? "component_origin" : "particle_emitter";
                if (!sourceMode.equals(em.locationEmitter == null ? "component_origin" : "particle_emitter")) {
                    throw new IllegalArgumentException("Ribbon source_mode contradicts location_emitter");
                }
                if (!"rate".equals(mode) && !"distance".equals(mode)) throw new IllegalArgumentException("Unknown ribbon spawn mode");
                em.ribbonRate = "rate".equals(mode);
                if (com.example.taczmeshloader.render.FxSpawnContract.number(r, "spawn_per_unit") != (em.ribbonRate ? 0 : 1)) {
                    throw new IllegalArgumentException("Ribbon density disagrees with explicit mode");
                }
                if ("held".equals(em.trigger) || "always".equals(em.trigger)) {
                    throw new IllegalArgumentException("Ribbon held/always activation contract not implemented");
                }
                if (em.locationEmitter != null && !em.ribbonRate) {
                    throw new IllegalArgumentException("Source-particle ribbon requires rate mode");
                }
                if (em.bursts != null) throw new IllegalArgumentException("Ribbon source burst mode unsupported by native reference");
                if (!"world".equals(r.get("sample_space").getAsString())
                        || !"camera_facing".equals(r.get("render_axis").getAsString())
                        || !"hermite".equals(r.get("interpolation").getAsString())
                        || !r.get("tangent_recalculation_every_frame").getAsBoolean()) {
                    throw new IllegalArgumentException("Ribbon requires explicit world/camera_facing/hermite");
                }
                em.ribbon = new com.example.taczmeshloader.render.RibbonHistory.Config(
                        r.get("source_unit").getAsDouble(), r.get("unit_scalar_ue").getAsDouble(),
                        r.get("spawn_per_unit").getAsDouble(), r.get("life_seconds").getAsDouble(),
                        r.get("half_width_ue").getAsDouble() * em.presetScale, r.get("tile_distance_ue").getAsDouble(),
                        r.get("max_frame_distance_ue").getAsDouble(), r.get("distance_tessellation_step_ue").getAsDouble(),
                        r.get("tangent_tessellation_scalar").getAsDouble(), r.get("max_tessellation").getAsInt(),
                        r.get("tangent_diff_scale").getAsBoolean(), r.get("max_points").getAsInt(),
                        r.get("max_samples_per_step").getAsInt(), r.get("max_vertices").getAsInt(),
                        r.get("spawn_initial").getAsBoolean(), r.get("kill_on_deactivate").getAsBoolean());
                if (em.gravity != 0 || em.primitiveLocation != null || em.acceleration != null
                        || em.velocitySeeded != null || em.velocityLifeAbsolute || em.velocityMin != null
                        || em.velocityMax != null || em.velMin != 0 || em.velMax != 0
                        || em.worldAccelerationMin != null || em.worldAccelerationMax != null
                        || em.orbit != null || em.mesh != null
                        || em.lifeMin != em.lifeMax || Math.abs(em.lifeMin - em.ribbon.lifeSeconds()) > 1e-6) {
                    throw new IllegalArgumentException("Ribbon source motion/lifetime unsupported");
                }
                return;
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("Invalid explicit ribbon contract: " + em.name, invalid);
            }
        }

        // Friendly data-driven ribbon configuration with sane defaults (accepts nested "ribbon" or top-level keys).
        try {
            String mode = optStrEither(r, o, "spawn_mode", optStrEither(r, o, "mode", "distance"));
            em.ribbonRate = "rate".equalsIgnoreCase(mode);
            double lifeSec = optNumEither(r, o, "life_seconds", em.lifeMin);
            double sourceUnit = optNumEither(r, o, "source_unit", 1.0);
            double halfWidthUE = hasEither(r, o, "half_width_ue")
                    ? optNumEither(r, o, "half_width_ue", 0.1)
                    : hasEither(r, o, "width")
                    ? optNumEither(r, o, "width", 0.2) * 0.5 / sourceUnit
                    : hasEither(r, o, "ribbon_width_ue")
                    ? optNumEither(r, o, "ribbon_width_ue", 0.2) * 0.5
                    : Math.max(0.01, (em.sizeMin / 32.0) / sourceUnit);
            halfWidthUE *= em.presetScale;

            double unitScalar = optNumEither(r, o, "unit_scalar_ue",
                    optNumEither(r, o, "min_vertex_distance", 0.05));
            double tileDist = optNumEither(r, o, "tile_distance_ue",
                    optNumEither(r, o, "tile_distance", 1.0));
            double maxFrameDist = optNumEither(r, o, "max_frame_distance_ue", 16.0);
            double tessStep = optNumEither(r, o, "distance_tessellation_step_ue",
                    optNumEither(r, o, "tessellation_step", optNumEither(r, o, "tessellation_step_ue", 0.08)));
            double tangentScalar = optNumEither(r, o, "tangent_tessellation_scalar",
                    optNumEither(r, o, "tangent_scalar", 4.0));
            int maxTess = (int) Math.max(1, Math.min(64, Math.round(optNumEither(r, o, "max_tessellation", 8))));
            boolean tangentDiff = optBoolEither(r, o, "tangent_diff_scale", false);
            int maxPoints = (int) Math.max(2, Math.min(4096, Math.round(optNumEither(r, o, "max_points", 128))));
            int maxSamples = (int) Math.max(1, Math.min(maxPoints, Math.round(optNumEither(r, o, "max_samples_per_step", Math.min(16, maxPoints)))));
            int maxVerts = (int) Math.max(4, Math.min(65536, Math.round(optNumEither(r, o, "max_vertices", 4096))));
            boolean spawnInit = optBoolEither(r, o, "spawn_initial", true);
            boolean killDeact = optBoolEither(r, o, "kill_on_deactivate", em.killOnDeactivate);

            em.ribbon = new com.example.taczmeshloader.render.RibbonHistory.Config(
                    sourceUnit, unitScalar, em.ribbonRate ? 0.0 : 1.0,
                    lifeSec, halfWidthUE, tileDist, maxFrameDist, tessStep,
                    tangentScalar, maxTess, tangentDiff, maxPoints, maxSamples, maxVerts, spawnInit, killDeact);

            String uvModeStr = optStrEither(r, o, "uv_mode", "distance");
            com.example.taczmeshloader.render.RibbonHistory.UvMode uvMode = switch (uvModeStr.toLowerCase(java.util.Locale.ROOT)) {
                case "lifetime", "age" -> com.example.taczmeshloader.render.RibbonHistory.UvMode.LIFETIME;
                case "fraction", "trail" -> com.example.taczmeshloader.render.RibbonHistory.UvMode.FRACTION;
                default -> com.example.taczmeshloader.render.RibbonHistory.UvMode.DISTANCE;
            };
            double uvTile = optNumEither(r, o, "uv_tile", 1.0);
            double uvScroll = optNumEither(r, o, "uv_scroll", optNumEither(r, o, "uv_scroll_u", 0.0));
            double taperHead = optNumEither(r, o, "taper_head", 0.0);
            double taperTail = optNumEither(r, o, "taper_tail", 0.15);
            boolean useTrailFrac = optBoolEither(r, o, "use_trail_fraction", false)
                    || "trail".equalsIgnoreCase(optStrEither(r, o, "fraction_mode", ""));
            em.ribbonOptions = new com.example.taczmeshloader.render.RibbonHistory.Options(
                    uvMode, uvTile, uvScroll, taperHead, taperTail, useTrailFrac);
        } catch (RuntimeException invalid) {
            em.enabled = false;
            em.ribbon = null;
        }
    }

    private static boolean hasEither(@Nullable JsonObject a, JsonObject b, String key) {
        return (a != null && a.has(key)) || (b != null && b.has(key));
    }

    private static String optStrEither(@Nullable JsonObject a, JsonObject b, String key, String fallback) {
        if (a != null && a.has(key)) return optString(a, key, fallback);
        return b != null && b.has(key) ? optString(b, key, fallback) : fallback;
    }

    private static double optNumEither(@Nullable JsonObject a, JsonObject b, String key, double fallback) {
        JsonObject src = (a != null && a.has(key)) ? a : (b != null && b.has(key) ? b : null);
        if (src == null) return fallback;
        JsonElement el = src.get(key);
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
            double v = el.getAsDouble();
            return Double.isFinite(v) ? v : fallback;
        }
        return fallback;
    }

    private static boolean optBoolEither(@Nullable JsonObject a, JsonObject b, String key, boolean fallback) {
        JsonObject src = (a != null && a.has(key)) ? a : (b != null && b.has(key) ? b : null);
        if (src == null) return fallback;
        JsonElement el = src.get(key);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() ? el.getAsBoolean() : fallback;
    }

    private static boolean fxZeroLocation(JsonObject o,String key) {
        if(!o.has(key))return true;
        if(!o.get(key).isJsonArray()||o.getAsJsonArray(key).size()!=3)return false;
        for(JsonElement e:o.getAsJsonArray(key))if(!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isNumber()||e.getAsDouble()!=0)return false;
        return true;
    }

}
