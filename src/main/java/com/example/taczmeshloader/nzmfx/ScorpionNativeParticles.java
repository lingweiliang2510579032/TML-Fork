package com.example.taczmeshloader.nzmfx;

import com.example.taczmeshloader.nzmrender.NativeSidePose;
import com.example.taczmeshloader.nzmrender.particle.NativeParticleMesh;
import com.example.taczmeshloader.render.MeshyRenderTypes;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.array;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.number;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.object;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.str;

/** Scorpion Cascade sprite & mesh particle runtime with load-time precompiled emitters and zero per-frame Gson parsing. */
final class ScorpionNativeParticles {
    private static final float TAN_HALF_WEAPON_FOV = 0.41421356f; // tan(22.5 deg)

    private static final Set<String> SUPPORTED = Set.of(
            "ParticleModuleRequired", "ParticleModuleSpawn", "ParticleModuleLifetime", "ParticleModuleSize",
            "ParticleModuleSizeScale", "ParticleModuleSizeMultiplyLife", "ParticleModuleColor",
            "ParticleModuleColorOverLife", "ParticleModuleColorScaleOverLife", "ParticleModuleRotation",
            "ParticleModuleRotationRate", "ParticleModuleRotationRateMultiplyLife", "ParticleModuleLocation",
            "ParticleModuleLocationPrimitiveSphere", "ParticleModuleLocationPrimitiveCylinder",
            "ParticleModuleLocationPrimitiveCylinder_Seeded", "ParticleModuleOrbit",
            "ParticleModuleVelocity", "ParticleModuleVelocityCone", "ParticleModuleVelocityOverLifetime",
            "ParticleModuleAcceleration", "ParticleModuleAccelerationConstant", "ParticleModuleAccelerationDrag",
            "ParticleModuleSubUV", "ParticleModuleTypeDataMesh", "ParticleModuleMeshMaterial",
            "ParticleModuleMeshRotation", "ParticleModuleMeshRotationRate",
            "ParticleModuleMeshRotationRateMultiplyLife", "ParticleModuleMeshRotationRateOverLife",
            "ParticleModuleOrientationAxisLock", "ParticleModulePivotOffset", "ParticleModuleCameraOffset",
            "ParticleModuleParameterDynamic", "ParticleModuleLight", "ParticleModuleLightMobile",
            "ParticleModuleLocationDirect", "ParticleModuleLocationEmitter"
    );

    private static final class CompiledEmitter {
        final JsonObject rawEmitter;
        final JsonObject modules;
        final JsonObject required;
        final boolean enabled;
        final boolean localSpace;
        final boolean ribbonOrSpawnPerUnit;
        final boolean silentAuxiliary;
        final boolean silentMaterial;
        final boolean missingMesh;
        final boolean missingMaterial;
        final int unsupportedCount;
        final double maxLifetimeSeconds;

        final JsonObject materialJson;
        final ResourceLocation textureLoc;
        final boolean additive;
        final String resolvedOperation;
        final boolean screenRefract;
        final float texScale;
        final float texPower;
        final boolean uiCardMasked;
        final boolean lineTranslucent;
        private RenderType cachedSpriteType;
        final int bucketOrder;

        final boolean isMesh;
        final JsonObject meshModule;
        final NativeParticleMesh compiledMesh;
        final ShatterConfig shatter;
        final boolean cameraFacingMesh;
        final String cameraFacingOption;
        final boolean faceCameraDirection;

        final int cols;
        final int rows;
        final boolean randomSubUv;
        final boolean hasAuthoredSubUv;
        final String lockAxis;
        final String screenAlignment;
        final boolean hasCameraOffset;
        final boolean hasOrbit;
        final JsonObject inheritedLocationDirect;

        CompiledEmitter(JsonObject data, JsonObject system, JsonObject emitter,
                        IdentityHashMap<JsonObject, NativeParticleMesh> sharedMeshes,
                        Map<String, JsonObject> siblingLocationDirect) {
            this.rawEmitter = emitter;
            this.modules = buildModuleMap(emitter);
            this.required = object(modules, "ParticleModuleRequired");
            JsonObject props = object(emitter, "properties");
            this.enabled = !(required.has("bEnabled") && !required.get("bEnabled").getAsBoolean())
                    && !(props.has("bEnabled") && !props.get("bEnabled").getAsBoolean());
            this.localSpace = required.has("bUseLocalSpace") && required.get("bUseLocalSpace").getAsBoolean();
            this.ribbonOrSpawnPerUnit = modules.has("ParticleModuleTypeDataRibbon") || modules.has("ParticleModuleSpawnPerUnit");

            JsonObject life = object(object(modules, "ParticleModuleLifetime"), "Lifetime");
            double limit = number(life, "MaxValue", 1.0);
            for (JsonElement v : array(object(life, "Table"), "Values")) {
                limit = Math.max(limit, v.getAsDouble());
            }
            this.maxLifetimeSeconds = limit;

            this.cols = Math.min(31, Math.max(1, (int) number(required, "SubImages_Horizontal", 1)));
            this.rows = Math.min(31, Math.max(1, (int) number(required, "SubImages_Vertical", 1)));
            String interpMethod = str(required, "InterpolationMethod");
            this.randomSubUv = interpMethod.contains("Random");
            JsonObject subUvDist = object(object(modules, "ParticleModuleSubUV"), "SubImageIndex");
            this.hasAuthoredSubUv = array(object(subUvDist, "Table"), "Values").size() > 0
                    || subUvDist.has("MinValue") || subUvDist.has("MaxValue");
            this.lockAxis = modules.has("ParticleModuleOrientationAxisLock")
                    ? str(object(modules, "ParticleModuleOrientationAxisLock"), "LockAxisFlags") : "";
            String sa = str(required, "ScreenAlignment");
            this.screenAlignment = sa.isEmpty() ? "PSA_Square" : sa;
            this.hasCameraOffset = modules.has("ParticleModuleCameraOffset");
            this.hasOrbit = modules.has("ParticleModuleOrbit");
            JsonObject inherited = null;
            if (modules.has("ParticleModuleLocationEmitter") && siblingLocationDirect != null) {
                String sourceEmitter = str(object(modules, "ParticleModuleLocationEmitter"), "EmitterName");
                if (!sourceEmitter.isEmpty()) {
                    inherited = siblingLocationDirect.get(sourceEmitter);
                }
            }
            this.inheritedLocationDirect = inherited;

            this.isMesh = modules.has("ParticleModuleTypeDataMesh");
            this.meshModule = isMesh ? object(modules, "ParticleModuleTypeDataMesh") : null;
            boolean mMesh = false;
            NativeParticleMesh pMesh = null;
            if (isMesh) {
                String meshPkg = packageName(object(meshModule, "Mesh"));
                JsonObject meshesRoot = object(data, "meshes");
                if (!meshesRoot.has(meshPkg)) {
                    mMesh = true;
                } else {
                    JsonObject meshJson = object(meshesRoot, meshPkg);
                    if (!"nzm.source.particle_mesh.ue_cm.v1".equals(str(meshJson, "schema"))) {
                        mMesh = true;
                    } else {
                        pMesh = sharedMeshes.computeIfAbsent(meshJson, NativeParticleMesh::compile);
                    }
                }
            }
            this.missingMesh = mMesh;
            this.compiledMesh = pMesh;
            this.shatter = (isMesh && meshModule.has("shatter_pieces") && meshModule.get("shatter_pieces").isJsonObject())
                    ? ShatterConfig.fromJson(meshModule.getAsJsonObject("shatter_pieces")) : null;

            String matKey = packageName(object(required, "Material"));
            if (modules.has("ParticleModuleMeshMaterial")) {
                JsonArray meshMats = array(object(modules, "ParticleModuleMeshMaterial"), "MeshMaterials");
                if (!meshMats.isEmpty() && meshMats.get(0).isJsonObject()) {
                    String overridden = packageName(meshMats.get(0).getAsJsonObject());
                    if (!overridden.isEmpty()) matKey = overridden;
                }
            }
            boolean emptySlotUnsupported = false;
            if (isMesh && !mMesh
                    && !(meshModule.has("bOverrideMaterial") && meshModule.get("bOverrideMaterial").getAsBoolean())
                    && !modules.has("ParticleModuleMeshMaterial")) {
                JsonArray slots = array(object(object(data, "meshes"), packageName(object(meshModule, "Mesh"))), "materials");
                if (slots.isEmpty()) {
                    emptySlotUnsupported = true;
                } else {
                    matKey = ExGunFxProfile.get().normalizePackagePath(slots.get(0).getAsString());
                }
            }

            // Auxiliary Light / LocationDirect carrier emitters with empty Material are silent non-visual helpers
            this.silentAuxiliary = matKey.isEmpty()
                    && !isMesh
                    && (modules.has("ParticleModuleLight")
                    || modules.has("ParticleModuleLightMobile")
                    || modules.has("ParticleModuleLocationDirect"));

            JsonObject matObj = matKey.isEmpty() ? new JsonObject() : object(object(data, "materials"), matKey);
            if (matObj.size() == 0 && matKey.startsWith("/")) {
                matObj = object(object(data, "materials"), matKey.substring(1));
            }
            this.materialJson = matObj;
            this.lineTranslucent = ScorpionLineMaterial.isTarget(data, system, emitter, modules, matObj);
            this.uiCardMasked = ScorpionUiCardMaterial.isTarget(data, system, emitter, modules, matObj);
            this.cameraFacingMesh = isMesh && ScorpionMeshFacingCandidate.isTarget(data, system, emitter, modules);
            this.cameraFacingOption = isMesh ? ScorpionMeshFacingCandidate.facingOption(meshModule) : "";
            this.faceCameraDirection = isMesh && ScorpionMeshFacingCandidate.faceCameraDirection(meshModule);

            int unsup = emptySlotUnsupported ? 1 : 0;
            for (String mType : modules.keySet()) {
                if (!SUPPORTED.contains(mType)) {
                    unsup++;
                }
            }
            this.unsupportedCount = unsup;

            String texStr = str(matObj, "texture");
            ResourceLocation parsedLoc = (!matObj.has("texture") || matObj.get("texture").isJsonNull() || texStr.isEmpty())
                    ? null : ResourceLocation.tryParse(texStr);
            this.textureLoc = parsedLoc;
            boolean explicitSilent = matObj.has("silent")
                    && matObj.get("silent").isJsonPrimitive()
                    && matObj.get("silent").getAsBoolean();
            boolean worldGrid = matKey.endsWith("/WorldGridMaterial") || "WorldGridMaterial".equals(matKey);
            this.silentMaterial = explicitSilent || worldGrid;
            this.missingMaterial = !silentAuxiliary && !silentMaterial && !emptySlotUnsupported && parsedLoc == null;
            this.additive = matObj.has("additive") && matObj.get("additive").getAsBoolean();
            String op = str(matObj, "opacity_mode");
            if (op.isEmpty()) op = str(matObj, "operation");
            if (op.isEmpty()) op = "red_opacity";
            this.resolvedOperation = ScorpionUiCardMaterial.renderOperation(op, this.uiCardMasked);
            this.screenRefract = "screen_refract".equals(this.resolvedOperation);
            this.texScale = resolveMaterialScale(matObj);
            this.texPower = resolveMaterialPower(matObj);
            this.bucketOrder = this.uiCardMasked ? 0 : (this.screenRefract ? 3 : (this.additive ? 2 : 1));
        }

