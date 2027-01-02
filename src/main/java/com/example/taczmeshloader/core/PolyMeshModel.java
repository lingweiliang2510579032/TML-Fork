package com.example.taczmeshloader.core;

import com.example.taczmeshloader.animation.SocketPoseProvider;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.render.SmoothMeshRenderTypes;
import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraft.Util;
import org.joml.Matrix4f;
import javax.annotation.Nullable;

import java.util.*;
import java.util.function.Function;

@OnlyIn(Dist.CLIENT)
public class PolyMeshModel {
    private final IPolyMeshBone root;
    private final BoneNameIndex<IPolyMeshBone> boneIndex;
    private final Map<String, List<PolyMesh>> meshMap = new HashMap<>();
    private boolean hasSmoothMeshes;
    private final Set<String> translucentBones = new HashSet<>();
    private final boolean hasTranslucent;
    private final Set<String> meshAncestorBones = new HashSet<>();

    /** geo bone に書かれた静的 scale（例: "scale":[0,0,0] でデフォルト非表示）。 */
    private final Map<String, float[]> staticScales = new HashMap<>();

    /** Single-VBO upload readiness flag (light level is passed dynamically via vertex attribute). */
    private boolean allVboUploaded = false;
    /** poly_mesh を持ち illuminated 扱いになるボーン名セット（祖先伝播考慮済み） */
    private final Set<String> illuminatedBones = new HashSet<>();
    /** 描画から除外するサブツリーのルートボーン名（additional_magazine 対応用） */
    private String excludeSubtreeRoot = null;
    /** excludeSubtreeRoot 配下のボーン名セット（毎回計算しないようキャッシュ） */
    private final Set<String> excludedBones = new HashSet<>();
    /**
     * TacZ のスコープ処理で「TacZ 側の描画タイミングで描く」必要があるボーンのグループ。
     * 各グループは hidden フラグが true の間、通常描画パス（VBO / VertexConsumer 両方）から
     * 除外され、{@link #renderSubtreeForStencil} からのみ描画される。
     *   - ocularBones     : ocular / ocular_sight / ocular_scope（とその配下）
     *   - ocularRingBones : ocular_ring（とその配下）
     *   - divisionBones   : division / division_2 ...（とその配下）。TacZ はキューブの division を
     *                       読み込み時に非表示にし、スコープ処理の中でしか描かないため、
     *                       このグループは常に通常描画パスから除外する。
     */
    private final Set<String> ocularBones = new HashSet<>();
    private final Set<String> ocularRingBones = new HashSet<>();
    private final Set<String> divisionBones = new HashSet<>();
    /**
     * ocular 系・division 系の「ボーン本体」の名前（配下は含まない）。
     * renderSubtreeForStencil で、描画対象の配下に別の ocular / division が
     * ぶら下がっている場合にそれを描かないようにするために使う。
     */
    private final Set<String> specialRootBones = new HashSet<>();
    private boolean ocularBonesHidden = false;
    private boolean ocularRingBonesHidden = false;



    /** geo bone に "inspect_hide": true と書かれた骨名集合（検視アニメ中のみメッシュ非表示） */
    private final Set<String> inspectHideBones = new HashSet<>();
    /** geo bone に "first_person_only": true / "third_person_only": true と書かれた視点別表示骨集合 */
    private final Set<String> firstPersonOnlyBones = new HashSet<>();
    private final Set<String> thirdPersonOnlyBones = new HashSet<>();
    /**
     * geo bone に "starflow": true と書かれた骨名集合。
     * これらの骨のメッシュは通常パスに加えて「星流オーバーレイパス」
     * （additive + UV 滚动 + 無照明）でも描かれる（皮肤の星空流动表現）。
     */
    private final Set<String> starflowBones = new HashSet<>();
    /** 按皮肤临时隐藏的骨（换皮替换件；与 excludedBones 独立，互不覆盖） */
    private final Set<String> skinHiddenBones = new HashSet<>();
    /** 每骨贴图覆盖（骨名 → 贴图 id 字符串）：该骨的网格改用这张贴图渲染（如发光件用发光贴图）。 */
    private final java.util.Map<String, String> boneTextures = new java.util.LinkedHashMap<>();
    /** 每骨是否走"发光"渲染（additive + 全亮；配合 boneTextures 使用）。 */
    private final Set<String> glowBones = new HashSet<>();
    /** 每骨发光件是否以不透明全亮深度写入方式渲染（"glow": {"opaque": true}）。 */
    private final Set<String> glowOpaqueBones = new HashSet<>();
    /** 发光骨的叠加层滚动速度（UV/秒，配合 "glow": {"speed_u":..,"speed_v":..} 使用）。
     *  例：能量条从枪托流向枪口 = 沿该条 UV 的 u 反向推进，靠这里的速度由渲染侧按时间驱动。 */
    private final java.util.Map<String, float[]> glowScroll = new java.util.LinkedHashMap<>();
    /** 发光骨叠加层的强度（geo 里 "glow": {"alpha": 0.55}）；缺省 1.0。
     *  遮罩类贴图（M 图）均值本身就有 0.6 亮度，给 1.0 会过曝，所以强度按件配置。 */
    private final java.util.Map<String, Float> glowAlpha = new java.util.LinkedHashMap<>();
    /** 发光骨叠加层的颜色（geo "glow".tint：数组=所有皮肤共用 / 对象={"皮肤id":[...]}=按皮肤）；缺省白。
     *  例：原皮的发光来自 UE `Emissivemap{1,1,3}`（蓝），星空皮肤则不该再压蓝。 */
    private final java.util.Map<String, java.util.Map<String, float[]>> glowTint = new java.util.LinkedHashMap<>();
    /** 替换件骨 → 允许出现的皮肤 id 集合（geo 里 "skins": [...]；缺省=所有皮肤）。 */
    private final java.util.Map<String, java.util.Set<String>> boneSkins = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, NbtRule> boneNbtRules = new java.util.LinkedHashMap<>();

    public static final class NbtRule {
        public final String key;
        public final java.util.Set<String> values;
        public final boolean defaultWhenMissing;

        public NbtRule(String key, java.util.Set<String> values, boolean defaultWhenMissing) {
            this.key = key;
            this.values = java.util.Collections.unmodifiableSet(values);
            this.defaultWhenMissing = defaultWhenMissing;
        }

        public boolean matches(net.minecraft.world.item.ItemStack stack) {
            String v = "";
            if (stack != null && !stack.isEmpty() && stack.getTag() != null && stack.getTag().contains(key)) {
                v = com.example.taczmeshloader.util.NbtMatchUtil.readMatchString(stack.getTag(), key);
            }
            if (v == null || v.isEmpty()) {
                return defaultWhenMissing || values.contains("");
            }
            return values.contains(v);
        }
    }
    /** 逐骨贴图"按皮肤"覆盖：骨 → {皮肤 id → 贴图 id}（geo 里 "texture": {"base": "...", "xinghe": "..."}）。 */
    private final java.util.Map<String, java.util.Map<String, String>> boneTextureSkins = new java.util.LinkedHashMap<>();
    /** Bones that had NO static base texture in geo JSON, only dynamic per-skin overrides (e.g. from addons). */
    private final Set<String> skinOnlyTextureBones = new HashSet<>();
    /** Subset of {@link #skinOnlyTextureBones} currently overridden by the active skin. */
    private Set<String> activeDynamicTexBones = Collections.emptySet();
    /**
     * 検視隐藏ウィンドウ中かどうか。TaczPolyMeshGunModel.render() が毎フレーム
     * 設定する（検視進行度が [INSPECT_HIDE_T0, INSPECT_HIDE_T1] 内のとき true）。
     * true の間、inspectHideBones の骨「自身のメッシュ描画」だけをスキップする
     * （子骨・骨のトランスフォームは通常通り → 子骨は一切連坐しない）。
     */
    private volatile boolean inspectHideActive = false;

    /**
     * Unified multi-consumer bone/socket pose provider (replaces destructive single-set FX capture).
     * {@link #setFxCaptureBones} delegates under key {@code "fx_legacy"}.
     */
    private final SocketPoseProvider socketPoseProvider = new SocketPoseProvider();
    private long lastCapturePathVersion = -1L;

    public SocketPoseProvider getSocketPoseProvider() {
        return socketPoseProvider;
    }

    public void setFxCaptureBones(java.util.Collection<String> names) {
        socketPoseProvider.registerCaptureBones("fx_legacy", names);
        syncCapturePathFromProvider();
    }

    private final Deque<String> capturePathScratch = new ArrayDeque<>();

