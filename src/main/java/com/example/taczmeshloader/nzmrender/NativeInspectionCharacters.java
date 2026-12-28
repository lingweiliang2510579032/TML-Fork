package com.example.taczmeshloader.nzmrender;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix3f;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Explicit MC adapter: carrier bone + source clip clock + compiled spawn curves + base colour.
 * Does not claim to recover the external UE parent world, material shader or RenderCustom pass. */
final class NativeInspectionCharacters {
    private record CharacterMesh(NativeSkeletalMesh mesh, List<NativeSkeletalMesh.Surface> surfaces) {}
    private record Spawn(boolean initial, double[] ticks, boolean[] values) {
        boolean visible(double tick) {
            boolean value = initial;
            for (int i = 0; i < ticks.length && ticks[i] <= tick; i++) value = values[i];
            return value;
        }
    }
    private record Track(CharacterMesh character, NativeAnimationClip clip, List<Spawn> spawn) {
        boolean visible(double tick) {
            // Coincident source copies differ by material. Draw their union once in this albedo adapter.
            for (Spawn curve : spawn) if (curve.visible(tick)) return true;
            return false;
        }
    }
    private final String carrierBone;
    private final String bindingsAppearance;
    private final double ticksPerSecond;
    private final List<String> cycle;
    private final Map<String, List<Track>> actions;
    private final Matrix3f normalScratch = new Matrix3f();
    private final com.example.taczmeshloader.nzmrender.material.NativeMaterials characterMaterials;
    private final Map<NativeSkeletalMesh, String> characterNames = new LinkedHashMap<>();
    private UUID token;
    private long eventStart = Long.MIN_VALUE;
    private int selected = -1;