        private static float clampMatParam(double v) {
            if (!Double.isFinite(v)) return 1.0f;
            return (float) Math.max(0.1, Math.min(64.0, v));
        }

        private static float resolveMaterialScale(JsonObject matObj) {
            if (matObj.has("tex_scale") && matObj.get("tex_scale").isJsonPrimitive() && matObj.get("tex_scale").getAsJsonPrimitive().isNumber()) {
                return clampMatParam(matObj.get("tex_scale").getAsDouble());
            }
            JsonObject adjust = findSourceVectorParam(matObj, "Adjust_BaseTex");
            if (adjust != null && adjust.has("R") && adjust.get("R").isJsonPrimitive()) {
                return clampMatParam(adjust.get("R").getAsDouble());
            }
            return 1.0f;
        }

        private static float resolveMaterialPower(JsonObject matObj) {
            if (matObj.has("tex_power") && matObj.get("tex_power").isJsonPrimitive() && matObj.get("tex_power").getAsJsonPrimitive().isNumber()) {
                return clampMatParam(matObj.get("tex_power").getAsDouble());
            }
            JsonObject adjust = findSourceVectorParam(matObj, "Adjust_BaseTex");
            if (adjust != null && adjust.has("G") && adjust.get("G").isJsonPrimitive()) {
                return clampMatParam(adjust.get("G").getAsDouble());
            }
            return 1.0f;
        }

        private static JsonObject findSourceVectorParam(JsonObject matObj, String paramName) {
            JsonObject src = object(matObj, "source");
            for (JsonElement el : array(src, "VectorParameterValues")) {
                if (!el.isJsonObject()) continue;
                JsonObject entry = el.getAsJsonObject();
                if (paramName.equals(str(object(entry, "ParameterInfo"), "Name"))) {
                    JsonObject val = object(entry, "ParameterValue");
                    if (val.size() > 0) return val;
                }
            }
            return null;
        }

        RenderType spriteRenderType() {
            RenderType rt = cachedSpriteType;
            if (rt == null && textureLoc != null && !lineTranslucent) {
                rt = MeshyRenderTypes.fxSource(textureLoc, additive, resolvedOperation, texScale, texPower, false);
                cachedSpriteType = rt;
            }
            return rt;
        }
    }

    private record ShatterConfig(float burstScale, float slowMoSpeed, float exitSpeed, float cameraDrift, float spinRate, float thicknessScale) {
        static ShatterConfig fromJson(JsonObject o) {
            return new ShatterConfig(
                    (float) number(o, "burst_scale", 0.22),
                    (float) number(o, "slow_mo_speed", 0.08),
                    (float) number(o, "exit_speed", 1.15),
                    (float) number(o, "camera_drift", 140.0),
                    (float) number(o, "spin_rate", 1.6),
                    (float) number(o, "thickness_scale", 1.0)
            );
        }
    }

    private record CompiledSystem(JsonObject rawSystem, List<CompiledEmitter> emitters) {}

    private static final Object COMPILE_LOCK = new Object();
    private static volatile JsonObject sharedCompiledSource;
    private static volatile NativeParticleRouting sharedCompiledRouting;
    private static volatile Map<String, CompiledSystem> sharedCompiledSystems;

    static void clearSharedCache() {
        sharedCompiledSource = null;
        sharedCompiledRouting = null;
        sharedCompiledSystems = null;
    }

    static Map<String, CompiledSystem> precompileAsync(JsonObject source) {
        if (source == null || source.size() == 0) return Map.of();
        if (source == sharedCompiledSource && sharedCompiledRouting != null && sharedCompiledSystems != null) {
            return sharedCompiledSystems;
        }
        synchronized (COMPILE_LOCK) {
            if (source == sharedCompiledSource && sharedCompiledRouting != null && sharedCompiledSystems != null) {
                return sharedCompiledSystems;
            }
            NativeParticleRouting parsedRouting = NativeParticleRouting.read(source);
            IdentityHashMap<JsonObject, NativeParticleMesh> localMeshes = new IdentityHashMap<>();
            Map<String, CompiledSystem> built = new HashMap<>();
            JsonObject systemsObj = object(source, "systems");
            for (var entry : systemsObj.entrySet()) {
                if (!entry.getValue().isJsonObject()) continue;
                JsonObject sysJson = entry.getValue().getAsJsonObject();
                JsonArray emArr = array(sysJson, "emitters");
                Map<String, JsonObject> siblingLocationDirect = collectSiblingLocationDirect(emArr);
                List<CompiledEmitter> compiledList = new ArrayList<>(emArr.size());
                for (JsonElement el : emArr) {
                    if (el.isJsonObject()) {
                        compiledList.add(new CompiledEmitter(source, sysJson, el.getAsJsonObject(), localMeshes, siblingLocationDirect));
                    }
                }
                built.put(entry.getKey(), new CompiledSystem(sysJson, List.copyOf(compiledList)));
            }
            Map<String, CompiledSystem> immutable = Map.copyOf(built);
            sharedCompiledRouting = parsedRouting;
            sharedCompiledSystems = immutable;
            sharedCompiledSource = source;
            return immutable;
        }
    }

    private static Map<String, JsonObject> collectSiblingLocationDirect(JsonArray emitters) {
        Map<String, JsonObject> found = null;
        for (JsonElement el : emitters) {
            if (!el.isJsonObject()) continue;
            JsonObject emitter = el.getAsJsonObject();
            String emitterName = str(object(emitter, "properties"), "EmitterName");
            if (emitterName.isEmpty()) continue;
            JsonObject emitterMods = buildModuleMap(emitter);
            if (!emitterMods.has("ParticleModuleLocationDirect")) continue;
            JsonObject location = object(object(emitterMods, "ParticleModuleLocationDirect"), "Location");
            if (location.size() == 0) continue;
            if (found == null) found = new HashMap<>(2);
            found.put(emitterName, location);
        }
        return found == null ? Map.of() : found;
    }

    private record Particle(ScorpionState.Side side, String socket, CompiledEmitter emitter,
                            Matrix4f relative, long emitterStart, long birth, float lifetime, long seed,
                            boolean local, Matrix4f bornFrame, Vec3 cameraPosition, Quaternionf cameraRotation,
                            String scope, float emitterSeconds, JsonObject binding,
                            ScorpionCameraOffset cameraOffset, float unitScale) {}