    private void syncCapturePathFromProvider() {
        long ver = socketPoseProvider.getVersion();
        if (ver == lastCapturePathVersion) return;
        lastCapturePathVersion = ver;
        fxCapturePath.clear();
        if (socketPoseProvider.hasCaptureBones()) {
            // 锚点链（锚点 + 祖先）预先算好，遍历时对这条链不剪枝
            capturePathScratch.clear();
            rebuildFxCapturePath(root, capturePathScratch);
            dbgCapturePath(socketPoseProvider.allCapturedBones());
        }
        if (poseCache != null) {
            poseCache.updateFxCapturePath(fxCapturePath, socketPoseProvider);
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger FX_DBG = new java.util.concurrent.atomic.AtomicInteger(6);
    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");
    private static final java.util.concurrent.atomic.AtomicInteger CAP_DBG = new java.util.concurrent.atomic.AtomicInteger(6);
    private static final java.util.concurrent.atomic.AtomicInteger VISIT_DBG = new java.util.concurrent.atomic.AtomicInteger(6);

    /** 诊断：锚点骨是否真在 TaCZ 模型树里、锚点链算了几个骨。 */
    private void dbgCapturePath(java.util.Collection<String> names) {
        if (!TmlDebug.ENABLED || names == null || names.isEmpty() || FX_DBG.getAndDecrement() <= 0) return;
        java.util.Set<String> tree = new java.util.HashSet<>();
        collectBoneNames(root, tree);
        String target = names.iterator().next();
        MESH_LOG.info("[FxDbg] 锚点={} 在模型树里={} 树骨数={} 锚点链骨数={} 链={}",
                target, tree.contains(target), tree.size(), fxCapturePath.size(), fxCapturePath);
    }

    public void collectBoneNames(IPolyMeshBone bone, java.util.Set<String> out) {
        String n = bone.getName();
        if (n != null && !n.isEmpty()) out.add(n);
        for (IPolyMeshBone child : bone.getChildren()) collectBoneNames(child, out);
    }

    private void collectBoneParents(IPolyMeshBone bone, @Nullable String parentName, Map<String, String> out) {
        String n = bone.getName();
        if (n != null && !n.isEmpty() && parentName != null && !parentName.isEmpty()) {
            out.putIfAbsent(n, parentName);
        }
        String nextParent = (n != null && !n.isEmpty()) ? n : parentName;
        for (IPolyMeshBone child : bone.getChildren()) {
            collectBoneParents(child, nextParent, out);
        }
    }

    /** Returns an unmodifiable, cached list of all bone names in this model (zero-GC after first call). */
    public List<String> getAllBoneNames() {
        List<String> cached = cachedBoneNames;
        if (cached == null) {
            Set<String> set = new LinkedHashSet<>();
            collectBoneNames(root, set);
            cached = Collections.unmodifiableList(new ArrayList<>(set));
            cachedBoneNames = cached;
        }
        return cached;
    }

    /** Returns an unmodifiable, cached child-to-parent bone name map for this model (zero-GC after first call). */
    public Map<String, String> getBoneParentMap() {
        Map<String, String> cached = cachedBoneParents;
        if (cached == null) {
            Map<String, String> map = new LinkedHashMap<>();
            collectBoneParents(root, null, map);
            cached = Collections.unmodifiableMap(map);
            cachedBoneParents = cached;
        }
        return cached;
    }

    @Nullable
    public Matrix4f getFxCapturedPose(String bone) {
        return socketPoseProvider.getCapturedPose(bone);
    }

    /** Copies into caller-owned scratch space for the per-frame particle anchor path. */
    public boolean copyFxCapturedPose(String bone, Matrix4f destination) {
        return socketPoseProvider.copyCapturedPose(bone, destination);
    }

    private boolean socketCaptureEnabled = true;

    public void setSocketCaptureEnabled(boolean enabled) {
        this.socketCaptureEnabled = enabled;
    }

    private void captureBonePose(IPolyMeshBone bone, PoseStack ps) {
        if (!socketCaptureEnabled) return;
        if (socketPoseProvider.isCaptureBone(bone.getName())) {
            socketPoseProvider.captureBone(bone.getName(), ps.last().pose());
            if (TmlDebug.ENABLED && CAP_DBG.getAndDecrement() > 0) {
                MESH_LOG.info("[FxDbg] 已捕获锚点骨矩阵: {}", bone.getName());
            }
        }
    }

    private static final Function<ResourceLocation, RenderType> TRANSLUCENT_CULL =
            Util.memoize(RenderType::entityTranslucentCull);
    private static final Function<ResourceLocation, RenderType> TRANSLUCENT_NO_CULL =
            Util.memoize((ResourceLocation tex) -> RenderType.entityTranslucent(tex));

    private boolean translucentNoCull = false;

    public void setTranslucentNoCull(boolean noCull) {
        this.translucentNoCull = noCull;
    }

    public boolean isTranslucentNoCull() {
        return translucentNoCull;
    }

    private final PolyMeshPoseCache poseCache;
    @Nullable private List<String> cachedBoneNames;
    @Nullable private Map<String, String> cachedBoneParents;
    private final PoseStack leafScratchStack = new PoseStack();
    private boolean flatLeafDispatch = false;
    private int flatLeafBoneId = -1;
    private final Map<String, Set<String>> skinHiddenCache = new HashMap<>();
    private final Map<String, Map<String, String>> boneTexturesCache = new HashMap<>();
    private final PolyMeshPoseCache.FxTraceCallback fxTraceCallback;

    private void handleFxTrace(int id, String boneName, String phase) {
        if (!TmlDebug.ENABLED) return;
        int bit;
        switch (phase) {
            case "进入" -> bit = 1;
            case "不可见" -> bit = 2;
            case "不可见但仅捕获" -> bit = 4;
            case "因不在网格/锚点路径被剪" -> bit = 8;
            case "因 rig 排除被剪" -> bit = 16;
            default -> bit = 32;
        }
        if ((poseCache.fxTraceBits(id) & bit) != 0) return;
        poseCache.markFxTraceBit(id, bit);
        if (FX_TRACE.add(boneName + "@" + phase)) {
            MESH_LOG.info("[FxTrace] {} 骨={}{}", phase, boneName,
                    "muzzle_pos".equals(boneName) ? "  ← 锚点本身" : "");
        }
    }

    public PolyMeshModel(IPolyMeshBone root, JsonObject rawJson) {
        this.root = root;
        this.boneIndex = new BoneNameIndex<>(root, IPolyMeshBone::getName, IPolyMeshBone::getChildren);
        parsePolyMeshes(rawJson);
        for (String name : meshMap.keySet()) {
            if (name.toLowerCase().contains("translucent")) translucentBones.add(name);
        }
        this.hasTranslucent = !translucentBones.isEmpty();
        buildMeshAncestors(this.root, new ArrayDeque<>());
        buildIlluminatedBones(this.root, false);
        this.poseCache = new PolyMeshPoseCache(
                this.root,
                this.meshMap,
                this.translucentBones,
                this.illuminatedBones,
                this.meshAncestorBones,
                this.starflowBones,
                this.inspectHideBones,
                this.boneTextures,
                this.boneTextureSkins,
                this.gunSurfacePlan
        );
        this.fxTraceCallback = this::handleFxTrace;
        if (!this.boneSkins.isEmpty()) {
            setSkinHiddenBones(collectSkinHidden(""));
        }
    }

    public PolyMeshPoseCache getPoseCache() { return poseCache; }

    public void beginPosePass() { poseCache.beginPosePass(); }

    public void invalidatePoseCache() { poseCache.invalidatePoseCache(); }

    private void ensurePoseEvaluated(PoseStack ps) {
        boolean miss = poseCache.ensureSetup(
                ps,
                socketPoseProvider,
                ocularBonesHidden,
                ocularRingBonesHidden,
                (TmlDebug.ENABLED && poseCache.hasFxPath()) ? fxTraceCallback : null
        );
        if (TmlDebug.ENABLED && miss && CAP_DBG.get() > 0 && socketPoseProvider.hasCaptureBones()) {
            for (String cap : socketPoseProvider.allCapturedBones()) {
                if (socketPoseProvider.getCapturedPose(cap) != null && CAP_DBG.getAndDecrement() > 0) {
                    MESH_LOG.info("[FxDbg] 已捕获锚点骨矩阵: {}", cap);
                }
            }
        }
    }

    private boolean hasDissolveConfig() {
        return (Object) this instanceof com.example.taczmeshloader.render.dissolve.PolyMeshDissolveAccess acc
                && acc.tml$getDissolveConfig() != null;
    }

    public boolean hasActiveDissolveThisFrame() {
        return (Object) this instanceof com.example.taczmeshloader.render.dissolve.PolyMeshDissolveAccess acc
                && acc.tml$hasActiveLayerThisFrame();
    }

    public boolean hasTranslucentMeshes() { return hasTranslucent; }

    private boolean buildMeshAncestors(IPolyMeshBone bone, Deque<String> path) {
        String name = bone.getName();
        path.addLast(name);
        boolean has = meshMap.containsKey(name);
        for (IPolyMeshBone child : bone.getChildren()) if (buildMeshAncestors(child, path)) has = true;
        if (has) meshAncestorBones.addAll(path);
        path.removeLast();
        return has;
    }

    /** illuminated フラグを祖先から子へ伝播させ、poly_mesh を持つボーンを illuminatedBones に登録する */
    private void buildIlluminatedBones(IPolyMeshBone bone, boolean parentIlluminated) {
        boolean illuminated = parentIlluminated || bone.isIlluminated();
        if (illuminated && meshMap.containsKey(bone.getName())) {
            illuminatedBones.add(bone.getName());
        }
        for (IPolyMeshBone child : bone.getChildren()) {
            buildIlluminatedBones(child, illuminated);
        }
    }

    private com.example.taczmeshloader.render.GunSurfacePlan gunSurfacePlan;
    public com.example.taczmeshloader.render.GunSurfacePlan getGunSurfacePlan(){return gunSurfacePlan;}

    private void parsePolyMeshes(JsonObject rawJson) {
        gunSurfacePlan=com.example.taczmeshloader.render.GunSurfacePlan.parse(rawJson);
        JsonArray geometries = rawJson.has("minecraft:geometry") ? rawJson.getAsJsonArray("minecraft:geometry") : null;
        if (geometries == null || geometries.isEmpty()) return;
        JsonObject geo = geometries.get(0).getAsJsonObject();
        float texW = geo.getAsJsonObject("description").get("texture_width").getAsFloat();
        float texH = geo.getAsJsonObject("description").get("texture_height").getAsFloat();
        JsonArray bones = geo.getAsJsonArray("bones");
        if (bones == null) return;
        for (JsonElement boneElem : bones) {
            JsonObject boneObj = boneElem.getAsJsonObject();
            if (!boneObj.has("name")) continue;
            String name = boneObj.get("name").getAsString();
            // "inspect_hide": true（检视动画中隐藏该骨自身的 mesh，子骨不受影响）
            if (boneObj.has("inspect_hide") && boneObj.get("inspect_hide").isJsonPrimitive()
                    && boneObj.get("inspect_hide").getAsBoolean()) {
                inspectHideBones.add(name);
            }
            if (boneObj.has("first_person_only") && boneObj.get("first_person_only").isJsonPrimitive()
                    && boneObj.get("first_person_only").getAsBoolean()) {
                firstPersonOnlyBones.add(name);
            }
            if (boneObj.has("third_person_only") && boneObj.get("third_person_only").isJsonPrimitive()
                    && boneObj.get("third_person_only").getAsBoolean()) {
                thirdPersonOnlyBones.add(name);
            }
            // "texture": "ns:path"（该骨网格改用该贴图）；
            //            也可以是 {"皮肤id": "ns:path", "default": "ns:path"}（逐皮肤换贴图，如发光件两皮不同）
            // "glow": true（该骨走 additive+全亮）
            if (boneObj.has("texture")) {
                JsonElement te = boneObj.get("texture");
                if (te.isJsonPrimitive() && te.getAsJsonPrimitive().isString()) {
                    boneTextures.put(name, te.getAsString());
                } else if (te.isJsonObject()) {
                    java.util.Map<String, String> per = new java.util.LinkedHashMap<>();
                    for (java.util.Map.Entry<String, JsonElement> en : te.getAsJsonObject().entrySet()) {
                        if (en.getValue().isJsonPrimitive()) per.put(en.getKey(), en.getValue().getAsString());
                    }
                    if (!per.isEmpty()) boneTextureSkins.put(name, per);
                }
            }
            if (boneObj.has("glow")) {
                JsonElement gl = boneObj.get("glow");
                if (gl.isJsonPrimitive() && gl.getAsBoolean()) {
                    glowBones.add(name);
                } else if (gl.isJsonObject()) {
                    glowBones.add(name);
                    JsonObject go = gl.getAsJsonObject();
                    if (go.has("opaque") && go.get("opaque").isJsonPrimitive() && go.get("opaque").getAsBoolean()) {
                        glowOpaqueBones.add(name);
                    }
                    float su = go.has("speed_u") ? go.get("speed_u").getAsFloat() : 0f;
                    float sv = go.has("speed_v") ? go.get("speed_v").getAsFloat() : 0f;
                    if (su != 0f || sv != 0f) glowScroll.put(name, new float[]{su, sv});
                    if (go.has("alpha")) glowAlpha.put(name, PolyMesh.clamp01(go.get("alpha").getAsFloat()));
                    JsonElement ti = go.get("tint");
                    if (ti != null && !ti.isJsonNull()) {
                        java.util.Map<String, float[]> per = new java.util.LinkedHashMap<>();
                        if (ti.isJsonArray()) {
                            per.put("", readRgb(ti.getAsJsonArray()));
                        } else if (ti.isJsonObject()) {
                            for (Map.Entry<String, JsonElement> en : ti.getAsJsonObject().entrySet()) {
                                if (en.getValue().isJsonArray()) per.put(en.getKey(), readRgb(en.getValue().getAsJsonArray()));
                            }
                        }
                        if (!per.isEmpty()) glowTint.put(name, per);
                    }
                }
            }
            // "starflow": true（该骨的网格额外参与星流叠加绘制；不影响正常绘制）
            if (boneObj.has("starflow") && boneObj.get("starflow").isJsonPrimitive()
                    && boneObj.get("starflow").getAsBoolean()) {
                starflowBones.add(name);
            }
            // "skins": ["a","b"]（替换件：只在这些皮肤下出现；缺省=所有皮肤都出现）
            if (boneObj.has("skins")) {
                java.util.Set<String> allow = new java.util.LinkedHashSet<>();
                JsonElement sk = boneObj.get("skins");
                if (sk.isJsonArray()) {
                    for (JsonElement e : sk.getAsJsonArray()) if (e.isJsonPrimitive()) allow.add(e.getAsString());
                } else if (sk.isJsonPrimitive() && sk.getAsJsonPrimitive().isString()) {
                    allow.add(sk.getAsString());
                }
                if (!allow.isEmpty()) boneSkins.put(name, allow);
            }
            // "nbt_match": {"key":"...", "values":[...], "default_when_missing":false}
            if (boneObj.has("nbt_match") && boneObj.get("nbt_match").isJsonObject()) {
                JsonObject nm = boneObj.getAsJsonObject("nbt_match");
                String key = nm.has("key") && nm.get("key").isJsonPrimitive() ? nm.get("key").getAsString() : "";
                if (!key.isEmpty()) {
                    java.util.Set<String> vals = new java.util.LinkedHashSet<>();
                    if (nm.has("values") && nm.get("values").isJsonArray()) {
                        for (JsonElement e : nm.getAsJsonArray("values")) {
                            if (e.isJsonPrimitive()) vals.add(e.getAsString());
                        }
                    } else if (nm.has("value") && nm.get("value").isJsonPrimitive()) {
                        vals.add(nm.get("value").getAsString());
                    }
                    boolean dflt = nm.has("default_when_missing") && nm.get("default_when_missing").isJsonPrimitive()
                            && nm.get("default_when_missing").getAsBoolean();
                    boneNbtRules.put(name, new NbtRule(key, vals, dflt));
                }
            }
            if (boneObj.has("scale")) {
                JsonArray sc = boneObj.getAsJsonArray("scale");
                if (sc.size() >= 3) {
                    staticScales.put(name, new float[]{
                            sc.get(0).getAsFloat(), sc.get(1).getAsFloat(), sc.get(2).getAsFloat()});
                }
            }
            if (!boneObj.has("poly_mesh")) continue;
            float pX=0, pY=0, pZ=0;
            if (boneObj.has("pivot")) {
                JsonArray p = boneObj.getAsJsonArray("pivot");
                pX=p.get(0).getAsFloat(); pY=p.get(1).getAsFloat(); pZ=p.get(2).getAsFloat();
            }
            JsonObject meshJson = boneObj.getAsJsonObject("poly_mesh");
            PolyMesh mesh = meshJson.has("skin")
                    ? new WeightedPolyMesh(meshJson, texW, texH, new float[]{pX,pY,pZ}, root, name)
                    : new PolyMesh(meshJson, texW, texH, new float[]{pX,pY,pZ});
            if (mesh.getVertexCount() > 0) {
                meshMap.computeIfAbsent(name, k -> new ArrayList<>()).add(mesh);
                hasSmoothMeshes |= mesh.hasSmoothNormals();
            }
            if (meshJson.has("weighted_batches")) {
                if (meshJson.has("skin")) throw new IllegalArgumentException("Nested weighted batches");
                JsonArray weighted = meshJson.getAsJsonArray("weighted_batches");
                if (weighted.size() > 16) throw new IllegalArgumentException("Weighted batch budget");
                for (JsonElement entry : weighted) {
                    JsonObject batch = entry.getAsJsonObject();
                    if (!batch.has("skin") || batch.has("weighted_batches")) throw new IllegalArgumentException("Invalid weighted batch");
                    PolyMesh skinned = new WeightedPolyMesh(batch, texW, texH, new float[]{pX,pY,pZ}, root, name);
                    if (skinned.getVertexCount() > 0) {
                        meshMap.computeIfAbsent(name, k -> new ArrayList<>()).add(skinned);
                        hasSmoothMeshes |= skinned.hasSmoothNormals();
                    }
                }
            }
        }
    }

    public Map<String, float[]> getStaticScales() {
        return staticScales;
    }

    public boolean hasSmoothMeshes() { return hasSmoothMeshes; }

    public boolean hasAnyPolyMeshes() { return !meshMap.isEmpty(); }

    /**
     * 検視隐藏ウィンドウの ON/OFF を設定する（TaczPolyMeshGunModel.render() から毎フレーム呼ぶ）。
     * ON の間、geo で "inspect_hide": true の骨の「自身のメッシュ描画」だけをスキップする。
     * 骨のトランスフォーム適用・子骨の走査は通常通りため、子骨は一切影響を受けない。
     */
    public void setInspectHideActive(boolean active) { this.inspectHideActive = active; }

    public boolean isInspectHideActive() { return inspectHideActive; }

    /** この骨のメッシュを今フレーム隠すべきか（検視隐藏ウィンドウ中かつ inspect_hide 骨） */
    private boolean isInspectHidden(String boneName) {
        return inspectHideActive && inspectHideBones.contains(boneName);
    }

    // =========================================================================
    // 描画エントリポイント (overlay を受け取るよう修正)
    // =========================================================================

    /**
     * per-model の即時描画フラグ。Oculus のシェーダーパックが有効になった直後や
     * モデル生成直後の暖機期間に {@link com.example.taczmeshloader.render.ShaderStateTracker}
     * が true にする。true の間は VBO 高速パスを避けて VertexConsumer（標準バッチ）
     * で描画する（パス・パック状態に依存せず常に描画される）。暖機が終わると false に
     * 戻り、次フレームから再生成された VBO で高速描画する。
     */
    public volatile boolean forceImmediate = false;

    /**
     * ライト値を量子化して VBO のバケット数を減らす。
     * 天空/ブロック光とも下位2bitを落とす（誤差≦3 段、視覚的にほぼ無影響）。
     * これにより移動時の細かい光変化で毎回フル再アップロードが走るのを防ぐ。
     */
    private static int quantizeLight(int packed) {
        int sky = (packed >> 20) & 0xFF;
        int block = (packed >> 4) & 0xFF;
        return ((sky & 0xFC) << 20) | ((block & 0xFC) << 4);
    }

    // ---- 光照上限 / 软压缩（-1 = 不限制）----
    // 由 geo extras 的 "light_limit" 注入。压住天空光上限可避免枪在阳光直射下过曝
    // （枪用独立纹理渲染，光影包的 PBR 系统只认图集 sprite ⇒ 拿不到我们的 _s/_n）。
    // keep = 超过上限那一截的**保留比例**：0 = 硬截断（默认，原行为）；0.4 = 只保留 40%
    // ⇒ 直射太阳（15）被压到约 12，而上限以下的环境光完全不动（背光不会变黑）。
    private int lightSkyCap = -1;
    private int lightBlockCap = -1;
    private float lightSkyKeep = 0f;
    private float lightBlockKeep = 0f;

    public void setLightLimits(int skyCap, int blockCap) {
        setLightLimits(skyCap, blockCap, 0f, 0f);
    }

    public void setLightLimits(int skyCap, int blockCap, float skyKeep, float blockKeep) {
        this.lightSkyCap = skyCap;
        this.lightBlockCap = blockCap;
        this.lightSkyKeep = skyKeep;
        this.lightBlockKeep = blockKeep;
    }

    /** 只压"超过上限的那一截"：v <= cap 原样返回；否则 cap + (v-cap)×keep */
    private static int softenLight(int v, int cap, float keep) {
        if (cap < 0 || v <= cap) return v;
        int out = Math.round(cap + (v - cap) * keep);
        return Math.max(0, Math.min(15, out));
    }

    /** 应用光照上限/软压缩（打包的 lightmap：block 在 bit4-7，sky 在 bit20-23） */
    private int applyLightLimit(int packed) {
        if (lightSkyCap < 0 && lightBlockCap < 0) return packed;
        int block = (packed >> 4) & 0xF;
        int sky = (packed >> 20) & 0xF;
        sky = softenLight(sky, lightSkyCap, lightSkyKeep);
        block = softenLight(block, lightBlockCap, lightBlockKeep);
        return (packed & ~0x00F000F0) | (block << 4) | (sky << 20);
    }

    public void renderWithTranslucentSplit(PoseStack ps, MultiBufferSource buf,
                                           ResourceLocation tex, int light, int overlay, boolean useVBO) {
        renderCutoutOnly(ps, buf, tex, light, overlay, useVBO);
        if (hasTranslucent) renderTranslucentOnly(ps, buf, tex, light, overlay, useVBO);
    }

    private boolean lastCutoutDirectVbo;
    /** Actual last opaque route, including initial-upload Consumer fallback. */
    public boolean wasCutoutDirectVbo() { return lastCutoutDirectVbo; }

    public void renderCutoutOnly(PoseStack ps, MultiBufferSource buf,
                                 ResourceLocation tex, int light, int overlay, boolean useVBO) {
        syncCapturePathFromProvider();
        if (socketCaptureEnabled) {
            socketPoseProvider.beginFrame();
        }
        poseCache.beginPosePass();
        lastCutoutDirectVbo = false;
        light = applyLightLimit(light);
        // Vanilla entity lighting consumes Normal directly; only the shader-pack path
        // supplies the inverse-transpose normal matrix for a bone-local VBO.
        boolean useVboPath = useVBO && !forceImmediate
                && (!hasSmoothMeshes || com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack());
        if (useVboPath) {
            if (!allVboReady(light)) {
                ensureAllUploaded(light);
            }
            if (allVboReady(light)) {
                lastCutoutDirectVbo = true;
                renderVBO(ps, tex, light, false);
            } else {
                renderBaseConsumer(ps, buf, tex, light, overlay, false);
            }
        } else {
            renderBaseConsumer(ps, buf, tex, light, overlay, false);
        }
    }

    public void renderTranslucentOnly(PoseStack ps, MultiBufferSource buf,
                                      ResourceLocation tex, int light, int overlay, boolean useVBO) {
        if (!hasTranslucent) return;
        syncCapturePathFromProvider();
        light = applyLightLimit(light);
        boolean useVboPath = useVBO && !forceImmediate
                && (!hasSmoothMeshes || com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack());
        if (useVboPath) {
            if (!allVboReady(light)) {
                ensureAllUploaded(light);
            }
            if (allVboReady(light)) {
                renderVBO(ps, tex, light, true);
            } else {
                renderBaseConsumer(ps, buf, tex, light, overlay, true);
            }
        } else {
            renderBaseConsumer(ps, buf, tex, light, overlay, true);
        }
    }

    // =========================================================================
    // VBO 管理
    // =========================================================================

    /**
     * 現在のボーンツリーを辿り、実際に描画され得る（isVisible()==true かつ
     * meshAncestorBones/excludedBones の条件を満たす）poly_mesh ボーン名を
     * 収集する。renderBonesVBO() の枝刈り条件と完全に一致させること。
     *
     * 【最適化の狙い】装着していない弾倉バリエーションなど、モデルによっては
     * 「同時に描画されることのない」代替パーツが多数のボーンに分割されている
     * ことがある。これらは isVisible()==false のため実際には描画されないが、
     * 元のコードは allVboReady() / ensureAllUploaded() で meshMap の
     * 全ボーンを無条件にチェック・アップロードしていたため、ライトレベルが
     * 変わるたびに「現在表示されていないボーン」まで含めて毎回フルアップロード
     * が走っていた。ボーン数が多い（＝装着バリエーションが豊富な）モデルほど
     * この無駄なコストが大きくなる。本来描画されるボーンだけに限定することで、
     * 見た目やボーンの独立した表示切り替えには一切影響を与えずに、この無駄を
     * 削減する。
     */
    /**
     * 現在のライト値について、meshMap の全ボーンが VBO アップロード済みかどうか。
     *
     * 【設計変更の経緯】以前はボーンツリーを毎フレーム走査して「今表示中の
     * ボーンだけ」を対象にチェックしていたが、これには2つの問題があった:
     *   1. ツリー走査自体のコスト（HashSet 割り当てを含む）が毎フレーム発生する
     *   2. リロード等でボーンの表示/非表示が頻繁に切り替わるアニメーション中や、
     *      移動によってライト値が細かく変動する状況で、"表示中ボーンの一部が
     *      未アップロード" と判定される頻度が上がり、その都度アップロード
     *      処理（ensureAllUploaded）が走ってしまう
     *
     * 今回は「あるライト値について、一度でも ensureAllUploaded() が完走した
     * ことがあるか」を {@link #fullyUploadedLights} で記録するだけにした。
     * ensureAllUploaded() は常に meshMap の全ボーン（表示/非表示問わず）を
     * 対象にするため、一度完走すれば、以後そのライト値については
     * どのボーンが表示されようと（表示が切り替わろうと）再チェックが不要に
     * なる。これにより allVboReady() はボーンツリーを一切走査しない、
     * 単純な O(1) の集合参照だけで済むようになった。
     */
    private boolean allVboReady(int light) {
        if (meshMap.isEmpty()) return false;
        return allVboUploaded;
    }

    public boolean isAllVboUploaded() {
        return meshMap.isEmpty() || allVboUploaded;
    }

    /**
     * Incrementally builds and uploads PolyMesh VBOs within {@code deadlineNs}.
     *
     * @return next bone index cursor if time budget expired, or {@code -1} when all VBOs are ready.
     */
    public int preuploadVboStep(int startIndex, long deadlineNs) {
        if (meshMap.isEmpty() || allVboUploaded) return -1;
        int[] ids = poseCache.meshBoneIds();
        for (int i = Math.max(0, startIndex); i < ids.length; i++) {
            PolyMesh[] meshes = poseCache.meshes(ids[i]);
            if (meshes != null) {
                for (int m = 0; m < meshes.length; m++) {
                    meshes[m].ensureUploaded(0);
                }
            }
            if (i + 1 < ids.length && System.nanoTime() >= deadlineNs) {
                return i + 1;
            }
        }
        allVboUploaded = true;
        return -1;
    }

    private void ensureAllUploaded(int light) {
        int[] ids = poseCache.meshBoneIds();
        for (int i = 0; i < ids.length; i++) {
            PolyMesh[] meshes = poseCache.meshes(ids[i]);
            if (meshes == null) continue;
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].ensureUploaded(0);
            }
        }
        allVboUploaded = true;
    }