    private NativeInspectionCharacters(JsonObject root, ResourceProvider resources,
                                       ResourceLocation location, NativePresentation.Skin skin) throws IOException {
        require("nzm.native.inspection_characters.v1".equals(root.get("schema").getAsString()), "schema");
        require("posed_carrier_bone".equals(root.get("attachment_adapter").getAsString()), "attachment adapter");
        require("compiled_spawn_step_union".equals(root.get("visibility_adapter").getAsString()), "visibility adapter");
        require("base_color_only".equals(root.get("material_adapter").getAsString()), "material adapter");
        require("cycle_per_equip_event".equals(root.get("selection_adapter").getAsString()), "selection adapter");
        carrierBone = root.get("carrier_bone").getAsString();
        bindingsAppearance = root.has("character_bindings_appearance")
                ? root.get("character_bindings_appearance").getAsString() : "default";
        require(skin.parts().get("arms").mesh().hasBone(carrierBone), "absent carrier bone");
        ticksPerSecond = root.get("adapter_ticks_per_second").getAsDouble();
        require(Double.isFinite(ticksPerSecond) && ticksPerSecond > 0, "clock");
        Map<String, CharacterMesh> meshes = new LinkedHashMap<>();
        for (var entry : root.getAsJsonObject("characters").entrySet()) {
            JsonObject data = entry.getValue().getAsJsonObject();
            NativeSkeletalMesh mesh;
            try (InputStream stream = resources.open(location(data.get("mesh").getAsString()))) {
                mesh = NativeSkeletalMesh.read(stream);
            }
            List<NativeSkeletalMesh.Surface> surfaces = new ArrayList<>();
            for (JsonElement value : data.getAsJsonArray("albedos")) {
                ResourceLocation texture = location(value.getAsString());
                try (InputStream ignored = resources.open(texture)) { /* fail at load on missing texture */ }
                surfaces.add(new NativeSkeletalMesh.Surface(texture, null, false, 1));
            }
            require(mesh.materialCount() == surfaces.size(), "material slot count");
            meshes.put(entry.getKey(), new CharacterMesh(mesh, List.copyOf(surfaces)));
            characterNames.put(mesh, entry.getKey());
        }
        String rawBindings = root.has("character_bindings") ? root.get("character_bindings").getAsString()
                : location.getNamespace() + ":native_materials/character_bindings.json";
        ResourceLocation bindingsLocation = location(rawBindings);
        com.example.taczmeshloader.nzmrender.material.NativeMaterials loaded = null;
        if (resources.getResource(bindingsLocation).isPresent()) {
            com.example.taczmeshloader.nzmrender.material.NativeMaterials candidate =
                    com.example.taczmeshloader.nzmrender.material.NativeMaterials.loadCharacter(resources, bindingsLocation);
            for (var character : meshes.entrySet()) {
                for (int slot = 0; slot < character.getValue().mesh().materialCount(); slot++) {
                    require(candidate.slot(bindingsAppearance, character.getKey(), slot).family().startsWith("character_"),
                            "non-character inspect binding: " + character.getKey());
                }
            }
            loaded = candidate;
        }
        characterMaterials = loaded;
        actions = new LinkedHashMap<>();
        for (var entry : root.getAsJsonObject("actions").entrySet()) {
            List<Track> tracks = new ArrayList<>();
            for (JsonElement element : entry.getValue().getAsJsonArray()) {
                JsonObject data = element.getAsJsonObject();
                require("identity_from_compiled_channels".equals(data.get("relative_transform").getAsString()), "relative transform");
                CharacterMesh character = meshes.get(data.get("character").getAsString());
                require(character != null, "unknown character");
                String path = data.get("clip").getAsString();
                NativeAnimationClip clip;
                try (InputStream stream = resources.open(location(path))) {
                    clip = NativeAnimationClip.read(stream, path.endsWith(".gz"));
                }
                require(clip.duration() > 0, "clip duration");
                for (String bone : clip.sample(0, false).keySet())
                    require(character.mesh().hasBone(bone), "clip bone absent from mesh: " + bone);
                for (var mode : skin.modes().values()) {
                    NativePresentation.Action action = mode.get(entry.getKey());
                    require(action != null && action.duration() + 0.001f >= clip.duration(), "host action shorter than character");
                }
                List<Spawn> spawn = new ArrayList<>();
                for (JsonElement value : data.getAsJsonArray("spawn_union")) {
                    JsonObject curve = value.getAsJsonObject();
                    require(curve.get("has_default").getAsBoolean(), "missing compiled spawn default");
                    var times = curve.getAsJsonArray("ticks");
                    var values = curve.getAsJsonArray("values");
                    require(times.size() == values.size(), "spawn lengths");
                    double[] ticks = new double[times.size()];
                    boolean[] flags = new boolean[times.size()];
                    for (int i = 0; i < ticks.length; i++) {
                        ticks[i] = times.get(i).getAsDouble(); flags[i] = values.get(i).getAsBoolean();
                        require(Double.isFinite(ticks[i]) && (i == 0 || ticks[i] > ticks[i-1]), "spawn time order");
                    }
                    spawn.add(new Spawn(curve.get("default").getAsBoolean(), ticks, flags));
                }
                require(!spawn.isEmpty(), "empty visibility");
                tracks.add(new Track(character, clip, List.copyOf(spawn)));
            }
            require(!tracks.isEmpty(), "empty action");
            actions.put(entry.getKey(), List.copyOf(tracks));
        }
        cycle = new ArrayList<>();
        for (JsonElement name : root.getAsJsonArray("action_cycle")) {
            String action = name.getAsString();
            require(actions.containsKey(action) && !cycle.contains(action), "invalid action cycle");
            cycle.add(action);
        }
        require(!cycle.isEmpty(), "empty action cycle");
    }

    static NativeInspectionCharacters load(ResourceProvider resources, ResourceLocation location,
                                           NativePresentation.Skin skin) throws IOException {
        try (InputStream stream = new BufferedInputStream(resources.open(location), 65536);
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return new NativeInspectionCharacters(JsonParser.parseReader(reader).getAsJsonObject(), resources, location, skin);
        } catch (RuntimeException ex) {
            throw new IOException("Invalid native inspection characters: " + location, ex);
        }
    }

    String select(UUID equipToken, long startedAtMs) {
        return select(equipToken, startedAtMs, null);
    }