    private record Trigger(ScorpionState.Side side, String socket, CompiledSystem system, CompiledEmitter emitter,
                           Matrix4f relative, long start, long seed,
                           ScorpionEmitterClock clock, String scope, JsonObject binding, boolean equipScope) {}

    private record PendingDraw(Particle particle, Matrix4f frame, float age, RenderType type, int bucketOrder) {}

    private final List<Particle> particles = new ArrayList<>();
    private final List<Trigger> triggers = new ArrayList<>();
    private JsonObject data = new JsonObject();
    private final Map<String, CompiledSystem> compiledSystems = new HashMap<>();
    private NativeParticleRouting routing;
    private final IdentityHashMap<JsonObject, NativeParticleMesh> meshCache = new IdentityHashMap<>();
    private long missingMaterials, missingMeshes, unsupportedModules, drawn, expired;
    private NativeParticleStateRouting.State stateRouting;
    private String skin;
    private long equippedAt;
    private final Set<String> equipmentBindings = new HashSet<>();
    private final Set<RenderType> usedTypes = new HashSet<>();

    // Reusable per-frame batch maps and math scratch objects
    private final List<PendingDraw> liveScratch = new ArrayList<>(256);
    private final List<Matrix4f> framePool = new ArrayList<>(256);
    private final Map<String, Boolean> targetTagState = new HashMap<>(4);
    private final Map<String, Boolean> walkTargetTagState = new HashMap<>(4);
    private final Map<RenderType, List<PendingDraw>> opaqueBatches = new LinkedHashMap<>();
    private final Map<RenderType, List<PendingDraw>> translucentBatches = new LinkedHashMap<>();
    private final Map<RenderType, List<PendingDraw>> additiveBatches = new LinkedHashMap<>();
    private final Map<RenderType, List<PendingDraw>> refractBatches = new LinkedHashMap<>();
    private final Matrix4f anchorScratch = new Matrix4f();
    private final Matrix4f identityMatrix = new Matrix4f();
    private final Vector3f psaInstVelScratch = new Vector3f();
    private final Vector3f psaVelViewScratch = new Vector3f();
    private final Vector3f psaAxisYScratch = new Vector3f();
    private final Vector3f psaAxisXScratch = new Vector3f();
    private final Vector3f psaToCamScratch = new Vector3f();

    private final boolean thirdPerson;
    private static final FrameTrace FRAME_TRACE = FrameTrace.open();
    private NzmScorpionFx.AnchorProvider traceAnchors;

    ScorpionNativeParticles() {
        this(false);
    }

    ScorpionNativeParticles(boolean thirdPerson) {
        this.thirdPerson = thirdPerson;
    }

    void data(JsonObject source) {
        if (source == null || source.size() == 0) {
            return;
        }
        if (data != source) {
            Map<String, CompiledSystem> precompiled = precompileAsync(source);
            NativeParticleRouting next = (source == sharedCompiledSource && sharedCompiledRouting != null)
                    ? sharedCompiledRouting : NativeParticleRouting.read(source);
            NativeParticleStateRouting.State nextState = next.stateRouting().newState();
            meshCache.clear();
            compiledSystems.clear();
            compiledSystems.putAll(precompiled);
            data = source;
            routing = next;
            stateRouting = nextState;
        }
    }

    void equipment(String nextSkin, long now) {
        if (!Objects.equals(skin, nextSkin)) {
            clear();
            skin = nextSkin;
            equippedAt = now;
        }
    }

    void shot(NzmScorpionFx.Shot shot, NzmScorpionFx.AnchorProvider anchors, long now) {
        if (routing == null || data.size() == 0) return;
        long shotWhen = shot.firedAtMs();
        if (shotWhen <= 0L || shotWhen > now || now - shotWhen > 16L) {
            shotWhen = now;
        }
        if (FRAME_TRACE != null) FRAME_TRACE.arm(shot, shotWhen, thirdPerson);
        for (String event : routing.shotEvents(shot.skinId())) {
            event(event, shot.side(), shot.skinId(), shot.mode(), shotWhen, shot.serial(), anchors, now);
        }
    }

    void event(String event, ScorpionState.Side firedSide, String skin, ScorpionState.Mode mode,
               long when, long serial, NzmScorpionFx.AnchorProvider anchors, long now) {
        if (routing == null || stateRouting == null || data.size() == 0) return;
        String family = routing.family(skin);
        for (Trigger t : new ArrayList<>(triggers)) {
            if ((firedSide == null || t.side == firedSide)
                    && ScorpionParticleConditions.event(object(t.binding, "StopPlayConditions"), event)) {
                stop(t);
            }
        }
        particles.removeIf(p -> (firedSide == null || p.side == firedSide)
                && p.binding.has("bForceKillOnStop")
                && p.binding.get("bForceKillOnStop").getAsBoolean()
                && ScorpionParticleConditions.event(object(p.binding, "StopPlayConditions"), event));
        for (JsonElement el : array(data, thirdPerson ? "bindings_3p" : "bindings")) {
            JsonObject b = el.getAsJsonObject(), source = object(b, "source");
            if (!str(b, "family").equals(family)) continue;
            String configuration = str(b, "configuration");
            if (!stateRouting.accepts(configuration)) continue;
            String side = str(b, "side");
            ScorpionState.Side selected = side.equals("LEFT") ? ScorpionState.Side.LEFT
                    : side.equals("RIGHT") ? ScorpionState.Side.RIGHT : null;
            if (selected == null && routing.authoritativeSide(b, thirdPerson, event)) selected = firedSide;
            if (selected == null || firedSide != null && selected != firedSide) continue;
            if (!ScorpionParticleConditions.event(object(source, "StartPlayConditions"), event)) continue;
            selectEffects(source, selected, str(b, "socket"), when, serial, anchors, now,
                    "event:" + selected + ":" + when + ":" + serial + ":" + source.hashCode(), event, mode);
        }
    }

    /** Cancel only emitters started by this event; retain authored bForceKillOnStop behavior. */
    void stopStartedBy(String event) {
        for (Trigger t : new ArrayList<>(triggers)) {
            if (ScorpionParticleConditions.event(object(t.binding, "StartPlayConditions"), event)) stop(t);
        }
        for (Iterator<Particle> i = particles.iterator(); i.hasNext(); ) {
            Particle p = i.next();
            if (p.binding.has("bForceKillOnStop") && p.binding.get("bForceKillOnStop").getAsBoolean()
                    && ScorpionParticleConditions.event(object(p.binding, "StartPlayConditions"), event)) {
                i.remove();
            }
        }
    }

    private void stop(Trigger t) {
        t.clock.cancel();
        triggers.remove(t);
        if (t.binding.has("bForceKillOnStop") && t.binding.get("bForceKillOnStop").getAsBoolean()) {
            particles.removeIf(p -> p.scope.equals(t.scope));
        }
    }

    private void syncEquipment(NzmScorpionFx.AnchorProvider anchors, long now) {
        if (skin == null || routing == null || data.size() == 0) return;
        int i = 0;
        for (JsonElement el : array(data, thirdPerson ? "bindings_3p" : "bindings")) {
            JsonObject b = el.getAsJsonObject(), source = object(b, "source");
            String key = "equip:" + (i++);
            if (!str(b, "family").equals(routing.family(skin))
                    || !ScorpionParticleConditions.equipped(object(source, "StartPlayConditions"), true)) {
                continue;
            }
            String side = str(b, "side");
            if (!side.equals("LEFT") && !side.equals("RIGHT")) continue;
            if (equipmentBindings.add(key)) {
                selectEffects(source, ScorpionState.Side.valueOf(side), str(b, "socket"), equippedAt, key.hashCode(), anchors, now, key);
            }
        }
    }

    private void selectEffects(JsonObject binding, ScorpionState.Side side, String socket, long when, long seed,
                               NzmScorpionFx.AnchorProvider anchors, long now, String scope) {
        selectEffects(binding, side, socket, when, seed, anchors, now, scope, null, null);
    }

    private void selectEffects(JsonObject binding, ScorpionState.Side side, String socket, long when, long seed,
                               NzmScorpionFx.AnchorProvider anchors, long now, String scope, String event, ScorpionState.Mode mode) {
        JsonArray effects = array(binding, "Effects");
        double weight = 0;
        for (JsonElement el : effects) weight += number(el.getAsJsonObject(), "Weight", 1);
        double pick = new Random(seed ^ binding.hashCode()).nextDouble() * weight;
        for (JsonElement el : effects) {
            JsonObject e = el.getAsJsonObject();
            pick -= number(e, "Weight", 1);
            if (pick > 0) continue;
            String pkg = ExGunFxProfile.get().normalizePackagePath(str(object(e, "ParticleAsset"), "ObjectPath").split("\\.")[0]);
            spawn(side, socket, pkg, object(e, "RelativeTransform"), when, seed, scope, binding, event, mode);
            break;
        }
    }

