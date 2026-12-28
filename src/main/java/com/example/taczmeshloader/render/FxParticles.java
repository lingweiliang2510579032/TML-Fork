package com.example.taczmeshloader.render;

import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * UE(Cascade) 粒子特效的 TML 运行时 —— 支持 Sprite、3D Mesh、Ribbon/Trail、目标导向 Beam、
 * Hermite 样条曲线、物理阻力/引力点/继承速度、深度淡出、RenderType 批排序及离屏泛光供给。
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class FxParticles {

    private FxParticles() {}

    private static final int MAX_PARTICLES = 900;
    private static final int MAX_MESH_VERTICES = 32768;
    private static final int MAX_HELD_MESH_VERTICES = 65536;
    private static final int FULL_BRIGHT = 0xF000F0;

    private static final int BUCKET_OPAQUE = 0;
    private static final int BUCKET_TRANSLUCENT = 1;
    private static final int BUCKET_ADDITIVE = 2;

    private static final class P implements FxLocationEmitter.Particle {
        double systemStart;
        public String systemId() { return em.systemScope; }
        public String emitterName() { return em.name; }
        public String activationKind() { return em.trigger; }
        public double activationStart() { return systemStart; }
        public double born() { return born; }
        public float lifetime() { return life; }

        double x, y, z;
        double vx, vy, vz;
        Vector3f sourceVelocity;
        Vector3f localOffset;
        FxOrbit.State orbit;
        FxAcceleration.State acceleration;
        FxMotionState motion;
        Anchor motionAnchor;
        float birthEmitterAge;
        float accelX, accelY, accelZ;
        int cascade = -1, randomFrame;
        double born;
        Anchor anchor;
        RenderType renderType;
        float age, life;
        float size;
        float sizeY = -1f;
        float rot, spin;
        float aspect;
        boolean hideAds;
        boolean onlyAds;
        boolean beam;
        FxBeamRenderer.State beamState;
        boolean usePhysicsSim;
        float simElapsed, simDispX, simDispY, simDispZ;
        GunConfig.FxEmitter em;
        Matrix4f meshPose, meshRotation;
        float[] meshScale;
        float[] meshBirthAngles, meshRotationRate;
        float colorR = 1f, colorG = 1f, colorB = 1f, alphaMult = 1f, seed, alphaSeed;

        void reset() {
            systemStart = 0d;
            x = y = z = 0d;
            vx = vy = vz = 0d;
            sourceVelocity = null;
            localOffset = null;
            orbit = null;
            acceleration = null;
            motion = null;
            motionAnchor = null;
            birthEmitterAge = 0f;
            accelX = accelY = accelZ = 0f;
            cascade = -1;
            randomFrame = 0;
            born = 0d;
            anchor = null;
            renderType = null;
            age = life = size = 0f;
            sizeY = -1f;
            rot = spin = aspect = 0f;
            hideAds = onlyAds = beam = false;
            beamState = null;
            usePhysicsSim = false;
            simElapsed = simDispX = simDispY = simDispZ = 0f;
            em = null;
            meshPose = null;
            meshRotation = null;
            meshScale = null;
            meshBirthAngles = null;
            meshRotationRate = null;
            colorR = colorG = colorB = alphaMult = 1f;
            seed = alphaSeed = 0f;
        }
    }

    private static final class EmitterMotion {
        double prevX, prevY, prevZ, prevTime = Double.NaN;
        float vx, vy, vz;
        boolean valid;

        void record(Vec3 pos, double time) {
            if (pos == null || !Double.isFinite(time)) return;
            if (!Double.isNaN(prevTime) && time > prevTime) {
                double dt = time - prevTime;
                if (dt > 1e-4 && dt < 0.25) {
                    double dx = pos.x - prevX, dy = pos.y - prevY, dz = pos.z - prevZ;
                    if (dx * dx + dy * dy + dz * dz < 400.0) {
                        vx = (float) (dx / dt);
                        vy = (float) (dy / dt);
                        vz = (float) (dz / dt);
                        valid = true;
                    }
                }
            }
            prevX = pos.x;
            prevY = pos.y;
            prevZ = pos.z;
            prevTime = time;
        }
    }

    private static final class DrawEntry {
        P particle;
        Ribbon ribbon;
        int bucket;
        float distSq;
        RenderType renderType;
        float depthFade;
        boolean subBlend;
        float bloomIntensity;
        float ex, ey, ez;
        float half, relAge;
        float r, g, b, a;
    }

    private static final List<P> PARTS = new ArrayList<>();
    private static final ArrayDeque<P> PARTICLE_POOL = new ArrayDeque<>(MAX_PARTICLES);
    private static final FxMeshVboCache.MeshBatchSession MESH_VBO_SESSION = new FxMeshVboCache.MeshBatchSession();
    private static final Matrix4f FX_VBO_MV = new Matrix4f();
    private static final IdentityHashMap<ShaderInstance, com.mojang.blaze3d.shaders.Uniform[]> FX_UNIFORM_CACHE = new IdentityHashMap<>();
    private static final List<DrawEntry> DRAW_POOL = new ArrayList<>(256);

    private static P acquireParticle() {
        P pooled = PARTICLE_POOL.pollFirst();
        if (pooled != null) {
            pooled.reset();
            return pooled;
        }
        return new P();
    }

    private static void releaseParticle(P p) {
        if (p != null && PARTICLE_POOL.size() < MAX_PARTICLES) {
            p.reset();
            PARTICLE_POOL.addFirst(p);
        }
    }

    private static void clearParticles() {
        for (int i = 0; i < PARTS.size(); i++) {
            releaseParticle(PARTS.get(i));
        }
        PARTS.clear();
    }

    private static void removeParticlesIf(java.util.function.Predicate<P> predicate) {
        for (int i = PARTS.size() - 1; i >= 0; i--) {
            P p = PARTS.get(i);
            if (predicate.test(p)) {
                PARTS.remove(i);
                releaseParticle(p);
            }
        }
    }
    private static final List<DrawEntry> DRAW_QUEUE = new ArrayList<>(256);
    private static int drawPoolCursor;

    private static final Comparator<DrawEntry> DRAW_ORDER = (a, b) -> {
        int c = Integer.compare(a.bucket, b.bucket);
        if (c != 0) return c;
        if (a.bucket == BUCKET_TRANSLUCENT) {
            int d = Float.compare(b.distSq, a.distSq); // back-to-front
            if (d != 0) return d;
        }
        int rt = Integer.compare(System.identityHashCode(a.renderType), System.identityHashCode(b.renderType));
        if (rt != 0) return rt;
        int df = Float.compare(a.depthFade, b.depthFade);
        if (df != 0) return df;
        return Boolean.compare(a.subBlend, b.subBlend);
    };

    private static final int MAX_RIBBON_SOURCES = 32, MAX_RIBBON_POINTS = 8192, MAX_RIBBON_VERTICES = 16384;
    private static final List<Ribbon> RIBBONS = new ArrayList<>(MAX_RIBBON_SOURCES);

    private static final class Ribbon implements RibbonHistory.VertexSink, RibbonHistory.BirthSink, FxEmissionSchedule.Birth {
        final P p = new P();
        final RibbonHistory history;
        final double start, systemStart;
        final FxEmissionSchedule schedule;
        final RibbonBirthAttributes attributes;
        final float[] payload = new float[5];
        P pending;
        Minecraft stepMc;
        Vec3 stepPosition;
        final java.util.function.DoubleSupplier random = () -> Minecraft.getInstance().level.random.nextFloat();
        final Vector3f sampleOffset = new Vector3f();
        VertexConsumer consumer;
        Matrix4f matrix;
        float bloomAlphaScale = 1f;

        Ribbon(GunConfig.FxEmitter em, double start) {
            this.start = start + em.delay;
            this.systemStart = this.start;
            attributes = new RibbonBirthAttributes(em.ribbon.maxPoints());
            history = new RibbonHistory(em.ribbon, this, em.ribbonOptions);
            boolean finiteBurstRate = em.ribbonRate && !"held".equals(em.trigger) && !"always".equals(em.trigger);
            schedule = finiteBurstRate
                    ? new FxEmissionSchedule(this.start, em.duration, em.rate, null, em.rateCurve, em.rateScaleCurve, em.rateLimit)
                    : null;
            p.em = em;
            p.life = (float) em.ribbon.lifeSeconds();
            p.alphaMult = em.alphaMultiplier;
            p.cascade = FxCascadeShader.operation(em.material);
            var rnd = Minecraft.getInstance().level.random;
            p.seed = rnd.nextFloat();
            p.alphaSeed = rnd.nextFloat();
            p.colorR = em.colorScaleMin[0] + rnd.nextFloat() * (em.colorScaleMax[0] - em.colorScaleMin[0]);
            p.colorG = em.colorScaleMin[1] + rnd.nextFloat() * (em.colorScaleMax[1] - em.colorScaleMin[1]);
            p.colorB = em.colorScaleMin[2] + rnd.nextFloat() * (em.colorScaleMax[2] - em.colorScaleMin[2]);
            ResourceLocation tex = texture(em.texture);
            if (tex == null) throw new IllegalArgumentException("Ribbon texture missing");
            p.renderType = p.cascade >= 0 ? FxCascadeShader.type(tex,
                    em.texture2.isEmpty() ? tex : texture(em.texture2),
                    em.texture3.isEmpty() ? tex : texture(em.texture3),
                    em.texture4.isEmpty() ? tex : texture(em.texture4),
                    em.texture5.isEmpty() ? tex : texture(em.texture5),
                    em.material, !"alpha".equalsIgnoreCase(em.blend), em.sourceUnit)
                    : em.material.isEmpty() ? MeshyRenderTypes.fxSprite(tex, !"alpha".equalsIgnoreCase(em.blend))
                    : MeshyRenderTypes.fxSource(tex, !"alpha".equalsIgnoreCase(em.blend), em.material,
                    em.textureScale, em.texturePower, em.textureSrgb);
        }

        public void born(int slot, double birth) {
            if (pending != null) {
                attributes.set(slot, pending.seed, pending.alphaSeed, pending.colorR, pending.colorG, pending.colorB);
            } else {
                attributes.sample(slot, random, p.em.colorScaleMin, p.em.colorScaleMax,
                        p.em.colorSpawnCurve, p.em.colorSpawnCurveEval, (float) (birth - start));
            }
        }

        public void emit(double birth) {
            spawn(stepMc, p.em, stepPosition, birth, (float) (birth - start), systemStart);
        }

        public void point(int a, int b, double amount) {
            attributes.mix(a, b, amount, payload);
            p.seed = payload[0];
            p.alphaSeed = payload[1];
            p.colorR = payload[2];
            p.colorG = payload[3];
            p.colorB = payload[4];
        }

        void append(P point, Minecraft mc, double birth) {
            Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
            sampleOffset.set(point.localOffset == null ? SOURCE_WORK.zero() : point.localOffset);
            if (point.anchor != null) {
                updateAnchor(point, ownerModel, mc, fovScaleNow(), frame);
                if (!point.anchor.valid) return;
                point.anchor.meshPose.transformDirection(sampleOffset);
                sampleOffset.add(point.anchor.offset);
                pending = point;
                history.append(birth, camera.x + sampleOffset.x, camera.y + sampleOffset.y, camera.z + sampleOffset.z);
                pending = null;
            } else {
                pending = point;
                history.append(birth, point.x + sampleOffset.x, point.y + sampleOffset.y, point.z + sampleOffset.z);
                pending = null;
            }
        }

        @Override
        public double widthScale(double age) {
            return Math.max(0, eval1(p.em.sizeCurveEval, p.em.sizeCurve, (float) age, 1f, p.seed));
        }

        @Override
        public double widthScale(double curveT, double trailFraction, double endFade) {
            return widthScale(curveT) * endFade;
        }

        @Override
        public void vertex(double x, double y, double z, double u, double v, double normalizedAge) {
            vertex(x, y, z, u, v, normalizedAge, normalizedAge, 1.0);
        }

        @Override
        public void vertex(double x, double y, double z, double u, double v,
                           double curveT, double trailFraction, double endFade) {
            p.age = (float) (curveT * p.life);
            float t = (float) curveT;
            float r = evalColor(p.em.colorCurveEval, p.em.colorCurve, t, 1, p.seed) * p.colorR;
            float g = evalColor(p.em.colorCurveEval, p.em.colorCurve, t, 2, p.seed) * p.colorG;
            float b = evalColor(p.em.colorCurveEval, p.em.colorCurve, t, 3, p.seed) * p.colorB;
            float a = Math.max(0f, eval1(p.em.alphaCurveEval, p.em.alphaCurve, t, 1f, p.seed));
            if (p.em.alphaScaleCurveMin != null && p.em.alphaScaleCurveMax != null) {
                float low = eval1(p.em.alphaScaleCurveMinEval, p.em.alphaScaleCurveMin, t, 1f, p.seed);
                float high = eval1(p.em.alphaScaleCurveMaxEval, p.em.alphaScaleCurveMax, t, 1f, p.seed);
                a *= low + (high - low) * p.alphaSeed;
            } else {
                a *= eval1(p.em.alphaScaleCurveEval, p.em.alphaScaleCurve, t, 1f, p.seed);
            }
            a *= (float) endFade * p.alphaMult * bloomAlphaScale;
            if (p.em.material.isEmpty()) {
                r = clamp01(r);
                g = clamp01(g);
                b = clamp01(b);
                a = clamp01(a);
            }
            if (p.cascade >= 0) {
                prepareCascadeParticle(p, r, g, b, a);
                cascadeVertex(consumer, matrix, (float) x, (float) y, (float) z, (float) u, (float) v, 0, 0, 1);
            } else {
                fxVertex(consumer, matrix, p, (float) x, (float) y, (float) z, r, g, b, a, (float) u, (float) v, (int) sourceFrame(p));
            }
        }
    }

    private static Ribbon beginRibbon(GunConfig.FxEmitter em, double start) {
        if (em.ribbon == null || !em.enabled || RIBBONS.size() >= MAX_RIBBON_SOURCES) return null;
        int points = em.ribbon.maxPoints();
        for (int i = 0; i < RIBBONS.size(); i++) points += RIBBONS.get(i).history.capacity();
        if (points > MAX_RIBBON_POINTS) return null;
        try {
            Ribbon r = new Ribbon(em, start);
            RIBBONS.add(r);
            return r;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static void cancelRibbons(GunConfig.FxEmitter em) {
        for (int i = 0; i < RIBBONS.size(); i++) {
            if (em == null || RIBBONS.get(i).p.em == em) RIBBONS.get(i).history.stop();
        }
    }

    private static Ribbon findActiveRibbon(GunConfig.FxEmitter em) {
        for (int i = 0; i < RIBBONS.size(); i++) {
            Ribbon r = RIBBONS.get(i);
            if (r.p.em == em && r.history.active()) return r;
        }
        return null;
    }

    private static int liveEmitterParticles(GunConfig.FxEmitter em, double instanceStart, double time) {
        int active = 0;
        for (int i = 0; i < PARTS.size(); i++) {
            P p = PARTS.get(i);
            if (p.em == em && Double.doubleToLongBits(p.systemStart) == Double.doubleToLongBits(instanceStart)
                    && p.born <= time && time < p.born + p.life) active++;
        }
        return active;
    }

    private static void advanceRibbons(Minecraft mc, FxParticleSource model, double time) {
        boolean aiming = model.isShooterAiming(mc);
        for (int i = RIBBONS.size() - 1; i >= 0; i--) {
            Ribbon r = RIBBONS.get(i);
            GunConfig.FxEmitter em = r.p.em;
            r.history.expire(time);
            if (time < r.start) continue;
            boolean hiddenByAim = (em.hideWhenAiming && aiming) || (em.onlyWhenAiming && !aiming);
            boolean continuous = "held".equals(em.trigger) || "always".equals(em.trigger);
            if (em.ribbonRate && r.history.active() && !continuous && r.schedule != null) {
                Vec3 pos = hiddenByAim ? null : sampleEmitterPos(mc, model, em, time);
                r.stepMc = mc;
                r.stepPosition = pos;
                r.schedule.advance(time, em.lifeMax, pos == null ? 0 : r.history.capacity(), r);
                r.stepPosition = null;
                r.stepMc = null;
                if (r.schedule.done()) r.history.finish();
            }
            if (!continuous && !em.ribbonRate && time >= r.start + em.duration && em.duration > 0f) {
                r.history.finish();
            }
            if ((!em.ribbonRate || continuous) && r.history.active()) {
                Vec3 pos = hiddenByAim ? null : sampleEmitterPos(mc, model, em, time);
                if (pos == null) {
                    if (!continuous) r.history.stop();
                } else {
                    if (em.ribbonRate) r.history.append(time, pos.x, pos.y, pos.z);
                    else r.history.sample(time, pos.x, pos.y, pos.z);
                }
            }
            if (!r.history.active() && r.history.size() == 0) RIBBONS.remove(i);
        }
    }

    private static final Map<GunConfig.FxEmitter, EmitterMotion> EMITTER_MOTIONS = new IdentityHashMap<>();
    private static final Map<GunConfig.FxEmitter, FxVelocitySeeded.State> SEEDED = new IdentityHashMap<>();
    private static final Map<GunConfig.FxEmitter, FxLocationEmitter.State> LOCATION_SOURCES = new IdentityHashMap<>();
    private static final Vector3f SOURCE_OFFSET = new Vector3f(), SOURCE_VELOCITY = new Vector3f(), SOURCE_WORK = new Vector3f();
    private static final Matrix4f SOURCE_INVERSE = new Matrix4f();
    private static double heldSystemStart = Double.NaN;

    private record Emission(GunConfig.FxEmitter emitter, FxEmissionSchedule schedule, double emitterStart) {}
    private static final List<Emission> EMISSIONS = new ArrayList<>();
    private static float previousInspect = -1f;
    private static boolean ownerHasInspect, ownerHasHeld;
    private static final IdentityHashMap<GunConfig.FxEmitter, FxLoopingEmissionSchedule> HELD = new IdentityHashMap<>();

    private static final class Anchor {
        long frame = -1;
        boolean valid;
        final Vector3f offset = new Vector3f();
        final Matrix4f meshPose = new Matrix4f();
    }

    private static final Map<GunConfig.FxEmitter, Float> ALWAYS_ACC = new IdentityHashMap<>();
    private static final Map<GunConfig.FxEmitter, Anchor> ANCHORS = new IdentityHashMap<>();
    private static final FxClock CLOCK = new FxClock();
    private static FxParticleSource ownerModel;
    private static final FxOwnerEpoch OWNER_EPOCH = new FxOwnerEpoch();
    private static boolean independentClockActive;
    private static FxParticleSource independentSource;
    private static net.minecraft.world.item.Item independentItem;
    private static String independentGun = "", independentDisplay = "";
    private static final FxClock INDEPENDENT_CLOCK = new FxClock();
    private static final FxOwnerEpoch INDEPENDENT_OWNER = new FxOwnerEpoch();
    private static final FxHandFrameLatch HAND_FRAME = new FxHandFrameLatch();
    private static FxParticleSource meleeSource;
    private static final Map<GunConfig.FxEmitter, FxAnimationCursor> ANIMATION_CURSORS = new IdentityHashMap<>();
    private static List<GunConfig.FxEmitter> ownerEmitters;
    private static long frame;
    private static final Matrix4f ANCHOR_POSE = new Matrix4f();
    private static final Matrix4f LEVEL_VIEW_POSE = new Matrix4f();
    private static final Matrix4f LEVEL_MODEL_VIEW = new Matrix4f(), LEVEL_PROJECTION = new Matrix4f();
    private static long levelViewFrame = -1;

    /** Copy only this frame's world pass; used by opt-in held projection matching. */
    public static boolean copyLevelProjection(Matrix4f projection, Matrix4f view) {
        if (levelViewFrame < 0 || levelViewFrame != BloomPostProcessor.currentFrameId()) return false;
        projection.set(LEVEL_PROJECTION);
        view.set(LEVEL_MODEL_VIEW).mul(LEVEL_VIEW_POSE);
        return projection.isFinite() && view.isFinite();
    }

    private static final Matrix4f SAVED_MODEL_VIEW = new Matrix4f(), SAVED_PROJECTION = new Matrix4f();
    private static VertexSorting levelSorting;
    private static final java.util.Set<String> REPORTED_PROJECTION = new java.util.HashSet<>();
    private static boolean levelViewCaptured;
    private static boolean afterHandReady;
    private static final Vector3f RIGHT = new Vector3f();
    private static final Vector3f UP = new Vector3f();
    private static final Matrix4f MESH_TRANSFORM = new Matrix4f();
    private static final Vector3f MESH_VERTEX = new Vector3f();
    private static final float[] MESH_POSITIONS = new float[32768 * 3];
    private static final Matrix3f MESH_NORMAL_MATRIX = new Matrix3f();
    private static final Matrix3f MESH_EVENT_NORMAL_MATRIX = new Matrix3f();
    private static final Vector3f MESH_NORMAL = new Vector3f();
    private static float cascadeRed, cascadeGreen, cascadeBlue, cascadeAlpha;
    private static float cascadeNormalX, cascadeNormalY, cascadeNormalZ;
    private static int cascadeAge, cascadePacket, cascadeMix, cascadeSeed;
    private static final Vector3f DISPLACEMENT = new Vector3f();
    private static final Vector3f LOCATION = new Vector3f();
    private static final Vector3f MOTION = new Vector3f();
    private static final Vector3f ACCELERATION_DISPLACEMENT = new Vector3f(), ACCELERATION_VELOCITY = new Vector3f();
    private static final Vector3f STREAK_RIGHT = new Vector3f(), STREAK_UP = new Vector3f();
    private static final Vector3f ATTRACTOR_ACCEL = new Vector3f();
    private static final Vector3f ATTRACTOR_TARGET = new Vector3f();
    private static final Matrix4f PHYS_SCRATCH_POSE = new Matrix4f();
    private static final Matrix4f INHERIT_INV = new Matrix4f();
    private static final Vector3f INHERIT_VEC = new Vector3f();

    private static TaczPolyMeshGunModel checkedModel;
    private static List<GunConfig.FxEmitter> checkedEmitters;
    private static Object checkedLevel, checkedItem;
    private static String checkedGun = "", checkedDisplay = "";
    private static boolean checkedOwner;
    private static long diagSourceCalls, diagOwnerReject, diagLocalReject, diagNotReady, diagStarts,
            diagSpawnAttempts, diagSpawnAccepted, diagNullPosition, diagClears, diagDrawCalls,
            diagDrawNotReady, diagDrawNoParts, diagDrawSubmitted, diagCaptureOk, diagCaptureFail;
    private static long diagLastLog;
    private static final MultiBufferSource.BufferSource FX_BUFFERS =
            MultiBufferSource.immediate(new com.mojang.blaze3d.vertex.BufferBuilder(65536));
    private static boolean diagActive;
    private static int slowDrawReports;

    private static Vec3 sampleEmitterPos(Minecraft mc, FxParticleSource model, GunConfig.FxEmitter em, double time) {
        Vec3 pos = model.fxBoneWorld(em.bone, em.offX, em.offY, em.offZ, em.boneSpace, mc);
        if (pos != null && em.inheritVelocity != 0f) {
            EMITTER_MOTIONS.computeIfAbsent(em, k -> new EmitterMotion()).record(pos, time);
        }
        return pos;
    }

    private static void traceMelee(String phase, FxParticleSource source) {
        if (!com.example.taczmeshloader.util.TmlDebug.ENABLED || !diagActive || source == null || !source.deferEmissionUntilHand()) return;
        long ns = System.nanoTime();
        if (ns - diagLastLog < 2_000_000_000L) return;
        diagLastLog = ns;
        Minecraft mc = Minecraft.getInstance();
        org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").info(
                "[MeleeFxTrace] phase={} ownerSame={} local={} ready={} paused={} configured={} queued={} live={} cursors={} sourceCalls={} ownerReject={} localReject={} sourceNotReady={} starts={} attempts={} accepted={} nullPosition={} clears={} drawCalls={} drawNotReady={} drawNoParts={} submitted={} captureOk={} captureFail={} detail={}",
                phase, ownerModel == source, localOwner(mc, source), afterHandReady, mc.isPaused(),
                source.activeFxEmitters().size(), EMISSIONS.size(), PARTS.size(), ANIMATION_CURSORS.size(),
                diagSourceCalls, diagOwnerReject, diagLocalReject, diagNotReady, diagStarts,
                diagSpawnAttempts, diagSpawnAccepted, diagNullPosition, diagClears, diagDrawCalls,
                diagDrawNotReady, diagDrawNoParts, diagDrawSubmitted, diagCaptureOk, diagCaptureFail,
                source.diagnosticDetails(mc));
    }

    private static void clear() {
        diagClears++;
        clearParticles();
        RIBBONS.clear();
        EMITTER_MOTIONS.clear();
        SEEDED.clear();
        LOCATION_SOURCES.clear();
        heldSystemStart = Double.NaN;
        ANIMATION_CURSORS.clear();
        EMISSIONS.clear();
        previousInspect = -1f;
        ownerHasInspect = false;
        ownerHasHeld = false;
        HELD.clear();
        FxHeldDepth.invalidate();
        ALWAYS_ACC.clear();
        ANCHORS.clear();
        TEX_CACHE.clear();
        ownerModel = null;
        OWNER_EPOCH.clear();
        ownerEmitters = null;
        CLOCK.reset();
    }

    /** Only LRT first-person rendering registers this optional source. */
    public static void registerMelee(FxParticleSource source) { meleeSource = source; }

    /** LRT notifications spawn only after this frame's animated hand matrices were captured. */
    public static void onSourceRendered(FxParticleSource source) {
        diagSourceCalls++;
        Minecraft mc = Minecraft.getInstance();
        if (ownerModel != source) diagOwnerReject++;
        if (!localOwner(mc, source)) diagLocalReject++;
        if (!afterHandReady) diagNotReady++;
        if (source.deferEmissionUntilHand() && localOwner(mc, source)) {
            HAND_FRAME.capture(BloomPostProcessor.currentFrameId(), mc.level, source,
                    source.activeFxEmitters(), source.ownershipToken());
        }
        traceMelee("hand", source);
    }

    private static FxParticleSource currentSource(Minecraft mc) {
        if (meleeSource != null && meleeSource.validLocalOwner(mc)) return meleeSource;
        return TaczPolyMeshGunModel.lastLocalFirstPersonModel();
    }

    private static boolean isStrictLocalFirstPerson(Minecraft mc) {
        return mc != null && mc.level != null && mc.player != null
                && mc.player.isAlive() && !mc.player.isSpectator()
                && mc.getCameraEntity() == mc.player
                && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean localOwner(Minecraft mc, FxParticleSource source) {
        if (source instanceof TaczPolyMeshGunModel gun) return localOwner(mc, gun);
        return FxDiagnostics.particlesEnabled() && isStrictLocalFirstPerson(mc)
                && source != null && source.validLocalOwner(mc) && !source.activeFxEmitters().isEmpty();
    }

    private static boolean localOwner(Minecraft mc, TaczPolyMeshGunModel model) {
        return localGunOwner(mc, model, true);
    }

    private static boolean localGunOwner(Minecraft mc, TaczPolyMeshGunModel model, boolean requireParticles) {
        if ((requireParticles && !FxDiagnostics.particlesEnabled()) || !isStrictLocalFirstPerson(mc)
                || model == null || (requireParticles && !model.hasFxParticles())
                || model.sourceGeo() == null
                || !ItemStack.isSameItem(model.lastRenderStack(), mc.player.getMainHandItem())) {
            checkedModel = null;
            checkedEmitters = null;
            checkedLevel = null;
            checkedItem = null;
            checkedOwner = false;
            return false;
        }
        ItemStack held = mc.player.getMainHandItem();
        var tag = held.getTag();
        String gun = tag == null ? "" : tag.getString(com.tacz.guns.api.item.nbt.GunItemDataAccessor.GUN_ID_TAG);
        String display = tag == null ? "" : tag.getString(com.tacz.guns.api.item.nbt.GunItemDataAccessor.GUN_DISPLAY_ID_TAG);
        if (checkedModel != model || checkedEmitters != model.activeFxEmitters() || checkedLevel != mc.level
                || checkedItem != held.getItem() || !checkedGun.equals(gun) || !checkedDisplay.equals(display)) {
            checkedModel = model;
            checkedEmitters = model.activeFxEmitters();
            checkedLevel = mc.level;
            checkedItem = held.getItem();
            checkedGun = gun;
            checkedDisplay = display;
            checkedOwner = com.example.taczmeshloader.client.GunSkinCatalog.modelBelongsTo(model.sourceGeo(), held);
            clear();
        }
        return checkedOwner;
    }

    private static void syncOwner(Minecraft mc, FxParticleSource model) {
        if (!OWNER_EPOCH.matches(mc.level, model, model.activeFxEmitters(), model.ownershipToken())) {
            clear();
            ownerModel = model;
            ownerEmitters = model.activeFxEmitters();
            OWNER_EPOCH.bind(mc.level, model, ownerEmitters, model.ownershipToken());
            for (GunConfig.FxEmitter em : ownerEmitters) {
                if (em.enabled && "inspect".equals(em.trigger)) ownerHasInspect = true;
                if (em.enabled && "held".equals(em.trigger)) ownerHasHeld = true;
            }
        }
    }

    private static double now(Minecraft mc) {
        if (independentClockActive && ownerModel != null
                && INDEPENDENT_OWNER.matches(mc.level, ownerModel, ownerModel.activeFxEmitters(), ownerModel.ownershipToken())) {
            return INDEPENDENT_CLOCK.sample(System.nanoTime(), mc.isPaused());
        }
        return CLOCK.sample(System.nanoTime(), mc.isPaused());
    }

    /** Ownership proof is shared; animation has no particle feature/content prerequisite. */
    private static boolean localAnimationOwner(Minecraft mc, FxParticleSource source) {
        if (source instanceof TaczPolyMeshGunModel gun) return localGunOwner(mc, gun, false);
        return isStrictLocalFirstPerson(mc) && source != null && source.validLocalOwner(mc);
    }

    private static void resetIndependentOwner() {
        independentClockActive = false;
        independentSource = null;
        independentItem = null;
        independentGun = independentDisplay = "";
        INDEPENDENT_OWNER.clear();
        INDEPENDENT_CLOCK.reset();
    }

    public static void invalidateIndependentAnimation(FxParticleSource source) {
        if (independentSource == source) resetIndependentOwner();
    }

    private static void maintainIndependentOwner(Minecraft mc, FxParticleSource source) {
        if (!independentClockActive) return;
        if (!localAnimationOwner(mc, source)
                || !INDEPENDENT_OWNER.matches(mc.level, source, source.activeFxEmitters(), source.ownershipToken())) {
            resetIndependentOwner();
        } else {
            INDEPENDENT_CLOCK.sample(System.nanoTime(), mc.isPaused());
        }
    }

    /** Called before bone capture; changing the main action does not reset this clock. */
    public static double independentAnimationTime(FxParticleSource source) {
        Minecraft mc = Minecraft.getInstance();
        if (!localAnimationOwner(mc, source)) {
            resetIndependentOwner();
            return Double.NaN;
        }
        ItemStack held = mc.player.getMainHandItem();
        var tag = held.getTag();
        String gun = tag == null ? "" : tag.getString(com.tacz.guns.api.item.nbt.GunItemDataAccessor.GUN_ID_TAG);
        String display = tag == null ? "" : tag.getString(com.tacz.guns.api.item.nbt.GunItemDataAccessor.GUN_DISPLAY_ID_TAG);
        if (!INDEPENDENT_OWNER.matches(mc.level, source, source.activeFxEmitters(), source.ownershipToken())
                || independentItem != held.getItem() || !independentGun.equals(gun) || !independentDisplay.equals(display)) {
            resetIndependentOwner();
            INDEPENDENT_OWNER.bind(mc.level, source, source.activeFxEmitters(), source.ownershipToken());
            independentSource = source;
            independentItem = held.getItem();
            independentGun = gun;
            independentDisplay = display;
        }
        independentClockActive = true;
        return INDEPENDENT_CLOCK.sample(System.nanoTime(), mc.isPaused());
    }

    private static final Map<String, ResourceLocation> TEX_CACHE = new HashMap<>();

    private static final java.util.concurrent.atomic.AtomicInteger DBG_BUDGET =
            new java.util.concurrent.atomic.AtomicInteger(12);

    private static void dbg(String msg) {
        if (!com.example.taczmeshloader.util.TmlDebug.ENABLED) return;
        if (DBG_BUDGET.getAndDecrement() > 0) {
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").info("[FxPartDbg] {}", msg);
        }
    }

    private static final java.util.concurrent.atomic.AtomicInteger OWNER_LOG =
            new java.util.concurrent.atomic.AtomicInteger(40);
    private static final java.util.Set<String> WARNED_UNSUPPORTED_SOURCE_LIT =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void logOwnerOnce(Minecraft mc, TaczPolyMeshGunModel model,
                                     ResourceLocation modelGeo, String verdict) {
        if (!com.example.taczmeshloader.util.TmlDebug.ENABLED) return;
        if (OWNER_LOG.getAndDecrement() <= 0) return;
        String gunId = "-", disp = "-", modelPath = "-", animId = "-", animLoaded = "-", tracks = "-";
        try {
            ItemStack st = mc.player.getMainHandItem();
            var gun = com.tacz.guns.api.item.IGun.getIGunOrNull(st);
            if (gun != null) {
                gunId = String.valueOf(gun.getGunId(st));
                disp = String.valueOf(gun.getGunDisplayId(st));
            }
            var inst = com.tacz.guns.api.TimelessAPI.getGunDisplay(st).orElse(null);
            ResourceLocation realDisp = null;
            if (inst instanceof com.example.taczmeshloader.client.GunDisplayIdAccess acc) {
                realDisp = acc.taczmeshloader$displayId();
            }
            if (realDisp == null && gun != null) realDisp = gun.getGunDisplayId(st);
            var pojo = realDisp == null ? null : com.tacz.guns.client.resource
                    .ClientAssetsManager.INSTANCE.getGunDisplay(realDisp);
            if (pojo != null) {
                modelPath = String.valueOf(pojo.getModelLocation());
                ResourceLocation anim = pojo.getAnimationLocation();
                animId = String.valueOf(anim);
                animLoaded = String.valueOf(anim != null && com.tacz.guns.client.resource
                        .ClientAssetsManager.INSTANCE.getBedrockAnimations(anim) != null);
            }
            if (inst != null) {
                var sm = inst.getAnimationStateMachine();
                if (sm != null) {
                    StringBuilder sb = new StringBuilder();
                    for (int tk = 0; tk < 16; tk++) {
                        var r = sm.getAnimationController().getAnimation(tk);
                        if (r == null) continue;
                        var tr = r.getTransitionTo();
                        if (tr != null) r = tr;
                        if (sb.length() > 0) sb.append(',');
                        sb.append(r.getAnimation().name).append('@')
                                .append(String.format(java.util.Locale.ROOT, "%.2f", r.getProgressNs() / 1e9f));
                    }
                    tracks = sb.length() == 0 ? "(空)" : sb.toString();
                }
            }
        } catch (Throwable err) {
            tracks = "读取失败:" + err;
        }
        org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").info(
                "[FxOwner] {} | 手持 gunId={} displayId={} model={} | 该模型 geo={} emitters={} | 动画={} 已加载={} | 在播=[{}]",
                verdict, gunId, disp, modelPath, modelGeo, model.activeFxEmitters().size(),
                animId, animLoaded, tracks);
    }

    /** Invoked by mixin (TaCZ MuzzleFlashRender.onShoot) on local first-person shot only. */
    public static void onShot() {
        if (!FxDiagnostics.particlesEnabled()) return;
        Minecraft mc = Minecraft.getInstance();
        if (!isStrictLocalFirstPerson(mc) || ScreenRenderTracker.isRenderingScreen()) {
            clear();
            return;
        }
        TaczPolyMeshGunModel model = TaczPolyMeshGunModel.lastLocalFirstPersonModel();
        if (model == null) {
            dbg("abort: 没有登记第一人称 mesh 模型");
            return;
        }
        if (!model.hasFxParticles()) {
            dbg("abort: 这把枪的 geo extras 里没有 fx.emitters");
            return;
        }
        if (!ItemStack.isSameItem(model.lastRenderStack(), mc.player.getMainHandItem())) {
            dbg("abort: 登记模型不是当前手持的枪");
            return;
        }
        ResourceLocation modelGeo = model.sourceGeo();
        if (!com.example.taczmeshloader.client.GunSkinCatalog
                .modelBelongsTo(modelGeo, mc.player.getMainHandItem())) {
            dbg("abort: 模型归属不符 模型geo=" + modelGeo);
            logOwnerOnce(mc, model, modelGeo, "拦下(归属不符)");
            return;
        }
        if (!localOwner(mc, model)) {
            clear();
            return;
        }
        syncOwner(mc, model);
        double time = now(mc);
        logOwnerOnce(mc, model, modelGeo, "放行");

        for (GunConfig.FxEmitter em : model.activeFxEmitters()) {
            if (!em.enabled || !"shot".equals(em.trigger)) continue;
            if (em.hideWhenAiming && model.isShooterAiming(mc)) continue;
            if (em.onlyWhenAiming && !model.isShooterAiming(mc)) continue;
            Vec3 pos = sampleEmitterPos(mc, model, em, time);
            if (pos == null) {
                dbg("emitter=" + em.name + " 骨矩阵未捕获 bone=" + em.bone);
                continue;
            }
            beginEmission(em, time);
            dbg("emitter=" + em.name + " bone=" + em.bone + " burst=" + em.count + " world=("
                    + String.format(java.util.Locale.ROOT, "%.2f, %.2f, %.2f", pos.x, pos.y, pos.z)
                    + ") tex=" + em.texture + " 存活=" + PARTS.size());
        }
        advanceEmissions(mc, model, time);
    }

    private static void beginEmission(GunConfig.FxEmitter em, double start) {
        if ("ribbon".equals(em.type)) {
            beginRibbon(em, start);
            return;
        }
        diagStarts++;
        if (EMISSIONS.size() >= 128) return;
        float[][] bursts = em.bursts == null ? new float[][]{{0, em.count}} : em.bursts;
        if (em.bursts != null) {
            bursts = new float[em.bursts.length][];
            for (int i = 0; i < bursts.length; i++) {
                float[] b = em.bursts[i];
                int high = Math.max(0, (int) b[1]);
                int low = b.length > 2 ? Math.max(0, Math.min(high, (int) b[2])) : high;
                int n = low == high ? high : java.util.concurrent.ThreadLocalRandom.current().nextInt(low, high + 1);
                bursts[i] = new float[]{b[0], n};
            }
        }
        EMISSIONS.add(new Emission(em,
                new FxEmissionSchedule(start + em.delay, em.duration, em.rate, bursts,
                        em.rateCurve, em.rateScaleCurve, em.rateLimit),
                start + em.delay));
    }

    private static void advanceEmissions(Minecraft mc, FxParticleSource model, double time) {
        var it = EMISSIONS.iterator();
        while (it.hasNext()) {
            Emission e = it.next();
            GunConfig.FxEmitter em = e.emitter();
            boolean aiming = model.isShooterAiming(mc);
            Vec3 pos = (em.hideWhenAiming && aiming) || (em.onlyWhenAiming && !aiming)
                    ? null : sampleEmitterPos(mc, model, em, time);
            if (pos == null) diagNullPosition++;
            e.schedule().advance(time, em.lifeMax, pos == null ? 0 : MAX_PARTICLES - PARTS.size(),
                    birth -> spawn(mc, em, pos, birth, (float) (birth - e.emitterStart()), e.emitterStart()));
            if (e.schedule().done() && (!em.killOnCompleted || FxEmitterCompletion.remove(true, em.emitterLoops,
                    time - e.emitterStart(), em.duration, liveEmitterParticles(em, e.emitterStart(), time)))) {
                it.remove();
            }
        }
        advanceRibbons(mc, model, time);
    }

    private static void advanceInspect(Minecraft mc, FxParticleSource model, double time) {
        float progress = model.getInspectProgressSeconds(mc.player.getMainHandItem());
        if (progress < 0 || progress < previousInspect) {
            EMISSIONS.removeIf(e -> "inspect".equals(e.emitter().trigger));
            removeParticlesIf(p -> p.em.killOnDeactivate && "inspect".equals(p.em.trigger));
            previousInspect = -1f;
        }
        if (progress >= 0) {
            for (GunConfig.FxEmitter em : model.activeFxEmitters()) {
                if (em.enabled && "inspect".equals(em.trigger) && em.at > previousInspect && em.at <= progress) {
                    beginEmission(em, time - (progress - em.at));
                }
            }
        }
        previousInspect = progress;
    }

    private static void clearTransientFx() {
        cancelRibbons(null);
        EMISSIONS.clear();
        ANIMATION_CURSORS.clear();
        ALWAYS_ACC.clear();
        previousInspect = -1f;
        removeParticlesIf(p -> !"held".equals(p.em.trigger));
        EMITTER_MOTIONS.keySet().removeIf(em -> !"held".equals(em.trigger));
        SEEDED.keySet().removeIf(em -> !"held".equals(em.trigger));
        LOCATION_SOURCES.keySet().removeIf(em -> !"held".equals(em.trigger));
    }

    private static float[][] heldBursts(GunConfig.FxEmitter em) {
        if (em.bursts == null) return null;
        float[][] result = new float[em.bursts.length][];
        for (int i = 0; i < result.length; i++) {
            float[] row = em.bursts[i];
            int high = Math.max(0, (int) row[1]);
            int low = row.length > 2 ? Math.max(0, Math.min(high, (int) row[2])) : high;
            result[i] = new float[]{row[0], low == high ? high
                    : java.util.concurrent.ThreadLocalRandom.current().nextInt(low, high + 1)};
        }
        return result;
    }

    /** Invoked only after this frame's actual first-person hand capture, never by GUI/ticks. */
    private static void advanceHeld(Minecraft mc, FxParticleSource model, double time) {
        if (!ownerHasHeld || !model.deferEmissionUntilHand()) return;
        if (Double.isNaN(heldSystemStart)) heldSystemStart = time;
        boolean aiming = model.isShooterAiming(mc);
        for (GunConfig.FxEmitter em : model.activeFxEmitters()) {
            if (!em.enabled || !"held".equals(em.trigger)) continue;
            if ("ribbon".equals(em.type) && em.ribbon != null) {
                boolean hidden = (em.hideWhenAiming && aiming) || (em.onlyWhenAiming && !aiming);
                Ribbon r = findActiveRibbon(em);
                if (!hidden && r == null) beginRibbon(em, time);
                else if (hidden && r != null) r.history.stop();
                continue;
            }
            FxLoopingEmissionSchedule schedule = HELD.get(em);
            if (schedule == null) {
                schedule = new FxLoopingEmissionSchedule(independentClockActive ? 0 : time, em.delay, em.duration, em.rate,
                        em.emitterLoops, em.delayFirstLoopOnly, () -> heldBursts(em), em.rateCurve, em.rateScaleCurve, em.rateLimit);
                HELD.put(em, schedule);
            }
            Vec3 pos = (em.hideWhenAiming && aiming) || (em.onlyWhenAiming && !aiming)
                    ? null : sampleEmitterPos(mc, model, em, time);
            schedule.advance(time, em.lifeMax, pos == null ? 0 : MAX_PARTICLES - PARTS.size(),
                    (birth, age) -> spawn(mc, em, pos, birth, age, heldSystemStart));
        }
    }

    private static boolean advanceAnimations(FxParticleSource model, double time) {
        if (!model.allowTransientFx(Minecraft.getInstance())) {
            clearTransientFx();
            return false;
        }
        boolean active = false;
        model.sampleAnimations();
        for (GunConfig.FxEmitter em : model.activeFxEmitters()) {
            if (!em.enabled || !"animation".equals(em.trigger)) continue;
            var runner = model.animation(em);
            if (runner != null && FxAnimationEndReason.reason(runner) == FxAnimationEndReason.NONE) active = true;
            float progress = runner == null ? -1f : runner.getProgressNs() / 1e9f;
            FxAnimationCursor cursor = ANIMATION_CURSORS.computeIfAbsent(em, key -> new FxAnimationCursor());
            boolean fire = cursor.advance(runner, progress, em.at);
            if (cursor.cancelled()) {
                EMISSIONS.removeIf(e -> e.emitter() == em);
                cancelRibbons(em);
                if (em.killOnDeactivate) removeParticlesIf(p -> p.em == em);
            }
            if (fire) beginEmission(em, time - (progress - em.at));
        }
        return active;
    }

    private static void spawn(Minecraft mc, GunConfig.FxEmitter em, Vec3 pos, double time) {
        spawn(mc, em, pos, time, 0f, 0d);
    }

    private static void spawn(Minecraft mc, GunConfig.FxEmitter em, Vec3 pos, double time, float emitterAge, double systemStart) {
        if (pos == null) return;
        if ("ribbon".equals(em.type) && !em.ribbonRate) return;
        diagSpawnAttempts++;
        if (!"ribbon".equals(em.type) && PARTS.size() >= MAX_PARTICLES) return;
        var rnd = mc.level.random;
        ResourceLocation tex = texture(em.texture);
        if (tex == null) return;
        P p = acquireParticle();
        boolean accepted = false;
        try {
        p.em = em;
        p.alphaMult = em.alphaMultiplier;
        p.cascade = FxCascadeShader.operation(em.material);
        if (p.cascade >= 0 && em.subCols * em.subRows > 64) return;
        p.born = time;
        p.systemStart = systemStart;
        if (em.followBone) p.anchor = ANCHORS.computeIfAbsent(em, key -> new Anchor());

        if (em.mesh != null) {
            ResourceLocation tex2 = texture(em.texture2), tex3 = texture(em.texture3);
            if (p.cascade < 0 && "release_of_magic".equals(em.material) && (tex2 == null || tex3 == null)) return;
            if (p.meshPose == null) p.meshPose = new Matrix4f();
            else p.meshPose.identity();
            if (!ownerModel.fxBoneWorldPose(em.bone, mc, fovScaleNow(), p.meshPose)) return;
            p.meshPose.setTranslation(0, 0, 0);
            if (p.meshScale == null) p.meshScale = new float[3];
            float[] angles = new float[3];
            for (int axis = 0; axis < 3; axis++) {
                p.meshScale[axis] = (em.mesh.scaleMin[axis] + rnd.nextFloat() * (em.mesh.scaleMax[axis] - em.mesh.scaleMin[axis]))
                        * em.meshScaleMultiplier;
                angles[axis] = (em.mesh.rotationMin[axis] + rnd.nextFloat() * (em.mesh.rotationMax[axis] - em.mesh.rotationMin[axis]))
                        * (float) (Math.PI * 2);
            }
            applyAxisLocks(p.meshScale, em.mesh.lockedAxes);
            if (em.mesh.rotationRateMin != null) {
                p.meshBirthAngles = angles;
                p.meshRotationRate = new float[3];
                for (int axis = 0; axis < 3; axis++) {
                    p.meshRotationRate[axis] = em.mesh.rotationRateMin[axis]
                            + rnd.nextFloat() * (em.mesh.rotationRateMax[axis] - em.mesh.rotationRateMin[axis]);
                }
            } else if (em.mesh.rotationRateCurveEval != null) {
                p.meshBirthAngles = angles;
                float u = em.mesh.rotationRateUnitScale;
                p.meshRotationRate = new float[]{u, u, u};
            }
            if (p.meshRotation == null) p.meshRotation = new Matrix4f();
            else p.meshRotation.identity();
            if ("roll_pitch_yaw_candidate".equals(em.mesh.rotationOrder)) {
                p.meshRotation.rotateZ(angles[2]).rotateY(-angles[1]).rotateX(-angles[0]);
            } else if ("pitch_yaw_roll_candidate".equals(em.mesh.rotationOrder)) {
                p.meshRotation.rotateZ(angles[1]).rotateY(-angles[0]).rotateX(-angles[2]);
            } else {
                p.meshRotation.rotateZ(angles[2]).rotateY(angles[1]).rotateX(angles[0]);
            }

            if (p.cascade < 0) {
                if ("release_of_magic".equals(em.material)) {
                    p.renderType = MeshyRenderTypes.fxSourceMesh(tex, tex2, tex3, !"alpha".equalsIgnoreCase(em.blend));
                } else if (em.material.isEmpty()) {
                    p.renderType = MeshyRenderTypes.fxSprite(tex, !"alpha".equalsIgnoreCase(em.blend));
                } else {
                    p.renderType = MeshyRenderTypes.fxSource(tex, !"alpha".equalsIgnoreCase(em.blend),
                            em.material, em.textureScale, em.texturePower, em.textureSrgb);
                }
            }
        } else if (p.cascade < 0) {
            p.renderType = em.material.isEmpty()
                    ? MeshyRenderTypes.fxSprite(tex, !"alpha".equalsIgnoreCase(em.blend))
                    : MeshyRenderTypes.fxSource(tex, !"alpha".equalsIgnoreCase(em.blend), em.material,
                    em.textureScale, em.texturePower, em.textureSrgb);
        }

        if (p.cascade >= 0) {
            p.renderType = FxCascadeShader.type(tex,
                    em.texture2.isEmpty() ? tex : texture(em.texture2),
                    em.texture3.isEmpty() ? tex : texture(em.texture3),
                    em.texture4.isEmpty() ? tex : texture(em.texture4),
                    em.texture5.isEmpty() ? tex : texture(em.texture5),
                    em.material, !"alpha".equalsIgnoreCase(em.blend), em.sourceUnit);
        }

        if (em.sourceLitMode != 0) {
            boolean validLit = em.mesh != null && p.cascade >= 0
                    && ((em.sourceLitMode == 1 && p.cascade == 509) || (em.sourceLitMode == 2 && p.cascade == 508));
            if (!validLit) {
                if (WARNED_UNSUPPORTED_SOURCE_LIT.add(em.name + "|" + em.material + "|" + em.sourceLitMode)) {
                    org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").warn(
                            "[FxParticles] Skipping source_lighting emitter '{}' (material='{}', op={}, mode={}, hasMesh={}): unsupported material/mode",
                            em.name, em.material, p.cascade, em.sourceLitMode, em.mesh != null);
                }
                return;
            }
            p.renderType = FxSourceLitRenderTypes.type(tex,
                    em.texture2.isEmpty() ? tex : texture(em.texture2),
                    em.texture3.isEmpty() ? tex : texture(em.texture3),
                    em.texture4.isEmpty() ? tex : texture(em.texture4),
                    em.texture5.isEmpty() ? tex : texture(em.texture5),
                    em.texture6.isEmpty() ? tex : texture(em.texture6),
                    p.cascade, em.sourceUnit, em.sourceLitMode, em.sourceMaskClip);
        }

        p.seed = rnd.nextFloat();
        p.alphaSeed = rnd.nextFloat();
        p.colorR = em.colorScaleMin[0] + rnd.nextFloat() * (em.colorScaleMax[0] - em.colorScaleMin[0]);
        p.colorG = em.colorScaleMin[1] + rnd.nextFloat() * (em.colorScaleMax[1] - em.colorScaleMin[1]);
        p.colorB = em.colorScaleMin[2] + rnd.nextFloat() * (em.colorScaleMax[2] - em.colorScaleMin[2]);
        if (em.colorSpawnCurveEval != null) {
            p.colorR = em.colorSpawnCurveEval.eval(emitterAge, 0, p.seed) * em.colorScaleMin[0];
            p.colorG = em.colorSpawnCurveEval.eval(emitterAge, 1, p.seed) * em.colorScaleMin[1];
            p.colorB = em.colorSpawnCurveEval.eval(emitterAge, 2, p.seed) * em.colorScaleMin[2];
        } else if (em.colorSpawnCurve != null) {
            p.colorR = FxCurveMotion.value(em.colorSpawnCurve, emitterAge, 1);
            p.colorG = FxCurveMotion.value(em.colorSpawnCurve, emitterAge, 2);
            p.colorB = FxCurveMotion.value(em.colorSpawnCurve, emitterAge, 3);
        }

        if ((em.axisLock != 0 || em.orbit != null || em.inheritVelocity != 0f) && !em.followBone && p.meshPose == null) {
            p.meshPose = new Matrix4f();
            if (!ownerModel.fxBoneWorldPose(em.bone, mc, fovScaleNow(), p.meshPose)) return;
            p.meshPose.setTranslation(0, 0, 0);
        }
        if (em.orbit != null) {
            p.orbit = new FxOrbit.State(em.orbit, emitterAge, rnd.nextLong());
            p.birthEmitterAge = emitterAge;
        }

        p.x = pos.x;
        p.y = pos.y;
        p.z = pos.z;

        if ((em.locationMin != null || em.orbitOffsetMin != null || em.locationCurve != null || em.locationCurveEval != null)
                && em.motionBasis != null) {
            p.localOffset = new Vector3f();
            for (int axis = 0; axis < 3; axis++) {
                float value = em.locationMin == null ? 0f
                        : em.locationMin[axis] + rnd.nextFloat() * (em.locationMax[axis] - em.locationMin[axis]);
                if (em.locationCurveEval != null) value += em.locationCurveEval.eval(emitterAge, axis, p.seed);
                else if (em.locationCurve != null) value += FxCurveMotion.value(em.locationCurve, emitterAge, axis + 1);
                if (em.orbitOffsetMin != null) {
                    value += em.orbitOffsetMin[axis] + rnd.nextFloat() * (em.orbitOffsetMax[axis] - em.orbitOffsetMin[axis]);
                }
                p.localOffset.setComponent(axis, value);
            }
            em.motionBasis.transformDirection(p.localOffset);
            if (!em.followBone) {
                if (p.meshPose == null) {
                    p.meshPose = new Matrix4f();
                    if (!ownerModel.fxBoneWorldPose(em.bone, mc, fovScaleNow(), p.meshPose)) return;
                    p.meshPose.setTranslation(0, 0, 0);
                }
                p.meshPose.transformDirection(p.localOffset);
            }
        }

        double v0 = em.velMin + (em.velMax - em.velMin) * rnd.nextDouble();
        p.vx = (rnd.nextDouble() - 0.5) * 2 * v0;
        p.vy = (rnd.nextDouble() - 0.5) * 2 * v0;
        p.vz = (rnd.nextDouble() - 0.5) * 2 * v0;

        if (em.velocityMin != null && em.velocityMax != null && em.motionBasis != null) {
            MOTION.set(em.velocityMin[0] + rnd.nextFloat() * (em.velocityMax[0] - em.velocityMin[0]),
                    em.velocityMin[1] + rnd.nextFloat() * (em.velocityMax[1] - em.velocityMin[1]),
                    em.velocityMin[2] + rnd.nextFloat() * (em.velocityMax[2] - em.velocityMin[2]));
            if (em.velocityLifeCurve != null || em.velocityLifeCurveEval != null) p.sourceVelocity = new Vector3f(MOTION);
            em.motionBasis.transformDirection(MOTION);
            if (!em.followBone) {
                if (p.meshPose == null) {
                    p.meshPose = new Matrix4f();
                    if (!ownerModel.fxBoneWorldPose(em.bone, mc, fovScaleNow(), p.meshPose)) return;
                    p.meshPose.setTranslation(0, 0, 0);
                }
                p.meshPose.transformDirection(MOTION);
            }
            p.vx = MOTION.x;
            p.vy = MOTION.y;
            p.vz = MOTION.z;
        }

        if (em.velocitySeeded != null) {
            if (p.meshPose == null) {
                p.meshPose = new Matrix4f();
                if (!ownerModel.fxBoneWorldPose(em.bone, mc, fovScaleNow(), p.meshPose)) return;
                p.meshPose.setTranslation(0, 0, 0);
            }
            FxVelocitySeeded.State stream = SEEDED.computeIfAbsent(em, key -> new FxVelocitySeeded.State(key.velocitySeeded));
            stream.beginBirth(systemStart, emitterAge);
            stream.sample(em.followBone, em.motionBasis, em.motionWorldBasis, p.meshPose, p.localOffset, MOTION);
            p.vx = MOTION.x;
            p.vy = MOTION.y;
            p.vz = MOTION.z;
        }

        if (em.worldAccelerationMin != null && em.worldAccelerationMax != null) {
            p.accelX = em.worldAccelerationMin[0] + rnd.nextFloat() * (em.worldAccelerationMax[0] - em.worldAccelerationMin[0]);
            p.accelY = em.worldAccelerationMin[1] + rnd.nextFloat() * (em.worldAccelerationMax[1] - em.worldAccelerationMin[1]);
            p.accelZ = em.worldAccelerationMin[2] + rnd.nextFloat() * (em.worldAccelerationMax[2] - em.worldAccelerationMin[2]);
        }

        if (em.primitiveLocation != null || (em.acceleration != null && !em.acceleration.worldSpace)) {
            if (!em.followBone && p.meshPose == null) {
                p.meshPose = new Matrix4f();
                if (!ownerModel.fxBoneWorldPose(em.bone, mc, fovScaleNow(), p.meshPose)) return;
                p.meshPose.setTranslation(0, 0, 0);
            }
        }
        if (em.primitiveLocation != null) {
            FxPrimitiveLocation.Sample sample = em.primitiveLocation.sample(rnd::nextDouble);
            Matrix4f sourceToSimulation = em.followBone ? em.motionBasis : new Matrix4f(p.meshPose).mul(em.motionBasis);
            em.primitiveLocation.velocity(sample, em.followBone, sourceToSimulation, MOTION);
            p.vx += MOTION.x;
            p.vy += MOTION.y;
            p.vz += MOTION.z;
            sourceToSimulation.transformDirection(sample.offset);
            if (p.localOffset == null) p.localOffset = new Vector3f();
            p.localOffset.add(sample.offset);
        }

        if (em.inheritVelocity != 0f) {
            EmitterMotion emVel = EMITTER_MOTIONS.get(em);
            if (emVel != null && emVel.valid) {
                INHERIT_VEC.set(emVel.vx, emVel.vy, emVel.vz).mul(em.inheritVelocity);
            } else if (mc.player != null) {
                Vec3 pv = mc.player.getDeltaMovement().scale(20.0);
                INHERIT_VEC.set((float) pv.x, (float) pv.y, (float) pv.z).mul(em.inheritVelocity);
            } else {
                INHERIT_VEC.zero();
            }
            if (em.followBone && p.meshPose != null && Math.abs(p.meshPose.determinant()) > 1e-20f) {
                INHERIT_INV.set(p.meshPose).invert().transformDirection(INHERIT_VEC);
            }
            if (INHERIT_VEC.isFinite()) {
                p.vx += INHERIT_VEC.x;
                p.vy += INHERIT_VEC.y;
                p.vz += INHERIT_VEC.z;
            }
        }

        if (em.acceleration != null) {
            p.acceleration = new FxAcceleration.State(em.acceleration, rnd::nextDouble, em.followBone, em.motionBasis, p.meshPose);
        }
        p.age = 0f;
        p.life = Math.max(0.005f, em.lifeMin + (em.lifeMax - em.lifeMin) * rnd.nextFloat());
        p.usePhysicsSim = em.drag > 0f || em.dragCurveEval != null || em.attractor != null;

        if (em.orderedMotion) {
            p.motionAnchor = ANCHORS.computeIfAbsent(em, key -> new Anchor());
            MOTION.set((float) p.vx, (float) p.vy, (float) p.vz);
            p.motion = new FxMotionState(MOTION, p.acceleration, em.velocityLifeCurve, em.velocityLifeCurveEval,
                    p.life, p.seed, em.followBone, em.velocityLifeWorldSpace, em.accelerationFirst,
                    em.motionBasis, em.motionWorldBasis, p.meshPose);
            p.sourceVelocity = null;
        }

        p.size = em.sizeMin + (em.sizeMax - em.sizeMin) * rnd.nextFloat();
        if (em.sizeSamples != null) {
            p.size = 0f;
            for (float[] sample : em.sizeSamples) p.size += sample[0] + rnd.nextFloat() * (sample[1] - sample[0]);
        }
        if (em.sizeYMin >= 0) p.sizeY = em.sizeYMin + (em.sizeYMax - em.sizeYMin) * rnd.nextFloat();
        float sizeMultiplier = em.sizeMultiplierMin + (em.sizeMultiplierMax - em.sizeMultiplierMin) * rnd.nextFloat();
        p.size *= sizeMultiplier;
        if (p.sizeY >= 0) p.sizeY *= sizeMultiplier;
        if (em.sizeYFromX) p.sizeY = p.size;
        if (em.subRandom) p.randomFrame = rnd.nextInt(Math.max(1, em.subCols * em.subRows));
        p.rot = (em.rotationMin + rnd.nextFloat() * (em.rotationMax - em.rotationMin)) * (float) Math.PI * 2f;
        p.spin = Float.isFinite(em.rotationRateMin)
                ? (em.rotationRateMin + rnd.nextFloat() * (em.rotationRateMax - em.rotationRateMin)) * (float) Math.PI * 2f
                : (em.spinMax > 0f ? (rnd.nextFloat() - 0.5f) * 2f * em.spinMax : 0f);
        p.aspect = em.aspect <= 0f ? 1f : em.aspect;
        p.hideAds = em.hideWhenAiming;
        p.onlyAds = em.onlyWhenAiming;
        p.beam = "beam".equalsIgnoreCase(em.type);
        if (p.beam) {
            p.beamState = new FxBeamRenderer.State();
            if (em.beam != null) {
                FxBeamRenderer.initState(mc, ownerModel, em.beam, em.bone, em.boneSpace, p.x, p.y, p.z, p.beamState);
            } else {
                Vec3 direction = mc.player.getViewVector(1f);
                p.beamState.dirX = (float) direction.x;
                p.beamState.dirY = (float) direction.y;
                p.beamState.dirZ = (float) direction.z;
            }
            p.vx = p.vy = p.vz = 0;
        }
        if (em.locationEmitter != null && !copyEmitterLocation(p, mc, time)) return;
        if ("ribbon".equals(em.type)) {
            for (int i = 0; i < RIBBONS.size(); i++) {
                Ribbon r = RIBBONS.get(i);
                if (r.p.em == em && Double.doubleToLongBits(r.systemStart) == Double.doubleToLongBits(systemStart)) {
                    r.append(p, mc, time);
                    break;
                }
            }
            return;
        }
        PARTS.add(p);
        accepted = true;
        diagSpawnAccepted++;
        } finally {
            if (!accepted) releaseParticle(p);
        }
    }

    private static boolean copyEmitterLocation(P destination, Minecraft mc, double birth) {
        FxLocationEmitter definition = destination.em.locationEmitter;
        FxLocationEmitter.State state = LOCATION_SOURCES.computeIfAbsent(destination.em, key -> new FxLocationEmitter.State(key.locationEmitter));
        P source = state.select(PARTS, destination.em.systemScope, destination.em.trigger, destination.systemStart, birth,
                java.util.concurrent.ThreadLocalRandom.current()::nextDouble);
        if (source == null) return true;
        Vec3 camera = mc.gameRenderer.getMainCamera().getPosition();
        float age = (float) (birth - source.born), relative = age / source.life;
        Matrix4f pose = source.meshPose;
        if (source.anchor != null) {
            updateAnchor(source, ownerModel, mc, fovScaleNow(), frame);
            if (!source.anchor.valid) return false;
            pose = source.anchor.meshPose;
        }
        SOURCE_VELOCITY.set((float) source.vx, (float) source.vy, (float) source.vz);
        SOURCE_OFFSET.set(SOURCE_VELOCITY).mul(age);
        boolean simpleSource = source.sourceVelocity == null && source.motion == null && !source.usePhysicsSim;
        if (simpleSource) {
            SOURCE_WORK.set(SOURCE_VELOCITY);
            FxLocationEmitter.snapshotMotion(SOURCE_WORK, source.acceleration, age, pose, SOURCE_OFFSET, SOURCE_VELOCITY);
        }
        if (source.usePhysicsSim && source.motion == null) {
            SOURCE_OFFSET.set(source.simDispX, source.simDispY, source.simDispZ);
        }
        if (source.sourceVelocity != null) {
            for (int axis = 0; axis < 3; axis++) {
                float initial = source.em.velocityLifeAbsolute ? 1f : source.sourceVelocity.get(axis);
                float integral = source.em.velocityLifeCurveEval != null
                        ? source.em.velocityLifeCurveEval.integrate(relative, axis, source.seed)
                        : FxCurveMotion.integral(source.em.velocityLifeCurve, relative, axis + 1);
                float val = source.em.velocityLifeCurveEval != null
                        ? source.em.velocityLifeCurveEval.eval(relative, axis, source.seed)
                        : FxCurveMotion.value(source.em.velocityLifeCurve, relative, axis + 1);
                SOURCE_OFFSET.setComponent(axis, initial * source.life * integral);
                SOURCE_VELOCITY.setComponent(axis, initial * val);
            }
            source.em.motionBasis.transformDirection(SOURCE_OFFSET);
            source.em.motionBasis.transformDirection(SOURCE_VELOCITY);
            if (!source.em.followBone && pose != null) {
                pose.transformDirection(SOURCE_OFFSET);
                pose.transformDirection(SOURCE_VELOCITY);
            }
        }
        if (source.motion != null) {
            if (source.motionAnchor != null) {
                updateMotionAnchor(source, ownerModel, mc, fovScaleNow(), frame);
                if (!source.motionAnchor.valid) return false;
                pose = source.motionAnchor.meshPose;
            }
            source.motion.advance(age, pose);
            SOURCE_OFFSET.set(source.motion.displacement);
            SOURCE_VELOCITY.set(source.motion.velocity);
        } else if (source.acceleration != null && !simpleSource && !source.usePhysicsSim) {
            source.acceleration.advance(age, source.life, source.seed, pose);
            SOURCE_OFFSET.add(source.acceleration.displacement);
            SOURCE_VELOCITY.add(source.acceleration.velocity);
        }
        if (!source.usePhysicsSim) {
            SOURCE_OFFSET.add(0.5f * source.accelX * age * age,
                    0.5f * (source.accelY - source.em.gravity) * age * age,
                    0.5f * source.accelZ * age * age);
        }
        if (source.localOffset != null) SOURCE_OFFSET.add(source.localOffset);
        if (source.anchor != null) {
            pose.transformDirection(SOURCE_OFFSET);
            SOURCE_OFFSET.add(source.anchor.offset);
        } else {
            SOURCE_OFFSET.add((float) (source.x - camera.x), (float) (source.y - camera.y), (float) (source.z - camera.z));
        }
        if (destination.anchor != null) {
            updateAnchor(destination, ownerModel, mc, fovScaleNow(), frame);
            if (!destination.anchor.valid) return false;
            SOURCE_OFFSET.sub(destination.anchor.offset);
            if (destination.localOffset == null) destination.localOffset = new Vector3f();
            SOURCE_INVERSE.set(destination.anchor.meshPose).invert().transformDirection(SOURCE_OFFSET, destination.localOffset);
        } else {
            destination.x = camera.x + SOURCE_OFFSET.x;
            destination.y = camera.y + SOURCE_OFFSET.y;
            destination.z = camera.z + SOURCE_OFFSET.z;
            destination.localOffset = null;
        }
        if (definition.inheritVelocity) {
            Matrix4f from = source.em.followBone ? source.em.motionBasis : source.em.motionWorldBasis;
            Matrix4f to = destination.em.followBone ? destination.em.motionBasis : destination.em.motionWorldBasis;
            if (from == null || to == null) return false;
            SOURCE_INVERSE.set(from).invert().transformDirection(SOURCE_VELOCITY, SOURCE_WORK);
            to.transformDirection(SOURCE_WORK);
            SOURCE_WORK.mul(definition.velocityScale);
            destination.vx += SOURCE_WORK.x;
            destination.vy += SOURCE_WORK.y;
            destination.vz += SOURCE_WORK.z;
        }
        if (definition.inheritRotation) destination.rot += (source.rot + source.spin * age) * definition.rotationScale;
        return true;
    }

    private static void updateMotionAnchor(P p, FxParticleSource model, Minecraft mc, float fovScale, long frame) {
        Anchor a = p.motionAnchor;
        if (a.frame == frame) return;
        a.valid = model.fxBoneWorldOffset(p.em.bone, p.em.offX, p.em.offY, p.em.offZ, p.em.boneSpace,
                mc, fovScale, ANCHOR_POSE, a.offset);
        if (a.valid) {
            a.valid = model.fxBoneWorldPose(p.em.bone, mc, fovScale, a.meshPose);
            a.meshPose.setTranslation(0, 0, 0);
        }
        a.frame = frame;
    }

    private static void updateAnchor(P p, FxParticleSource model, Minecraft mc, float fovScale, long frame) {
        Anchor a = p.anchor;
        if (a.frame == frame) return;
        a.valid = model.fxBoneWorldOffset(p.em.bone, p.em.offX, p.em.offY, p.em.offZ, p.em.boneSpace,
                mc, fovScale, ANCHOR_POSE, a.offset);
        if (a.valid && (p.em.mesh != null || p.em.motionBasis != null || p.acceleration != null || p.usePhysicsSim)) {
            a.valid = model.fxBoneWorldPose(p.em.bone, mc, fovScale, a.meshPose);
            a.meshPose.setTranslation(0, 0, 0);
        }
        a.frame = frame;
    }

    private static void applyAxisLocks(float[] values, String lock) {
        if ("EDVLF_XYZ".equals(lock)) values[1] = values[2] = values[0];
        else if ("EDVLF_XY".equals(lock)) values[1] = values[0];
        else if ("EDVLF_XZ".equals(lock)) values[2] = values[0];
        else if ("EDVLF_YZ".equals(lock)) values[2] = values[1];
    }

    private static ResourceLocation texture(String id) {
        if (id == null || id.isEmpty()) return null;
        ResourceLocation hit = TEX_CACHE.get(id);
        if (hit != null) return hit;
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return null;
        try {
            rl = com.tacz.guns.client.resource.pojo.display.IDisplay.converter.idToFile(rl);
        } catch (Throwable ignored) {
        }
        TEX_CACHE.put(id, rl);
        return rl;
    }

    // ------------------------------------------------------------------ 逐帧推进

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (!isStrictLocalFirstPerson(mc)) {
            clear();
            return;
        }
        FxParticleSource model = currentSource(mc);
        maintainIndependentOwner(mc, model);
        if (!localOwner(mc, model)) {
            clear();
            return;
        }
        syncOwner(mc, model);
        double time = now(mc);
        if (!model.allowTransientFx(mc)) {
            clearTransientFx();
            return;
        }
        if (mc.isPaused()) return;
        final float dt = 0.05f;
        boolean aiming = model.isShooterAiming(mc);
        for (GunConfig.FxEmitter em : model.activeFxEmitters()) {
            if (!em.enabled || !"always".equals(em.trigger)) continue;
            boolean hidden = (em.hideWhenAiming && aiming) || (em.onlyWhenAiming && !aiming);
            if ("ribbon".equals(em.type) && em.ribbon != null) {
                Ribbon r = findActiveRibbon(em);
                if (!hidden && r == null) beginRibbon(em, time);
                else if (hidden && r != null) r.history.stop();
                continue;
            }
            if (em.rate <= 0f) continue;
            if (hidden) {
                ALWAYS_ACC.remove(em);
                continue;
            }
            float acc = ALWAYS_ACC.getOrDefault(em, 0f) + em.rate * dt;
            int count = Math.min((int) acc, MAX_PARTICLES - PARTS.size());
            if (count > 0) {
                Vec3 pos = sampleEmitterPos(mc, model, em, time);
                if (pos != null) {
                    for (int i = 0; i < count; i++) spawn(mc, em, pos, time + em.delay);
                }
            }
            ALWAYS_ACC.put(em, acc - (int) acc);
        }
    }

    // ------------------------------------------------------------------ 渲染

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            afterHandReady = false;
            LEVEL_VIEW_POSE.set(event.getPoseStack().last().pose());
            LEVEL_MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
            LEVEL_PROJECTION.set(RenderSystem.getProjectionMatrix());
            levelViewFrame = BloomPostProcessor.currentFrameId();
            levelSorting = RenderSystem.getVertexSorting();
            levelViewCaptured = true;
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !levelViewCaptured) return;
        levelViewCaptured = false;
        Minecraft mc = Minecraft.getInstance();
        if (!isStrictLocalFirstPerson(mc)) {
            clear();
            FxSceneCapture.clear();
            return;
        }
        FxParticleSource model = currentSource(mc);
        maintainIndependentOwner(mc, model);
        if (!localOwner(mc, model)) {
            clear();
            FxSceneCapture.clear();
            return;
        }
        syncOwner(mc, model);
        double time = now(mc);
        boolean animationActive = false;
        if (!model.allowTransientFx(mc)) clearTransientFx();
        if (!mc.isPaused() && model.allowTransientFx(mc)) {
            if (ownerHasInspect) advanceInspect(mc, model, time);
            animationActive = advanceAnimations(model, time);
            if (!model.deferEmissionUntilHand()) advanceEmissions(mc, model, time);
        }
        boolean visible = model.deferEmissionUntilHand()
                && (ownerHasHeld || animationActive || !EMISSIONS.isEmpty() || !RIBBONS.isEmpty());
        diagActive = model.deferEmissionUntilHand()
                && (ownerHasHeld || animationActive || !EMISSIONS.isEmpty() || !PARTS.isEmpty() || !RIBBONS.isEmpty());
        boolean aiming = model.isShooterAiming(mc);
        for (int i = PARTS.size() - 1; i >= 0; i--) {
            P p = PARTS.get(i);
            double age = time - p.born;
            if (age >= p.life) {
                PARTS.remove(i);
                releaseParticle(p);
            } else if (age >= 0 && !(p.hideAds && aiming) && !(p.onlyAds && !aiming && !"shot".equals(p.em.trigger))) visible = true;
        }
        if (!RIBBONS.isEmpty()) visible = true;
        if (!visible) {
            if (PARTS.isEmpty() && EMISSIONS.isEmpty() && RIBBONS.isEmpty()) FxSceneCapture.clear();
            return;
        }
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        if (!MeshyBuffers.endOculusBatch(buffers)) buffers.endBatch();
        FxSceneCapture.requireSceneDepthThisFrame();
        boolean skipDepthBlit = model instanceof TaczPolyMeshGunModel;
        afterHandReady = FxSceneCapture.beginFrame(mc.getWindow().getWidth(), mc.getWindow().getHeight(), skipDepthBlit);
        if (afterHandReady) diagCaptureOk++;
        else diagCaptureFail++;
        traceMelee("level", model);
    }

    /** True when FxParticles has captured world depth and awaits its renderAfterHand() call this frame. */
    public static boolean hasPendingAfterHand() {
        return afterHandReady;
    }

    /** Called after GameRenderer.renderLevel returns, including Oculus's tail callbacks. */
    public static void renderAfterHand() {
        diagDrawCalls++;
        if (!afterHandReady) {
            diagDrawNotReady++;
            return;
        }
        afterHandReady = false;
        long totalStart = System.nanoTime(), prepared = totalStart, flushed = totalStart, targetReady = totalStart;
        long submissionNs = 0;
        Minecraft mc = Minecraft.getInstance();
        if (!isStrictLocalFirstPerson(mc) || ScreenRenderTracker.isRenderingScreen()) {
            clear();
            FxSceneCapture.clear();
            return;
        }
        FxParticleSource model = currentSource(mc);
        maintainIndependentOwner(mc, model);
        try {
            if (!localOwner(mc, model)) {
                diagDrawNoParts++;
                traceMelee("draw-reject", model);
                clear();
                FxSceneCapture.clear();
                return;
            }
            if (model.deferEmissionUntilHand()) {
                if (!HAND_FRAME.consume(BloomPostProcessor.currentFrameId(), mc.level, model,
                        model.activeFxEmitters(), model.ownershipToken())) {
                    traceMelee("draw-no-current-hand", model);
                    return;
                }
                if (!mc.isPaused()) {
                    double handTime = now(mc);
                    advanceAnimations(model, handTime);
                    advanceEmissions(mc, model, handTime);
                }
                if (!model.allowTransientFx(mc)) clearTransientFx();
                advanceHeld(mc, model, now(mc));
            }
            if (PARTS.isEmpty() && RIBBONS.isEmpty()) {
                diagDrawNoParts++;
                traceMelee("draw-reject", model);
                return;
            }
            OculusStateGuard.ensureUnlockedForComposite();
            if (model instanceof TaczPolyMeshGunModel) FxPreHandDepth.request(model, true, false);
            if (!FxPreHandDepth.repair(model, FxSceneCapture.depthTexture(),
                    mc.getWindow().getWidth(), mc.getWindow().getHeight())) {
                return;
            }
            prepared = System.nanoTime();
            MultiBufferSource.BufferSource worldBuffers = mc.renderBuffers().bufferSource();
            if (!MeshyBuffers.endOculusBatch(worldBuffers)) worldBuffers.endBatch();
            MultiBufferSource.BufferSource buffers = FX_BUFFERS;
            flushed = System.nanoTime();
            if (!FxSceneCapture.beginAfterHand()) return;
            targetReady = System.nanoTime();
            int fxTimerTok = GpuStageTimer.push(GpuStageTimer.Stage.FX_PARTICLES);
            try {
            double time = now(mc);
            long renderStart = System.nanoTime();
            Camera cam = mc.gameRenderer.getMainCamera();
            if (!cam.isInitialized()) return;
            Vec3 camPos = cam.getPosition();
            cam.rotation().transform(RIGHT.set(-1f, 0f, 0f));
            cam.rotation().transform(UP.set(0f, 1f, 0f));
            Matrix4f mat = LEVEL_VIEW_POSE;
            final boolean aiming = model.isShooterAiming(mc);
            final float fovScale = fovScaleNow();
            FxHeldDepth.prepare(model, LEVEL_MODEL_VIEW, LEVEL_VIEW_POSE);
            frame++;

            // Advance particle simulation & populate RenderType-sorted draw queue once per frame.
            buildDrawQueue(mc, model, camPos, aiming, fovScale, time);
            if (DRAW_QUEUE.isEmpty()) return;

            boolean needsScene = false, needsDistortion = false;
            float maxBloom = 0f;
            for (int i = 0; i < DRAW_QUEUE.size(); i++) {
                DrawEntry e = DRAW_QUEUE.get(i);
                GunConfig.FxEmitter em = e.particle != null ? e.particle.em : e.ribbon.p.em;
                int cascade = e.particle != null ? e.particle.cascade : e.ribbon.p.cascade;
                if (cascade >= 0) {
                    needsScene = true;
                    if (FxCascadeShader.isDistortionOperation(cascade)) needsDistortion = true;
                }
                if (e.bloomIntensity > maxBloom) maxBloom = e.bloomIntensity;
            }
            boolean sceneReady = false;
            if (needsScene && FxCascadeShader.isReady()) {
                sceneReady = true;
                FxCascadeShader.prepare(FxSceneCapture.depthTexture(), mc.getWindow().getWidth(),
                        mc.getWindow().getHeight(), (float) (time % 4096.0));
            }

            SAVED_MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
            SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
            VertexSorting savedSorting = RenderSystem.getVertexSorting();
            RenderSystem.getModelViewStack().last().pose().set(LEVEL_MODEL_VIEW);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(LEVEL_PROJECTION, levelSorting);
            if (needsDistortion && sceneReady) {
                FxSceneCapture.requireSceneColorThisFrame();
            }
            boolean prevLdr = FxSourceShader.isLdrOutput();
            try {
                FxSourceShader.setLdrOutput(false);
                for (int pass = needsDistortion && sceneReady ? 1 : 0; pass >= 0; pass--) {
                    if (pass == 1 && !FxSceneCapture.beginDistortion()) continue;
                    FxCascadeShader.setPass(pass);
                    submissionNs += executeDrawPass(buffers, mat, camPos, time, fovScale, pass, sceneReady, false, 1f);
                    if (pass == 1) {
                        FxSceneCapture.compositeDistortion();
                        FxSceneCapture.bindParticleTarget();
                    }
                }

                // Feed effect-only emissive target for 4-stage bloom if any drawn item requests bloom.
                // Share FxSceneCapture's read-only depth only when no cascade shader samples FxSceneDepth (avoids GL feedback loop).
                if (maxBloom > 0f && FxDiagnostics.bloomEnabled() && BloomPostProcessor.currentFrameId() != 0) {
                    int sceneDrawFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                    int winW = mc.getWindow().getWidth(), winH = mc.getWindow().getHeight();
                    int sharedDepthTex = needsScene ? 0 : FxSceneCapture.depthTexture();
                    int sharedDepthFmt = needsScene ? 0 : FxSceneCapture.depthFormat();
                    RenderTarget emissive = BloomPostProcessor.beginEmissivePass(winW, winH, sceneDrawFbo, sharedDepthTex, sharedDepthFmt);
                    if (emissive != null) {
                        try {
                            FxCascadeShader.setPass(0);
                            submissionNs += executeDrawPass(buffers, mat, camPos, time, fovScale, 0, sceneReady, true, maxBloom);
                        } finally {
                            BloomPostProcessor.endEmissivePass(sceneDrawFbo, winW, winH, maxBloom);
                        }
                    }
                }

                FxSceneCapture.presentColor();
                diagDrawSubmitted++;
            } finally {
                FxSourceShader.setLdrOutput(prevLdr);
                FxSourceCoordinates.finish();
                FxCascadeShader.setPass(0);
                RenderSystem.getModelViewStack().last().pose().set(SAVED_MODEL_VIEW);
                RenderSystem.applyModelViewMatrix();
                RenderSystem.setProjectionMatrix(SAVED_PROJECTION, savedSorting);
            }
            MeshPerf.recordEffect(MeshPerf.FX, System.nanoTime() - renderStart);
            } finally {
                GpuStageTimer.pop(fxTimerTok);
            }
        } finally {
            FxHeldDepth.endDraw();
            FxSceneCapture.endFrame();
            OculusStateGuard.resetVanillaBlendModeCache();
            long finished = System.nanoTime();
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED
                    && targetReady > totalStart && finished - totalStart > 20_000_000L && slowDrawReports++ < 12) {
                org.apache.logging.log4j.LogManager.getLogger("MeshyLoader").info(
                        "[FxSlowDraw] totalMs={} prepareMs={} priorFlushMs={} targetMs={} drawMs={} submitMs={} particles={}",
                        (finished - totalStart) / 1e6, (prepared - totalStart) / 1e6,
                        (flushed - prepared) / 1e6, (targetReady - flushed) / 1e6,
                        (finished - targetReady) / 1e6, submissionNs / 1e6, PARTS.size());
            }
        }
    }

    private static DrawEntry acquireDrawEntry() {
        if (drawPoolCursor < DRAW_POOL.size()) {
            return DRAW_POOL.get(drawPoolCursor++);
        }
        DrawEntry created = new DrawEntry();
        DRAW_POOL.add(created);
        drawPoolCursor++;
        return created;
    }

    private static int classifyBucket(GunConfig.FxEmitter em) {
        if (em.wantsCutoutOpaque) return BUCKET_OPAQUE;
        if ("alpha".equalsIgnoreCase(em.blend)) return BUCKET_TRANSLUCENT;
        return BUCKET_ADDITIVE;
    }

    private static float resolveBloomIntensity(GunConfig.FxEmitter em) {
        if (em.bloomIntensity >= 0f) return em.bloomIntensity;
        if (em.wantsCutoutOpaque || "alpha".equalsIgnoreCase(em.blend)) return 0f;
        return 0.35f;
    }

    private static void buildDrawQueue(Minecraft mc, FxParticleSource model, Vec3 camPos,
                                       boolean aiming, float fovScale, double time) {
        DRAW_QUEUE.clear();
        drawPoolCursor = 0;

        Iterator<P> iterator = PARTS.iterator();
        while (iterator.hasNext()) {
            P p = iterator.next();
            p.age = (float) (time - p.born);
            if (p.age < 0) continue;
            if (p.age >= p.life) {
                iterator.remove();
                releaseParticle(p);
                continue;
            }
            if (p.orbit != null) p.orbit.advance(p.age, p.birthEmitterAge + p.age, p.age / p.life);
            if (p.acceleration != null && !p.usePhysicsSim) {
                if (p.anchor != null && p.em.acceleration.worldSpace) {
                    updateAnchor(p, model, mc, fovScale, frame);
                    if (!p.anchor.valid) continue;
                }
                if (p.motion == null) {
                    p.acceleration.advance(p.age, p.life, p.seed, p.anchor == null ? null : p.anchor.meshPose);
                }
            }
            if (p.motion != null) {
                updateMotionAnchor(p, model, mc, fovScale, frame);
                if (!p.motionAnchor.valid) continue;
                float dragVal = evalDrag(p, p.age / p.life);
                Vector3f attrVec = null;
                if (p.em.attractor != null) {
                    if (computeAttractorAccel(p, p.motion.displacement.x, p.motion.displacement.y, p.motion.displacement.z,
                            model, mc, fovScale, camPos, p.age / p.life, ATTRACTOR_ACCEL, true)) {
                        attrVec = ATTRACTOR_ACCEL;
                    }
                }
                p.motion.advance(p.age, p.motionAnchor.meshPose, attrVec, dragVal);
            } else if (p.usePhysicsSim) {
                stepSimplePhysics(p, model, mc, fovScale, camPos);
                if (p.age >= p.life) {
                    iterator.remove();
                    releaseParticle(p);
                    continue;
                }
            }

            if ((p.hideAds && aiming) || (p.onlyAds && !aiming && !"shot".equals(p.em.trigger))) continue;

            float t = p.age / p.life;
            float mult = eval1(p.em.sizeCurveEval, p.em.sizeCurve, t, 1f, p.seed);
            float red = evalColor(p.em.colorCurveEval, p.em.colorCurve, t, 1, p.seed) * p.colorR;
            float green = evalColor(p.em.colorCurveEval, p.em.colorCurve, t, 2, p.seed) * p.colorG;
            float blue = evalColor(p.em.colorCurveEval, p.em.colorCurve, t, 3, p.seed) * p.colorB;
            float alpha = Math.max(0f, eval1(p.em.alphaCurveEval, p.em.alphaCurve, t, 1f, p.seed));
            if (p.em.alphaScaleCurveMin != null && p.em.alphaScaleCurveMax != null) {
                float low = eval1(p.em.alphaScaleCurveMinEval, p.em.alphaScaleCurveMin, t, 1f, p.seed);
                float high = eval1(p.em.alphaScaleCurveMaxEval, p.em.alphaScaleCurveMax, t, 1f, p.seed);
                alpha *= low + (high - low) * p.alphaSeed;
            } else {
                alpha *= eval1(p.em.alphaScaleCurveEval, p.em.alphaScaleCurve, t, 1f, p.seed);
            }
            alpha *= p.alphaMult;
            if ("raw_opaque_alpha".equals(p.em.material)) alpha = 1f;
            if (p.em.material.isEmpty()) {
                red = clamp01(red);
                green = clamp01(green);
                blue = clamp01(blue);
                alpha = clamp01(alpha);
            } else if (p.cascade < 0 && alpha > 1f && !"alpha".equalsIgnoreCase(p.em.blend)) {
                red *= alpha;
                green *= alpha;
                blue *= alpha;
                alpha = 1f;
            }
            if (alpha <= 0.004f || mult <= 0f) continue;

            float half = (p.cascade >= 0 ? p.size * mult : Math.max(0.01f, p.size * mult)) / 32f;
            double x = p.x - camPos.x, y = p.y - camPos.y, z = p.z - camPos.z;
            if (p.anchor != null) {
                Anchor a = p.anchor;
                updateAnchor(p, model, mc, fovScale, frame);
                if (!a.valid) continue;
                x = a.offset.x;
                y = a.offset.y;
                z = a.offset.z;
            }

            if (p.usePhysicsSim && p.motion == null) {
                DISPLACEMENT.set(p.simDispX, p.simDispY, p.simDispZ);
                MOTION.set((float) p.vx, (float) p.vy, (float) p.vz);
            } else {
                MOTION.set((float) p.vx, (float) p.vy, (float) p.vz);
                if (p.anchor != null && p.em.motionBasis != null) p.anchor.meshPose.transformDirection(MOTION);
                DISPLACEMENT.set(MOTION).mul(p.age);
                if (p.sourceVelocity != null) {
                    for (int axis = 0; axis < 3; axis++) {
                        float base = p.em.velocityLifeAbsolute ? 1f : p.sourceVelocity.get(axis);
                        float integral = p.em.velocityLifeCurveEval != null
                                ? p.em.velocityLifeCurveEval.integrate(t, axis, p.seed)
                                : FxCurveMotion.integral(p.em.velocityLifeCurve, t, axis + 1);
                        float val = p.em.velocityLifeCurveEval != null
                                ? p.em.velocityLifeCurveEval.eval(t, axis, p.seed)
                                : FxCurveMotion.value(p.em.velocityLifeCurve, t, axis + 1);
                        DISPLACEMENT.setComponent(axis, base * p.life * integral);
                        MOTION.setComponent(axis, base * val);
                    }
                    p.em.motionBasis.transformDirection(DISPLACEMENT);
                    p.em.motionBasis.transformDirection(MOTION);
                    Matrix4f eventPose = p.anchor != null ? p.anchor.meshPose : p.meshPose;
                    if (eventPose != null) {
                        eventPose.transformDirection(DISPLACEMENT);
                        eventPose.transformDirection(MOTION);
                    }
                }
                if (p.motion != null) {
                    DISPLACEMENT.set(p.motion.displacement);
                    MOTION.set(p.motion.velocity);
                    if (p.anchor != null) {
                        p.anchor.meshPose.transformDirection(DISPLACEMENT);
                        p.anchor.meshPose.transformDirection(MOTION);
                    }
                } else if (p.acceleration != null) {
                    ACCELERATION_DISPLACEMENT.set(p.acceleration.displacement);
                    ACCELERATION_VELOCITY.set(p.acceleration.velocity);
                    if (p.anchor != null) {
                        p.anchor.meshPose.transformDirection(ACCELERATION_DISPLACEMENT);
                        p.anchor.meshPose.transformDirection(ACCELERATION_VELOCITY);
                    }
                    DISPLACEMENT.add(ACCELERATION_DISPLACEMENT);
                    MOTION.add(ACCELERATION_VELOCITY);
                }
                DISPLACEMENT.add(0.5f * p.accelX * p.age * p.age,
                        0.5f * (p.accelY - p.em.gravity) * p.age * p.age,
                        0.5f * p.accelZ * p.age * p.age);
            }

            float ex = (float) (x + DISPLACEMENT.x);
            float ey = (float) (y + DISPLACEMENT.y);
            float ez = (float) (z + DISPLACEMENT.z);
            if (p.localOffset != null) {
                LOCATION.set(p.localOffset);
                if (p.anchor != null) p.anchor.meshPose.transformDirection(LOCATION);
                ex += LOCATION.x;
                ey += LOCATION.y;
                ez += LOCATION.z;
            }
            if (p.orbit != null) {
                LOCATION.set(p.orbit.offset);
                p.em.motionBasis.transformDirection(LOCATION);
                Matrix4f eventPose = p.anchor == null ? p.meshPose : p.anchor.meshPose;
                if (eventPose != null) eventPose.transformDirection(LOCATION);
                if (!LOCATION.isFinite()) continue;
                ex += LOCATION.x;
                ey += LOCATION.y;
                ez += LOCATION.z;
            }
            float cameraOffset = p.em.cameraOffsetCurveEval != null
                    ? p.em.cameraOffsetCurveEval.eval(t, 0, p.seed)
                    : (p.em.cameraOffsetCurve == null ? p.em.cameraOffset : eval1(p.em.cameraOffsetCurve, t, p.em.cameraOffset));
            if (cameraOffset != 0f) {
                float distance = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
                if (distance <= Math.max(0f, cameraOffset)) continue;
                float factor = (distance - cameraOffset) / distance;
                ex *= factor;
                ey *= factor;
                ez *= factor;
            }
            if (p.beam && p.beamState != null && p.em.beam != null) {
                FxBeamRenderer.updateState(mc, model, p.em.beam, p.em.bone, p.em.boneSpace,
                        camPos.x + ex, camPos.y + ey, camPos.z + ez, p.beamState);
            }

            DrawEntry entry = acquireDrawEntry();
            entry.particle = p;
            entry.ribbon = null;
            entry.bucket = classifyBucket(p.em);
            entry.distSq = ex * ex + ey * ey + ez * ez;
            entry.renderType = p.renderType;
            entry.depthFade = p.em.depthFadeDistance;
            entry.subBlend = p.em.subBlend;
            entry.bloomIntensity = resolveBloomIntensity(p.em);
            entry.ex = ex;
            entry.ey = ey;
            entry.ez = ez;
            entry.half = half;
            entry.relAge = t;
            entry.r = red;
            entry.g = green;
            entry.b = blue;
            entry.a = alpha;
            DRAW_QUEUE.add(entry);
        }

        for (int i = 0; i < RIBBONS.size(); i++) {
            Ribbon r = RIBBONS.get(i);
            if (r.history.size() < 2) continue;
            DrawEntry entry = acquireDrawEntry();
            entry.particle = null;
            entry.ribbon = r;
            entry.bucket = classifyBucket(r.p.em);
            entry.distSq = 0f;
            entry.renderType = r.p.renderType;
            entry.depthFade = r.p.em.depthFadeDistance;
            entry.subBlend = r.p.em.subBlend;
            entry.bloomIntensity = resolveBloomIntensity(r.p.em);
            DRAW_QUEUE.add(entry);
        }

        if (DRAW_QUEUE.size() > 1) {
            DRAW_QUEUE.sort(DRAW_ORDER);
        }
    }

    private static float evalDrag(P p, float normAge) {
        if (p.em.dragCurveEval != null) {
            float scale = p.em.drag > 0f ? p.em.drag : 1f;
            return Math.max(0f, scale * p.em.dragCurveEval.eval(normAge, 0, p.seed));
        }
        return Math.max(0f, p.em.drag);
    }

    private static void stepSimplePhysics(P p, FxParticleSource model, Minecraft mc, float fovScale, Vec3 camPos) {
        if (p.age <= p.simElapsed) return;
        float totalDt = p.age - p.simElapsed;
        int substeps = Math.max(1, Math.min(8, (int) Math.ceil(totalDt / 0.025f)));
        float dt = totalDt / substeps;
        float curT = p.age / p.life;

        for (int s = 0; s < substeps; s++) {
            float ax = p.accelX;
            float ay = p.accelY - p.em.gravity;
            float az = p.accelZ;
            if (p.acceleration != null) {
                Matrix4f pose = p.anchor == null ? p.meshPose : p.anchor.meshPose;
                if (p.acceleration.sampleAcceleration(pose, curT, p.seed, ACCELERATION_VELOCITY)) {
                    ax += ACCELERATION_VELOCITY.x;
                    ay += ACCELERATION_VELOCITY.y;
                    az += ACCELERATION_VELOCITY.z;
                }
            }
            if (p.em.attractor != null) {
                if (computeAttractorAccel(p, p.simDispX, p.simDispY, p.simDispZ,
                        model, mc, fovScale, camPos, curT, ATTRACTOR_ACCEL, false)) {
                    ax += ATTRACTOR_ACCEL.x;
                    ay += ATTRACTOR_ACCEL.y;
                    az += ATTRACTOR_ACCEL.z;
                } else if (p.em.attractor.killRadius > 0f && p.age >= p.life) {
                    p.simElapsed = p.age;
                    return;
                }
            }
            p.vx += ax * dt;
            p.vy += ay * dt;
            p.vz += az * dt;

            float drag = evalDrag(p, curT);
            if (drag > 0f) {
                float damp = (float) Math.exp(-drag * dt);
                p.vx *= damp;
                p.vy *= damp;
                p.vz *= damp;
            }
            p.simDispX += (float) (p.vx * dt);
            p.simDispY += (float) (p.vy * dt);
            p.simDispZ += (float) (p.vz * dt);
        }
        p.simElapsed = p.age;
    }

    private static boolean computeAttractorAccel(P p, float dispX, float dispY, float dispZ,
                                                 FxParticleSource model, Minecraft mc, float fovScale,
                                                 Vec3 camPos, float normAge, Vector3f out, boolean anchorLocal) {
        GunConfig.FxAttractor attr = p.em.attractor;
        if (attr == null) return false;
        if (!attr.bone.isEmpty()) {
            if (!model.fxBoneWorldOffset(attr.bone, attr.offset[0], attr.offset[1], attr.offset[2],
                    attr.boneSpace, mc, fovScale, PHYS_SCRATCH_POSE, ATTRACTOR_TARGET)) {
                return false;
            }
            // ATTRACTOR_TARGET is camera-relative world position; convert to particle space.
            if (p.anchor != null) {
                updateAnchor(p, model, mc, fovScale, frame);
                if (!p.anchor.valid) return false;
                ATTRACTOR_TARGET.sub(p.anchor.offset);
            } else {
                ATTRACTOR_TARGET.sub((float) (p.x - camPos.x), (float) (p.y - camPos.y), (float) (p.z - camPos.z));
            }
        } else if (attr.worldSpace) {
            if (p.anchor != null) {
                updateAnchor(p, model, mc, fovScale, frame);
                if (!p.anchor.valid) return false;
                ATTRACTOR_TARGET.set((float) (attr.offset[0] - camPos.x - p.anchor.offset.x),
                        (float) (attr.offset[1] - camPos.y - p.anchor.offset.y),
                        (float) (attr.offset[2] - camPos.z - p.anchor.offset.z));
            } else {
                ATTRACTOR_TARGET.set((float) (attr.offset[0] - p.x),
                        (float) (attr.offset[1] - p.y),
                        (float) (attr.offset[2] - p.z));
            }
        } else {
            ATTRACTOR_TARGET.set(attr.offset[0], attr.offset[1], attr.offset[2]);
            if (p.anchor != null && attr.boneSpace) {
                p.anchor.meshPose.transformDirection(ATTRACTOR_TARGET);
            } else if (p.meshPose != null && attr.boneSpace) {
                p.meshPose.transformDirection(ATTRACTOR_TARGET);
            }
        }

        if (anchorLocal && p.anchor != null && Math.abs(p.anchor.meshPose.determinant()) > 1e-20f) {
            PHYS_SCRATCH_POSE.set(p.anchor.meshPose).invert().transformDirection(ATTRACTOR_TARGET);
        }
        out.set(ATTRACTOR_TARGET).sub(dispX, dispY, dispZ);
        float distSq = out.lengthSquared();
        float dist = (float) Math.sqrt(distSq);
        if (attr.killRadius > 0f && dist <= attr.killRadius) {
            p.age = p.life;
            return false;
        }
        if (dist < 1e-4f || (attr.radius > 0f && dist > attr.radius)) return false;

        float strength = attr.strengthCurve != null
                ? attr.strength * attr.strengthCurve.eval(normAge, 0, p.seed)
                : attr.strength;
        float falloff = switch (attr.falloff) {
            case "linear" -> attr.radius > 0f ? Math.max(0f, 1f - dist / attr.radius) : 1f;
            case "inverse_square", "quadratic" -> 1f / (1f + distSq);
            default -> 1f;
        };
        out.mul((strength * falloff) / dist);
        return out.isFinite();
    }

    private static boolean canUseMeshVbo(P p) {
        if (p.em.mesh == null || !FxMeshVboCache.isSupported()) return false;
        if (FxCascadeShader.requiresSourceCoordinates(p.cascade)) return false;
        if (p.em.sourceLitMode != 0) return false;
        if (p.cascade < 0 && !"release_of_magic".equals(p.em.material)) {
            return p.em.subCols <= 1 && p.em.subRows <= 1;
        }
        return true;
    }

    private static boolean emitMeshVbo(DrawEntry entry, P p, Matrix4f mat, float effR, float effG, float effB, float effA) {
        FxMesh mesh = p.em.mesh;
        if (p.meshRotationRate != null) {
            FxMeshRotation.evaluateCurve(p.meshRotation, mesh.rotationOrder, p.meshBirthAngles,
                    p.meshRotationRate, mesh.rotationRateCurveEval, p.life, p.age, p.seed);
        }
        float t = entry.relAge;
        float sx = mesh.scaleCurveEval != null ? mesh.scaleCurveEval.eval(t, 0, p.seed) : evalColor(mesh.scaleCurve, t, 1);
        float sy = mesh.scaleCurveEval != null ? mesh.scaleCurveEval.eval(t, 1, p.seed) : evalColor(mesh.scaleCurve, t, 2);
        float sz = mesh.scaleCurveEval != null ? mesh.scaleCurveEval.eval(t, 2, p.seed) : evalColor(mesh.scaleCurve, t, 3);
        MESH_TRANSFORM.set(p.anchor == null ? p.meshPose : p.anchor.meshPose)
                .mul(mesh.basis).mul(p.meshRotation)
                .scale(p.meshScale[0] * sx, p.meshScale[1] * sy, p.meshScale[2] * sz);
        if (!MESH_TRANSFORM.isFinite()) return true;
        FX_VBO_MV.set(LEVEL_MODEL_VIEW).mul(mat).translate(entry.ex, entry.ey, entry.ez).mul(MESH_TRANSFORM);
        if (!FX_VBO_MV.isFinite()) return true;

        boolean plainMode = p.cascade < 0 && p.em.material.isEmpty();
        if (!MESH_VBO_SESSION.matches(entry.renderType, entry.depthFade, entry.subBlend)) {
            MESH_VBO_SESSION.close();
            boolean started = MESH_VBO_SESSION.begin(entry.renderType, entry.depthFade, entry.subBlend, plainMode,
                    () -> applyOptionalUniforms(p, entry.depthFade, entry.subBlend));
            if (!started) return false;
        }

        if (plainMode) {
            return MESH_VBO_SESSION.draw(mesh.vertices, FX_VBO_MV,
                    clamp01(effR), clamp01(effG), clamp01(effB), clamp01(effA),
                    0, 0, FULL_BRIGHT & 0xFFFF, (FULL_BRIGHT >>> 16) & 0xFFFF);
        }
        if (p.cascade >= 0) {
            prepareCascadeParticle(p, effR, effG, effB, effA);
            return MESH_VBO_SESSION.draw(mesh.vertices, FX_VBO_MV,
                    cascadeRed, cascadeGreen, cascadeBlue, cascadeAlpha,
                    cascadeAge, cascadePacket, cascadeMix, cascadeSeed);
        }
        if ("release_of_magic".equals(p.em.material)) {
            int age = Math.round(clamp01(t) * 65535f), seed = Math.round(p.seed * 32767f);
            return MESH_VBO_SESSION.draw(mesh.vertices, FX_VBO_MV,
                    encodeMeshColor(effR), encodeMeshColor(effG), encodeMeshColor(effB), clamp01(effA),
                    age, seed, 0, 0);
        }
        float scale = Math.max(1f, Math.max(effR, Math.max(effG, effB)));
        int packedScale = Math.min(32767, (int) Math.ceil(scale * 16f));
        float encodedScale = packedScale / 16f;
        return MESH_VBO_SESSION.draw(mesh.vertices, FX_VBO_MV,
                clamp01(effR / encodedScale), clamp01(effG / encodedScale), clamp01(effB / encodedScale), clamp01(effA),
                1 | (1 << 5), 0, packedScale, 0);
    }

    private static long executeDrawPass(MultiBufferSource.BufferSource buffers, Matrix4f mat,
                                        Vec3 camPos, double time, float fovScale,
                                        int pass, boolean sceneReady, boolean bloomOnly, float bloomNorm) {
        long submissionNs = 0L;
        RenderType lastType = null;
        float lastDepthFade = Float.NaN;
        boolean lastSubBlend = false;
        int meshVerticesLeft = MAX_MESH_VERTICES;
        int heldMeshVerticesLeft = MAX_HELD_MESH_VERTICES;
        int ribbonVertsLeft = MAX_RIBBON_VERTICES;

        try {
        for (int i = 0; i < DRAW_QUEUE.size(); i++) {
            DrawEntry entry = DRAW_QUEUE.get(i);
            float bloomScale = 1f;
            if (bloomOnly) {
                if (entry.bloomIntensity <= 0f || bloomNorm <= 0f) continue;
                bloomScale = Math.max(0f, Math.min(1f, entry.bloomIntensity / bloomNorm));
                if (bloomScale <= 0.001f) continue;
            }

            if (entry.ribbon != null) {
                Ribbon r = entry.ribbon;
                P rp = r.p;
                if (rp.cascade >= 0 && !sceneReady) continue;
                if (pass == 1 && !FxCascadeShader.isDistortionOperation(rp.cascade)) continue;
                if (pass == 0 && FxCascadeShader.isDistortionOperation(rp.cascade)) continue;
                if (ribbonVertsLeft < 4) continue;

                if (MESH_VBO_SESSION.isOpen()) {
                    long s0 = System.nanoTime();
                    MESH_VBO_SESSION.close();
                    submissionNs += System.nanoTime() - s0;
                }
                boolean batchChanged = lastType == null || lastType != entry.renderType
                        || Float.compare(lastDepthFade, entry.depthFade) != 0
                        || lastSubBlend != entry.subBlend;
                if (batchChanged) {
                    if (lastType != null) {
                        FxSourceCoordinates.finish();
                        submissionNs += flushBatch(buffers, lastType);
                    }
                    applyOptionalUniforms(rp, entry.depthFade, entry.subBlend);
                }
                r.consumer = buffers.getBuffer(entry.renderType);
                r.matrix = mat;
                r.bloomAlphaScale = bloomOnly ? bloomScale : 1f;
                try {
                    ribbonVertsLeft -= r.history.emit(time, camPos.x, camPos.y, camPos.z,
                            RIGHT.x, RIGHT.y, RIGHT.z, ribbonVertsLeft, r);
                } finally {
                    r.bloomAlphaScale = 1f;
                    r.consumer = null;
                    r.matrix = null;
                }
                lastType = entry.renderType;
                lastDepthFade = entry.depthFade;
                lastSubBlend = entry.subBlend;
                continue;
            }

            P p = entry.particle;
            if (p.cascade >= 0 && !sceneReady) continue;
            if (pass == 1 && !FxCascadeShader.isDistortionOperation(p.cascade)) continue;

            if (p.em.mesh != null) {
                int needed = p.em.mesh.vertices.length / 3 * 4;
                if ("held".equals(p.em.trigger)) {
                    if (needed > heldMeshVerticesLeft) continue;
                    heldMeshVerticesLeft -= needed;
                } else {
                    if (needed > meshVerticesLeft) continue;
                    meshVerticesLeft -= needed;
                }
            }

            float effR = entry.r;
            float effG = entry.g;
            float effB = entry.b;
            float effA = bloomOnly ? entry.a * bloomScale : entry.a;

            if (canUseMeshVbo(p)) {
                if (lastType != null) {
                    FxSourceCoordinates.finish();
                    submissionNs += flushBatch(buffers, lastType);
                    lastType = null;
                }
                long s0 = System.nanoTime();
                boolean vboOk = emitMeshVbo(entry, p, mat, effR, effG, effB, effA);
                submissionNs += System.nanoTime() - s0;
                if (vboOk) {
                    continue;
                }
                MESH_VBO_SESSION.close();
            } else if (MESH_VBO_SESSION.isOpen()) {
                long s0 = System.nanoTime();
                MESH_VBO_SESSION.close();
                submissionNs += System.nanoTime() - s0;
            }

            boolean batchChanged = lastType == null || lastType != entry.renderType
                    || Float.compare(lastDepthFade, entry.depthFade) != 0
                    || lastSubBlend != entry.subBlend;
            if (batchChanged) {
                if (lastType != null) {
                    FxSourceCoordinates.finish();
                    submissionNs += flushBatch(buffers, lastType);
                }
                applyOptionalUniforms(p, entry.depthFade, entry.subBlend);
            }

            boolean sourceCoordinates = FxCascadeShader.requiresSourceCoordinates(p.cascade);
            VertexConsumer vc = sourceCoordinates
                    ? FxSourceCoordinates.buffer(p.em.motionWorldBasis, LEVEL_MODEL_VIEW, mat, entry.renderType)
                    : buffers.getBuffer(entry.renderType);
            if (vc == null) continue;

            if (com.example.taczmeshloader.util.TmlDebug.ENABLED && !bloomOnly && REPORTED_PROJECTION.add(p.em.material)) {
                org.joml.Vector4f clip = new org.joml.Vector4f(entry.ex, entry.ey, entry.ez, 1);
                mat.transform(clip);
                LEVEL_MODEL_VIEW.transform(clip);
                LEVEL_PROJECTION.transform(clip);
                com.mojang.logging.LogUtils.getLogger().info(
                        "[TML FX projection] material={} center=[{},{},{}] clip={} half={} alpha={}",
                        p.em.material, entry.ex, entry.ey, entry.ez, clip, entry.half, entry.a);
            }

            lastType = entry.renderType;
            lastDepthFade = entry.depthFade;
            lastSubBlend = entry.subBlend;

            if (p.em.mesh != null) {
                emitMesh(vc, mat, entry.ex, entry.ey, entry.ez, p, entry.relAge, effR, effG, effB, effA);
            } else if (p.beam) {
                emitBeam(vc, mat, camPos, entry.ex, entry.ey, entry.ez, p, entry.half, fovScale,
                        effR, effG, effB, effA);
            } else {
                Vector3f right = RIGHT, up = UP;
                if (p.em.axisLock != 0) {
                    FxAxisLock.basis(p.em.axisLock, p.em.motionBasis,
                            p.anchor == null ? p.meshPose : p.anchor.meshPose, STREAK_RIGHT, STREAK_UP);
                    if (!STREAK_RIGHT.isFinite() || !STREAK_UP.isFinite()) continue;
                    right = STREAK_RIGHT;
                    up = STREAK_UP;
                } else if (p.em.velocityAlign) {
                    STREAK_UP.set((float) p.vx, (float) p.vy, (float) p.vz);
                    if (!p.usePhysicsSim) {
                        STREAK_UP.add(p.accelX * p.age, (p.accelY - p.em.gravity) * p.age, p.accelZ * p.age);
                    }
                    float horizontal = STREAK_UP.dot(RIGHT), vertical = STREAK_UP.dot(UP);
                    if (horizontal * horizontal + vertical * vertical > 1e-12f) {
                        STREAK_UP.set(RIGHT).mul(horizontal).fma(vertical, UP).normalize();
                        STREAK_RIGHT.set(RIGHT).mul(vertical).fma(-horizontal, UP).normalize();
                        right = STREAK_RIGHT;
                        up = STREAK_UP;
                    }
                }
                emitQuad(vc, mat, entry.ex, entry.ey, entry.ez, p, right, up, entry.half, effR, effG, effB, effA);
            }
        }
        } finally {
            if (MESH_VBO_SESSION.isOpen()) {
                long s0 = System.nanoTime();
                MESH_VBO_SESSION.close();
                submissionNs += System.nanoTime() - s0;
            }
        }
        FxSourceCoordinates.finish();
        if (lastType != null) {
            submissionNs += flushBatch(buffers, lastType);
        }
        return submissionNs;
    }

    private static long flushBatch(MultiBufferSource.BufferSource buffers, RenderType type) {
        long start = System.nanoTime();
        if (type != null) {
            if (buffers == FX_BUFFERS) {
                buffers.endBatch(type);
            } else if (!MeshyBuffers.endOculusBatch(buffers)) {
                buffers.endBatch(type);
            }
        }
        return System.nanoTime() - start;
    }

    /** Safely pushes optional shader uniforms when supported by the active shader. */
    private static void applyOptionalUniforms(P p, float depthFadeDistance, boolean subBlend) {
        if (p == null) return;
        ShaderInstance shader = null;
        if (p.cascade >= 0) {
            if (p.em.sourceLitMode != 0) {
                shader = FxCascadeShader.getLit(p.cascade, p.em.sourceUnit, p.em.sourceLitMode, p.em.sourceMaskClip);
            } else {
                shader = FxCascadeShader.get(!"alpha".equalsIgnoreCase(p.em.blend), p.cascade, p.em.sourceUnit);
            }
        } else if (!p.em.material.isEmpty()) {
            int op = "red_opacity".equals(p.em.material) ? 1 : "power_subuv".equals(p.em.material) ? 2
                    : "raw_opaque_alpha".equals(p.em.material) ? 3 : "release_of_magic".equals(p.em.material) ? 4
                    : "ui_card_masked".equals(p.em.material) ? 5 : 0;
            shader = FxSourceShader.get(!"alpha".equalsIgnoreCase(p.em.blend), op,
                    p.em.textureScale, p.em.texturePower, p.em.textureSrgb);
        }
        if (shader == null) return;
        com.mojang.blaze3d.shaders.Uniform[] cached = FX_UNIFORM_CACHE.get(shader);
        if (cached == null) {
            cached = new com.mojang.blaze3d.shaders.Uniform[]{
                    shader.getUniform("u_DepthFadeDistance"),
                    shader.getUniform("u_SubUVBlend")
            };
            FX_UNIFORM_CACHE.put(shader, cached);
        }
        if (cached[0] != null) cached[0].set(depthFadeDistance);
        if (cached[1] != null) cached[1].set(subBlend ? 1f : 0f);
    }

    private static float fovScaleNow() {
        try {
            double itemFov = com.tacz.guns.client.event.CameraSetupEvent.ITEM_MODEL_FOV_DYNAMICS.get();
            double levelFov = com.tacz.guns.client.event.CameraSetupEvent.WORLD_FOV_DYNAMICS.get();
            if (itemFov > 0 && levelFov > 0) {
                return (float) (Math.tan(Math.toRadians(itemFov) / 2.0)
                        / Math.tan(Math.toRadians(levelFov) / 2.0));
            }
        } catch (Throwable ignored) {
        }
        return 1f;
    }

    /** Real source triangles, submitted as degenerate quads to the existing buffered pass. */
    private static void emitMesh(VertexConsumer vc, Matrix4f mat, float x, float y, float z, P p,
                                 float t, float r, float g, float b, float a) {
        FxMesh mesh = p.em.mesh;
        if (p.meshRotationRate != null) {
            FxMeshRotation.evaluateCurve(p.meshRotation, mesh.rotationOrder, p.meshBirthAngles,
                    p.meshRotationRate, mesh.rotationRateCurveEval, p.life, p.age, p.seed);
        }
        float sx = mesh.scaleCurveEval != null ? mesh.scaleCurveEval.eval(t, 0, p.seed) : evalColor(mesh.scaleCurve, t, 1);
        float sy = mesh.scaleCurveEval != null ? mesh.scaleCurveEval.eval(t, 1, p.seed) : evalColor(mesh.scaleCurve, t, 2);
        float sz = mesh.scaleCurveEval != null ? mesh.scaleCurveEval.eval(t, 2, p.seed) : evalColor(mesh.scaleCurve, t, 3);
        MESH_TRANSFORM.set(p.anchor == null ? p.meshPose : p.anchor.meshPose)
                .mul(mesh.basis).mul(p.meshRotation)
                .scale(p.meshScale[0] * sx, p.meshScale[1] * sy, p.meshScale[2] * sz);
        if (!MESH_TRANSFORM.isFinite()) return;
        if (p.cascade >= 0) {
            MESH_NORMAL_MATRIX.set(MESH_TRANSFORM).invert().transpose();
            if (!MESH_NORMAL_MATRIX.isFinite()) return;
            MESH_EVENT_NORMAL_MATRIX.set(mat).mul(MESH_NORMAL_MATRIX);
            if (!MESH_EVENT_NORMAL_MATRIX.isFinite()) return;
            prepareCascadeParticle(p, r, g, b, a);
        }
        int position = 0;
        for (float[] row : mesh.vertices) {
            MESH_TRANSFORM.transformDirection(MESH_VERTEX.set(row[0], row[1], row[2]));
            if (!MESH_VERTEX.isFinite()) return;
            MESH_POSITIONS[position++] = MESH_VERTEX.x;
            MESH_POSITIONS[position++] = MESH_VERTEX.y;
            MESH_POSITIONS[position++] = MESH_VERTEX.z;
        }

        if (p.cascade < 0 && p.em.material.isEmpty()) {
            // Plain unlit 3D mesh via fxSprite (POSITION_COLOR_TEX_LIGHTMAP), with optional SubUV cross-blend.
            int cols = Math.max(1, p.em.subCols), rows = Math.max(1, p.em.subRows);
            int total = cols * rows;
            float idx = sourceFrame(p);
            int first = (int) idx;
            float blend = (p.em.subBlend && !p.em.subRandom && total > 1 && !"alpha".equalsIgnoreCase(p.em.blend))
                    ? (idx - first) : 0f;
            emitPlainMeshPass(vc, mat, x, y, z, mesh, r, g, b, a * (1f - blend), first, cols, rows);
            if (blend > 0f && first + 1 < total) {
                emitPlainMeshPass(vc, mat, x, y, z, mesh, r, g, b, a * blend, first + 1, cols, rows);
            }
            return;
        }

        if (p.cascade < 0 && !"release_of_magic".equals(p.em.material)) {
            // Generic FxSourceShader 3D mesh with single-pass shader SubUV cross-frame blend.
            int cols = Math.max(1, p.em.subCols), rows = Math.max(1, p.em.subRows);
            float idx = sourceFrame(p);
            int fr = (int) idx;
            int cx = fr % cols, cy = fr / cols;
            float scale = Math.max(1f, Math.max(r, Math.max(g, b)));
            int packedScale = Math.min(32767, (int) Math.ceil(scale * 16f));
            float encodedScale = packedScale / 16f;
            int mix = p.em.subBlend && !p.em.subRandom ? Math.round((idx - fr) * 255f) : 0;
            for (int i = 0; i < mesh.vertices.length; i += 3) {
                for (int corner = 0; corner < 4; corner++) {
                    int index = i + Math.min(corner, 2);
                    float[] row = mesh.vertices[index];
                    int offset = index * 3;
                    float u = (cx + row[3]) / cols;
                    float v = (cy + row[4]) / rows;
                    vc.vertex(mat, x + MESH_POSITIONS[offset], y + MESH_POSITIONS[offset + 1], z + MESH_POSITIONS[offset + 2])
                            .color(clamp01(r / encodedScale), clamp01(g / encodedScale), clamp01(b / encodedScale), clamp01(a))
                            .uv(u, v).overlayCoords(cols | rows << 5, fr)
                            .uv2(packedScale, mix).normal(0, 0, 1).endVertex();
                }
            }
            return;
        }

        float er = p.cascade >= 0 ? cascadeRed : encodeMeshColor(r);
        float eg = p.cascade >= 0 ? cascadeGreen : encodeMeshColor(g);
        float eb = p.cascade >= 0 ? cascadeBlue : encodeMeshColor(b);
        int age = Math.round(clamp01(t) * 65535f), seed = Math.round(p.seed * 32767f);
        for (int i = 0; i < mesh.vertices.length; i += 3) {
            for (int corner = 0; corner < 4; corner++) {
                int index = i + Math.min(corner, 2);
                float[] row = mesh.vertices[index];
                int offset = index * 3;
                float px = x + MESH_POSITIONS[offset], py = y + MESH_POSITIONS[offset + 1], pz = z + MESH_POSITIONS[offset + 2];
                if (p.cascade >= 0) {
                    if (corner < 3) {
                        MESH_NORMAL.set(row.length >= 8 ? row[5] : 0f, row.length >= 8 ? row[6] : 0f, row.length >= 8 ? row[7] : 1f);
                        MESH_EVENT_NORMAL_MATRIX.transform(MESH_NORMAL).normalize();
                    }
                    cascadeVertex(vc, mat, px, py, pz, row[3], row[4], MESH_NORMAL.x, MESH_NORMAL.y, MESH_NORMAL.z);
                    continue;
                }
                vc.vertex(mat, px, py, pz)
                        .color(er, eg, eb, clamp01(a)).uv(row[3], row[4])
                        .overlayCoords(age, seed).uv2(0, 0).normal(0, 0, 1).endVertex();
            }
        }
    }

    private static void emitPlainMeshPass(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                                          FxMesh mesh, float r, float g, float b, float a,
                                          int fr, int cols, int rows) {
        if (a <= 0.004f) return;
        int cx = fr % cols, cy = fr / cols;
        float cr = clamp01(r), cg = clamp01(g), cb = clamp01(b), ca = clamp01(a);
        for (int i = 0; i < mesh.vertices.length; i += 3) {
            for (int corner = 0; corner < 4; corner++) {
                int index = i + Math.min(corner, 2);
                float[] row = mesh.vertices[index];
                int offset = index * 3;
                float u = (cols > 1 || rows > 1) ? (cx + row[3]) / cols : row[3];
                float v = (cols > 1 || rows > 1) ? (cy + row[4]) / rows : row[4];
                vc.vertex(mat, x + MESH_POSITIONS[offset], y + MESH_POSITIONS[offset + 1], z + MESH_POSITIONS[offset + 2])
                        .color(cr, cg, cb, ca).uv(u, v).uv2(FULL_BRIGHT).endVertex();
            }
        }
    }

    private static float encodeMeshColor(float value) {
        return clamp01((float) (Math.log1p(Math.max(0f, value)) / Math.log(2.0) / 16.0));
    }

    private static float sourceFrame(P p) {
        int total = Math.max(1, p.em.subCols * p.em.subRows);
        if (p.em.subRandom) return Math.max(0, Math.min(total - 1, p.randomFrame));
        float rel = p.life > 1e-6f ? p.age / p.life : 0f;
        if (p.em.subImageCurveEval != null) {
            return Math.max(0, Math.min(total - 1f, p.em.subImageCurveEval.eval(rel, 0, p.seed)));
        }
        return Math.max(0, Math.min(total - 1f, eval1(p.em.subImageCurve, rel, rel * total)));
    }

    private static void prepareCascadeParticle(P p, float r, float g, float b, float a) {
        float index = sourceFrame(p);
        cascadeMix = p.em.subBlend && !p.em.subRandom ? Math.round((index - (int) index) * 255f) : 0;
        cascadeRed = encodeMeshColor(r);
        cascadeGreen = encodeMeshColor(g);
        cascadeBlue = encodeMeshColor(b);
        cascadeAlpha = clamp01((float) (Math.log1p(Math.max(0f, a)) / Math.log(2.0) / 8.0));
        cascadeAge = Math.round(clamp01(p.age / p.life) * 65535f);
        cascadePacket = (int) index | p.em.subCols << 6 | p.em.subRows << 11;
        cascadeSeed = Math.round(p.seed * 32767f) | ("held".equals(p.em.trigger) ? 32768 : 0);
    }

    private static void cascadeVertex(VertexConsumer vc, Matrix4f mat, float x, float y, float z,
                                      float u, float v, float nx, float ny, float nz) {
        vc.vertex(mat, x, y, z).color(cascadeRed, cascadeGreen, cascadeBlue, cascadeAlpha)
                .uv(u, v).overlayCoords(cascadeAge, cascadePacket)
                .uv2(cascadeMix, cascadeSeed).normal(nx, ny, nz).endVertex();
    }

    private static void emitQuad(VertexConsumer vc, Matrix4f mat,
                                 float fx, float fy, float fz, P p,
                                 Vector3f right, Vector3f up, float half,
                                 float r, float g, float b, float a) {
        if (p.cascade >= 0) {
            emitQuadFrame(vc, mat, fx, fy, fz, p, right, up, half, r, g, b, a, 0);
            return;
        }
        int count = p.em.subCols * p.em.subRows;
        float index = sourceFrame(p);
        int first = (int) index;
        if (!p.em.material.isEmpty()) {
            emitQuadFrame(vc, mat, fx, fy, fz, p, right, up, half, r, g, b, a, first);
            return;
        }
        float blend = p.em.subBlend && !p.em.subRandom && !"alpha".equalsIgnoreCase(p.em.blend) ? index - first : 0f;
        emitQuadFrame(vc, mat, fx, fy, fz, p, right, up, half, r, g, b, a * (1f - blend), first);
        if (blend > 0f && first + 1 < count) {
            emitQuadFrame(vc, mat, fx, fy, fz, p, right, up, half, r, g, b, a * blend, first + 1);
        }
    }

    private static void emitQuadFrame(VertexConsumer vc, Matrix4f mat,
                                      float fx, float fy, float fz, P p,
                                      Vector3f right, Vector3f up, float half,
                                      float r, float g, float b, float a, int fr) {
        if (p.cascade >= 0) {
            prepareCascadeParticle(p, r, g, b, a);
            MESH_NORMAL.set(right.y * up.z - right.z * up.y,
                    right.z * up.x - right.x * up.z,
                    right.x * up.y - right.y * up.x);
            mat.transformDirection(MESH_NORMAL).normalize();
            cascadeNormalX = MESH_NORMAL.x;
            cascadeNormalY = MESH_NORMAL.y;
            cascadeNormalZ = MESH_NORMAL.z;
        }
        float t = p.age / p.life;
        final float halfA = p.sizeY >= 0
                ? p.sizeY * eval1(p.em.sizeYCurveEval, p.em.sizeYCurve, t, 1f, p.seed) / 32f
                : half * (p.aspect <= 0f ? 1f : p.aspect);
        float angle = p.rot + p.spin * p.age;
        float cs = (float) Math.cos(angle), sn = (float) Math.sin(angle);
        float rx = right.x() * cs + up.x() * sn;
        float ry = right.y() * cs + up.y() * sn;
        float rz = right.z() * cs + up.z() * sn;
        float ux = up.x() * cs - right.x() * sn;
        float uy = up.y() * cs - right.y() * sn;
        float uz = up.z() * cs - right.z() * sn;
        int cols = Math.max(1, p.em.subCols), rows = Math.max(1, p.em.subRows);
        float u0 = 0f, u1 = 1f, vT = 1f, vB = 0f;
        if (p.cascade < 0 && (cols > 1 || rows > 1)) {
            int cx = fr % cols, cy = fr / cols;
            u0 = (float) cx / cols;
            u1 = (float) (cx + 1) / cols;
            vT = (float) (cy + 1) / rows;
            vB = (float) cy / rows;
        }
        fxVertex(vc, mat, p, fx - rx * half - ux * halfA, fy - ry * half - uy * halfA, fz - rz * half - uz * halfA, r, g, b, a, u0, vT, fr);
        fxVertex(vc, mat, p, fx + rx * half - ux * halfA, fy + ry * half - uy * halfA, fz + rz * half - uz * halfA, r, g, b, a, u1, vT, fr);
        fxVertex(vc, mat, p, fx + rx * half + ux * halfA, fy + ry * half + uy * halfA, fz + rz * half + uz * halfA, r, g, b, a, u1, vB, fr);
        fxVertex(vc, mat, p, fx - rx * half + ux * halfA, fy - ry * half + uy * halfA, fz - rz * half + uz * halfA, r, g, b, a, u0, vB, fr);
    }

    private static void fxVertex(VertexConsumer vc, Matrix4f mat, P p, float x, float y, float z,
                                 float r, float g, float b, float a, float u, float v, int fr) {
        if (p.cascade >= 0) {
            cascadeVertex(vc, mat, x, y, z, u, v, cascadeNormalX, cascadeNormalY, cascadeNormalZ);
            return;
        }
        if (p.em.material.isEmpty()) {
            vc.vertex(mat, x, y, z).color(r, g, b, a).uv(u, v).uv2(FULL_BRIGHT).endVertex();
            return;
        }
        float scale = Math.max(1f, Math.max(r, Math.max(g, b)));
        int packedScale = Math.min(32767, (int) Math.ceil(scale * 16f));
        float encodedScale = packedScale / 16f;
        float idx = sourceFrame(p);
        int mix = p.em.subBlend && !p.em.subRandom ? Math.round((idx - (int) idx) * 255f) : 0;
        vc.vertex(mat, x, y, z).color(clamp01(r / encodedScale), clamp01(g / encodedScale), clamp01(b / encodedScale), clamp01(a))
                .uv(u, v).overlayCoords(p.em.subCols | p.em.subRows << 5, fr)
                .uv2(packedScale, mix).normal(0, 0, 1).endVertex();
    }

    private static void emitBeam(VertexConsumer vc, Matrix4f mat, Vec3 camPos,
                                 float fx, float fy, float fz, P p,
                                 float half, float fovScale,
                                 float r, float g, float b, float a) {
        FxBeamRenderer.Config cfg = p.em.beam;
        if (cfg == null || p.beamState == null) {
            // Defensive fallback if an emitter was constructed programmatically without beam config.
            cfg = new FxBeamRenderer.Config(FxBeamRenderer.TargetMode.LENGTH, "", new float[]{0, 0, 0},
                    false, "world", 0f, false, p.em.beamSegments, 0f, 0f, 0f,
                    -1f, -1f, null, null, null, 0f, 0f, 1f, FxBeamRenderer.UvMode.PER_SEGMENT, false, 0f);
        }
        FxBeamRenderer.State st = p.beamState != null ? p.beamState : new FxBeamRenderer.State();
        float sizeMult = eval1(p.em.sizeCurveEval, p.em.sizeCurve, p.age / p.life, 1f, p.seed);
        if (p.cascade >= 0) {
            MESH_NORMAL.set(RIGHT.y * UP.z - RIGHT.z * UP.y,
                    RIGHT.z * UP.x - RIGHT.x * UP.z,
                    RIGHT.x * UP.y - RIGHT.y * UP.x);
            mat.transformDirection(MESH_NORMAL).normalize();
            cascadeNormalX = MESH_NORMAL.x;
            cascadeNormalY = MESH_NORMAL.y;
            cascadeNormalZ = MESH_NORMAL.z;
        }
        int fr = (int) sourceFrame(p);
        FxBeamRenderer.emitBeam(cfg, st, camPos, fx, fy, fz, RIGHT, UP, half, sizeMult,
                p.em.beamLength, fovScale, p.age, p.seed, r, g, b, a,
                (vx, vy, vz, cr, cg, cb, ca, u, v) -> {
                    if (p.cascade >= 0) {
                        prepareCascadeParticle(p, cr, cg, cb, ca);
                    }
                    fxVertex(vc, mat, p, vx, vy, vz, cr, cg, cb, ca, u, v, fr);
                });
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    private static float eval1(FxCurveEvaluator eval, float[][] c, float t, float dflt, float seed01) {
        if (eval != null) return eval.eval(t, 0, seed01);
        return eval1(c, t, dflt);
    }

    private static float eval1(float[][] c, float t, float dflt) {
        if (c == null || c.length == 0 || c[0].length < 2) return dflt;
        return evalChannel(c, t, 1);
    }

    private static float evalColor(FxCurveEvaluator eval, float[][] c, float t, int col, float seed01) {
        if (eval != null) return eval.eval(t, Math.max(0, col - 1), seed01);
        return evalColor(c, t, col);
    }

    private static float evalColor(float[][] c, float t, int col) {
        if (c == null || c.length == 0 || c[0].length <= col) return 1f;
        return evalChannel(c, t, col);
    }

    private static float evalChannel(float[][] c, float t, int col) {
        if (t <= c[0][0]) return c[0][col];
        if (t >= c[c.length - 1][0]) return c[c.length - 1][col];
        int low = 1, high = c.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (c[mid][0] < t) low = mid + 1;
            else high = mid;
        }
        float t0 = c[low - 1][0], t1 = c[low][0];
        float u = t1 - t0 < 1e-6f ? 1f : (t - t0) / (t1 - t0);
        return c[low - 1][col] + (c[low][col] - c[low - 1][col]) * u;
    }
}