    /**
     * Same per-event latch as {@link #select(UUID, long)}, but a new event may take its variant from the caller
     * (e.g. the material state the weapon is actually showing) instead of blindly advancing the cycle.
     */
    String select(UUID equipToken, long startedAtMs, java.util.function.Function<List<String>, String> preferred) {
        if (!Objects.equals(token, equipToken)) {
            token = equipToken; selected = -1; eventStart = Long.MIN_VALUE;
        }
        if (selected < 0 || eventStart != startedAtMs) {
            String wanted = preferred == null ? null : preferred.apply(List.copyOf(cycle));
            int index = wanted == null ? -1 : cycle.indexOf(wanted);
            selected = index >= 0 ? index : (selected + 1) % cycle.size();
            eventStart = startedAtMs;
        }
        return cycle.get(selected);
    }

    void render(String action, float seconds, NativeSkeletalMesh carrier, PoseStack stack,
                MultiBufferSource.BufferSource buffers, int light, int overlay) {
        List<Track> tracks = actions.get(action);
        if (tracks == null || !Float.isFinite(seconds) || seconds < 0) return;
        stack.pushPose();
        try {
            NativeGunModel.applyView(stack, carrier.boneWorld(carrierBone), normalScratch);
            double tick = (double) seconds * ticksPerSecond;
            for (Track track : tracks) {
                if (seconds >= track.clip().duration() || !track.visible(tick)) continue;
                if (characterMaterials != null) {
                    track.character().mesh().poseDeferred(track.clip().sample(seconds, false));
                    track.character().mesh().renderMaterials(stack, buffers, characterMaterials,
                            bindingsAppearance, characterNames.get(track.character().mesh()),
                            com.example.taczmeshloader.nzmrender.material.DrawState.now(light, overlay, 1));
                } else {
                    track.character().mesh().pose(track.clip().sample(seconds, false));
                    track.character().mesh().render(stack, buffers, track.character().surfaces(), light, overlay);
                    // Flush before the caller restores its weapon projection; also closes late-capture batches.
                    for (var surface : track.character().surfaces()) buffers.endBatch(RenderType.entityCutoutNoCull(surface.albedo()));
                }
            }
        } finally { stack.popPose(); }
    }

    java.util.Collection<NativeSkeletalMesh> characterMeshes() {
        return characterNames.keySet();
    }

    java.util.Collection<ResourceLocation> allTextures() {
        java.util.Set<ResourceLocation> textures = new java.util.LinkedHashSet<>();
        for (var trackList : actions.values()) {
            for (Track t : trackList) {
                for (var s : t.character().surfaces()) {
                    if (s.albedo() != null) textures.add(s.albedo());
                    if (s.emission() != null) textures.add(s.emission());
                }
            }
        }
        if (characterMaterials != null) textures.addAll(characterMaterials.allTextures());
        return textures;
    }

    boolean boneToView(String action, float seconds, NativeSkeletalMesh carrier, org.joml.Matrix4f base,
                       String characterName, String boneName, org.joml.Matrix4f out) {
        List<Track> tracks = actions.get(action);
        if (tracks == null || !Float.isFinite(seconds) || seconds < 0 || carrier == null || !carrier.hasBone(carrierBone)) {
            return false;
        }
        double tick = (double) seconds * ticksPerSecond;
        for (Track track : tracks) {
            if (!characterName.equals(characterNames.get(track.character().mesh()))) continue;
            if (seconds >= track.clip().duration() || !track.visible(tick)) return false;
            NativeSkeletalMesh mesh = track.character().mesh();
            if (!mesh.hasBone(boneName)) return false;
            out.set(base).mul(carrier.boneWorld(carrierBone)).mul(mesh.boneWorld(boneName)).scale(1, -1, 1);
            return true;
        }
        return false;
    }

    private static ResourceLocation location(String value) {
        ResourceLocation result = ResourceLocation.tryParse(value);
        require(result != null, "resource location");
        return result;
    }
    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException("Native inspection characters: " + message);
    }
}