    void spawn(ScorpionState.Side side, String socket, String pkg, JsonObject transform, long when, long seed,
               NzmScorpionFx.AnchorProvider anchors, long now) {
        spawn(side, socket, pkg, transform, when, seed, "", anchors, now);
    }

    void spawn(ScorpionState.Side side, String socket, String pkg, JsonObject transform, long when, long seed,
               String customScope, NzmScorpionFx.AnchorProvider anchors, long now) {
        String scopePrefix = (customScope != null && !customScope.isEmpty()) ? customScope + ":" : "explicit:";
        spawn(side, socket, pkg, transform, when, seed, scopePrefix + side + ":" + when + ":" + seed, new JsonObject(), null, null);
    }

    void stopScopePrefix(String prefix) {
        for (Trigger t : new ArrayList<>(triggers)) {
            if (t.scope.startsWith(prefix)) {
                t.clock.cancel();
                triggers.remove(t);
            }
        }
        particles.removeIf(p -> p.scope.startsWith(prefix));
    }

    void stopModeSwitchEffects() {
        stopScopePrefix("switch_seq");
        Map<String, Boolean> skillOff = Map.of(
                "Weapon.State.IsEquipped", Boolean.TRUE,
                "Weapon.Attribute.WeaponSkillActive", Boolean.FALSE);
        Set<String> killedScopes = null;
        for (Iterator<Trigger> it = triggers.iterator(); it.hasNext(); ) {
            Trigger t = it.next();
            if (t.binding != null && t.binding.size() > 0
                    && ScorpionParticleConditions.targetState(object(t.binding, "StopPlayConditions"), skillOff)) {
                t.clock.cancel();
                it.remove();
                if (killedScopes == null) killedScopes = new HashSet<>();
                killedScopes.add(t.scope);
            }
        }
        if (killedScopes != null) {
            final Set<String> scopes = killedScopes;
            particles.removeIf(p -> scopes.contains(p.scope));
        }
        particles.removeIf(p -> p.binding != null && p.binding.size() > 0
                && ScorpionParticleConditions.targetState(object(p.binding, "StopPlayConditions"), skillOff));
    }

    private Map<String, Boolean> stopConditionTags(JsonObject binding, boolean exemptWalkSkill, String walkEvent) {
        if (exemptWalkSkill && binding != null && binding.size() > 0
                && ScorpionParticleConditions.event(object(binding, "StartPlayConditions"), walkEvent)) {
            return walkTargetTagState;
        }
        return targetTagState;
    }

    void syncTargetState(boolean equipped, boolean weaponSkillActive) {
        targetTagState.put("Weapon.State.IsEquipped", equipped);
        targetTagState.put("Weapon.Attribute.WeaponSkillActive", weaponSkillActive);
        ExGunFxProfile profile = ExGunFxProfile.get();
        String walkEvent = profile.walkEvent();
        boolean exemptWalkSkill = profile.walkAllowSkillActive() && !walkEvent.isEmpty();
        if (exemptWalkSkill) {
            walkTargetTagState.put("Weapon.State.IsEquipped", equipped);
            walkTargetTagState.put("Weapon.Attribute.WeaponSkillActive", Boolean.FALSE);
        }
        if (!triggers.isEmpty()) {
            Set<String> killedScopes = null;
            for (Iterator<Trigger> it = triggers.iterator(); it.hasNext(); ) {
                Trigger t = it.next();
                if (t.binding != null && t.binding.size() > 0
                        && ScorpionParticleConditions.targetState(object(t.binding, "StopPlayConditions"),
                                stopConditionTags(t.binding, exemptWalkSkill, walkEvent))) {
                    t.clock.cancel();
                    it.remove();
                    if (killedScopes == null) killedScopes = new HashSet<>();
                    killedScopes.add(t.scope);
                }
            }
            if (killedScopes != null) {
                final Set<String> scopes = killedScopes;
                particles.removeIf(p -> scopes.contains(p.scope));
            }
        }
        if (!particles.isEmpty()) {
            particles.removeIf(p -> p.binding != null && p.binding.size() > 0
                    && ScorpionParticleConditions.targetState(object(p.binding, "StopPlayConditions"),
                            stopConditionTags(p.binding, exemptWalkSkill, walkEvent)));
        }
    }

    private Matrix4f borrowFrameMatrix(int index) {
        while (framePool.size() <= index) {
            framePool.add(new Matrix4f());
        }
        return framePool.get(index).identity();
    }

    private void spawn(ScorpionState.Side side, String socket, String pkg, JsonObject transform, long when, long seed,
                       String scope, JsonObject binding, String event, ScorpionState.Mode mode) {
        CompiledSystem system = compiledSystems.get(pkg);
        if (system == null) return;
        Matrix4f relative = ScorpionLineMaterial.adjustEmojiRelative(event, mode, side, relative(transform));
        boolean equipScope = scope.startsWith("equip:");
        for (CompiledEmitter ce : system.emitters()) {
            if (!ce.enabled || ce.silentAuxiliary || ce.silentMaterial) continue;
            ScorpionEmitterClock clock = new ScorpionEmitterClock(ce.modules, when, seed ^ ce.rawEmitter.hashCode(), equipScope);
            unsupportedModules += clock.unsupported() + ce.unsupportedCount;
            if (ce.ribbonOrSpawnPerUnit) {
                unsupportedModules++;
                continue;
            }
            if (ce.missingMesh) {
                missingMeshes++;
                continue;
            }
            if (ce.missingMaterial) {
                missingMaterials++;
                continue;
            }
            if (triggers.size() >= 512) {
                unsupportedModules++;
                continue;
            }
            triggers.add(new Trigger(side, socket, system, ce, relative, when, seed, clock, scope, binding, equipScope));
        }
    }

    private static boolean isAnchorOffscreenBelow(Matrix4f anchor) {
        float negZ = -anchor.m32();
        if (negZ < 0.05f) return true;
        return anchor.m31() / (negZ * TAN_HALF_WEAPON_FOV) < -0.95f;
    }

    void render(PoseStack pose, MultiBufferSource buffers, NzmScorpionFx.AnchorProvider anchors, long now) {
        if (routing == null || data.size() == 0) return;
        if (FRAME_TRACE != null) traceAnchors = anchors;
        syncEquipment(anchors, now);

        ScorpionState.Target singleReload = thirdPerson ? ScorpionState.Target.NONE : NzmScorpionFx.activeSingleReloadTarget();

        Iterator<Trigger> ti = triggers.iterator();
        while (ti.hasNext()) {
            Trigger t = ti.next();
            if (!anchors.sourceToView(t.side, t.socket, anchorScratch)) {
                if (t.clock.finished(now - (long) (t.emitter.maxLifetimeSeconds * 1000.0))) {
                    ti.remove();
                    expired++;
                }
                continue;
            }
            if (t.equipScope && t.side != null
                    && NativeSidePose.blocked(singleReload, t.side)
                    && isAnchorOffscreenBelow(anchorScratch)) {
                // Consume clock births without emitting mid-air world-space trail particles while lowered off-screen
                t.clock.advance(now);
                if (t.clock.finished(now)) ti.remove();
                continue;
            }
            spawnEmitter(t, anchorScratch, anchors.sourceUnitScale(t.side), now);
            if (t.clock.finished(now)) ti.remove();
        }

        liveScratch.clear();
        RenderType lineTypeCached = null;
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 camPos = camera.getPosition();
        Quaternionf invCamRot = new Quaternionf(camera.rotation()).conjugate();

        Iterator<Particle> iterator = particles.iterator();
        while (iterator.hasNext()) {
            Particle p = iterator.next();
            float age = (now - p.birth) / 1000f;
            if (age >= p.lifetime) {
                iterator.remove();
                expired++;
                continue;
            }
            if (age < 0f) continue;

            Matrix4f frame = borrowFrameMatrix(liveScratch.size());
            if (p.local) {
                if (!anchors.sourceToView(p.side, p.socket, frame)) continue;
                if (!thirdPerson && p.scope.startsWith("equip:") && p.side != null
                        && NativeSidePose.blocked(singleReload, p.side)
                        && isAnchorOffscreenBelow(frame)) {
                    continue;
                }
                if (FRAME_TRACE != null) FRAME_TRACE.sourceFrame(p, frame);
                frame.mul(p.relative);
            } else {
                Vec3 delta = p.cameraPosition.subtract(camPos);
                frame.rotation(invCamRot)
                        .translate((float) delta.x, (float) delta.y, (float) delta.z)
                        .rotate(p.cameraRotation)
                        .mul(p.bornFrame);
            }

            RenderType type;
            if (p.emitter.lineTranslucent) {
                if (lineTypeCached == null) lineTypeCached = ScorpionLineMaterial.renderType();
                type = lineTypeCached;
            } else {
                type = p.emitter.spriteRenderType();
            }
            if (type == null) continue;
            liveScratch.add(new PendingDraw(p, frame, age, type, p.emitter.bucketOrder));
        }

        if (!liveScratch.isEmpty()) {
            for (List<PendingDraw> b : opaqueBatches.values()) b.clear();
            for (List<PendingDraw> b : translucentBatches.values()) b.clear();
            for (List<PendingDraw> b : additiveBatches.values()) b.clear();
            for (List<PendingDraw> b : refractBatches.values()) b.clear();

            for (PendingDraw item : liveScratch) {
                Map<RenderType, List<PendingDraw>> target = item.bucketOrder == 0 ? opaqueBatches
                        : (item.bucketOrder == 2 ? additiveBatches : (item.bucketOrder == 3 ? refractBatches : translucentBatches));
                target.computeIfAbsent(item.type, k -> new ArrayList<>()).add(item);
            }
            drawGroup(opaqueBatches, pose, buffers, now);
            drawGroup(translucentBatches, pose, buffers, now);
            drawGroup(additiveBatches, pose, buffers, now);
            drawGroup(refractBatches, pose, buffers, now);
        }
        if (buffers instanceof MultiBufferSource.BufferSource source) {
            for (RenderType type : usedTypes) source.endBatch(type);
        }
        usedTypes.clear();
    }

