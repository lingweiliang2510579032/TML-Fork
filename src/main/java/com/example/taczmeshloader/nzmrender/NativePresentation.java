package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.example.taczmeshloader.nzmrender.material.NativeMaterials;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPInputStream;

/** Gunpack-owned meshes, native clips, material slots and placement matrices. */
public final class NativePresentation {
    public static final String[] RIGS = {"arms", "left_weapon", "right_weapon"};

    private static final int LOADER_THREADS = Math.min(6, Math.max(2, Runtime.getRuntime().availableProcessors() - 1));
    private static final AtomicInteger LOADER_TID = new AtomicInteger(1);
    private static final ThreadPoolExecutor LOADER_EXECUTOR = createLoaderExecutor();

    private static ThreadPoolExecutor createLoaderExecutor() {
        ThreadPoolExecutor exec = new ThreadPoolExecutor(
                LOADER_THREADS,
                LOADER_THREADS,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "NZM-AssetLoader-" + LOADER_TID.getAndIncrement());
                    t.setDaemon(true);
                    return t;
                }
        );
        exec.allowCoreThreadTimeOut(true);
        return exec;
    }

    public record Part(NativeSkeletalMesh mesh, List<NativeSkeletalMesh.Surface> surfaces) {}
    public record GeometrySwitch(float commitFraction, NativeModeGeometry source, NativeModeGeometry constraints) {}
    public record HandCalibration(Matrix4f left, Matrix4f right) {}
    public record ThirdPersonHands(float hostScale, String leftBone, String rightBone,
                                   Matrix4f leftReference, Matrix4f rightReference,
                                   Map<String, Map<String, HandCalibration>> calibrations) {
        public HandCalibration calibration(String skin, String mode) {
            var modes = calibrations.get(skin);
            return modes == null ? null : modes.get(mode);
        }
    }
    public record VisibleArms(NativeSkeletalMesh mesh, ResourceLocation materials, String appearance, String rig) {
        public void requireMaterials(NativeMaterials loaded) {
            for (int slot = 0; slot < mesh.materialCount(); slot++) {
                if (!loaded.slot(appearance, rig, slot).family().startsWith("character_")) {
                    throw new IllegalArgumentException("NZM visible arms require character material family");
                }
            }
        }
    }

    public static final class Action {
        public record Cursor(NativeAnimationClip clip, float seconds, float startedAtOffsetSeconds) {}
        private final Map<String, List<NativeAnimationClip>> components;
        private final float duration;

        private Action(Map<String, List<NativeAnimationClip>> components) {
            this.components = components;
            float length = 0;
            for (List<NativeAnimationClip> sequence : components.values()) {
                float total = 0;
                for (NativeAnimationClip clip : sequence) total += clip.duration();
                length = Math.max(length, total);
            }
            duration = length;
        }

        public float duration() { return duration; }

        public Map<String, NativeSkeletalMesh.BonePose> sample(String rig, float seconds, boolean loop) {
            Cursor cursor = cursor(rig, seconds, loop);
            return cursor == null ? Map.of() : cursor.clip().sample(cursor.seconds(), false);
        }

        /** Uses each rig's own sequence length; short idle components must not pause for another rig. */
        public Cursor cursor(String rig, float seconds, boolean loop) {
            List<NativeAnimationClip> sequence = components.get(rig);
            if (sequence == null || sequence.isEmpty()) return null;
            float t = Math.max(0, seconds);
            float total = 0;
            for (NativeAnimationClip clip : sequence) total += clip.duration();
            float start = 0;
            if (loop && total > 0) {
                // Divide in double so the cycle agrees with the float remainder near boundaries.
                start = (float) (Math.floor((double) t / total) * total);
                t %= total;
            }
            for (int i = 0; i < sequence.size(); i++) {
                NativeAnimationClip clip = sequence.get(i);
                if (t < clip.duration() || i == sequence.size() - 1) {
                    return new Cursor(clip, Math.min(t, clip.duration()), start);
                }
                t -= clip.duration();
                start += clip.duration();
            }
            throw new IllegalStateException("Unreachable NZM clip segment");
        }
    }

    public record Skin(Map<String, Part> parts, Map<String, Map<String, Action>> modes) {
        public Action action(String mode, String name) {
            Map<String, Action> actions = modes.get(mode);
            return actions == null ? null : actions.get(name);
        }
    }

    public final Map<String, Skin> skins = new LinkedHashMap<>();
    final NativeActionContexts actionContexts;
    final Map<String, NativeInspectionCharacters> inspectionCharacters = new HashMap<>();
    final Map<String, NativeMaterialTimeline> materialTimelines = new HashMap<>();
    public final Matrix4f firstPersonMatrix;
    public final Matrix4f thirdPersonMatrix;
    private final String firstPersonCamera;
    private final Matrix4f cameraReference;
    private final Matrix4f cameraInverse = new Matrix4f();
    public final ResourceLocation weaponMaterials;
    public final NativeCalibration calibration;
    public final String leftMuzzle, rightMuzzle;
    public final String leftSocket;
    public final String rightSocket;
    public final List<String> anchorPath;
    public final VisibleArms visibleArms;
    public final ThirdPersonHands thirdPersonHands;
    private final Map<String, NativeAnimationClip> clips = new HashMap<>();
    private final Map<String, NativeSkeletalMesh> meshes = new HashMap<>();
    private final Map<String, Map<String, NativeModeGeometry>> modeGeometry = new HashMap<>();
    private final Map<String, Map<String, GeometrySwitch>> geometrySwitches = new HashMap<>();
    private final ResourceProvider resources;

    public NativeModeGeometry geometry(String skin, String mode) {
        Map<String, NativeModeGeometry> variants = modeGeometry.get(skin);
        if (variants == null || !variants.containsKey(mode))
            throw new IllegalArgumentException("Unknown NZM geometry: " + skin + "/" + mode);
        return variants.get(mode);
    }

    public GeometrySwitch geometrySwitch(String skin, String mode) {
        return geometrySwitches.getOrDefault(skin, Map.of()).get(mode);
    }

    public java.util.Collection<NativeSkeletalMesh> weaponMeshes() {
        java.util.List<NativeSkeletalMesh> out = new ArrayList<>();
        for (var e : meshes.entrySet()) {
            if (!"arms".equals(e.getKey())) out.add(e.getValue());
        }
        return out;
    }

    public java.util.Collection<NativeSkeletalMesh> inspectionMeshes() {
        java.util.List<NativeSkeletalMesh> out = new ArrayList<>();
        for (NativeInspectionCharacters ic : inspectionCharacters.values()) {
            out.addAll(ic.characterMeshes());
        }
        return out;
    }

    public static NativePresentation load(ResourceLocation resource) throws IOException {
        return load(Minecraft.getInstance().getResourceManager(), resource);
    }

    public static NativePresentation load(ResourceProvider resources, ResourceLocation resource) throws IOException {
        try (InputStream stream = new BufferedInputStream(resources.open(resource), 65536);
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new NativePresentation(JsonParser.parseReader(reader).getAsJsonObject(), resources);
        } catch (RuntimeException ex) {
            throw new IOException("Invalid NZM presentation: " + resource, ex);
        }
    }

    private NativePresentation(JsonObject root, ResourceProvider resources) throws IOException {
        this.resources = resources;
        if (!"nzm.native.presentation.v1".equals(root.get("schema").getAsString())) {
            throw new IllegalArgumentException("Unsupported NZM presentation schema");
        }
        actionContexts = NativeActionContexts.read(root);
        NativePresentationBindings bindings = NativePresentationBindings.read(root);
        weaponMaterials = bindings.weaponMaterials();
        leftMuzzle = bindings.leftMuzzle(); rightMuzzle = bindings.rightMuzzle();
        calibration = NativeCalibration.read(root.getAsJsonObject("calibration"));
        firstPersonMatrix = matrix(root.getAsJsonArray("first_person_matrix"));
        thirdPersonMatrix = matrix(root.getAsJsonArray("third_person_matrix"));
        JsonObject camera = root.has("camera_binding") && !root.get("camera_binding").isJsonNull()
                ? root.getAsJsonObject("camera_binding") : null;
        firstPersonCamera = camera == null ? null : camera.get("bone").getAsString();
        cameraReference = camera == null ? null : matrix(camera.getAsJsonArray("reference_matrix"));
        JsonObject hands = root.has("third_person_hands") && !root.get("third_person_hands").isJsonNull()
                ? root.getAsJsonObject("third_person_hands") : null;
        if (hands == null) thirdPersonHands = null;
        else {
            float scale = hands.get("host_scale").getAsFloat();
            if (!Float.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Invalid NZM host hand scale");
            Map<String, Map<String, HandCalibration>> calibrations = new LinkedHashMap<>();
            if (hands.has("calibrations")) for (var skin : hands.getAsJsonObject("calibrations").entrySet()) {
                Map<String, HandCalibration> modes = new LinkedHashMap<>();
                for (var mode : skin.getValue().getAsJsonObject().entrySet()) {
                    JsonObject pair = mode.getValue().getAsJsonObject();
                    modes.put(mode.getKey(), new HandCalibration(matrix(pair.getAsJsonArray("left")), matrix(pair.getAsJsonArray("right"))));
                }
                calibrations.put(skin.getKey(), modes);
            }
            thirdPersonHands = new ThirdPersonHands(scale, hands.get("left_bone").getAsString(),
                    hands.get("right_bone").getAsString(), matrix(hands.getAsJsonArray("left_reference")),
                    matrix(hands.getAsJsonArray("right_reference")), calibrations);
        }
        leftSocket = root.get("left_socket").getAsString();
        rightSocket = root.get("right_socket").getAsString();
        anchorPath = new ArrayList<>();
        if (root.has("anchor_path")) for (JsonElement name : root.getAsJsonArray("anchor_path")) {
            anchorPath.add(name.getAsString());
        }
        final Object openLock = new Object();
        JsonObject meshesObj = root.getAsJsonObject("meshes");
        JsonObject skinsObj = root.getAsJsonObject("skins");
        Map<String, Set<String>> uniqueAnimFiles = new LinkedHashMap<>();
        for (var entry : skinsObj.entrySet()) {
            JsonObject skinData = entry.getValue().getAsJsonObject();
            if (!skinData.has("modes") || !skinData.get("modes").isJsonObject()) continue;
            for (var mode : skinData.getAsJsonObject("modes").entrySet()) {
                if (!mode.getValue().isJsonObject()) continue;
                for (var action : mode.getValue().getAsJsonObject().entrySet()) {
                    if (!action.getValue().isJsonObject()) continue;
                    for (var rig : action.getValue().getAsJsonObject().entrySet()) {
                        JsonElement value = rig.getValue();
                        if (value.isJsonArray()) {
                            for (JsonElement segment : value.getAsJsonArray()) {
                                collectClipRef(segment, uniqueAnimFiles);
                            }
                        } else {
                            collectClipRef(value, uniqueAnimFiles);
                        }
                    }
                }
            }
        }

        Map<String, NativeSkeletalMesh> parallelMeshes = new ConcurrentHashMap<>();
        Map<String, NativeAnimationClip> parallelClips = new ConcurrentHashMap<>();
        AtomicReference<NativeSkeletalMesh> loadedVisibleArmsMesh = new AtomicReference<>();
        List<CompletableFuture<Void>> preloadTasks = new ArrayList<>(
                meshesObj.size() + uniqueAnimFiles.size() + 1);

        for (var entry : meshesObj.entrySet()) {
            String key = entry.getKey();
            ResourceLocation loc = location(entry.getValue().getAsString());
            preloadTasks.add(CompletableFuture.runAsync(() -> {
                try {
                    byte[] bytes = readAllLocked(openLock, loc);
                    parallelMeshes.put(key, NativeSkeletalMesh.read(new ByteArrayInputStream(bytes)));
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, LOADER_EXECUTOR));
        }

        JsonObject visible = (root.has("visible_arms") && !root.get("visible_arms").isJsonNull())
                ? root.getAsJsonObject("visible_arms") : null;
        if (visible != null) {
            ResourceLocation visibleMeshLoc = location(visible.get("mesh").getAsString());
            preloadTasks.add(CompletableFuture.runAsync(() -> {
                try {
                    byte[] bytes = readAllLocked(openLock, visibleMeshLoc);
                    loadedVisibleArmsMesh.set(NativeSkeletalMesh.read(new ByteArrayInputStream(bytes)));
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, LOADER_EXECUTOR));
        }

        for (var entry : uniqueAnimFiles.entrySet()) {
            String path = entry.getKey();
            Set<String> requestedRigs = entry.getValue();
            ResourceLocation loc = location(path);
            boolean gzip = path.endsWith(".gz");
            preloadTasks.add(CompletableFuture.runAsync(() -> {
                try {
                    byte[] bytes = readAllLocked(openLock, loc);
                    Map<String, NativeAnimationClip> parsed = NativeAnimationClip.readFile(
                            new ByteArrayInputStream(bytes), gzip, requestedRigs);
                    for (var rigEntry : parsed.entrySet()) {
                        parallelClips.put(path + "#" + rigEntry.getKey(), rigEntry.getValue());
                    }
                } catch (IOException ex) {
                    throw new CompletionException(ex);
                }
            }, LOADER_EXECUTOR));
        }

        awaitAll(preloadTasks);

        for (var entry : meshesObj.entrySet()) {
            meshes.put(entry.getKey(), parallelMeshes.get(entry.getKey()));
        }
        clips.putAll(parallelClips);
        if (visible != null) {
            visibleArms = new VisibleArms(loadedVisibleArmsMesh.get(), location(visible.get("materials").getAsString()),
                    visible.get("appearance").getAsString(), visible.get("rig").getAsString());
        } else visibleArms = null;
        for (var entry : skinsObj.entrySet()) {
            JsonObject skinData = entry.getValue().getAsJsonObject();
            Map<String, Part> parts = new LinkedHashMap<>();
            for (String rig : RIGS) {
                String meshName = skinData.getAsJsonObject("meshes").get(rig).getAsString();
                NativeSkeletalMesh mesh = meshes.get(meshName);
                if (mesh == null) throw new IllegalArgumentException("Unknown NZM mesh: " + meshName);
                // The animation carrier is never drawn; only independently bound character arms are visible.
                List<NativeSkeletalMesh.Surface> surfaces = "arms".equals(rig) ? List.of()
                        : surfaces(skinData.getAsJsonObject("surfaces").getAsJsonArray(rig));
                if (!"arms".equals(rig) && surfaces.size() != mesh.materialCount()) {
                    throw new IllegalArgumentException("NZM material slot count: " + meshName);
                }
                parts.put(rig, new Part(mesh, surfaces));
            }
            NativeSkeletalMesh arms = parts.get("arms").mesh();
            if (thirdPersonHands != null && (!arms.hasBone(thirdPersonHands.leftBone())
                    || !arms.hasBone(thirdPersonHands.rightBone()))) {
                throw new IllegalArgumentException("NZM third-person hand bone is absent from carrier");
            }
            if (firstPersonCamera != null && !arms.hasBone(firstPersonCamera)) {
                throw new IllegalArgumentException("NZM camera bone is absent from carrier: " + firstPersonCamera);
            }
            if (visibleArms != null) visibleArms.mesh().requireWeightedBones(arms);
            if (!arms.hasBone(leftSocket) || !arms.hasBone(rightSocket)) {
                throw new IllegalArgumentException("NZM weapon socket is absent from arms skeleton");
            }
            Map<String, Map<String, Action>> modes = new LinkedHashMap<>();
            for (var mode : skinData.getAsJsonObject("modes").entrySet()) {
                Map<String, Action> actions = new LinkedHashMap<>();
                for (var action : mode.getValue().getAsJsonObject().entrySet()) {
                    Map<String, List<NativeAnimationClip>> components = new LinkedHashMap<>();
                    for (var rig : action.getValue().getAsJsonObject().entrySet()) {
                        List<NativeAnimationClip> sequence = new ArrayList<>();
                        JsonElement value = rig.getValue();
                        if (value.isJsonArray()) for (JsonElement segment : value.getAsJsonArray()) sequence.add(clip(segment));
                        else sequence.add(clip(value));
                        components.put(rig.getKey(), sequence);
                    }
                    actions.put(action.getKey(), new Action(components));
                }
                for (String required : List.of("idle", "reload_left", "reload_right", "reload_both")) {
                    Action action = actions.get(required);
                    if (action == null || action.components.size() != RIGS.length) {
                        throw new IllegalArgumentException("Incomplete NZM action: " + entry.getKey() + "/" + mode.getKey() + "/" + required);
                    }
                    for (String rig : RIGS) if (!action.components.containsKey(rig)) {
                        throw new IllegalArgumentException("Missing NZM action rig: " + rig);
                    }
                }
                modes.put(mode.getKey(), actions);
            }
            if (!modes.containsKey("SMG") || !modes.containsKey("SHOTGUN")) {
                throw new IllegalArgumentException("NZM presentation needs both gameplay modes");
            }
            skins.put(entry.getKey(), new Skin(parts, modes));
            if (skinData.has("inspection_characters")) {
                inspectionCharacters.put(entry.getKey(), NativeInspectionCharacters.load(resources,
                        location(skinData.get("inspection_characters").getAsString()), skins.get(entry.getKey())));
            }
            if (skinData.has("material_timeline")) {
                ResourceLocation timeline = location(skinData.get("material_timeline").getAsString());
                try {
                    materialTimelines.put(entry.getKey(), NativeMaterialTimeline.load(resources, timeline));
                } catch (IOException ex) {
                    com.mojang.logging.LogUtils.getLogger().warn("Skipping NZM material timeline {}", timeline, ex);
                }
            }
            Map<String, NativeModeGeometry> variants = new HashMap<>();
            NativeModeGeometry original = new NativeModeGeometry(parts, Map.of());
            for (String mode : modes.keySet()) variants.put(mode, original);
            if (skinData.has("mode_geometry")) {
                for (var variant : skinData.getAsJsonObject("mode_geometry").entrySet()) {
                    if (!modes.containsKey(variant.getKey()))
                        throw new IllegalArgumentException("Unknown NZM geometry mode: " + variant.getKey());
                    JsonObject data = variant.getValue().getAsJsonObject();
                    Map<String, Part> selected = new LinkedHashMap<>(parts);
                    if (data.has("meshes")) for (var replacement : data.getAsJsonObject("meshes").entrySet()) {
                        String rig = replacement.getKey();
                        if (!rig.equals("left_weapon") && !rig.equals("right_weapon"))
                            throw new IllegalArgumentException("Invalid NZM geometry rig: " + rig);
                        NativeSkeletalMesh mesh = meshes.get(replacement.getValue().getAsString());
                        if (mesh == null || mesh.materialCount() != parts.get(rig).surfaces().size())
                            throw new IllegalArgumentException("Invalid NZM geometry mesh: " + replacement.getValue());
                        mesh.requireWeightedBones(parts.get(rig).mesh());
                        selected.put(rig, new Part(mesh, parts.get(rig).surfaces()));
                    }
                    Map<String, Map<String, NativeSkeletalMesh.BonePose>> held = new HashMap<>();
                    // A short shell reuses the source SMG barrel rest; no legacy keys are retargeted.
                    if (data.has("hold_bones")) for (var rigEntry : data.getAsJsonObject("hold_bones").entrySet()) {
                        String rig = rigEntry.getKey();
                        if (!rig.equals("left_weapon") && !rig.equals("right_weapon"))
                            throw new IllegalArgumentException("Invalid NZM held rig: " + rig);
                        Map<String, NativeSkeletalMesh.BonePose> reference = modes.get("SMG").get("idle").sample(rig, 0, false);
                        Map<String, NativeSkeletalMesh.BonePose> poses = new HashMap<>();
                        for (JsonElement bone : rigEntry.getValue().getAsJsonArray()) {
                            String name = bone.getAsString();
                            if (!selected.get(rig).mesh().hasBone(name) || !reference.containsKey(name)
                                    || poses.putIfAbsent(name, reference.get(name)) != null)
                                throw new IllegalArgumentException("Invalid NZM held bone: " + rig + "/" + name);
                        }
                        held.put(rig, poses);
                    }
                    variants.put(variant.getKey(), new NativeModeGeometry(selected, held));
                }
            }
            modeGeometry.put(entry.getKey(), Map.copyOf(variants));
            Map<String, GeometrySwitch> switches = new HashMap<>();
            if (skinData.has("geometry_switch")) for (var transition : skinData.getAsJsonObject("geometry_switch").entrySet()) {
                JsonObject data = transition.getValue().getAsJsonObject();
                String target = transition.getKey(), from = data.get("from").getAsString();
                String hold = data.get("hold_mode").getAsString();
                float fraction = data.get("commit_fraction").getAsFloat();
                if (!variants.containsKey(target) || !variants.containsKey(from) || target.equals(from)
                        || !variants.containsKey(hold) || !Float.isFinite(fraction) || fraction <= 0 || fraction >= 1
                        || !modes.get(target).containsKey("switch") || modes.get(target).get("switch").duration() <= 0)
                    throw new IllegalArgumentException("Invalid NZM geometry switch: " + entry.getKey() + "/" + target);
                // Validate constraint bones against both possible meshes while loading resources.
                variants.get(target).constrainedBy(variants.get(hold));
                variants.get(from).constrainedBy(variants.get(hold));
                switches.put(target, new GeometrySwitch(fraction, variants.get(from), variants.get(hold)));
            }
            geometrySwitches.put(entry.getKey(), Map.copyOf(switches));
        }
        if (!skins.containsKey("base")) {
            throw new IllegalArgumentException("Native presentation requires its base model");
        }
        calibration.requireSkins(skins.keySet());
    }

    private byte[] readAllLocked(Object openLock, ResourceLocation path) throws IOException {
        synchronized (openLock) {
            try (InputStream stream = open(path)) {
                return stream.readAllBytes();
            }
        }
    }

    private static void awaitAll(List<CompletableFuture<Void>> tasks) throws IOException {
        try {
            CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof IOException io) throw io;
            if (cause instanceof RuntimeException rt) throw rt;
            if (cause instanceof Error err) throw err;
            throw new IOException("Parallel NZM asset load failed", cause);
        }
    }

    private static void collectClipRef(JsonElement value, Map<String, Set<String>> uniqueAnimFiles) {
        if (value == null || value.isJsonNull()) return;
        String path = value.isJsonPrimitive() ? value.getAsString() : value.getAsJsonObject().get("resource").getAsString();
        String rig = value.isJsonObject() && value.getAsJsonObject().has("rig")
                ? value.getAsJsonObject().get("rig").getAsString() : null;
        uniqueAnimFiles.computeIfAbsent(path, k -> new LinkedHashSet<>()).add(rig);
    }

    private NativeAnimationClip clip(JsonElement value) throws IOException {
        String path = value.isJsonPrimitive() ? value.getAsString() : value.getAsJsonObject().get("resource").getAsString();
        String rig = value.isJsonObject() && value.getAsJsonObject().has("rig") ? value.getAsJsonObject().get("rig").getAsString() : null;
        String key = path + "#" + rig;
        NativeAnimationClip found = clips.get(key);
        if (found != null) return found;
        boolean gzip = path.endsWith(".gz");
        try (InputStream stream = open(location(path))) {
            if (rig == null) found = NativeAnimationClip.read(stream, gzip);
            else try (var buffered = new BufferedInputStream(stream, 65536);
                      var reader = new InputStreamReader(gzip ? new GZIPInputStream(buffered) : buffered, StandardCharsets.UTF_8)) {
                found = NativeAnimationClip.rig(JsonParser.parseReader(reader).getAsJsonObject(), rig);
            }
        }
        clips.put(key, found);
        return found;
    }

    private InputStream open(ResourceLocation path) throws IOException {
        return resources.open(path);
    }

    private static ResourceLocation location(String path) {
        ResourceLocation result = ResourceLocation.tryParse(path);
        if (result == null) throw new IllegalArgumentException("Invalid NZM resource location");
        return result;
    }

    /** Matrices are stored row-major, explicitly supplied by the alignment pipeline. */
    private static Matrix4f matrix(JsonArray values) {
        if (values == null || values.size() != 16) throw new IllegalArgumentException("Missing NZM placement matrix");
        Matrix4f result = new Matrix4f();
        for (int row = 0; row < 4; row++) for (int col = 0; col < 4; col++) {
            float number = values.get(row * 4 + col).getAsFloat();
            if (!Float.isFinite(number)) throw new IllegalArgumentException("Invalid NZM placement matrix");
            result.set(col, row, number);
        }
        // Indexed writes do not invalidate JOML's cached identity/affine flags.
        result.assume(0);
        if (Math.abs(result.determinant()) < 1e-12f) throw new IllegalArgumentException("Singular NZM placement matrix");
        return result;
    }

    /** Resolve the source camera after this frame's carrier pose. Caller owns output storage. */
    public Matrix4f viewMatrix(boolean firstPerson, NativeSkeletalMesh carrier, Matrix4f out) {
        out.set(firstPerson ? firstPersonMatrix : thirdPersonMatrix);
        if (firstPerson && cameraReference != null) {
            out.mul(cameraReference).mul(cameraInverse.set(carrier.boneWorld(firstPersonCamera)).invert());
        }
        return out;
    }

    private static List<NativeSkeletalMesh.Surface> surfaces(JsonArray values) {
        List<NativeSkeletalMesh.Surface> result = new ArrayList<>();
        for (JsonElement element : values) {
            JsonObject surface = element.getAsJsonObject();
            ResourceLocation albedo = location(surface.get("albedo").getAsString());
            ResourceLocation emission = surface.has("emission") && !surface.get("emission").isJsonNull()
                    ? location(surface.get("emission").getAsString()) : null;
            float alpha = surface.has("alpha") ? surface.get("alpha").getAsFloat() : 1;
            if (!Float.isFinite(alpha) || alpha < 0 || alpha > 1) throw new IllegalArgumentException("Invalid NZM surface alpha");
            result.add(new NativeSkeletalMesh.Surface(albedo, emission,
                    surface.has("translucent") && surface.get("translucent").getAsBoolean(), alpha));
        }
        return List.copyOf(result);
    }
}