    /**
     * Releases all cached PolyMesh VBOs (called on Oculus shader-pack state transitions).
     */
    public void invalidateVboCache() {
        int[] ids = poseCache.meshBoneIds();
        for (int i = 0; i < ids.length; i++) {
            PolyMesh[] meshes = poseCache.meshes(ids[i]);
            if (meshes == null) continue;
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].invalidateVboCache();
            }
        }
        allVboUploaded = false;
    }

    // =========================================================================
    // VBO 描画パス
    // =========================================================================

    private static boolean isBoneScaleZero(IPolyMeshBone bone) {
        return Math.abs(bone.getScaleX()) <= 1e-4f
                || Math.abs(bone.getScaleY()) <= 1e-4f
                || Math.abs(bone.getScaleZ()) <= 1e-4f;
    }

    private static float maxAxisLengthSq(Matrix4f m) {
        float c0 = m.m00() * m.m00() + m.m01() * m.m01() + m.m02() * m.m02();
        float c1 = m.m10() * m.m10() + m.m11() * m.m11() + m.m12() * m.m12();
        float c2 = m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22();
        return Math.max(c0, Math.max(c1, c2));
    }

    private static boolean isMatrixScaleZero(Matrix4f m, float preScaleSq) {
        float threshold = (Float.isFinite(preScaleSq) && preScaleSq > 1e-12f)
                ? preScaleSq * 1e-8f
                : 1e-8f;
        float c0 = m.m00() * m.m00() + m.m01() * m.m01() + m.m02() * m.m02();
        if (c0 <= threshold) return true;
        float c1 = m.m10() * m.m10() + m.m11() * m.m11() + m.m12() * m.m12();
        if (c1 <= threshold) return true;
        float c2 = m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22();
        return c2 <= threshold;
    }

    /** Shader/state owned by the caller; only the currently visible opaque mesh, no player arms. */
    public void renderSurfaceSubsetVbo(PoseStack ps, java.util.Set<String> bones, int light) {
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.meshBoneIds();
        boolean dissolve = hasDissolveConfig();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)) continue;
            String name = poseCache.name(id);
            if (!bones.contains(name)) continue;
            if (dissolve ? isInspectHidden(name) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes == null) continue;
            Matrix4f mat = poseCache.worldPose(id);
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].ensureUploaded(light);
                com.example.taczmeshloader.render.SurfaceOpaqueQueue.drawOrCapture(meshes[m], mat, light);
            }
        }
    }

    public void renderSurfaceSubsetConsumer(PoseStack ps, java.util.Set<String> bones, VertexConsumer vc, int light) {
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.meshBoneIds();
        boolean dissolve = hasDissolveConfig();
        PoseStack.Pose leafPose = leafScratchStack.last();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)) continue;
            String name = poseCache.name(id);
            if (!bones.contains(name)) continue;
            if (dissolve ? isInspectHidden(name) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes == null) continue;
            leafPose.pose().set(poseCache.worldPose(id));
            leafPose.normal().set(poseCache.worldNormal(id));
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].compileConsumer(leafPose, vc, light,
                        net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f);
            }
        }
    }

    public void renderTranslucentConsumer(PoseStack ps, VertexConsumer vc, int light, int overlay) {
        if (!hasTranslucent) return;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int limitedLight = applyLightLimit(light);
        int[] ids = poseCache.translucentBoneIds();
        boolean dissolve = hasDissolveConfig();
        PoseStack.Pose leafPose = leafScratchStack.last();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
            if (dissolve ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes == null) continue;
            leafPose.pose().set(poseCache.worldPose(id));
            leafPose.normal().set(poseCache.worldNormal(id));
            int actualLight = poseCache.isIlluminated(id) ? 15728880 : limitedLight;
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].compileConsumer(leafPose, vc, actualLight, overlay, 1f, 1f, 1f, 1f);
            }
        }
    }

    public void renderSubsetConsumer(PoseStack ps, VertexConsumer vc, java.util.Set<String> bones,
                                     int light, int overlay, float r, float g, float b, float a) {
        if (meshMap.isEmpty() || bones == null || bones.isEmpty()) return;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.meshBoneIds();
        boolean dissolve = hasDissolveConfig();
        PoseStack.Pose leafPose = leafScratchStack.last();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)) continue;
            String name = poseCache.name(id);
            if (!bones.contains(name)) continue;
            if (dissolve ? isInspectHidden(name) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes == null) continue;
            leafPose.pose().set(poseCache.worldPose(id));
            leafPose.normal().set(poseCache.worldNormal(id));
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].compileConsumer(leafPose, vc, light, overlay, r, g, b, a);
            }
        }
    }

    /** Renders every visible poly_mesh bone into {@code vc} (ignores per-bone texture overrides; used by charms/emissive overlays). */
    public void renderAllPolyMeshesConsumer(PoseStack ps, VertexConsumer vc, int light, int overlay,
                                            float r, float g, float b, float a) {
        if (meshMap.isEmpty()) return;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.meshBoneIds();
        PoseStack.Pose leafPose = leafScratchStack.last();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)) continue;
            if (inspectHideActive && poseCache.isInspectHide(id)) continue;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes == null) continue;
            leafPose.pose().set(poseCache.worldPose(id));
            leafPose.normal().set(poseCache.worldNormal(id));
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].compileConsumer(leafPose, vc, light, overlay, r, g, b, a);
            }
        }
    }

    public void renderSurfaceVbo(PoseStack ps) {
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.surfaceBaseBoneIds();
        boolean dissolveCfg = hasDissolveConfig();
        try (PolyMesh.BatchDrawSession batch = PolyMesh.BatchDrawSession.begin()) {
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                if (dissolveCfg ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                Matrix4f mat = poseCache.worldPose(id);
                for (int m = 0; m < meshes.length; m++) {
                    batch.draw(meshes[m], mat, 0);
                }
            }
        }
    }

    private void renderVBO(PoseStack ps, ResourceLocation tex, int light, boolean translucentPass) {
        ensurePoseEvaluated(ps);
        RenderType renderType = translucentPass
                ? (translucentNoCull ? TRANSLUCENT_NO_CULL.apply(tex) : TRANSLUCENT_CULL.apply(tex))
                : RenderType.entityCutoutNoCull(tex);

        renderType.setupRenderState();
        try {
            int[] ids = translucentPass ? poseCache.translucentBoneIds() : poseCache.cutoutBoneIds();
            boolean dissolveCfg = hasDissolveConfig();
            boolean activeDissolve = dissolveCfg && hasActiveDissolveThisFrame();
            if (!activeDissolve) {
                try (PolyMesh.BatchDrawSession batch = PolyMesh.BatchDrawSession.begin()) {
                    for (int i = 0; i < ids.length; i++) {
                        int id = ids[i];
                        if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                        if (dissolveCfg ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                        PolyMesh[] meshes = poseCache.meshes(id);
                        if (meshes == null) continue;
                        Matrix4f mat = poseCache.worldPose(id);
                        int actualLight = poseCache.isIlluminated(id) ? 15728880 : light;
                        for (int m = 0; m < meshes.length; m++) {
                            batch.draw(meshes[m], mat, actualLight);
                        }
                    }
                }
            } else {
                PoseStack.Pose leafPose = leafScratchStack.last();
                this.flatLeafDispatch = true;
                try {
                    for (int i = 0; i < ids.length; i++) {
                        int id = ids[i];
                        if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                        if (isInspectHidden(poseCache.name(id))) continue;
                        PolyMesh[] meshes = poseCache.meshes(id);
                        if (meshes == null) continue;
                        leafPose.pose().set(poseCache.worldPose(id));
                        leafPose.normal().set(poseCache.worldNormal(id));
                        this.flatLeafBoneId = id;
                        renderBonesVBO(poseCache.bone(id), leafScratchStack, light, translucentPass);
                    }
                } finally {
                    this.flatLeafDispatch = false;
                    this.flatLeafBoneId = -1;
                }
            }
        } finally {
            renderType.clearRenderState();
        }
    }

    /**
     * "FX 锚点 + 它的所有祖先"这条路径上的骨名。
     *
     * <p>骨遍历遇到"整棵子树都没有网格"的骨会整枝剪掉；而枪口这种锚点骨（如 muzzle_pos）
     * 自己没网格、祖先（positioning3 / gun_barrel）也没网格 ⇒ 遍历根本走不到它，
     * 骨矩阵永远捕获不到 ⇒ 特效一个粒子都不撒。所以这里预先把锚点链上的骨都记下来，
     * 遍历时对这条链网开一面（只在锚点骨本身存矩阵，链上其它骨照常不画）。</p>
     */
    private final Set<String> fxCapturePath = new HashSet<>();

    /** 该骨是否在"锚点链"上（本身是锚点，或是锚点的祖先）。 */
    private boolean isFxCaptureTarget(String bone) {
        return !fxCapturePath.isEmpty() && fxCapturePath.contains(bone);
    }

    /** 锚点集合变化时，重算一次"锚点 + 祖先"链（O(骨数)，每帧一次可忽略）。 */
    private boolean rebuildFxCapturePath(IPolyMeshBone bone, java.util.Deque<String> path) {
        path.addLast(bone.getName());
        boolean hit = socketPoseProvider.isCaptureBone(bone.getName());
        for (IPolyMeshBone child : bone.getChildren()) {
            if (rebuildFxCapturePath(child, path)) hit = true;
        }
        if (hit) fxCapturePath.addAll(path);
        path.removeLast();
        return hit;
    }

    private static final java.util.Set<String> FX_TRACE = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** FX 锚点链上的骨：把"进没进、为什么被剪"各打一次日志（定位特效拿不到骨矩阵）。 */
    /**
     * "仅捕获"遍历：不画任何东西，只把锚点链上的骨矩阵捕捉下来。
     *
     * <p>枪口骨（muzzle_pos）这类锚点在 TaCZ 模型里被标成不可见（只为定位用），
     * 正常遍历会在"不可见"处整枝剪掉 ⇒ 骨矩阵永远拿不到 ⇒ 开火特效一个粒子都不撒。
     * 所以不可见但处在锚点链上时，走这条只捕获不绘制的分支。</p>
     */
    private void captureOnlyRec(IPolyMeshBone bone, PoseStack ps) {
        if (isBoneScaleZero(bone)) return;
        ps.pushPose();
        try {
            float preScaleSq = maxAxisLengthSq(ps.last().pose());
            bone.applyTransform(ps);
            if (isMatrixScaleZero(ps.last().pose(), preScaleSq)) return;
            captureBonePose(bone, ps);
            for (IPolyMeshBone child : bone.getChildren()) {
                if (isFxCaptureTarget(child.getName())) {
                    captureOnlyRec(child, ps);
                }
            }
        } finally {
            ps.popPose();
        }
    }

    private boolean handleInvisibleCaptureTarget(IPolyMeshBone bone, PoseStack ps) {
        if (fxCapturePath.isEmpty() || !fxCapturePath.contains(bone.getName())) return false;
        fxTrace(bone.getName(), "不可见但仅捕获");
        captureOnlyRec(bone, ps);
        return true;
    }

    private void fxTrace(String bone, String phase) {
        if (!TmlDebug.ENABLED || fxCapturePath.isEmpty() || !fxCapturePath.contains(bone)) return;
        if (FX_TRACE.add(bone + "@" + phase)) {
            MESH_LOG.info("[FxTrace] {} 骨={}{}", phase, bone,
                    "muzzle_pos".equals(bone) ? "  ← 锚点本身" : "");
        }
    }

    private void renderBonesVBO(IPolyMeshBone bone, PoseStack ps, int light, boolean translucentPass) {
        if (flatLeafDispatch) {
            int id = flatLeafBoneId;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes != null) {
                int actualLight = poseCache.isIlluminated(id) ? 15728880 : light;
                Matrix4f mat = ps.last().pose();
                for (int m = 0; m < meshes.length; m++) {
                    meshes[m].drawVBO(mat, actualLight);
                }
            }
            return;
        }
        fxTrace(bone.getName(), bone.isVisible() ? "进入" : "不可见");
        if (!bone.isVisible()) {
            handleInvisibleCaptureTarget(bone, ps);   // 不可见但可能是 FX 锚点（枪口）：只捕获不绘制
            return;
        }
        if (isBoneScaleZero(bone)) return;
        // 无网格的骨一般整棵子树跳过；但 FX 锚点（如枪口 muzzle_pos，只有 pivot 没有网格）
        // 必须继续遍历到捕获那一步，否则开火特效拿不到枪口矩阵（表现为"特效完全不出现"）。
        if (!meshAncestorBones.contains(bone.getName()) && !isFxCaptureTarget(bone.getName())) {
            fxTrace(bone.getName(), "因不在网格/锚点路径被剪");
            return;
        }
        if (isScopePassHidden(bone.getName())) return;
        if (isRigExcluded(bone.getName())) {
            fxTrace(bone.getName(), "因 rig 排除被剪");
            return;
        }
        boolean skinHidden = isSkinHidden(bone.getName());     // 皮肤隐藏：只跳自己网格，子骨照画
        if (TmlDebug.ENABLED && VISIT_DBG.getAndDecrement() > 0 && socketPoseProvider.isCaptureBone(bone.getName())) {
            MESH_LOG.info("[FxDbg] 遍历(VBO)到达锚点骨: {}", bone.getName());
        }
        ps.pushPose();
        try {
            float preScaleSq = maxAxisLengthSq(ps.last().pose());
            bone.applyTransform(ps);
            if (isMatrixScaleZero(ps.last().pose(), preScaleSq)) return;
            captureBonePose(bone, ps);

            boolean isTranslucent = translucentBones.contains(bone.getName());
            // 検視/皮肤隐藏中の骨は「この骨自身のメッシュ」だけ描画スキップ（子骨は通常描画）
            if (!skinHidden && !isInspectHidden(bone.getName()) && isTranslucent == translucentPass
                    && !hasTextureOverride(bone.getName())) {
                List<PolyMesh> meshes = meshMap.get(bone.getName());
                if (meshes != null) {
                    int actualLight = (bone.isIlluminated() || illuminatedBones.contains(bone.getName())) ? 15728880 : light;
                    for (PolyMesh mesh : meshes) {
                        mesh.drawVBO(ps.last().pose(), actualLight);
                    }
                }
            }

            for (IPolyMeshBone child : bone.getChildren()) {
                renderBonesVBO(child, ps, light, translucentPass);
            }
        } finally {
            ps.popPose();
        }
    }

    // =========================================================================
    // VertexConsumer フォールバックパス
    // =========================================================================

    private void renderBaseConsumer(PoseStack ps, MultiBufferSource buffers, ResourceLocation texture,
                                    int light, int overlay, boolean translucentPass) {
        ensurePoseEvaluated(ps);
        int[] ids = translucentPass ? poseCache.translucentBoneIds() : poseCache.cutoutBoneIds();
        boolean dissolveCfg = hasDissolveConfig();
        boolean activeDissolve = dissolveCfg && hasActiveDissolveThisFrame();
        PoseStack.Pose leafPose = leafScratchStack.last();

        if (!hasSmoothMeshes) {
            VertexConsumer consumer = buffers.getBuffer(translucentPass
                    ? (translucentNoCull ? TRANSLUCENT_NO_CULL.apply(texture) : TRANSLUCENT_CULL.apply(texture))
                    : RenderType.entityCutoutNoCull(texture));
            if (!activeDissolve) {
                for (int i = 0; i < ids.length; i++) {
                    int id = ids[i];
                    if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                    if (dissolveCfg ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                    PolyMesh[] meshes = poseCache.meshes(id);
                    if (meshes == null) continue;
                    leafPose.pose().set(poseCache.worldPose(id));
                    leafPose.normal().set(poseCache.worldNormal(id));
                    int actualLight = poseCache.isIlluminated(id) ? 15728880 : light;
                    for (int m = 0; m < meshes.length; m++) {
                        meshes[m].compileConsumer(leafPose, consumer, actualLight, overlay, 1f, 1f, 1f, 1f);
                    }
                }
            } else {
                this.flatLeafDispatch = true;
                try {
                    for (int i = 0; i < ids.length; i++) {
                        int id = ids[i];
                        if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                        if (isInspectHidden(poseCache.name(id))) continue;
                        PolyMesh[] meshes = poseCache.meshes(id);
                        if (meshes == null) continue;
                        leafPose.pose().set(poseCache.worldPose(id));
                        leafPose.normal().set(poseCache.worldNormal(id));
                        this.flatLeafBoneId = id;
                        renderBonesConsumer(poseCache.bone(id), leafScratchStack, consumer, light, overlay,
                                1f, 1f, 1f, 1f, translucentPass);
                    }
                } finally {
                    this.flatLeafDispatch = false;
                    this.flatLeafBoneId = -1;
                }
            }
            return;
        }

        if (!activeDissolve) {
            RenderType triType = translucentPass
                    ? (translucentNoCull ? SmoothMeshRenderTypes.translucentNoCull(texture) : SmoothMeshRenderTypes.translucent(texture))
                    : SmoothMeshRenderTypes.cutout(texture);
            RenderType quadType = translucentPass
                    ? (translucentNoCull ? TRANSLUCENT_NO_CULL.apply(texture) : TRANSLUCENT_CULL.apply(texture))
                    : RenderType.entityCutoutNoCull(texture);
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                if (dissolveCfg ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                leafPose.pose().set(poseCache.worldPose(id));
                leafPose.normal().set(poseCache.worldNormal(id));
                int actualLight = poseCache.isIlluminated(id) ? 15728880 : light;
                for (int m = 0; m < meshes.length; m++) {
                    PolyMesh mesh = meshes[m];
                    if (mesh.hasSmoothNormals()) {
                        VertexConsumer triangles = buffers.getBuffer(triType);
                        mesh.compileTrianglesConsumer(leafPose, triangles, actualLight, overlay, 1f, 1f, 1f, 1f);
                    } else {
                        VertexConsumer quads = buffers.getBuffer(quadType);
                        mesh.compileConsumer(leafPose, quads, actualLight, overlay, 1f, 1f, 1f, 1f);
                    }
                }
            }
        } else {
            this.flatLeafDispatch = true;
            try {
                for (int i = 0; i < ids.length; i++) {
                    int id = ids[i];
                    if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                    if (isInspectHidden(poseCache.name(id))) continue;
                    PolyMesh[] meshes = poseCache.meshes(id);
                    if (meshes == null) continue;
                    leafPose.pose().set(poseCache.worldPose(id));
                    leafPose.normal().set(poseCache.worldNormal(id));
                    this.flatLeafBoneId = id;
                    renderBonesConsumer(poseCache.bone(id), leafScratchStack, null, light, overlay,
                            1f, 1f, 1f, 1f, translucentPass, buffers, texture);
                }
            } finally {
                this.flatLeafDispatch = false;
                this.flatLeafBoneId = -1;
            }
        }
    }

    private void renderBonesConsumer(IPolyMeshBone bone, PoseStack ps, VertexConsumer buf,
                                     int light, int overlay, float r, float g, float b, float a,
                                     boolean translucentPass) {
        renderBonesConsumer(bone, ps, buf, light, overlay, r, g, b, a, translucentPass, null, null);
    }

    private void renderBonesConsumer(IPolyMeshBone bone, PoseStack ps, @Nullable VertexConsumer buf,
                                     int light, int overlay, float r, float g, float b, float a,
                                     boolean translucentPass, @Nullable MultiBufferSource routedBuffers,
                                     @Nullable ResourceLocation routedTexture) {
        if (flatLeafDispatch) {
            int id = flatLeafBoneId;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes != null) {
                int actualLight = poseCache.isIlluminated(id) ? 15728880 : light;
                PoseStack.Pose p = ps.last();
                for (int m = 0; m < meshes.length; m++) {
                    PolyMesh mesh = meshes[m];
                    if (routedBuffers != null) {
                        if (mesh.hasSmoothNormals()) {
                            VertexConsumer triangles = routedBuffers.getBuffer(translucentPass
                                    ? (translucentNoCull ? SmoothMeshRenderTypes.translucentNoCull(routedTexture) : SmoothMeshRenderTypes.translucent(routedTexture))
                                    : SmoothMeshRenderTypes.cutout(routedTexture));
                            mesh.compileTrianglesConsumer(p, triangles, actualLight, overlay, r, g, b, a);
                        } else {
                            VertexConsumer quads = routedBuffers.getBuffer(translucentPass
                                    ? (translucentNoCull ? TRANSLUCENT_NO_CULL.apply(routedTexture) : TRANSLUCENT_CULL.apply(routedTexture))
                                    : RenderType.entityCutoutNoCull(routedTexture));
                            mesh.compileConsumer(p, quads, actualLight, overlay, r, g, b, a);
                        }
                    } else {
                        mesh.compileConsumer(p, buf, actualLight, overlay, r, g, b, a);
                    }
                }
            }
            return;
        }
        if (!bone.isVisible()) {
            handleInvisibleCaptureTarget(bone, ps);
            return;
        }
        if (isBoneScaleZero(bone)) return;
        if (!meshAncestorBones.contains(bone.getName()) && !isFxCaptureTarget(bone.getName())) return;
        if (isScopePassHidden(bone.getName())) return;
        if (isRigExcluded(bone.getName())) return;
        boolean skinHidden = isSkinHidden(bone.getName());     // 皮肤隐藏：只跳自己网格，子骨照画

        ps.pushPose();
        try {
            float preScaleSq = maxAxisLengthSq(ps.last().pose());
            bone.applyTransform(ps);
            if (isMatrixScaleZero(ps.last().pose(), preScaleSq)) return;
            captureBonePose(bone, ps);

            boolean isTranslucent = translucentBones.contains(bone.getName());
            // 検視/皮肤隐藏中の骨は「この骨自身のメッシュ」だけ描画スキップ（子骨は通常描画）
            if (!skinHidden && !isInspectHidden(bone.getName()) && isTranslucent == translucentPass
                    && !hasTextureOverride(bone.getName())) {
                List<PolyMesh> meshes = meshMap.get(bone.getName());
                if (meshes != null) {
                    int actualLight = (bone.isIlluminated() || illuminatedBones.contains(bone.getName())) ? 15728880 : light;
                    for (PolyMesh mesh : meshes) {
                        if (routedBuffers != null) {
                            // Fetch at the point of use: switching a nonfixed batch invalidates its old consumer.
                            if (mesh.hasSmoothNormals()) {
                                VertexConsumer triangles = routedBuffers.getBuffer(translucentPass
                                        ? (translucentNoCull ? SmoothMeshRenderTypes.translucentNoCull(routedTexture) : SmoothMeshRenderTypes.translucent(routedTexture))
                                        : SmoothMeshRenderTypes.cutout(routedTexture));
                                mesh.compileTrianglesConsumer(ps.last(), triangles, actualLight, overlay, r, g, b, a);
                            } else {
                                VertexConsumer quads = routedBuffers.getBuffer(translucentPass
                                        ? (translucentNoCull ? TRANSLUCENT_NO_CULL.apply(routedTexture) : TRANSLUCENT_CULL.apply(routedTexture))
                                        : RenderType.entityCutoutNoCull(routedTexture));
                                mesh.compileConsumer(ps.last(), quads, actualLight, overlay, r, g, b, a);
                            }
                        } else {
                            mesh.compileConsumer(ps.last(), buf, actualLight, overlay, r, g, b, a);
                        }
                    }
                }
            }
            for (IPolyMeshBone child : bone.getChildren()) {
                renderBonesConsumer(child, ps, buf, light, overlay, r, g, b, a, translucentPass,
                        routedBuffers, routedTexture);
            }
        } finally {
            ps.popPose();
        }
    }

    /** 按皮肤临时排除若干骨（换皮时替换件用，如换消声器）。传 null 或空集合=不排除。 */
    public void setSkinHiddenBones(java.util.Collection<String> bones) {
        if (bones == null || bones.isEmpty()) {
            if (skinHiddenBones.isEmpty()) return;
            skinHiddenBones.clear();
            poseCache.updateSkinHidden(skinHiddenBones);
            return;
        }
        if (bones instanceof Set && bones.size() == skinHiddenBones.size() && skinHiddenBones.equals(bones)) {
            return;
        }
        skinHiddenBones.clear();
        skinHiddenBones.addAll(bones);
        poseCache.updateSkinHidden(skinHiddenBones);
    }

    /** 指定ボーン配下を通常描画から除外する（additional_magazine アニメーション中に使用） */
    public void setExcludeSubtree(String rootBoneName) {
        if (rootBoneName.equals(excludeSubtreeRoot)) return;
        excludeSubtreeRoot = rootBoneName;
        excludedBones.clear();
        IPolyMeshBone bone = findBone(rootBoneName);
        if (bone != null) collectSubtreeBones(bone, excludedBones);
        poseCache.updateRigExcluded(excludedBones);
    }

    public void addExcludeSubtree(String rootBoneName) {
        IPolyMeshBone bone = findBone(rootBoneName);
        if (bone != null) {
            collectSubtreeBones(bone, excludedBones);
            excludeSubtreeRoot = null;
            poseCache.updateRigExcluded(excludedBones);
        }
    }

    public void clearExcludeSubtree() {
        excludeSubtreeRoot = null;
        if (!excludedBones.isEmpty()) {
            excludedBones.clear();
            poseCache.updateRigExcluded(excludedBones);
        }
    }

    private void collectSubtreeBones(IPolyMeshBone bone, Set<String> result) {
        result.add(bone.getName());
        for (IPolyMeshBone child : bone.getChildren()) collectSubtreeBones(child, result);
    }

    public void renderSubtree(String rootBoneName, PoseStack ps, MultiBufferSource buf,
                              ResourceLocation tex, int light, int overlay, boolean useVBO) {
        IPolyMeshBone targetBone = findBone(rootBoneName);
        if (targetBone == null) return;
        VertexConsumer vc = buf.getBuffer(RenderType.entityCutoutNoCull(tex));
        renderBonesConsumer(targetBone, ps, vc, light, overlay, 1f, 1f, 1f, 1f, false);
    }

    // =========================================================================
    // 星流オーバーレイパス（皮肤の星空流动）
    // =========================================================================

    public java.util.Map<String, String> getBoneTextures() { return getBoneTextures(null); }

    /** Collects all distinct raw per-bone texture IDs across base and all skin variants (for priority warmup). */
    public java.util.Set<String> getAllRawBoneTextureIds() {
        if (boneTextures.isEmpty() && boneTextureSkins.isEmpty()) return java.util.Collections.emptySet();
        java.util.Set<String> out = new java.util.LinkedHashSet<>(boneTextures.values());
        for (java.util.Map<String, String> perSkin : boneTextureSkins.values()) {
            out.addAll(perSkin.values());
        }
        return out;
    }

    /**
     * Registers a per-skin bone texture override (e.g. from a cross-pack skin addon).
     * If the bone had no static base texture in the geo JSON, it is tracked as skin-only so
     * base / other skins never inherit the addon's bone texture.
     */
    public void registerSkinBoneTexture(String skinId, String boneName, String textureId) {
        if (skinId == null || skinId.isBlank() || boneName == null || boneName.isBlank()
                || textureId == null || textureId.isBlank()) {
            return;
        }
        if ("base".equals(skinId)) return;
        boolean hadStatic = boneTextures.containsKey(boneName)
                || (boneTextureSkins.containsKey(boneName) && !skinOnlyTextureBones.contains(boneName));
        if (hadStatic) {
            Map<String, String> variants = boneTextureSkins.computeIfAbsent(boneName, k -> new LinkedHashMap<>());
            String baseStatic = boneTextures.get(boneName);
            if (baseStatic != null && !baseStatic.isEmpty()) {
                variants.putIfAbsent("default", baseStatic);
            }
            variants.put(skinId, textureId);
        } else {
            skinOnlyTextureBones.add(boneName);
            boneTextureSkins.computeIfAbsent(boneName, k -> new LinkedHashMap<>()).put(skinId, textureId);
        }
        boneTexturesCache.clear();
    }

    /** Registers a per-skin glow tint override for a bone (e.g. from a cross-pack skin addon). */
    public void registerSkinGlowTint(String skinId, String boneName, float[] rgb) {
        if (skinId == null || skinId.isBlank() || "base".equals(skinId)
                || boneName == null || boneName.isBlank() || rgb == null || rgb.length < 3) {
            return;
        }
        glowTint.computeIfAbsent(boneName, k -> new LinkedHashMap<>())
                .put(skinId, new float[]{PolyMesh.clamp01(rgb[0]), PolyMesh.clamp01(rgb[1]), PolyMesh.clamp01(rgb[2])});
    }

    /**
     * Synchronizes both per-skin bone visibility ({@code "skins"} whitelist) and dynamic
     * skin-only bone texture override masks onto {@link #poseCache}.
     */
    public void applyActiveSkinState(@Nullable String activeSkinId) {
        setSkinHiddenBones(collectSkinHidden(activeSkinId));
        syncDynamicBoneTextureOverrides(activeSkinId);
    }

    /** Synchronizes only the dynamic skin-only bone texture mask onto {@link #poseCache}. */
    public void syncDynamicBoneTextureOverrides(@Nullable String activeSkinId) {
        if (skinOnlyTextureBones.isEmpty()) {
            if (!activeDynamicTexBones.isEmpty()) {
                activeDynamicTexBones = Collections.emptySet();
                poseCache.setDynamicTexOverrideBones(Collections.emptySet());
            }
            return;
        }
        Map<String, String> activeTex = getBoneTextures(activeSkinId);
        Set<String> dyn = null;
        for (String bone : skinOnlyTextureBones) {
            if (activeTex.containsKey(bone)) {
                if (dyn == null) dyn = new HashSet<>();
                dyn.add(bone);
            }
        }
        Set<String> resolved = (dyn == null || dyn.isEmpty()) ? Collections.emptySet() : Collections.unmodifiableSet(dyn);
        if (!resolved.equals(activeDynamicTexBones)) {
            activeDynamicTexBones = resolved;
            poseCache.setDynamicTexOverrideBones(resolved);
        }
    }

    /**
     * 当前皮肤下每骨的生效贴图（骨 → 贴图 id）。
     * 逐皮肤表里没有该皮肤时回落到 "default"，再回落到普通字符串写法。
     * 仅皮肤覆盖骨（skinOnlyTextureBones）在未命中的皮肤上不会回落泄漏到原皮。
     */
    public java.util.Map<String, String> getBoneTextures(String skinId) {
        if (boneTextureSkins.isEmpty()) return boneTextures;
        String key = skinId == null ? "" : skinId.trim();
        String cacheKey = "base".equals(key) ? "" : key;
        Map<String, String> cached = boneTexturesCache.get(cacheKey);
        if (cached != null) return cached;
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>(boneTextures);
        boolean isBase = cacheKey.isEmpty();
        for (java.util.Map.Entry<String, java.util.Map<String, String>> e : boneTextureSkins.entrySet()) {
            String boneName = e.getKey();
            Map<String, String> variants = e.getValue();
            String t = isBase ? variants.get("base") : variants.get(cacheKey);
            if (t == null || t.isEmpty()) t = variants.get("default");
            if ((t == null || t.isEmpty()) && !skinOnlyTextureBones.contains(boneName)) {
                for (String v : variants.values()) {
                    if (v != null && !v.isEmpty()) { t = v; break; }
                }
            }
            if (t != null && !t.isEmpty()) out.put(boneName, t);
        }
        Map<String, String> frozen = Collections.unmodifiableMap(out);
        boneTexturesCache.put(cacheKey, frozen);
        return frozen;
    }

    public boolean isGlowBone(String bone) { return glowBones.contains(bone); }

    public boolean isGlowOpaqueBone(String bone) { return glowOpaqueBones.contains(bone); }

    /** 该发光骨叠加层的强度（geo "glow".alpha）；未配置 = 1.0。 */
    public float getGlowAlpha(String bone) { return PolyMesh.clamp01(glowAlpha.getOrDefault(bone, 1f)); }

    /** 该发光骨在给定皮肤下的叠加层颜色；未配置 = null（渲染侧按白处理）。 */
    public float[] getGlowTint(String bone, String skinId) {
        java.util.Map<String, float[]> per = glowTint.get(bone);
        if (per == null) return null;
        if (skinId != null && per.containsKey(skinId)) return per.get(skinId);
        return per.get("");
    }

    private static float[] readRgb(JsonArray a) {
        float r = a.size() > 0 ? PolyMesh.clamp01(a.get(0).getAsFloat()) : 1f;
        float g = a.size() > 1 ? PolyMesh.clamp01(a.get(1).getAsFloat()) : r;
        float b = a.size() > 2 ? PolyMesh.clamp01(a.get(2).getAsFloat()) : r;
        return new float[]{r, g, b};
    }

    /** 该发光骨的叠加层滚动速度 [speed_u, speed_v]（UV/秒）；未配置=null（不滚）。 */
    public float[] getGlowScroll(String bone) { return glowScroll.get(bone); }

    /** 诊断用：网格骨数。 */
    public int getDebugBoneCount() { return meshMap.size(); }

    public boolean hasBoneOverrides() { return !boneTextures.isEmpty() || !boneTextureSkins.isEmpty(); }
    public boolean hasSkinFilteredBones() { return !boneSkins.isEmpty(); }
    public boolean hasNbtFilteredBones() { return !boneNbtRules.isEmpty(); }
    public boolean hasPerspectiveFilteredBones() { return !firstPersonOnlyBones.isEmpty() || !thirdPersonOnlyBones.isEmpty(); }

    public java.util.Set<String> collectHiddenBones(String activeSkinId, net.minecraft.world.item.ItemStack stack) {
        java.util.Set<String> baseHidden = collectSkinHidden(activeSkinId);
        if (boneNbtRules.isEmpty()) return baseHidden;
        java.util.Set<String> combined = null;
        for (java.util.Map.Entry<String, NbtRule> e : boneNbtRules.entrySet()) {
            if (!e.getValue().matches(stack)) {
                if (combined == null) {
                    combined = new java.util.HashSet<>(baseHidden);
                }
                combined.add(e.getKey());
            }
        }
        return combined == null ? baseHidden : combined;
    }

    public java.util.Set<String> collectHiddenBones(String activeSkinId, net.minecraft.world.item.ItemStack stack, boolean firstPerson) {
        java.util.Set<String> base = collectHiddenBones(activeSkinId, stack);
        java.util.Set<String> extra = firstPerson ? thirdPersonOnlyBones : firstPersonOnlyBones;
        if (extra.isEmpty()) return base;
        if (base.isEmpty()) return extra;
        java.util.Set<String> combined = new java.util.HashSet<>(base);
        combined.addAll(extra);
        return combined;
    }

    /**
     * 当前皮肤下需要隐藏的骨（geo "skins" 白名单里不含该皮肤 id 的替换件）。
     * activeSkinId 为空或 "base" = 基础皮肤：只保留没写 "skins" 的骨 + 白名单里含 "" 或 "base" 的骨；
     * 仅声明其他皮肤 id（如 ["skin_a"]）的骨在基础皮肤上必须隐藏。
     */
    public java.util.Set<String> collectSkinHidden(String activeSkinId) {
        if (boneSkins.isEmpty()) return java.util.Collections.emptySet();
        String raw = activeSkinId == null ? "" : activeSkinId.trim();
        boolean isBase = raw.isEmpty() || "base".equals(raw);
        String cacheKey = isBase ? "" : raw;
        Set<String> cached = skinHiddenCache.get(cacheKey);
        if (cached != null) return cached;
        java.util.Set<String> hidden = new java.util.HashSet<>();
        for (java.util.Map.Entry<String, java.util.Set<String>> e : boneSkins.entrySet()) {
            java.util.Set<String> allowed = e.getValue();
            boolean visible = isBase
                    ? (allowed.contains("base") || allowed.contains(""))
                    : allowed.contains(raw);
            if (!visible) hidden.add(e.getKey());
        }
        Set<String> frozen = hidden.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(hidden);
        skinHiddenCache.put(cacheKey, frozen);
        return frozen;
    }

    /**
     * Batched GPU VBO pass for a pre-indexed per-bone texture group.
     * Executes {@code renderType.setupRenderState()}, a single {@code shader.apply()} across all
     * visible bones in {@code groupBoneIds}, and {@code renderType.clearRenderState()}.
     */
    public void renderBonesSubsetVbo(PoseStack ps, RenderType renderType,
                                     int[] groupBoneIds, int groupBoneCount,
                                     int light, float r, float g, float b, float a) {
        if (groupBoneIds == null || groupBoneCount <= 0) return;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        if (!allVboUploaded) {
            ensureAllUploaded(light);
        }
        boolean dissolveCfg = hasDissolveConfig();
        renderType.setupRenderState();
        try (PolyMesh.BatchDrawSession batch = PolyMesh.BatchDrawSession.begin()) {
            for (int i = 0; i < groupBoneCount; i++) {
                int id = groupBoneIds[i];
                if (id < 0 || !poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)
                        || !poseCache.hasTextureOverride(id)) {
                    continue;
                }
                if (dissolveCfg ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) {
                    continue;
                }
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                Matrix4f mat = poseCache.worldPose(id);
                for (int m = 0; m < meshes.length; m++) {
                    batch.draw(meshes[m], mat, light, r, g, b, a);
                }
            }
        } finally {
            renderType.clearRenderState();
        }
    }

    /**
     * 只绘制"在给定集合内"的骨（其自身 mesh），用指定 RenderType + 顶点色；
     * 集合为 null 表示不限制。用于按贴图分组绘制（每骨不同贴图/发光件）。
     */
    public void renderBonesSubset(PoseStack ps, MultiBufferSource buf, RenderType renderType,
                                  java.util.Set<String> bones, int light, int overlay,
                                  float r, float g, float b, float a) {
        renderBonesSubsetConsumer(ps, buf.getBuffer(renderType), bones, light, overlay, r, g, b, a);
    }

    public void renderBonesSubsetConsumer(PoseStack ps, VertexConsumer vc,
                                          java.util.Set<String> bones, int light, int overlay,
                                          float r, float g, float b, float a) {
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.texOverrideBoneIds();
        boolean dissolveCfg = hasDissolveConfig();
        boolean activeDissolve = dissolveCfg && hasActiveDissolveThisFrame();
        PoseStack.Pose leafPose = leafScratchStack.last();
        if (!activeDissolve) {
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || !poseCache.hasTextureOverride(id)) continue;
                String name = poseCache.name(id);
                if (bones != null && !bones.contains(name)) continue;
                if (dissolveCfg ? isInspectHidden(name) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                leafPose.pose().set(poseCache.worldPose(id));
                leafPose.normal().set(poseCache.worldNormal(id));
                for (int m = 0; m < meshes.length; m++) {
                    meshes[m].compileConsumer(leafPose, vc, light, overlay, r, g, b, a);
                }
            }
        } else {
            this.flatLeafDispatch = true;
            try {
                for (int i = 0; i < ids.length; i++) {
                    int id = ids[i];
                    if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || !poseCache.hasTextureOverride(id)) continue;
                    String name = poseCache.name(id);
                    if (bones != null && !bones.contains(name)) continue;
                    if (isInspectHidden(name)) continue;
                    PolyMesh[] meshes = poseCache.meshes(id);
                    if (meshes == null) continue;
                    leafPose.pose().set(poseCache.worldPose(id));
                    leafPose.normal().set(poseCache.worldNormal(id));
                    this.flatLeafBoneId = id;
                    renderSubsetRec(poseCache.bone(id), leafScratchStack, vc, bones, light, overlay, r, g, b, a);
                }
            } finally {
                this.flatLeafDispatch = false;
                this.flatLeafBoneId = -1;
            }
        }
    }

    private void renderSubsetRec(IPolyMeshBone bone, PoseStack ps, VertexConsumer buf,
                                 java.util.Set<String> bones, int light, int overlay,
                                 float r, float g, float b, float a) {
        if (flatLeafDispatch) {
            int id = flatLeafBoneId;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes != null) {
                PoseStack.Pose p = ps.last();
                for (int m = 0; m < meshes.length; m++) {
                    meshes[m].compileConsumer(p, buf, light, overlay, r, g, b, a);
                }
            }
            return;
        }
        if (!bone.isVisible() || isBoneScaleZero(bone)) return;
        if (!meshAncestorBones.contains(bone.getName())) return;
        if (isRigExcluded(bone.getName())) return;
        boolean skinHidden = isSkinHidden(bone.getName());     // 皮肤隐藏：只跳自己网格，子骨照画
        ps.pushPose();
        try {
            float preScaleSq = maxAxisLengthSq(ps.last().pose());
            bone.applyTransform(ps);
            if (isMatrixScaleZero(ps.last().pose(), preScaleSq)) return;
            captureBonePose(bone, ps);
            if (bones == null || bones.contains(bone.getName())) {
                if (!skinHidden && !isInspectHidden(bone.getName()) && hasTextureOverride(bone.getName())) {
                    List<PolyMesh> meshes = meshMap.get(bone.getName());
                    if (meshes != null) {
                        for (PolyMesh mesh : meshes) {
                            mesh.compileConsumer(ps.last(), buf, light, overlay, r, g, b, a);
                        }
                    }
                }
            }
            for (IPolyMeshBone child : bone.getChildren()) {
                renderSubsetRec(child, ps, buf, bones, light, overlay, r, g, b, a);
            }
        } finally {
            ps.popPose();
        }
    }

    /** 基础绘制时跳过"有贴图覆盖的骨"（它们由各自的 pass 单独画）。 */
    private boolean hasTextureOverride(String bone) {
        if (gunSurfacePlan != null && gunSurfacePlan.claims(bone)) return true;
        if (boneTextures.containsKey(bone)) return true;
        if (boneTextureSkins.containsKey(bone)) {
            return !skinOnlyTextureBones.contains(bone) || activeDynamicTexBones.contains(bone);
        }
        return false;
    }

    /** rig 排除：整枝剪掉（语义 = 这套 rig 里根本不画这根骨及其子树）。 */
    private boolean isRigExcluded(String bone) {
        return isScopePassHidden(bone) || (!excludedBones.isEmpty() && excludedBones.contains(bone));
    }

    /**
     * 皮肤替换件的隐藏：**只隐藏这根骨自己的网格，子骨照画**。
     *
     * <p>不能剪整枝：被隐藏的原件子树里往往还有必须留着的东西——例如 `suppressor` 子树里
     * 挂着枪自带的狙击镜（`sup_sightbase → carry/carry_lens/carry_frame`），
     * 换星河隐藏原皮消声器时若连子树一起剪，自带镜会凭空消失。</p>
     */
    private boolean isSkinHidden(String bone) {
        return !skinHiddenBones.isEmpty() && skinHiddenBones.contains(bone);
    }

    /** 该骨当前是否被隐藏（rig 排除 或 皮肤替换隐藏）。 */
    private boolean isHiddenBone(String bone) {
        return isRigExcluded(bone) || isSkinHidden(bone);
    }

    /** geo に "starflow": true の骨が 1 つでもあるか */
    public boolean hasStarflowBones() {
        return !starflowBones.isEmpty();
    }

    /**
     * "starflow": true の骨のメッシュだけを、指定 RenderType（additive + UV 滚动）で描く。
     * 他の骨は描かないがトラバースは継続する（骨のトランスフォームは通常通り適用）。
     * 通常パスの後に呼ぶ前提：深度は既に書かれているため、同位置に重ね描きで発光層になる。
     */
    public void renderStarflowOnly(PoseStack ps, MultiBufferSource buf, RenderType renderType,
                                   int light, int overlay, float r, float g, float b, float a,
                                   float uvOffU, float uvOffV) {
        if (starflowBones.isEmpty()) return;
        renderStarflowConsumer(ps, buf.getBuffer(renderType), overlay, r, g, b, a, uvOffU, uvOffV);
    }

    public void renderStarflowConsumer(PoseStack ps, VertexConsumer vc,
                                       int overlay, float r, float g, float b, float a,
                                       float uvOffU, float uvOffV) {
        if (starflowBones.isEmpty()) return;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        int[] ids = poseCache.starflowBoneIds();
        boolean dissolve = hasDissolveConfig();
        PoseStack.Pose leafPose = leafScratchStack.last();
        for (int i = 0; i < ids.length; i++) {
            int id = ids[i];
            if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
            if (dissolve ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
            PolyMesh[] meshes = poseCache.meshes(id);
            if (meshes == null) continue;
            leafPose.pose().set(poseCache.worldPose(id));
            leafPose.normal().set(poseCache.worldNormal(id));
            for (int m = 0; m < meshes.length; m++) {
                meshes[m].compileConsumer(leafPose, vc, 15728880, overlay, r, g, b, a, uvOffU, uvOffV);
            }
        }
    }

    /**
     * 星流叠加层的 **VBO 路径**（等价于 {@link #renderStarflowOnly}，只画 starflow 骨）。
     *
     * <p>过滤规则与即时模式完全一致（可见性 / 网格祖先 / rig 排除 / 皮肤隐藏 / 有自己贴图的发光件不参与），
     * 唯一区别是绘制走 VBO：使用单 VBO 并由着色器属性传入 tint 与 UV 偏移。</p>
     *
     * @return true = 已用 VBO 画完；false = 当前环境（forceImmediate 等）需调用方走即时模式兜底
     */
    public boolean renderStarflowVbo(PoseStack ps, RenderType renderType, float r, float g, float b, float a,
                                     float uvOffU, float uvOffV) {
        if (forceImmediate || starflowBones.isEmpty()) return false;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        com.example.taczmeshloader.render.MeshyRenderTypes.setStarflowOffset(uvOffU, uvOffV);
        renderType.setupRenderState();
        try (PolyMesh.BatchDrawSession batch = PolyMesh.BatchDrawSession.begin()) {
            int[] ids = poseCache.starflowBoneIds();
            boolean dissolve = hasDissolveConfig();
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id) || poseCache.hasTextureOverride(id)) continue;
                if (dissolve ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                Matrix4f mat = poseCache.worldPose(id);
                for (int m = 0; m < meshes.length; m++) {
                    batch.draw(meshes[m], mat, 15728880, r, g, b, a);
                }
            }
        } finally {
            renderType.clearRenderState();
        }
        return true;
    }

    /**
     * Batched GPU VBO pass for the model's emissive subset, preserving the active
     * RenderType shader/blend state across Oculus shader packs.
     */
    public boolean renderEmissiveSubsetVbo(PoseStack ps, RenderType renderType,
                                           java.util.Set<String> bones,
                                           float r, float g, float b, float a) {
        if (forceImmediate || bones == null || bones.isEmpty()) return false;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        if (!allVboUploaded) {
            ensureAllUploaded(15728880);
        }
        if (!allVboUploaded) return false;
        int[] ids = poseCache.meshBoneIds();
        boolean dissolve = hasDissolveConfig();
        renderType.setupRenderState();
        try (PolyMesh.BatchDrawSession batch = PolyMesh.BatchDrawSession.begin()) {
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)) continue;
                String name = poseCache.name(id);
                if (!bones.contains(name)) continue;
                if (dissolve ? isInspectHidden(name) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                Matrix4f mat = poseCache.worldPose(id);
                for (int m = 0; m < meshes.length; m++) {
                    batch.draw(meshes[m], mat, 15728880, r, g, b, a);
                }
            }
        } finally {
            renderType.clearRenderState();
        }
        return true;
    }

    /**
     * Batched GPU VBO pass for rendering all visible poly_mesh bones with an emissive
     * {@link RenderType} (used by weapon charms/dolls to avoid CPU immediate-mode submission).
     */
    public boolean renderAllPolyMeshesEmissiveVbo(PoseStack ps, RenderType renderType,
                                                 float r, float g, float b, float a) {
        if (forceImmediate || meshMap.isEmpty()) return false;
        syncCapturePathFromProvider();
        ensurePoseEvaluated(ps);
        if (!allVboUploaded) {
            ensureAllUploaded(15728880);
        }
        if (!allVboUploaded) return false;
        int[] ids = poseCache.meshBoneIds();
        boolean dissolve = hasDissolveConfig();
        renderType.setupRenderState();
        try (PolyMesh.BatchDrawSession batch = PolyMesh.BatchDrawSession.begin()) {
            for (int i = 0; i < ids.length; i++) {
                int id = ids[i];
                if (!poseCache.isVisibleForMesh(id) || poseCache.isSkinHidden(id)) continue;
                if (dissolve ? isInspectHidden(poseCache.name(id)) : (inspectHideActive && poseCache.isInspectHide(id))) continue;
                PolyMesh[] meshes = poseCache.meshes(id);
                if (meshes == null) continue;
                Matrix4f mat = poseCache.worldPose(id);
                for (int m = 0; m < meshes.length; m++) {
                    batch.draw(meshes[m], mat, 15728880, r, g, b, a);
                }
            }
        } finally {
            renderType.clearRenderState();
        }
        return true;
    }

    private void renderStarflowVboRec(IPolyMeshBone bone, PoseStack ps, float r, float g, float b, float a,
                                      float uvOffU, float uvOffV) {
        if (!bone.isVisible() || isBoneScaleZero(bone)) return;
        if (!meshAncestorBones.contains(bone.getName())) return;
        if (isRigExcluded(bone.getName())) return;
        boolean skinHidden = isSkinHidden(bone.getName());

        ps.pushPose();
        try {
            float preScaleSq = maxAxisLengthSq(ps.last().pose());
            bone.applyTransform(ps);
            if (isMatrixScaleZero(ps.last().pose(), preScaleSq)) return;

            if (!skinHidden && starflowBones.contains(bone.getName()) && !isInspectHidden(bone.getName())
                    && !hasTextureOverride(bone.getName())) {
                List<PolyMesh> meshes = meshMap.get(bone.getName());
                if (meshes != null) {
                    for (PolyMesh mesh : meshes) {
                        mesh.ensureStarflowUploaded(r, g, b, a, 15728880);
                        mesh.drawStarflowVbo(ps.last().pose());
                    }
                }
            }
            for (IPolyMeshBone child : bone.getChildren()) {
                renderStarflowVboRec(child, ps, r, g, b, a, uvOffU, uvOffV);
            }
        } finally {
            ps.popPose();
        }
    }

    private void renderStarflowBones(IPolyMeshBone bone, PoseStack ps, VertexConsumer buf,
                                     int light, int overlay, float r, float g, float b, float a,
                                     float uvOffU, float uvOffV) {
        if (!bone.isVisible() || isBoneScaleZero(bone)) return;
        if (!meshAncestorBones.contains(bone.getName())) return;
        if (isRigExcluded(bone.getName())) return;
        boolean skinHidden = isSkinHidden(bone.getName());     // 皮肤隐藏：只跳自己网格，子骨照画

        ps.pushPose();
        try {
            float preScaleSq = maxAxisLengthSq(ps.last().pose());
            bone.applyTransform(ps);
            if (isMatrixScaleZero(ps.last().pose(), preScaleSq)) return;

            // 有自己贴图的骨（发光件）**不参与星流叠加**：否则星云会把发光件盖住（用户 2026-09-13 要求）
            if (!skinHidden && starflowBones.contains(bone.getName()) && !isInspectHidden(bone.getName())
                    && !hasTextureOverride(bone.getName())) {
                List<PolyMesh> meshes = meshMap.get(bone.getName());
                if (meshes != null) {
                    for (PolyMesh mesh : meshes) {
                        mesh.compileConsumer(ps.last(), buf, 15728880, overlay, r, g, b, a, uvOffU, uvOffV);
                    }
                }
            }
            for (IPolyMeshBone child : bone.getChildren()) {
                renderStarflowBones(child, ps, buf, light, overlay, r, g, b, a, uvOffU, uvOffV);
            }
        } finally {
            ps.popPose();
        }
    }

    /**
     * additional_magazine の FunctionalRenderer から直接呼ぶ版。
     * TacZ が用意した VertexConsumer にそのまま書き込むため
     * MultiBufferSource / endBatch / turnOnLightLayer は一切不要。
     *
     * @param vertexConsumer TacZ の IFunctionalRenderer が渡す VertexConsumer
     */
    public void renderSubtreeDirect(String rootBoneName, PoseStack ps,
                                    VertexConsumer vertexConsumer, int light, int overlay) {
        IPolyMeshBone targetBone = findBone(rootBoneName);
        if (targetBone == null) return;
        renderBonesConsumer(targetBone, ps, vertexConsumer, light, overlay, 1f, 1f, 1f, 1f, false);
    }

    // =========================================================================
    // ステンシル専用ボーン（TacZ ocular 系）対応
    // =========================================================================

    /** ocular 系ボーン（とその配下）を登録する。モデル読み込み時に 1 回だけ呼ぶ想定。 */
    public void setOcularSubtrees(Collection<String> rootBoneNames) {
        collectSubtrees(rootBoneNames, ocularBones);
        specialRootBones.addAll(rootBoneNames);
        poseCache.updateScopeMasks(ocularBones, ocularRingBones, divisionBones);
    }

    /**
     * division 系ボーン（とその配下）を登録する。モデル読み込み時に 1 回だけ呼ぶ想定。
     * 登録したボーンは常に通常描画パスから除外される。
     */
    public void setDivisionSubtrees(Collection<String> rootBoneNames) {
        collectSubtrees(rootBoneNames, divisionBones);
        specialRootBones.addAll(rootBoneNames);
        poseCache.updateScopeMasks(ocularBones, ocularRingBones, divisionBones);
    }

    /** ocular_ring ボーン（とその配下）を登録する。モデル読み込み時に 1 回だけ呼ぶ想定。 */
    public void setOcularRingSubtrees(Collection<String> rootBoneNames) {
        collectSubtrees(rootBoneNames, ocularRingBones);
        poseCache.updateScopeMasks(ocularBones, ocularRingBones, divisionBones);
    }

    private void collectSubtrees(Collection<String> rootBoneNames, Set<String> result) {
        result.clear();
        for (String name : rootBoneNames) {
            IPolyMeshBone bone = findBone(name);
            if (bone != null) collectSubtreeBones(bone, result);
        }
    }

    /** true にすると、ocular 系ボーンを通常描画パスから除外する */
    public void setOcularBonesHidden(boolean hidden) {
        this.ocularBonesHidden = hidden;
    }

    /** true にすると、ocular_ring ボーンを通常描画パスから除外する */
    public void setOcularRingBonesHidden(boolean hidden) {
        this.ocularRingBonesHidden = hidden;
    }

    /**
     * TacZ の renderTempPart() から呼ばれ、指定ボーン配下のメッシュを
     * 渡された VertexConsumer に書き込む。
     *
     * <p>キューブと同じ扱いにするため、isVisible()、excludedBones、各 hidden フラグ、
     * translucent 分割はすべて無視する。GL のステンシル／カラーマスク／デプスマスク状態は
     * TacZ 側が設定済みのものをそのまま使う（ここでは一切触らない）。</p>
     *
     * <p>poseStack には対象ボーンの「親まで」の変換が適用済みである前提。
     * 対象ボーン自身の変換はここで適用する（BedrockPart.render() と同じ）。</p>
     *
     * <p>描画対象の配下に別の ocular / division ボーンがある場合、それは描かない
     * （キューブの場合も、それらは TacZ によって非表示にされているため描かれない）。</p>
     */
    public void renderSubtreeForStencil(String rootBoneName, PoseStack ps,
                                        VertexConsumer vc, int light, int overlay) {
        IPolyMeshBone bone = findBone(rootBoneName);
        if (bone == null) return;
        renderBonesForStencil(bone, ps, vc, light, overlay, true);
    }

    private void renderBonesForStencil(IPolyMeshBone bone, PoseStack ps, VertexConsumer vc,
                                       int light, int overlay, boolean isTop) {
        if (!meshAncestorBones.contains(bone.getName())) return;
        if (!isTop && specialRootBones.contains(bone.getName())) return;

        ps.pushPose();
        bone.applyTransform(ps);

        List<PolyMesh> meshes = isSkinHidden(bone.getName()) || isInspectHidden(bone.getName())
                ? null : meshMap.get(bone.getName());
        if (meshes != null) {
            int actualLight = (bone.isIlluminated() || illuminatedBones.contains(bone.getName())) ? 15728880 : light;
            for (PolyMesh mesh : meshes) mesh.compileConsumer(ps.last(), vc, actualLight, overlay, 1f, 1f, 1f, 1f);
        }
        for (IPolyMeshBone child : bone.getChildren()) {
            renderBonesForStencil(child, ps, vc, light, overlay, false);
        }

        ps.popPose();
    }


    private boolean isScopePassHidden(String name) {
        return (ocularBonesHidden && ocularBones.contains(name))
                || (ocularRingBonesHidden && ocularRingBones.contains(name))
                || divisionBones.contains(name);
    }

    public void renderBonesStencilOnly(String rootBoneName, PoseStack ps, MultiBufferSource buf,
                                       ResourceLocation tex, int light, int overlay) {
        IPolyMeshBone bone = findBone(rootBoneName);
        if (bone == null) return;
        VertexConsumer vc = buf.getBuffer(RenderType.entityCutoutNoCull(tex));
        renderBonesConsumer(bone, ps, vc, light, overlay, 0f, 0f, 0f, 0f, false);
    }

    /** ボーン名でツリーを検索する */
    private IPolyMeshBone findBone(String name) {
        return boneIndex.find(name);
    }

    public boolean hasMeshInSubtree(String boneName) {
        IPolyMeshBone bone = findBone(boneName);
        if (bone == null) return false;
        return hasMeshInSubtreeInternal(bone);
    }

    private boolean hasMeshInSubtreeInternal(IPolyMeshBone bone) {
        if (meshMap.containsKey(bone.getName())) return true;
        for (IPolyMeshBone child : bone.getChildren()) {
            if (hasMeshInSubtreeInternal(child)) return true;
        }
        return false;
    }

    public void close() {
        for (List<PolyMesh> meshes : meshMap.values()) {
            for (PolyMesh m : meshes) m.close();
        }
    }
}