    private void drawGroup(Map<RenderType, List<PendingDraw>> group, PoseStack pose, MultiBufferSource buffers, long now) {
        for (var batch : group.entrySet()) {
            List<PendingDraw> list = batch.getValue();
            if (list.isEmpty()) continue;
            RenderType rt = batch.getKey();
            for (PendingDraw item : list) {
                draw(item.particle, item.frame, pose, buffers, item.age, now, rt);
                drawn++;
            }
        }
    }

    private void spawnEmitter(Trigger trigger, Matrix4f anchor, float unitScale, long now) {
        CompiledEmitter ce = trigger.emitter;
        if (!ce.enabled || ce.silentAuxiliary || ce.silentMaterial || ce.missingMesh || ce.missingMaterial) return;

        long beforeDropped = trigger.clock.dropped();
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 camPos = camera.getPosition();
        Quaternionf camRot = camera.rotation();

        for (ScorpionEmitterClock.Birth bornAt : trigger.clock.advance(now)) {
            long birth = bornAt.at(), seed = bornAt.seed();
            float life = ScorpionDistribution.scalar(object(object(ce.modules, "ParticleModuleLifetime"), "Lifetime"),
                    bornAt.emitterSeconds(), new Random(seed).nextFloat(), 1f);
            if (life <= 0f || now - birth >= life * 1000f) {
                expired++;
                continue;
            }
            if (particles.size() >= 8192) {
                unsupportedModules++;
                continue;
            }
            Matrix4f born = new Matrix4f(anchor).mul(trigger.relative);
            boolean local = ce.localSpace;
            ScorpionCameraOffset cameraOffset = null;
            if (ce.hasCameraOffset) {
                if (local || Float.isFinite(unitScale) && unitScale > 0f) {
                    Vector3f component = born.getScale(new Vector3f());
                    float componentScale = local ? 1f : Math.max(component.x, Math.max(component.y, component.z)) / unitScale;
                    cameraOffset = new ScorpionCameraOffset(object(ce.modules, "ParticleModuleCameraOffset"),
                            local, componentScale, (now - birth) / 1000f / life,
                            new Random(seed ^ 0x43414d455241L).nextFloat(), now);
                } else {
                    unsupportedModules++;
                }
            }
            Particle particle = new Particle(trigger.side, trigger.socket, ce, trigger.relative,
                    birth - (long) (bornAt.emitterSeconds() * 1000f), birth, life, seed,
                    local, born, camPos, new Quaternionf(camRot),
                    trigger.scope, bornAt.emitterSeconds(), trigger.binding, cameraOffset, unitScale);
            particles.add(particle);
            if (FRAME_TRACE != null) {
                FRAME_TRACE.register(particle, trigger, anchor, data, thirdPerson, now);
            }
        }
        unsupportedModules += trigger.clock.dropped() - beforeDropped;
    }

