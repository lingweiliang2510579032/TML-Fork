package com.example.taczmeshloader.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * Target-directed Beam emitter system ({@code type: "beam"}).
 *
 * <p>Supports source socket/bone -> target socket/bone, fixed world/local offset,
 * or client block+entity raycast hit point ({@code beam_range}), with multi-segment
 * noise/jitter ({@code waves}, {@code jitter}, {@code frequency}),
 * {@code width_start}/{@code width_end} taper, UV scroll/tiling, and color/alpha
 * evaluation over both beam length and particle lifetime.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class FxBeamRenderer {

    private FxBeamRenderer() {}

    public enum TargetMode {
        AUTO,
        BONE,
        OFFSET,
        RAYCAST,
        LENGTH
    }

    public enum UvMode {
        CONTINUOUS,
        PER_SEGMENT,
        WORLD_TILE
    }

    public static final class Config {
        public final TargetMode targetMode;
        public final String targetBone;
        public final float[] targetOffset;
        public final boolean hasTargetOffset;
        public final String targetSpace;
        public final float range;
        public final boolean trackTarget;
        public final int segments;
        public final float waves;
        public final float jitter;
        public final float frequency;
        public final float widthStart;
        public final float widthEnd;
        public final @Nullable FxCurveEvaluator widthCurve;
        public final @Nullable FxCurveEvaluator colorCurve;
        public final @Nullable FxCurveEvaluator alphaCurve;
        public final float uvScrollU;
        public final float uvScrollV;
        public final float uvTile;
        public final UvMode uvMode;
        public final boolean cross;
        public final float taperEnds;

        public Config(TargetMode targetMode, String targetBone, float[] targetOffset,
                      boolean hasTargetOffset, String targetSpace, float range, boolean trackTarget,
                      int segments, float waves, float jitter, float frequency,
                      float widthStart, float widthEnd,
                      @Nullable FxCurveEvaluator widthCurve,
                      @Nullable FxCurveEvaluator colorCurve,
                      @Nullable FxCurveEvaluator alphaCurve,
                      float uvScrollU, float uvScrollV, float uvTile, UvMode uvMode,
                      boolean cross, float taperEnds) {
            this.targetMode = targetMode;
            this.targetBone = targetBone;
            this.targetOffset = targetOffset;
            this.hasTargetOffset = hasTargetOffset;
            this.targetSpace = targetSpace;
            this.range = range;
            this.trackTarget = trackTarget;
            this.segments = Math.max(1, Math.min(128, segments));
            this.waves = waves;
            this.jitter = jitter;
            this.frequency = frequency;
            this.widthStart = widthStart;
            this.widthEnd = widthEnd;
            this.widthCurve = widthCurve;
            this.colorCurve = colorCurve;
            this.alphaCurve = alphaCurve;
            this.uvScrollU = uvScrollU;
            this.uvScrollV = uvScrollV;
            this.uvTile = uvTile;
            this.uvMode = uvMode;
            this.cross = cross;
            this.taperEnds = taperEnds;
        }

        public static Config parse(JsonObject o, float legacyLength, int legacySegments, float presetScale) {
            JsonObject b = o.has("beam") && o.get("beam").isJsonObject() ? o.getAsJsonObject("beam") : null;

            String modeStr = str(b, o, "target_mode", "auto").toLowerCase(java.util.Locale.ROOT);
            TargetMode targetMode = switch (modeStr) {
                case "bone", "socket" -> TargetMode.BONE;
                case "offset", "world_offset", "fixed" -> TargetMode.OFFSET;
                case "raycast", "hit", "aim" -> TargetMode.RAYCAST;
                case "length", "legacy" -> TargetMode.LENGTH;
                default -> TargetMode.AUTO;
            };

            String targetBone = str(b, o, "target_bone", str(b, o, "target_socket", ""));
            float[] targetOffset = {0f, 0f, 0f};
            boolean hasOffset = false;
            JsonElement offEl = pick(b, o, "target_offset");
            if (offEl != null && offEl.isJsonArray() && offEl.getAsJsonArray().size() >= 3) {
                JsonArray a = offEl.getAsJsonArray();
                targetOffset[0] = finite(a.get(0).getAsFloat(), 0f);
                targetOffset[1] = finite(a.get(1).getAsFloat(), 0f);
                targetOffset[2] = finite(a.get(2).getAsFloat(), 0f);
                hasOffset = true;
            }
            String targetSpace = str(b, o, "target_space", "world");

            float range = num(b, o, "beam_range", num(b, o, "range", -1f));
            boolean hasModernTarget = !targetBone.isEmpty() || hasOffset || range > 0f || b != null;
            if (targetMode == TargetMode.AUTO) {
                if (!targetBone.isEmpty()) targetMode = TargetMode.BONE;
                else if (hasOffset) targetMode = TargetMode.OFFSET;
                else if (range > 0f) targetMode = TargetMode.RAYCAST;
                else targetMode = TargetMode.LENGTH;
            }
            if (targetMode == TargetMode.RAYCAST && range <= 0f) {
                range = 64f;
            }

            String trigger = o.has("trigger") && o.get("trigger").isJsonPrimitive()
                    ? o.get("trigger").getAsString() : "shot";
            boolean defaultTrack = targetMode == TargetMode.BONE || "held".equals(trigger) || "always".equals(trigger);
            boolean trackTarget = bool(b, o, "beam_track_target", bool(b, o, "track_target", defaultTrack));

            float waves = Math.max(0f, num(b, o, "waves", num(b, o, "beam_waves", 0f)));
            float jitter = Math.max(0f, num(b, o, "jitter", num(b, o, "beam_jitter", 0f)));
            float frequency = Math.max(0f, num(b, o, "frequency", num(b, o, "beam_frequency", 10f)));

            int defaultSegs = (waves > 0f || jitter > 0f) ? Math.max(8, legacySegments) : legacySegments;
            int segments = (int) num(b, o, "segments", defaultSegs);
            segments = Math.max(1, Math.min(128, segments));

            float wStart = num(b, o, "width_start", num(b, o, "start_width", -1f));
            float wEnd = num(b, o, "width_end", num(b, o, "end_width", -1f));
            if (wStart >= 0f) wStart *= presetScale;
            if (wEnd >= 0f) wEnd *= presetScale;
            if (wStart >= 0f && wEnd < 0f) wEnd = wStart;

            FxCurveEvaluator widthCurve = parseCurve(b, o, "width_curve", "beam_width_curve", 1);
            FxCurveEvaluator colorCurve = parseCurve(b, o, "color_over_length", "beam_color_curve", 3);
            FxCurveEvaluator alphaCurve = parseCurve(b, o, "alpha_over_length", "beam_alpha_curve", 1);

            float uvScrollU = num(b, o, "beam_uv_scroll", num(b, o, "uv_scroll_u", 0f));
            float uvScrollV = num(b, o, "uv_scroll_v", 0f);
            JsonElement scrollEl = pick(b, o, "uv_scroll");
            if (scrollEl != null) {
                if (scrollEl.isJsonPrimitive() && scrollEl.getAsJsonPrimitive().isNumber()) {
                    uvScrollU = finite(scrollEl.getAsFloat(), 0f);
                } else if (scrollEl.isJsonArray() && scrollEl.getAsJsonArray().size() >= 1) {
                    JsonArray sa = scrollEl.getAsJsonArray();
                    uvScrollU = finite(sa.get(0).getAsFloat(), 0f);
                    if (sa.size() >= 2) uvScrollV = finite(sa.get(1).getAsFloat(), 0f);
                }
            }

            float uvTile = Math.max(0.01f, num(b, o, "uv_tile", num(b, o, "beam_uv_tile", 1f)));
            String uvModeStr = str(b, o, "uv_mode", hasModernTarget ? "continuous" : "per_segment")
                    .toLowerCase(java.util.Locale.ROOT);
            UvMode uvMode = switch (uvModeStr) {
                case "per_segment", "segment" -> UvMode.PER_SEGMENT;
                case "world", "world_tile", "distance" -> UvMode.WORLD_TILE;
                default -> UvMode.CONTINUOUS;
            };

            boolean cross = bool(b, o, "cross", bool(b, o, "beam_cross", false));
            float taperEnds = Math.max(0f, Math.min(0.49f, num(b, o, "taper_ends", 0f)));

            return new Config(targetMode, targetBone, targetOffset, hasOffset, targetSpace,
                    range, trackTarget, segments, waves, jitter, frequency,
                    wStart, wEnd, widthCurve, colorCurve, alphaCurve,
                    uvScrollU, uvScrollV, uvTile, uvMode, cross, taperEnds);
        }

        private static JsonElement pick(JsonObject b, JsonObject o, String key) {
            if (b != null && b.has(key)) return b.get(key);
            if (o != null && o.has(key)) return o.get(key);
            return null;
        }

        private static String str(JsonObject b, JsonObject o, String key, String fallback) {
            JsonElement el = pick(b, o, key);
            return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : fallback;
        }

        private static float num(JsonObject b, JsonObject o, String key, float fallback) {
            JsonElement el = pick(b, o, key);
            return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()
                    ? finite(el.getAsFloat(), fallback) : fallback;
        }

        private static boolean bool(JsonObject b, JsonObject o, String key, boolean fallback) {
            JsonElement el = pick(b, o, key);
            return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean()
                    ? el.getAsBoolean() : fallback;
        }

        private static FxCurveEvaluator parseCurve(JsonObject b, JsonObject o, String k1, String k2, int ch) {
            JsonElement el = pick(b, o, k1);
            if (el == null) el = pick(b, o, k2);
            return el == null || el.isJsonNull() ? null : FxCurveEvaluator.parse(el, ch);
        }

        private static float finite(float v, float fallback) {
            return Float.isFinite(v) ? v : fallback;
        }
    }

    public static final class State {
        public double targetX, targetY, targetZ;
        public float dirX, dirY, dirZ;
        public boolean hasTarget;
    }

    @FunctionalInterface
    public interface VertexWriter {
        void vertex(float x, float y, float z, float r, float g, float b, float a, float u, float v);
    }

    private static final int MAX_NODES = 129;
    private static final float[] NX = new float[MAX_NODES];
    private static final float[] NY = new float[MAX_NODES];
    private static final float[] NZ = new float[MAX_NODES];
    private static final float[] SX = new float[MAX_NODES];
    private static final float[] SY = new float[MAX_NODES];
    private static final float[] SZ = new float[MAX_NODES];
    private static final float[] HW = new float[MAX_NODES];
    private static final float[] NR = new float[MAX_NODES];
    private static final float[] NG = new float[MAX_NODES];
    private static final float[] NB = new float[MAX_NODES];
    private static final float[] NA = new float[MAX_NODES];
    private static final float[] NU = new float[MAX_NODES];
    private static final Matrix4f SCRATCH_POSE = new Matrix4f();
    private static final Vector3f SCRATCH_VEC = new Vector3f();

    /** Initializes beam target state at particle spawn. */
    public static void initState(Minecraft mc, FxParticleSource model, Config cfg,
                                 String sourceBone, boolean boneSpace,
                                 double startX, double startY, double startZ, State state) {
        float pt = mc != null ? mc.getTimer().getGameTimeDeltaPartialTick(false) : 1f;
        Vec3 look = mc != null && mc.player != null ? mc.player.getViewVector(pt) : new Vec3(0, 0, -1);
        state.dirX = (float) look.x;
        state.dirY = (float) look.y;
        state.dirZ = (float) look.z;
        state.hasTarget = false;
        resolveTarget(mc, model, cfg, sourceBone, boneSpace, startX, startY, startZ, state);
    }

    /** Updates beam target state each frame when {@code trackTarget} is enabled. */
    public static void updateState(Minecraft mc, FxParticleSource model, Config cfg,
                                   String sourceBone, boolean boneSpace,
                                   double startX, double startY, double startZ, State state) {
        if (!cfg.trackTarget && state.hasTarget) return;
        resolveTarget(mc, model, cfg, sourceBone, boneSpace, startX, startY, startZ, state);
    }

    private static void resolveTarget(Minecraft mc, FxParticleSource model, Config cfg,
                                      String sourceBone, boolean boneSpace,
                                      double startX, double startY, double startZ, State state) {
        switch (cfg.targetMode) {
            case BONE -> {
                if (model != null && !cfg.targetBone.isEmpty()) {
                    Vec3 pos = model.fxBoneWorld(cfg.targetBone,
                            cfg.targetOffset[0], cfg.targetOffset[1], cfg.targetOffset[2], boneSpace, mc);
                    if (pos != null) {
                        state.targetX = pos.x;
                        state.targetY = pos.y;
                        state.targetZ = pos.z;
                        state.hasTarget = true;
                    }
                }
            }
            case OFFSET -> {
                if (model != null && ("bone".equalsIgnoreCase(cfg.targetSpace) || "local".equalsIgnoreCase(cfg.targetSpace))) {
                    if (model.fxBoneWorldPose(sourceBone, mc, 1f, SCRATCH_POSE)) {
                        SCRATCH_VEC.set(cfg.targetOffset[0], cfg.targetOffset[1], cfg.targetOffset[2]);
                        SCRATCH_POSE.transformDirection(SCRATCH_VEC);
                        state.targetX = startX + SCRATCH_VEC.x;
                        state.targetY = startY + SCRATCH_VEC.y;
                        state.targetZ = startZ + SCRATCH_VEC.z;
                        state.hasTarget = true;
                    }
                } else {
                    state.targetX = startX + cfg.targetOffset[0];
                    state.targetY = startY + cfg.targetOffset[1];
                    state.targetZ = startZ + cfg.targetOffset[2];
                    state.hasTarget = true;
                }
            }
            case RAYCAST -> {
                Vec3 hit = raycastWorld(mc, cfg.range);
                if (hit != null) {
                    state.targetX = hit.x;
                    state.targetY = hit.y;
                    state.targetZ = hit.z;
                    state.hasTarget = true;
                }
            }
            case LENGTH, AUTO -> state.hasTarget = false;
        }
    }

    /** Client raycast checking both world block collision and pickable entity bounding boxes. */
    @Nullable
    public static Vec3 raycastWorld(Minecraft mc, float range) {
        if (mc == null || mc.player == null || mc.level == null) return null;
        double maxDist = Math.max(0.5, range);
        float pt = mc.getTimer().getGameTimeDeltaPartialTick(false);
        Vec3 eye = mc.player.getEyePosition(pt);
        Vec3 look = mc.player.getViewVector(pt);
        Vec3 reachEnd = eye.add(look.scale(maxDist));

        BlockHitResult blockHit = mc.level.clip(new ClipContext(
                eye, reachEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        Vec3 bestPos = blockHit.getType() != HitResult.Type.MISS ? blockHit.getLocation() : reachEnd;
        double bestDistSq = eye.distanceToSqr(bestPos);

        AABB searchBox = mc.player.getBoundingBox().expandTowards(look.scale(maxDist)).inflate(1.0);
        List<Entity> candidates = mc.level.getEntities(mc.player, searchBox,
                e -> !e.isSpectator() && e.isPickable());
        for (int i = 0; i < candidates.size(); i++) {
            Entity entity = candidates.get(i);
            float radius = entity.getPickRadius();
            AABB box = entity.getBoundingBox().inflate(radius > 0f ? radius : 0.1f);
            Optional<Vec3> clip = box.clip(eye, bestPos);
            if (clip.isPresent()) {
                double dSq = eye.distanceToSqr(clip.get());
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    bestPos = clip.get();
                }
            } else if (box.contains(eye)) {
                return eye;
            }
        }
        return bestPos;
    }

    /**
     * Generates camera-facing billboard quad strips (and optional cross-strip) for a beam particle.
     * Coordinates {@code (fx, fy, fz)} and {@code camPos} produce camera-relative vertex positions.
     */
    public static void emitBeam(Config cfg, State state, Vec3 camPos,
                                float fx, float fy, float fz,
                                Vector3f camRight, Vector3f camUp,
                                float defaultHalfWidth, float sizeCurveMult,
                                float legacyLengthPx, float fovScale,
                                float ageSeconds, float seed,
                                float lifeR, float lifeG, float lifeB, float lifeA,
                                VertexWriter writer) {
        float ex, ey, ez;
        if (state.hasTarget) {
            ex = (float) (state.targetX - camPos.x);
            ey = (float) (state.targetY - camPos.y);
            ez = (float) (state.targetZ - camPos.z);
        } else {
            float ax = state.dirX, ay = state.dirY, az = state.dirZ;
            float alen = (float) Math.sqrt(ax * ax + ay * ay + az * az);
            if (alen < 1e-5f) { ax = 0f; ay = 0f; az = -1f; }
            else { ax /= alen; ay /= alen; az /= alen; }
            float want = Math.max(1f, legacyLengthPx) / 16f * fovScale;
            float depth = Math.abs(fx * ax + fy * ay + fz * az);
            float len = Math.min(want, Math.max(0.05f, depth * 0.85f));
            ex = fx + ax * len;
            ey = fy + ay * len;
            ez = fz + az * len;
        }

        float dx = ex - fx, dy = ey - fy, dz = ez - fz;
        float totalLen = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (totalLen < 1e-5f) return;
        float dirX = dx / totalLen, dirY = dy / totalLen, dirZ = dz / totalLen;

        // Orthonormal perpendicular basis around beam direction for noise/jitter.
        float refX = Math.abs(dirY) > 0.9f ? 1f : 0f;
        float refY = Math.abs(dirY) > 0.9f ? 0f : 1f;
        float refZ = 0f;
        float pAx = dy * refZ - dz * refY;
        float pAy = dz * refX - dx * refZ;
        float pAz = dx * refY - dy * refX;
        float pALen = (float) Math.sqrt(pAx * pAx + pAy * pAy + pAz * pAz);
        if (pALen < 1e-5f) {
            pAx = camRight.x();
            pAy = camRight.y();
            pAz = camRight.z();
        } else {
            pAx /= pALen;
            pAy /= pALen;
            pAz /= pALen;
        }
        float pBx = dirY * pAz - dirZ * pAy;
        float pBy = dirZ * pAx - dirX * pAz;
        float pBz = dirX * pAy - dirY * pAx;

        int seg = Math.max(1, Math.min(MAX_NODES - 1, cfg.segments));
        float freqPhase = ageSeconds * cfg.frequency;
        int bucket0 = (int) Math.floor(freqPhase);
        float bucketFrac = freqPhase - bucket0;
        float smoothBucket = bucketFrac * bucketFrac * (3f - 2f * bucketFrac);

        float baseStartHalf = cfg.widthStart >= 0f ? (cfg.widthStart * sizeCurveMult) / 32f : defaultHalfWidth;
        float baseEndHalf = cfg.widthEnd >= 0f ? (cfg.widthEnd * sizeCurveMult) / 32f : baseStartHalf;

        for (int i = 0; i <= seg; i++) {
            float u = (float) i / seg;
            float cx = fx + dx * u;
            float cy = fy + dy * u;
            float cz = fz + dz * u;

            if (i > 0 && i < seg && (cfg.jitter > 0f || cfg.waves > 0f)) {
                float envelope = (float) Math.sin(Math.PI * u);
                float offA = 0f, offB = 0f;
                if (cfg.waves > 0f) {
                    float wAngle = (float) (u * cfg.waves * Math.PI * 2.0 + freqPhase * Math.PI * 2.0 + seed * 6.283185f);
                    float wAmp = cfg.jitter > 0f ? cfg.jitter : (baseStartHalf + baseEndHalf) * 0.5f;
                    offA += (float) Math.sin(wAngle) * wAmp * 0.5f;
                    offB += (float) Math.cos(wAngle * 1.37f + 1.1f) * wAmp * 0.35f;
                }
                if (cfg.jitter > 0f) {
                    float h0A = hashSigned(seed, i, bucket0, 17);
                    float h1A = hashSigned(seed, i, bucket0 + 1, 17);
                    float h0B = hashSigned(seed, i, bucket0, 53);
                    float h1B = hashSigned(seed, i, bucket0 + 1, 53);
                    offA += (h0A + (h1A - h0A) * smoothBucket) * cfg.jitter;
                    offB += (h0B + (h1B - h0B) * smoothBucket) * cfg.jitter;
                }
                cx += (pAx * offA + pBx * offB) * envelope;
                cy += (pAy * offA + pBy * offB) * envelope;
                cz += (pAz * offA + pBz * offB) * envelope;
            }
            NX[i] = cx;
            NY[i] = cy;
            NZ[i] = cz;

            float w = baseStartHalf + (baseEndHalf - baseStartHalf) * u;
            if (cfg.widthCurve != null) w *= Math.max(0f, cfg.widthCurve.eval(u, 0, seed));
            float endFade = 1f;
            if (cfg.taperEnds > 1e-5f) {
                float dEnd = Math.min(u, 1f - u);
                if (dEnd < cfg.taperEnds) endFade = dEnd / cfg.taperEnds;
            }
            HW[i] = w * endFade;

            float cr = lifeR, cg = lifeG, cb = lifeB, ca = lifeA * endFade;
            if (cfg.colorCurve != null) {
                cr *= cfg.colorCurve.eval(u, 0, seed);
                cg *= cfg.colorCurve.eval(u, 1, seed);
                cb *= cfg.colorCurve.eval(u, 2, seed);
            }
            if (cfg.alphaCurve != null) {
                ca *= Math.max(0f, cfg.alphaCurve.eval(u, 0, seed));
            }
            NR[i] = cr;
            NG[i] = cg;
            NB[i] = cb;
            NA[i] = ca;

            NU[i] = switch (cfg.uvMode) {
                case CONTINUOUS -> u * cfg.uvTile + ageSeconds * cfg.uvScrollU;
                case WORLD_TILE -> u * totalLen * cfg.uvTile + ageSeconds * cfg.uvScrollU;
                case PER_SEGMENT -> u;
            };
        }

        // Compute smooth continuous camera-facing side vectors at every spine node.
        float prevSx = camRight.x(), prevSy = camRight.y(), prevSz = camRight.z();
        for (int i = 0; i <= seg; i++) {
            int iPrev = Math.max(0, i - 1);
            int iNext = Math.min(seg, i + 1);
            float tx = NX[iNext] - NX[iPrev];
            float ty = NY[iNext] - NY[iPrev];
            float tz = NZ[iNext] - NZ[iPrev];
            float vx = NX[i], vy = NY[i], vz = NZ[i];
            float sx = vy * tz - vz * ty;
            float sy = vz * tx - vx * tz;
            float sz = vx * ty - vy * tx;
            float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (sl > 1e-5f) {
                sx /= sl;
                sy /= sl;
                sz /= sl;
                if (i > 0 && sx * prevSx + sy * prevSy + sz * prevSz < -0.9f) {
                    sx = -sx;
                    sy = -sy;
                    sz = -sz;
                }
            } else {
                sx = prevSx;
                sy = prevSy;
                sz = prevSz;
            }
            SX[i] = prevSx = sx;
            SY[i] = prevSy = sy;
            SZ[i] = prevSz = sz;
        }

        float v0 = 0f + ageSeconds * cfg.uvScrollV;
        float v1 = 1f + ageSeconds * cfg.uvScrollV;

        emitStrip(seg, v0, v1, cfg.uvMode == UvMode.PER_SEGMENT, ageSeconds * cfg.uvScrollU, writer);

        if (cfg.cross) {
            // Rotate side vectors 90 degrees around segment tangent for volumetric cross-plane.
            for (int i = 0; i <= seg; i++) {
                int iPrev = Math.max(0, i - 1);
                int iNext = Math.min(seg, i + 1);
                float tx = NX[iNext] - NX[iPrev];
                float ty = NY[iNext] - NY[iPrev];
                float tz = NZ[iNext] - NZ[iPrev];
                float tl = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tl > 1e-5f) {
                    tx /= tl;
                    ty /= tl;
                    tz /= tl;
                    float cx = SY[i] * tz - SZ[i] * ty;
                    float cy = SZ[i] * tx - SX[i] * tz;
                    float cz = SX[i] * ty - SY[i] * tx;
                    SX[i] = cx;
                    SY[i] = cy;
                    SZ[i] = cz;
                } else {
                    SX[i] = camUp.x();
                    SY[i] = camUp.y();
                    SZ[i] = camUp.z();
                }
            }
            emitStrip(seg, v0, v1, cfg.uvMode == UvMode.PER_SEGMENT, ageSeconds * cfg.uvScrollU, writer);
        }
    }

    private static void emitStrip(int seg, float v0, float v1, boolean perSegmentUv,
                                  float scrollU, VertexWriter writer) {
        for (int i = 0; i < seg; i++) {
            float w0 = HW[i], w1 = HW[i + 1];
            if (w0 <= 1e-6f && w1 <= 1e-6f) continue;
            float u0 = perSegmentUv ? scrollU : NU[i];
            float u1 = perSegmentUv ? (1f + scrollU) : NU[i + 1];

            writer.vertex(NX[i] - SX[i] * w0, NY[i] - SY[i] * w0, NZ[i] - SZ[i] * w0,
                    NR[i], NG[i], NB[i], NA[i], u0, v1);
            writer.vertex(NX[i] + SX[i] * w0, NY[i] + SY[i] * w0, NZ[i] + SZ[i] * w0,
                    NR[i], NG[i], NB[i], NA[i], u0, v0);
            writer.vertex(NX[i + 1] + SX[i + 1] * w1, NY[i + 1] + SY[i + 1] * w1, NZ[i + 1] + SZ[i + 1] * w1,
                    NR[i + 1], NG[i + 1], NB[i + 1], NA[i + 1], u1, v0);
            writer.vertex(NX[i + 1] - SX[i + 1] * w1, NY[i + 1] - SY[i + 1] * w1, NZ[i + 1] - SZ[i + 1] * w1,
                    NR[i + 1], NG[i + 1], NB[i + 1], NA[i + 1], u1, v1);
        }
    }

    private static float hashSigned(float seed, int idx, int step, int salt) {
        int h = Float.floatToIntBits(seed) ^ (idx * 374761393) ^ (step * 668265263) ^ (salt * 1274126177);
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= (h >>> 16);
        return ((h & 0xFFFF) / 32767.5f) - 1f;
    }
}