    private void draw(Particle p, Matrix4f frame, PoseStack pose, MultiBufferSource buffers, float age, long now, RenderType type) {
        CompiledEmitter ce = p.emitter;
        JsonObject mods = ce.modules;
        Random r = new Random(p.seed);
        float t = age / p.lifetime;
        Vector3f position = vec(mods, "ParticleModuleLocation", "StartLocation", p.emitterSeconds, r.nextFloat(), new Vector3f());
        if (ce.inheritedLocationDirect != null) {
            position.add(ScorpionDistribution.vector(ce.inheritedLocationDirect, p.emitterSeconds, r.nextFloat(), new Vector3f()));
        }
        if (mods.has("ParticleModuleLocationDirect")) {
            position.add(vec(mods, "ParticleModuleLocationDirect", "Location", p.emitterSeconds, r.nextFloat(), new Vector3f()));
        }
        Vector3f velocity = vec(mods, "ParticleModuleVelocity", "StartVelocity", p.emitterSeconds, r.nextFloat(), new Vector3f());

        if (mods.has("ParticleModuleLocationPrimitiveSphere")) {
            JsonObject sph = object(mods, "ParticleModuleLocationPrimitiveSphere");
            position.add(ScorpionDistribution.vector(object(sph, "StartLocation"), p.emitterSeconds, r.nextFloat(), new Vector3f()));
            float rad = ScorpionDistribution.scalar(object(sph, "StartRadius"), p.emitterSeconds, r.nextFloat(), 0f);
            float z = r.nextFloat() * 2f - 1f, phi = r.nextFloat() * (float) (2 * Math.PI), xy = (float) Math.sqrt(Math.max(0f, 1f - z * z));
            Vector3f dir = new Vector3f(xy * (float) Math.cos(phi), xy * (float) Math.sin(phi), z);
            float scaleR = (sph.has("SurfaceOnly") && sph.get("SurfaceOnly").getAsBoolean()) ? 1f : (float) Math.cbrt(r.nextFloat());
            position.fma(rad * scaleR, dir);
            if (sph.has("Velocity") && sph.get("Velocity").getAsBoolean()) {
                velocity.fma(ScorpionDistribution.scalar(object(sph, "VelocityScale"), p.emitterSeconds, r.nextFloat(), 1f) * rad * scaleR, dir);
            }
        }
        JsonObject cyl = mods.has("ParticleModuleLocationPrimitiveCylinder")
                ? object(mods, "ParticleModuleLocationPrimitiveCylinder")
                : (mods.has("ParticleModuleLocationPrimitiveCylinder_Seeded")
                        ? object(mods, "ParticleModuleLocationPrimitiveCylinder_Seeded") : null);
        if (cyl != null) {
            position.add(ScorpionDistribution.vector(object(cyl, "StartLocation"), p.emitterSeconds, r.nextFloat(), new Vector3f()));
            float rad = ScorpionDistribution.scalar(object(cyl, "StartRadius"), p.emitterSeconds, r.nextFloat(), 0f);
            float height = ScorpionDistribution.scalar(object(cyl, "StartHeight"), p.emitterSeconds, r.nextFloat(), 0f);
            float rr = (cyl.has("SurfaceOnly") && cyl.get("SurfaceOnly").getAsBoolean()) ? rad : rad * (float) Math.sqrt(r.nextFloat());
            float theta = r.nextFloat() * (float) (2 * Math.PI);
            float c1 = rr * (float) Math.cos(theta), c2 = rr * (float) Math.sin(theta), hh = (r.nextFloat() - 0.5f) * height;
            String axis = str(cyl, "HeightAxis");
            Vector3f radDir;
            if (axis.endsWith("_X")) {
                position.add(hh, c1, c2);
                radDir = new Vector3f(0, c1, c2);
            } else if (axis.endsWith("_Y")) {
                position.add(c1, hh, c2);
                radDir = new Vector3f(c1, 0, c2);
            } else {
                position.add(c1, c2, hh);
                radDir = new Vector3f(c1, c2, 0);
            }
            if (cyl.has("Velocity") && cyl.get("Velocity").getAsBoolean() && radDir.lengthSquared() > 1e-8f) {
                radDir.normalize();
                velocity.fma(ScorpionDistribution.scalar(object(cyl, "VelocityScale"), p.emitterSeconds, r.nextFloat(), 1f) * rr, radDir);
            }
        }
        if (mods.has("ParticleModuleVelocityCone")) {
            JsonObject cone = object(mods, "ParticleModuleVelocityCone");
            float angleRaw = ScorpionDistribution.scalar(object(cone, "Angle"), p.emitterSeconds, r.nextFloat(), 0f);
            float angleRad = angleRaw <= 1f ? angleRaw * (float) Math.PI : (float) Math.toRadians(angleRaw);
            float speed = ScorpionDistribution.scalar(object(cone, "Velocity"), p.emitterSeconds, r.nextFloat(), 0f);
            Vector3f dir = ScorpionDistribution.xyz(object(cone, "Direction"), new Vector3f(0, 0, 1));
            if (dir.lengthSquared() < 1e-8f) dir.set(0, 0, 1);
            else dir.normalize();
            Vector3f ortho = Math.abs(dir.x) < 0.9f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
            Vector3f uAxis = new Vector3f(dir).cross(ortho).normalize(), vAxis = new Vector3f(dir).cross(uAxis).normalize();
            float cosA = 1f - r.nextFloat() * (1f - (float) Math.cos(angleRad)), sinA = (float) Math.sqrt(Math.max(0f, 1f - cosA * cosA)), phi = r.nextFloat() * (float) (2 * Math.PI);
            Vector3f coneDir = new Vector3f(dir).mul(cosA).fma(sinA * (float) Math.cos(phi), uAxis).fma(sinA * (float) Math.sin(phi), vAxis);
            velocity.fma(speed, coneDir);
        }
        Vector3f velDisp = new Vector3f(velocity).mul(age);
        if (mods.has("ParticleModuleVelocityOverLifetime")) {
            JsonObject volDist = object(object(mods, "ParticleModuleVelocityOverLifetime"), "VelOverLife");
            float volRand = r.nextFloat();
            Vector3f velIntegral = integrateVectorCurve(volDist, t, volRand, 16);
            velDisp.set(velocity).mul(velIntegral).mul(p.lifetime);
            velocity.mul(ScorpionDistribution.vector(volDist, t, volRand, new Vector3f(1)));
        }
        Vector3f accel = vec(mods, "ParticleModuleAcceleration", "Acceleration", 0, r.nextFloat(), new Vector3f());
        if (mods.has("ParticleModuleAccelerationConstant")) {
            accel.add(ScorpionDistribution.xyz(object(object(mods, "ParticleModuleAccelerationConstant"), "Acceleration"), new Vector3f()));
        }
        float drag = mods.has("ParticleModuleAccelerationDrag")
                ? ScorpionDistribution.scalar(object(object(mods, "ParticleModuleAccelerationDrag"), "DragCoefficientRaw"), t, r.nextFloat(), 0f) : 0f;
        float dispFactor = (drag > 1e-4f && age > 1e-4f) ? (float) ((1.0 - Math.exp(-drag * age)) / (drag * age)) : 1f;
        position.fma(dispFactor, velDisp).fma(0.5f * age * age * dispFactor, accel);

        if (ce.hasOrbit) {
            JsonObject orb = object(mods, "ParticleModuleOrbit");
            Vector3f orbOffset = ScorpionDistribution.vector(object(orb, "OffsetAmount"), t, r.nextFloat(), new Vector3f());
            Vector3f orbRot0 = ScorpionDistribution.vector(object(orb, "RotationAmount"), p.emitterSeconds, r.nextFloat(), new Vector3f());
            Vector3f orbRate = ScorpionDistribution.vector(object(orb, "RotationRateAmount"), t, r.nextFloat(), new Vector3f());
            Vector3f orbAng = orbRot0.fma(age, orbRate).mul((float) (2.0 * Math.PI));
            orbOffset.rotateX(orbAng.x).rotateY(orbAng.y).rotateZ(orbAng.z);
            position.add(orbOffset);
        }

        Vector3f sourcePosition = new Vector3f(position);
        if (p.cameraOffset != null) {
            float offset = p.cameraOffset.renderedValue(now, t, new Random(p.seed ^ 0x43414d455241L).nextFloat());
            if (p.local && (!Float.isFinite(frame.determinant3x3()) || frame.determinant3x3() == 0f)) {
                frame.transformPosition(position);
            } else {
                position = ScorpionCameraOffset.viewPosition(frame, sourcePosition, p.local, p.unitScale, offset);
            }
        } else {
            frame.transformPosition(position);
        }

        Vector3f size = vec(mods, "ParticleModuleSize", "StartSize", p.emitterSeconds, r.nextFloat(), new Vector3f(1f));
        // UE4 LockedAxes EDVLF_XYZ / EDVLF_YZ exports Y=0 / Z=0 in MinValueVec; propagate locked components
        if (size.y == 0f) size.y = size.x;
        if (size.z == 0f) size.z = size.y;
        size.mul(vec(mods, "ParticleModuleSizeMultiplyLife", "LifeMultiplier", t, r.nextFloat(), new Vector3f(1f)));
        if (mods.has("ParticleModuleSizeScale")) {
            Vector3f sizeScale = vec(mods, "ParticleModuleSizeScale", "SizeScale", t, r.nextFloat(), new Vector3f(1f));
            if (sizeScale.y == 0f) sizeScale.y = sizeScale.x;
            if (sizeScale.z == 0f) sizeScale.z = sizeScale.y;
            size.mul(sizeScale);
        }

        Vector3f color = vec(mods, "ParticleModuleColor", "StartColor", p.emitterSeconds, r.nextFloat(), new Vector3f(1f));
        float alpha = scalar(mods, "ParticleModuleColor", "StartAlpha", p.emitterSeconds, r.nextFloat(), 1f);
        if (mods.has("ParticleModuleColorOverLife")) {
            color = vec(mods, "ParticleModuleColorOverLife", "ColorOverLife", t, r.nextFloat(), new Vector3f(1f));
            alpha = scalar(mods, "ParticleModuleColorOverLife", "AlphaOverLife", t, r.nextFloat(), 1f);
        }
        JsonObject colorScale = object(mods, "ParticleModuleColorScaleOverLife");
        float scaleTime = colorScale.has("bEmitterTime") && colorScale.get("bEmitterTime").getAsBoolean()
                ? age + (p.birth - p.emitterStart) / 1000f : t;
        color.mul(ScorpionDistribution.vector(object(colorScale, "ColorScaleOverLife"), scaleTime, r.nextFloat(), new Vector3f(1f)));
        alpha *= ScorpionDistribution.scalar(object(colorScale, "AlphaScaleOverLife"), scaleTime, r.nextFloat(), 1f);

        float rotRate = scalar(mods, "ParticleModuleRotationRate", "StartRotationRate", p.emitterSeconds, r.nextFloat(), 0f);
        if (mods.has("ParticleModuleRotationRateMultiplyLife")) {
            rotRate *= scalar(mods, "ParticleModuleRotationRateMultiplyLife", "LifeMultiplier", t, r.nextFloat(), 1f);
        }
        float rotation = (scalar(mods, "ParticleModuleRotation", "StartRotation", p.emitterSeconds, r.nextFloat(), 0f) + age * rotRate)
                * (float) (2.0 * Math.PI);
        float scale = frame.getScale(new Vector3f()).length() / (float) Math.sqrt(3.0);
        float w = size.x * scale * 0.5f, h = size.y * scale * 0.5f;
        if (!ce.isMesh && "PSA_Square".equals(ce.screenAlignment)) h = w;
        if (h == 0f) h = w;
        float sin = (float) Math.sin(rotation), cos = (float) Math.cos(rotation);

        usedTypes.add(type);
        VertexConsumer v = buffers.getBuffer(type);
        if (FRAME_TRACE != null) FRAME_TRACE.record(p, frame, pose, sourcePosition, position, now, traceAnchors);

        float hdr = Math.max(1f, Math.max(color.x, Math.max(color.y, color.z)));
        hdr = (float) Math.ceil(hdr * 16f) / 16f;
        color.div(hdr);
        int gain = Math.min(32767, Math.round(hdr * 16f));

        if (ce.isMesh) {
            if (ce.compiledMesh == null) return;
            Vector3f angles = ScorpionDistribution.vector(object(ce.meshModule, "RollPitchYawRange"),
                    p.emitterSeconds, r.nextFloat(), new Vector3f()).mul((float) (Math.PI / 180.0));
            Vector3f initial = vec(mods, "ParticleModuleMeshRotation", "StartRotation", p.emitterSeconds, r.nextFloat(), new Vector3f());
            Vector3f spin = vec(mods, "ParticleModuleMeshRotationRate", "StartRotationRate", p.emitterSeconds, r.nextFloat(), new Vector3f());
            Vector3f spinStep = new Vector3f(spin).mul(age);
            if (mods.has("ParticleModuleMeshRotationRateMultiplyLife")) {
                JsonObject multDist = object(object(mods, "ParticleModuleMeshRotationRateMultiplyLife"), "LifeMultiplier");
                Vector3f rotIntegral = integrateVectorCurve(multDist, t, r.nextFloat(), 8);
                spinStep.set(spin).mul(rotIntegral).mul(p.lifetime);
            }
            if (mods.has("ParticleModuleMeshRotationRateOverLife")) {
                JsonObject overDist = object(object(mods, "ParticleModuleMeshRotationRateOverLife"), "RotRate");
                spinStep.add(integrateVectorCurve(overDist, t, r.nextFloat(), 8).mul(p.lifetime));
            }
            angles.add(initial.add(spinStep).mul((float) (2.0 * Math.PI)));
            Matrix4f transform = new Matrix4f(frame).translate(sourcePosition)
                    .rotateXYZ(angles.x, angles.y, angles.z).scale(size);
            transform.setTranslation(position);
            if (ce.cameraFacingMesh) {
                Matrix4f facing = ScorpionMeshFacingCandidate.orient(frame, position, angles, size,
                        Minecraft.getInstance().gameRenderer.getMainCamera().rotation(),
                        rotation, ce.cameraFacingOption, ce.faceCameraDirection);
                if (facing != null) {
                    transform = facing;
                }
            }
            int overlayLow = 33, overlayHigh = 0, lightLow = gain, lightHigh = 0;
            float drawAlpha = alpha;
            if (ce.lineTranslucent) {
                drawAlpha = clamp(alpha);
                int alphaBits = Float.floatToRawIntBits(drawAlpha), ageBits = Float.floatToRawIntBits(age);
                overlayLow = alphaBits & 0xFFFF;
                overlayHigh = (alphaBits >>> 16) & 0xFFFF;
                lightLow = ageBits & 0xFFFF;
                lightHigh = (ageBits >>> 16) & 0xFFFF;
            }
            if (ce.shatter != null) {
                ce.compiledMesh.drawShattered(transform, v, t, p.lifetime,
                        ce.shatter.burstScale, ce.shatter.slowMoSpeed, ce.shatter.exitSpeed,
                        ce.shatter.cameraDrift, ce.shatter.spinRate,
                        color.x, color.y, color.z, drawAlpha, overlayLow, overlayHigh, lightLow, lightHigh,
                        ce.shatter.thicknessScale, ce.screenRefract);
            } else {
                ce.compiledMesh.draw(transform, v, color.x, color.y, color.z, drawAlpha, overlayLow, overlayHigh, lightLow, lightHigh);
            }
            return;
        }

        int cols = ce.cols;
        int rows = ce.rows;
        int totalCells = cols * rows;
        int index;
        float mix;
        if (totalCells > 1 && (ce.randomSubUv || !ce.hasAuthoredSubUv)) {
            long subHash = p.seed ^ 0x5355425556L;
            subHash = (subHash ^ (subHash >>> 30)) * 0xbf58476d1ce4e5b9L;
            subHash = (subHash ^ (subHash >>> 27)) * 0x94d049bb133111ebL;
            subHash = subHash ^ (subHash >>> 31);
            index = Math.floorMod(subHash, totalCells);
            mix = 0f;
        } else {
            float sub = scalar(mods, "ParticleModuleSubUV", "SubImageIndex", t, r.nextFloat(), 0f);
            index = Math.min(totalCells - 1, Math.max(0, (int) sub));
            mix = Math.max(0f, Math.min(1f, sub - index));
        }
        float[][] corners = ScorpionSpritePivot.corners(w, h, mods);
        String lockAxis = ce.lockAxis;
        if ("EPAL_X".equals(lockAxis) || "EPAL_Y".equals(lockAxis) || "EPAL_Z".equals(lockAxis)) {
            Vector3f bx = frame.getColumn(0, new Vector3f()), by = frame.getColumn(1, new Vector3f()), bz = frame.getColumn(2, new Vector3f());
            if (bx.lengthSquared() > 1e-8f) bx.normalize(); else bx.set(1, 0, 0);
            if (by.lengthSquared() > 1e-8f) by.normalize(); else by.set(0, 1, 0);
            if (bz.lengthSquared() > 1e-8f) bz.normalize(); else bz.set(0, 0, 1);
            Vector3f uAxis = "EPAL_X".equals(lockAxis) ? by : bx;
            Vector3f vAxis = "EPAL_Z".equals(lockAxis) ? by : bz;
            for (float[] q : corners) {
                float lx = q[0] * cos - q[1] * sin, ly = q[0] * sin + q[1] * cos;
                v.vertex(identityMatrix, position.x + uAxis.x * lx + vAxis.x * ly,
                                position.y + uAxis.y * lx + vAxis.y * ly,
                                position.z + uAxis.z * lx + vAxis.z * ly)
                        .color(clamp(color.x), clamp(color.y), clamp(color.z), clamp(alpha))
                        .uv((index % cols + q[2]) / cols, (index / cols + q[3]) / rows)
                        .overlayCoords(cols | (rows << 5), index)
                        .uv2(gain, Math.round(mix * 255f))
                        .normal(0, 0, 1)
                        .endVertex();
            }
            return;
        }
        if ("PSA_Velocity".equals(ce.screenAlignment)) {
            psaInstVelScratch.set(velocity).fma(age, accel).mul(dispFactor);
            frame.transformDirection(psaInstVelScratch, psaVelViewScratch);
            boolean validPsaVel = false;
            if (psaVelViewScratch.lengthSquared() >= 1e-8f) {
                psaAxisYScratch.set(psaVelViewScratch).normalize();
                psaToCamScratch.set(-position.x, -position.y, -position.z);
                if (psaToCamScratch.lengthSquared() > 1e-8f) {
                    psaToCamScratch.normalize();
                } else {
                    psaToCamScratch.set(0f, 0f, 1f);
                }
                psaAxisXScratch.set(psaAxisYScratch).cross(psaToCamScratch);
                if (psaAxisXScratch.lengthSquared() >= 1e-6f) {
                    psaAxisXScratch.normalize();
                    validPsaVel = true;
                    for (float[] q : corners) {
                        float lx = q[0] * cos - q[1] * sin, ly = q[0] * sin + q[1] * cos;
                        v.vertex(identityMatrix,
                                        position.x + psaAxisXScratch.x * lx + psaAxisYScratch.x * ly,
                                        position.y + psaAxisXScratch.y * lx + psaAxisYScratch.y * ly,
                                        position.z + psaAxisXScratch.z * lx + psaAxisYScratch.z * ly)
                                .color(clamp(color.x), clamp(color.y), clamp(color.z), clamp(alpha))
                                .uv((index % cols + q[2]) / cols, (index / cols + q[3]) / rows)
                                .overlayCoords(cols | (rows << 5), index)
                                .uv2(gain, Math.round(mix * 255f))
                                .normal(0, 0, 1)
                                .endVertex();
                    }
                    return;
                }
            }
            if (!validPsaVel && h > w) {
                h = Math.min(h, w);
                corners = ScorpionSpritePivot.corners(w, h, mods);
            }
        }
        for (float[] q : corners) {
            v.vertex(identityMatrix, position.x + q[0] * cos - q[1] * sin, position.y + q[0] * sin + q[1] * cos, position.z)
                    .color(clamp(color.x), clamp(color.y), clamp(color.z), clamp(alpha))
                    .uv((index % cols + q[2]) / cols, (index / cols + q[3]) / rows)
                    .overlayCoords(cols | (rows << 5), index)
                    .uv2(gain, Math.round(mix * 255f))
                    .normal(0, 0, 1)
                    .endVertex();
        }
    }

    private static float clamp(float x) {
        return Math.max(0f, Math.min(1f, x));
    }

    /** Bounded opt-in CPU submission trace; never claims to read final GPU uniforms. */
    private static final class FrameTrace {
        private final Path directory, file;
        private final String session;
        private final Map<String, JsonObject> shots = new LinkedHashMap<>();
        private final IdentityHashMap<Particle, JsonObject> origins = new IdentityHashMap<>();
        private final Map<String, Particle> representatives = new HashMap<>();
        private final Set<String> sampled = new HashSet<>();
        private final Map<String, Integer> counts = new HashMap<>();
        private boolean disabled;
        private int lines;

        private FrameTrace(Path directory, String session) {
            this.directory = directory;
            this.file = directory.resolve("fx-frame-trace.jsonl");
            this.session = session;
        }

        static Path allowed(String value) throws java.io.IOException {
            if (value == null || value.isBlank()) return null;
            String allowedRoot = System.getProperty("tml.probe.dir", "");
            if (allowedRoot.isBlank()) return null;
            Path root = Path.of(allowedRoot).toRealPath();
            Path supplied = Path.of(value).toAbsolutePath().normalize(), candidate = supplied.toRealPath();
            if (!candidate.equals(supplied) || !root.equals(candidate.getParent()) || !Files.isDirectory(candidate)
                    || !candidate.getFileName().toString().matches("session-[0-9]{8}-[0-9]{6}-[0-9a-f]{6}")) return null;
            return candidate;
        }

        static FrameTrace open() {
            try {
                String value = System.getProperty("tml.scorpion.probeDir", "");
                if (value.isBlank()) return null;
                Path dir = allowed(value);
                if (dir == null) return null;
                String session = UUID.fromString(System.getProperty("tml.scorpion.probeSession", "")).toString();
                return new FrameTrace(dir, session);
            } catch (Exception ignored) {
                return null;
            }
        }

        private static String key(ScorpionState.Side side, long when, long serial, boolean third) {
            return side + ":" + when + ":" + serial + ":" + third;
        }

        void arm(NzmScorpionFx.Shot shot, long when, boolean third) {
            if (disabled || shots.size() >= 12) return;
            String key = key(shot.side(), when, shot.serial(), third);
            JsonObject meta = new JsonObject();
            meta.addProperty("skin", shot.skinId());
            meta.addProperty("mode", shot.mode().name());
            meta.addProperty("side", shot.side().name());
            meta.addProperty("firedAtMs", when);
            meta.addProperty("serial", shot.serial());
            meta.addProperty("thirdPerson", third);
            shots.putIfAbsent(key, meta);
        }

        void register(Particle p, Trigger t, Matrix4f anchor, JsonObject data, boolean third, long now) {
            if (disabled || !p.scope.startsWith("event:")) return;
            String[] parts = p.scope.split(":");
            if (parts.length < 4) return;
            String key = parts[1] + ":" + parts[2] + ":" + parts[3] + ":" + third;
            JsonObject shot = shots.get(key);
            if (shot == null) return;
            String systemName = "";
            for (var e : object(data, "systems").entrySet()) {
                if (e.getValue() == t.system.rawSystem()) {
                    systemName = e.getKey();
                    break;
                }
            }
            int emitterIndex = -1;
            JsonArray emitters = array(t.system.rawSystem(), "emitters");
            for (int i = 0; i < emitters.size(); i++) {
                if (emitters.get(i) == t.emitter.rawEmitter) {
                    emitterIndex = i;
                    break;
                }
            }
            String repKey = key + "#" + systemName + "#" + emitterIndex;
            if (representatives.putIfAbsent(repKey, p) != null) return;
            JsonObject meta = shot.deepCopy();
            meta.addProperty("repKey", repKey);
            meta.addProperty("system", systemName);
            meta.addProperty("emitterIndex", emitterIndex);
            meta.addProperty("socket", p.socket);
            meta.addProperty("local", p.local);
            meta.addProperty("birthMs", p.birth);
            meta.addProperty("registeredAtMs", now);
            meta.add("spawnAnchor", matrix(anchor));
            origins.put(p, meta);
        }

        void sourceFrame(Particle p, Matrix4f source) {
            JsonObject meta = origins.get(p);
            if (meta != null) meta.add("liveSourceToView", matrix(source));
        }

        void record(Particle p, Matrix4f frame, PoseStack pose, Vector3f sourcePos, Vector3f position,
                    long now, NzmScorpionFx.AnchorProvider anchors) {
            if (disabled || lines >= 240) return;
            JsonObject meta = origins.get(p);
            if (meta == null) return;
            String key = meta.get("repKey").getAsString();
            int seen = counts.getOrDefault(key, 0);
            if (seen >= 6) return;
            long ageMs = now - p.birth;
            int bucket = ageMs < 8 ? 0 : ageMs < 25 ? 1 : ageMs < 60 ? 2 : ageMs < 120 ? 3 : 4;
            if (!sampled.add(key + ":" + bucket)) return;
            try {
                if (allowed(directory.toString()) == null) {
                    disabled = true;
                    return;
                }
                JsonObject row = meta.deepCopy();
                row.addProperty("session", session);
                row.addProperty("nowMs", now);
                row.addProperty("ageMs", ageMs);
                row.add("particleSourceCm", vector(sourcePos));
                row.add("submittedPosition", vector(position));
                row.add("particleFrame", matrix(frame));
                row.add("poseStack", matrix(pose.last().pose()));
                Matrix4f muzzle = new Matrix4f();
                if (anchors != null && anchors.muzzleToView(p.side, muzzle)) row.add("currentMuzzleToView", matrix(muzzle));
                Matrix4f mv = new Matrix4f(RenderSystem.getModelViewMatrix()),
                        projection = new Matrix4f(RenderSystem.getProjectionMatrix());
                row.add("renderSystemModelView", matrix(mv));
                row.add("renderSystemProjection", matrix(projection));
                row.add("clipProjectionOnly", clip(projection, position));
                row.add("clipWithModelView", clip(new Matrix4f(projection).mul(mv), position));
                row.add("clipPoseThenModelView", clip(new Matrix4f(projection).mul(mv).mul(pose.last().pose()), position));
                Files.writeString(file, row + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS);
                lines++;
                counts.put(key, seen + 1);
            } catch (Exception ignored) {
                disabled = true;
                origins.clear();
            }
        }

        private static JsonArray numbers(double... values) {
            JsonArray a = new JsonArray();
            for (double value : values) {
                if (Double.isFinite(value)) a.add(value);
                else a.add(JsonNull.INSTANCE);
            }
            return a;
        }

        private static JsonArray vector(Vector3f v) {
            return numbers(v.x, v.y, v.z);
        }

        private static JsonArray matrix(Matrix4f m) {
            JsonArray a = new JsonArray();
            for (int r = 0; r < 4; r++) {
                for (int c = 0; c < 4; c++) {
                    float v = m.get(c, r);
                    if (Float.isFinite(v)) a.add(v);
                    else a.add(JsonNull.INSTANCE);
                }
            }
            return a;
        }

        private static JsonArray clip(Matrix4f m, Vector3f p) {
            Vector4f v = m.transform(new Vector4f(p, 1f));
            return numbers(v.x, v.y, v.z, v.w);
        }
    }

    private static String packageName(JsonObject ref) {
        return ExGunFxProfile.get().normalizePackagePath(str(ref, "ObjectPath").split("\\.")[0]);
    }

    private static Vector3f vec(JsonObject p, String type, String field, float time, float random, Vector3f fallback) {
        return ScorpionDistribution.vector(object(object(p, type), field), time, random, fallback);
    }

    private static float scalar(JsonObject p, String type, String field, float time, float random, float fallback) {
        return ScorpionDistribution.scalar(object(object(p, type), field), time, random, fallback);
    }

    private static Vector3f integrateVectorCurve(JsonObject dist, float tEnd, float random, int steps) {
        if (tEnd <= 0f) return new Vector3f();
        if (dist == null || dist.size() == 0) return new Vector3f(tEnd);
        Vector3f sum = new Vector3f();
        Vector3f sample = new Vector3f(1f);
        float dt = tEnd / steps;
        for (int i = 0; i < steps; i++) {
            float u = (i + 0.5f) * dt;
            sum.add(ScorpionDistribution.vector(dist, u, random, sample));
        }
        return sum.mul(dt);
    }

    static JsonObject buildModuleMap(JsonObject emitter) {
        JsonObject map = new JsonObject();
        for (JsonElement el : array(emitter, "modules")) {
            JsonObject m = el.getAsJsonObject(), properties = object(m, "Properties");
            String type = str(m, "Type");
            if (type.endsWith("_Seeded")) {
                type = type.substring(0, type.length() - 7);
            }
            if (!type.equals("ParticleModuleRequired")
                    && properties.has("bEnabled") && !properties.get("bEnabled").getAsBoolean()) {
                continue;
            }
            map.add(type, properties);
        }
        return map;
    }

    private static Matrix4f relative(JsonObject t) {
        Vector3f pos = ScorpionDistribution.xyz(object(t, "Translation"), new Vector3f()),
                scale = ScorpionDistribution.xyz(object(t, "Scale3D"), new Vector3f(1f));
        JsonObject q = object(t, "Rotation");
        return new Matrix4f().translationRotateScale(pos,
                new Quaternionf((float) number(q, "X", 0), (float) number(q, "Y", 0),
                        (float) number(q, "Z", 0), (float) number(q, "W", 1)),
                scale);
    }

    void sourceVariable(String tag, int value) {
        if (stateRouting != null) stateRouting.sourceVariable(tag, value);
    }

    int sourceVariableValue(String tag, int fallback) {
        return stateRouting != null ? stateRouting.value(tag, fallback) : fallback;
    }

    void clear() {
        for (Trigger t : triggers) t.clock.cancel();
        particles.clear();
        triggers.clear();
        usedTypes.clear();
        liveScratch.clear();
        targetTagState.clear();
        walkTargetTagState.clear();
        equipmentBindings.clear();
        if (stateRouting != null) stateRouting.clear();
        skin = null;
    }

    long missingMaterials() { return missingMaterials; }
    long missingMeshes() { return missingMeshes; }
    long unsupported() { return unsupportedModules; }
    long drawn() { return drawn; }
    long expired() { return expired; }
}
