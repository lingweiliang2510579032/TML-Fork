package com.example.taczmeshloader.gunext.client;

import com.example.taczmeshloader.gunext.GunExtBulletAccess;
import com.example.taczmeshloader.gunext.GunExtBulletData;
import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.FxParticles;
import com.example.taczmeshloader.render.FxSceneCapture;
import com.example.taczmeshloader.render.FxSourceShader;
import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.render.OculusStateGuard;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * World-space additive electric VFX renderer for {@code GunExtClient}:
 * jagged multi-hop chain lightning arcs, Portal-style gravity tether beams,
 * glowing energy orbs / homing missiles / electric grenades, and impact burst shockwaves.
 * Captures matrices in AFTER_PARTICLES, snapshots world depth in AFTER_LEVEL if needed,
 * and draws after renderLevel/Oculus composite via {@link #renderAfterHand()} so shader
 * pipelines are never mutated mid-frame before first-person hand rendering.
 */
@OnlyIn(Dist.CLIENT)
public final class GunExtWorldVfxRenderer {

    private static final ResourceLocation WHITE_TEX = new ResourceLocation("taczmeshloader", "textures/fx/procedural_white.png");
    private static final Matrix4f VIEW_POSE = new Matrix4f();
    private static final Matrix4f MODEL_VIEW = new Matrix4f();
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final Matrix4f SAVED_VIEW = new Matrix4f();
    private static final Matrix4f SAVED_PROJECTION = new Matrix4f();
    private static VertexSorting capturedSorting = VertexSorting.DISTANCE_TO_ORIGIN;
    private static long viewFrame = -1L;
    private static double camX = 0.0;
    private static double camY = 0.0;
    private static double camZ = 0.0;
    private static boolean pendingAfterHand = false;
    private static boolean capturedOwnScene = false;
    private static float pendingPartialTick = 0f;

    private static final class ChainArcEffect {
        final double[] pts;
        final float r, g, b, width;
        final long startMs, durationMs;
        final int shooterId;
        final boolean directBeam;

        ChainArcEffect(double[] pts, float r, float g, float b, float width, long durationMs,
                       int shooterId, boolean directBeam) {
            this.pts = pts;
            this.r = r;
            this.g = g;
            this.b = b;
            this.width = width;
            this.startMs = System.currentTimeMillis();
            this.durationMs = Math.max(80L, durationMs);
            this.shooterId = shooterId;
            this.directBeam = directBeam;
        }
    }

    private static final class BurstEffect {
        final double x, y, z;
        final float maxRadius, r, g, b;
        final long startMs, durationMs;

        BurstEffect(double x, double y, double z, float maxRadius, float r, float g, float b, long durationMs) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.maxRadius = maxRadius;
            this.r = r;
            this.g = g;
            this.b = b;
            this.startMs = System.currentTimeMillis();
            this.durationMs = Math.max(120L, durationMs);
        }
    }

    private static final class WhirlwindEffect {
        final double x, y, z;
        final double vx, vy, vz;
        final float radius;
        final float r, g, b;
        final float r2, g2, b2;
        final long startMs, durationMs;

        WhirlwindEffect(double x, double y, double z, double vx, double vy, double vz,
                        float radius, float r, float g, float b, float r2, float g2, float b2,
                        long durationMs) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.radius = Math.max(0.35f, radius);
            this.r = r; this.g = g; this.b = b;
            this.r2 = r2; this.g2 = g2; this.b2 = b2;
            this.startMs = System.currentTimeMillis();
            this.durationMs = Math.max(200L, durationMs);
        }
    }

    private static final class MissileTrail {
        final List<Vec3> points = new ArrayList<>(28);
        final List<Long> timesMs = new ArrayList<>(28);
        float r, g, b;
        long lastSeenMs;

        MissileTrail(float r, float g, float b, long nowMs) {
            this.r = r;
            this.g = g;
            this.b = b;
            this.lastSeenMs = nowMs;
        }

        void push(double wx, double wy, double wz, long nowMs) {
            this.lastSeenMs = nowMs;
            if (!points.isEmpty()) {
                Vec3 prev = points.get(points.size() - 1);
                double dx = wx - prev.x;
                double dy = wy - prev.y;
                double dz = wz - prev.z;
                if (dx * dx + dy * dy + dz * dz < 0.16 * 0.16) {
                    return;
                }
            }
            points.add(new Vec3(wx, wy, wz));
            timesMs.add(nowMs);
            if (points.size() > 26) {
                points.remove(0);
                timesMs.remove(0);
            }
        }
    }

    private static final List<ChainArcEffect> ARCS = new ArrayList<>();
    private static final List<BurstEffect> BURSTS = new ArrayList<>();
    private static final List<WhirlwindEffect> WHIRLWINDS = new ArrayList<>();
    private static final Map<Integer, MissileTrail> MISSILE_TRAILS = new HashMap<>();

    private GunExtWorldVfxRenderer() {}

    public static synchronized void addChainLightning(double[] pts, float r, float g, float b, float width, int durationTicks) {
        addChainLightning(pts, r, g, b, width, durationTicks, -1, false);
    }

    public static synchronized void addChainLightning(double[] pts, float r, float g, float b, float width,
                                                      int durationTicks, int shooterId, boolean directBeam) {
        if (pts == null || pts.length < 6) return;
        ARCS.add(new ChainArcEffect(pts, r, g, b, width, Math.max(120L, durationTicks * 50L), shooterId, directBeam));
    }

    public static synchronized void addExplosionBurst(double x, double y, double z, float maxRadius, float r, float g, float b) {
        BURSTS.add(new BurstEffect(x, y, z, maxRadius, r, g, b, 420L));
    }

    public static synchronized void addWhirlwind(double x, double y, double z,
                                                 double vx, double vy, double vz,
                                                 float radius,
                                                 float r, float g, float b,
                                                 float r2, float g2, float b2,
                                                 int durationTicks) {
        if (WHIRLWINDS.size() >= 16) WHIRLWINDS.remove(0);
        WHIRLWINDS.add(new WhirlwindEffect(x, y, z, vx, vy, vz, radius, r, g, b, r2, g2, b2,
                Math.max(200L, durationTicks * 50L)));
    }

    @SubscribeEvent
    public static synchronized void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            ARCS.clear();
            BURSTS.clear();
            WHIRLWINDS.clear();
            MISSILE_TRAILS.clear();
            return;
        }
        long now = System.currentTimeMillis();
        ARCS.removeIf(a -> (now - a.startMs) >= a.durationMs);
        BURSTS.removeIf(b -> (now - b.startMs) >= b.durationMs);
        WHIRLWINDS.removeIf(w -> (now - w.startMs) >= w.durationMs);
        MISSILE_TRAILS.values().removeIf(mt -> (now - mt.lastSeenMs) > 380L);
    }

    public static synchronized boolean projectWorldToGui(double wx, double wy, double wz,
                                                         int guiW, int guiH, float[] outXY) {
        if (viewFrame < 0L || guiW <= 0 || guiH <= 0 || outXY == null || outXY.length < 2) {
            return false;
        }
        org.joml.Vector4f clip = new org.joml.Vector4f(
                (float) (wx - camX), (float) (wy - camY), (float) (wz - camZ), 1.0f);
        VIEW_POSE.transform(clip);
        MODEL_VIEW.transform(clip);
        PROJECTION.transform(clip);
        if (clip.w <= 0.05f) {
            return false;
        }
        float ndcX = clip.x / clip.w;
        float ndcY = clip.y / clip.w;
        outXY[0] = (ndcX * 0.5f + 0.5f) * guiW;
        outXY[1] = (0.5f - ndcY * 0.5f) * guiH;
        return Float.isFinite(outXY[0]) && Float.isFinite(outXY[1]);
    }

    @SubscribeEvent
    public static synchronized void onRenderLevel(RenderLevelStageEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            VIEW_POSE.set(event.getPoseStack().last().pose());
            MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
            PROJECTION.set(RenderSystem.getProjectionMatrix());
            capturedSorting = RenderSystem.getVertexSorting();
            Vec3 cp = event.getCamera().getPosition();
            camX = cp.x;
            camY = cp.y;
            camZ = cp.z;
            viewFrame = BloomPostProcessor.currentFrameId();
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL
                || viewFrame != BloomPostProcessor.currentFrameId()) {
            return;
        }

        var grabs = GunExtClient.getActiveGrabs();
        var bulletIds = GunExtClient.getSpecialBulletIds();
        if (ARCS.isEmpty() && BURSTS.isEmpty() && WHIRLWINDS.isEmpty() && MISSILE_TRAILS.isEmpty()
                && grabs.isEmpty() && bulletIds.isEmpty()) {
            pendingAfterHand = false;
            capturedOwnScene = false;
            return;
        }

        pendingAfterHand = true;
        pendingPartialTick = event.getPartialTick();
        if (!FxSceneCapture.isActive()) {
            MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
            if (!MeshyBuffers.endOculusBatch(buffers)) buffers.endBatch();
            FxSceneCapture.requireSceneDepthThisFrame();
            capturedOwnScene = FxSceneCapture.beginFrame(mc.getWindow().getWidth(), mc.getWindow().getHeight());
        } else {
            capturedOwnScene = false;
        }
    }

    /** Called after GameRenderer.renderLevel and Oculus composite finish, before FxParticles.renderAfterHand(). */
    public static synchronized void renderAfterHand() {
        if (!pendingAfterHand) return;
        pendingAfterHand = false;
        boolean ownScene = capturedOwnScene;
        capturedOwnScene = false;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || ScreenRenderTracker.isRenderingScreen()
                || viewFrame != BloomPostProcessor.currentFrameId()) {
            if (ownScene && !FxParticles.hasPendingAfterHand()) {
                FxSceneCapture.endFrame();
            }
            return;
        }

        var grabs = GunExtClient.getActiveGrabs();
        var bulletIds = GunExtClient.getSpecialBulletIds();
        if (ARCS.isEmpty() && BURSTS.isEmpty() && WHIRLWINDS.isEmpty() && MISSILE_TRAILS.isEmpty()
                && grabs.isEmpty() && bulletIds.isEmpty()) {
            if (ownScene && !FxParticles.hasPendingAfterHand()) {
                FxSceneCapture.endFrame();
            }
            return;
        }

        ShaderInstance shader = FxSourceShader.get(true, 0, 1f, 1f, false);
        if (shader == null) {
            if (ownScene && !FxParticles.hasPendingAfterHand()) {
                FxSceneCapture.endFrame();
            }
            return;
        }

        long now = System.currentTimeMillis();
        float pt = pendingPartialTick;
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        Vector3f lookDir = mc.gameRenderer.getMainCamera().getLookVector();
        BufferBuilder bb = Tesselator.getInstance().getBuilder();
        Matrix4f m = VIEW_POSE;

        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.NEW_ENTITY);

        // 1. Chain Lightning jagged arcs
        Iterator<ChainArcEffect> arcIt = ARCS.iterator();
        while (arcIt.hasNext()) {
            ChainArcEffect arc = arcIt.next();
            long el = now - arc.startMs;
            if (el >= arc.durationMs) {
                arcIt.remove();
                continue;
            }
            float p = (float) el / (float) arc.durationMs;
            float fade = 1.0f - p * p;
            int nPts = arc.pts.length / 3;
            for (int i = 0; i < nPts - 1; i++) {
                Vec3 a = new Vec3(arc.pts[i * 3] - cam.x, arc.pts[i * 3 + 1] - cam.y, arc.pts[i * 3 + 2] - cam.z);
                Vec3 b = new Vec3(arc.pts[(i + 1) * 3] - cam.x, arc.pts[(i + 1) * 3 + 1] - cam.y, arc.pts[(i + 1) * 3 + 2] - cam.z);
                long seed = (arc.startMs / 40L) + i * 31L;
                if (i == 0 && arc.directBeam) {
                    if (arc.shooterId == mc.player.getId() && mc.options.getCameraType().isFirstPerson()) {
                        Vec3 gLook = mc.player.getViewVector(pt).normalize();
                        Vec3 right = gLook.cross(new Vec3(0, 1, 0));
                        right = right.lengthSqr() > 1e-4 ? right.normalize() : new Vec3(1, 0, 0);
                        Vec3 up = right.cross(gLook).normalize();
                        double dist = b.length();
                        double fwd = Math.min(1.30, Math.max(0.50, dist * 0.32));
                        a = gLook.scale(fwd).add(right.scale(fwd * 0.135)).add(up.scale(-fwd * 0.145));
                    }
                    // Three-layer thunder-laser: royal-blue plasma sheath, crisp white core, and branching filaments
                    drawJaggedBolt(bb, m, a, b, arc.width * 0.96f, 4, 0.008f, seed,
                            arc.r, arc.g, arc.b, fade * 0.88f, 0.36f);
                    drawJaggedBolt(bb, m, a, b, arc.width * 0.30f, 4, 0.005f, seed,
                            0.95f, 0.97f, 1.0f, fade, 0.30f);
                    drawJaggedBolt(bb, m, a, b, arc.width * 0.20f, 10, 0.085f, seed + 17L,
                            Math.min(1f, arc.r + 0.14f), Math.min(1f, arc.g + 0.22f), 1.0f, fade * 0.72f, 0.32f);
                    drawJaggedBolt(bb, m, a, b, arc.width * 0.20f, 10, 0.085f, seed + 53L,
                            Math.min(1f, arc.r + 0.14f), Math.min(1f, arc.g + 0.22f), 1.0f, fade * 0.65f, 0.32f);
                    drawRadialOrb(bb, m, (float) b.x, (float) b.y, (float) b.z, lookDir, 0.34f * fade,
                            Math.min(1f, arc.r + 0.25f), Math.min(1f, arc.g + 0.30f), 1.0f,
                            fade * 0.90f, 14, 44);
                } else {
                    drawJaggedBolt(bb, m, a, b, arc.width, 8, 0.20f, seed,
                            arc.r, arc.g, arc.b, fade, 1.0f);
                }
            }
        }

        // 2. Gravity grab tether beams, swirling vortex rings & target arcs
        double spinT = (now % 100000L) * 0.001;
        for (GunExtClient.GrabVisual gv : grabs) {
            Entity grabber = mc.level.getEntity(gv.grabberId);
            Entity target = mc.level.getEntity(gv.targetId);
            if (grabber == null || target == null) continue;
            Vec3 gLook = grabber instanceof Player gp ? gp.getViewVector(pt) : grabber.getLookAngle();
            Vec3 right = gLook.cross(new Vec3(0, 1, 0));
            if (right.lengthSqr() > 1e-4) {
                right = right.normalize();
            } else {
                right = new Vec3(1, 0, 0);
            }
            Vec3 end = target.getPosition(pt).add(0, target.getBbHeight() * 0.52, 0).subtract(cam);
            boolean fpSelf = (grabber == mc.player && mc.options.getCameraType().isFirstPerson());
            Vec3 start;
            float boltHalfWidth;
            float boltJitter;
            float startWidthScale;
            if (fpSelf) {
                Vec3 up = right.cross(gLook);
                if (up.lengthSqr() > 1e-4) up = up.normalize();
                double fwd = Math.min(1.15, Math.max(0.45, end.length() * 0.42));
                start = gLook.scale(fwd).add(right.scale(fwd * 0.145)).add(up.scale(-fwd * 0.135));
                boltHalfWidth = 0.032f;
                boltJitter = 0.065f;
                startWidthScale = 0.28f;
            } else {
                Vec3 gPos = grabber.getPosition(pt).add(0, grabber.getEyeHeight() - 0.12, 0);
                start = gPos.add(gLook.scale(0.62)).add(right.scale(0.24)).subtract(cam);
                boltHalfWidth = 0.055f;
                boltJitter = 0.09f;
                startWidthScale = 0.50f;
            }
            long seed = now / 35L + gv.targetId * 17L;
            drawJaggedBolt(bb, m, start, end, boltHalfWidth, 12, boltJitter, seed,
                    gv.r, gv.g, gv.b, 0.94f, startWidthScale);
            float baseR = (float) Math.max(0.55, target.getBbWidth() * 0.72 + 0.22);
            // Soft indigo/cyan vortex core glow + dual counter-rotating tilted swirl rings
            drawRadialOrb(bb, m, (float) end.x, (float) end.y, (float) end.z, lookDir, baseR * 1.15f,
                    gv.r * 0.42f, gv.g * 0.65f, Math.min(1f, gv.b * 1.1f), 0.36f, 18, 22);
            drawRadialOrb(bb, m, (float) end.x, (float) end.y, (float) end.z, lookDir, baseR * 0.52f,
                    Math.min(1f, gv.r + 0.35f), Math.min(1f, gv.g + 0.35f), 1f, 0.58f, 16, 36);
            drawOrientedRing(bb, m, end.x, end.y, end.z, baseR * 0.55f, baseR * 1.28f,
                    gv.r * 0.75f, gv.g, Math.min(1f, gv.b + 0.15f), 0.76f, 24, 28,
                    0.38f, 0.22f, (float) (spinT * 4.2), (float) (Math.PI * 1.45));
            drawOrientedRing(bb, m, end.x, end.y, end.z, baseR * 0.72f, baseR * 1.42f,
                    gv.r * 0.45f, gv.g * 0.85f, 1f, 0.65f, 24, 24,
                    -0.44f, 0.31f, (float) (-spinT * 3.4 + 1.8), (float) (Math.PI * 1.65));
            drawHorizontalRing(bb, m, end.x, end.y, end.z,
                    baseR * 0.82f, baseR * 1.05f,
                    gv.r, gv.g, gv.b, 0.72f, 22, 26);
            // Orbiting jagged tether sparks around grabbed target
            for (int k = 0; k < 4; k++) {
                double a0 = spinT * 6.5 + k * (Math.PI * 0.5);
                double a1 = a0 + 1.75;
                Vec3 p0 = new Vec3(end.x + Math.cos(a0) * baseR * 0.92, end.y - 0.38, end.z + Math.sin(a0) * baseR * 0.92);
                Vec3 p1 = new Vec3(end.x + Math.cos(a1) * baseR * 0.92, end.y + 0.38, end.z + Math.sin(a1) * baseR * 0.92);
                drawJaggedBolt(bb, m, p0, p1, 0.026f, 6, 0.08f, seed + k * 71L,
                        gv.r, gv.g, gv.b, 0.82f, 0.9f);
            }
        }

        // 3. Special glowing orbs / bounce grenades / homing missiles
        for (int id : bulletIds) {
            Entity ent = mc.level.getEntity(id);
            if (ent == null || !ent.isAlive() || !((Object) ent instanceof GunExtBulletAccess access)) continue;
            GunExtBulletData bd = access.tml$getGunExtBulletData();
            if (bd == null) continue;
            double wx = net.minecraft.util.Mth.lerp(pt, ent.xOld, ent.getX());
            double wy = net.minecraft.util.Mth.lerp(pt, ent.yOld, ent.getY());
            double wz = net.minecraft.util.Mth.lerp(pt, ent.zOld, ent.getZ());
            float r = ((bd.rgbColor >> 16) & 0xFF) / 255f;
            float g = ((bd.rgbColor >> 8) & 0xFF) / 255f;
            float b = (bd.rgbColor & 0xFF) / 255f;
            if (bd.mode == GunExtBulletData.Mode.HOMING_MISSILE) {
                MissileTrail trail = MISSILE_TRAILS.computeIfAbsent(id, k -> new MissileTrail(r, g, b, now));
                trail.r = r;
                trail.g = g;
                trail.b = b;
                trail.push(wx, wy, wz, now);
            }
            double ex = wx - cam.x;
            double ey = wy - cam.y;
            double ez = wz - cam.z;
            double fwd = ex * lookDir.x + ey * lookDir.y + ez * lookDir.z;
            if (fwd <= 0.20) continue;
            double dist = Math.sqrt(ex * ex + ey * ey + ez * ez);
            float s = bd.orbScale;
            boolean fpOwn = (ent instanceof net.minecraft.world.entity.projectile.Projectile proj
                    && proj.getOwner() == mc.player
                    && mc.options.getCameraType().isFirstPerson());
            if (bd.mode == GunExtBulletData.Mode.RICOCHET) {
                boolean fpOwnMuzzle = fpOwn && !bd.bounced;
                double minDist = fpOwnMuzzle ? 2.15 : 0.45;
                if (dist < minDist) continue;
                double fadeSpan = fpOwnMuzzle ? 1.35 : 0.55;
                float nearFade = (float) Math.min(1.0, Math.max(0.0, (dist - minDist) / fadeSpan));
                if (fpOwnMuzzle && dist < 5.4) {
                    Vec3 vLook = new Vec3(lookDir.x, lookDir.y, lookDir.z);
                    if (vLook.lengthSqr() > 1e-6) {
                        vLook = vLook.normalize();
                        Vec3 camRight = vLook.cross(new Vec3(0, 1, 0));
                        camRight = camRight.lengthSqr() > 1e-4 ? camRight.normalize() : new Vec3(1, 0, 0);
                        Vec3 camUp = camRight.cross(vLook).normalize();
                        double tMuz = Math.min(1.0, Math.max(0.0, (5.4 - dist) / (5.4 - minDist)));
                        ex += camRight.x * (0.34 * tMuz) + camUp.x * (-0.30 * tMuz);
                        ey += camRight.y * (0.34 * tMuz) + camUp.y * (-0.30 * tMuz);
                        ez += camRight.z * (0.34 * tMuz) + camUp.z * (-0.30 * tMuz);
                    }
                }
                drawCrescentEnergyWave(bb, m, ex, ey, ez, ent.getDeltaMovement(), lookDir, dist, s, r, g, b, nearFade);
                continue;
            }
            double minDist = fpOwn ? Math.max(0.85, s * 2.8) : Math.max(0.45, s * 1.5);
            if (dist < minDist) continue;
            double fadeSpan = fpOwn ? 1.15 : 0.85;
            float nearFade = (float) Math.min(1.0, Math.max(0.0, (dist - minDist) / fadeSpan));
            if (fpOwn && dist < 4.0) {
                Vec3 vLook = new Vec3(lookDir.x, lookDir.y, lookDir.z);
                if (vLook.lengthSqr() > 1e-6) {
                    vLook = vLook.normalize();
                    Vec3 camRight = vLook.cross(new Vec3(0, 1, 0));
                    camRight = camRight.lengthSqr() > 1e-4 ? camRight.normalize() : new Vec3(1, 0, 0);
                    Vec3 camUp = camRight.cross(vLook).normalize();
                    double tMuz = Math.min(1.0, Math.max(0.0, (4.0 - dist) / (4.0 - minDist)));
                    ex += camRight.x * (0.18 * tMuz) + camUp.x * (-0.14 * tMuz);
                    ey += camRight.y * (0.18 * tMuz) + camUp.y * (-0.14 * tMuz);
                    ez += camRight.z * (0.18 * tMuz) + camUp.z * (-0.14 * tMuz);
                }
            }
            float maxR = (float) (dist * 0.34);
            float outerR = Math.min(s * 1.45f, maxR);
            float coreR = Math.min(s * 0.68f, maxR * 0.55f);
            int coreLight = Math.round(16 + 22 * nearFade);
            drawRadialOrb(bb, m, (float) ex, (float) ey, (float) ez, lookDir, outerR,
                    r * r, g * g, b * b, 0.68f * nearFade, 16, 26);
            drawRadialOrb(bb, m, (float) ex, (float) ey, (float) ez, lookDir, coreR,
                    Math.min(1f, r + 0.55f), Math.min(1f, g + 0.55f), Math.min(1f, b + 0.55f),
                    0.95f * nearFade, 16, coreLight);
        }

        // 3b. Curved homing missile contrail ribbons (persist & fade for 360ms after detonation)
        Iterator<Map.Entry<Integer, MissileTrail>> mti = MISSILE_TRAILS.entrySet().iterator();
        while (mti.hasNext()) {
            MissileTrail mt = mti.next().getValue();
            long idleAge = now - mt.lastSeenMs;
            if (idleAge > 380L) {
                mti.remove();
                continue;
            }
            int np = mt.points.size();
            if (np < 2) continue;
            float fadeOut = Math.max(0f, 1.0f - (float) idleAge / 360.0f);
            for (int i = 0; i < np - 1; i++) {
                float u0 = (float) i / (float) (np - 1);
                float u1 = (float) (i + 1) / (float) (np - 1);
                float ageFade0 = Math.max(0f, 1.0f - (float) (now - mt.timesMs.get(i)) / 420.0f);
                float ageFade1 = Math.max(0f, 1.0f - (float) (now - mt.timesMs.get(i + 1)) / 420.0f);
                float alphaSeg = Math.max(ageFade0, ageFade1) * fadeOut * (0.25f + 0.75f * u1);
                if (alphaSeg <= 0.02f) continue;
                Vec3 pA = mt.points.get(i).subtract(cam);
                Vec3 pB = mt.points.get(i + 1).subtract(cam);
                float hwOuterA = 0.010f + 0.075f * u0;
                float hwOuterB = 0.010f + 0.075f * u1;
                float hwCoreA = 0.004f + 0.028f * u0;
                float hwCoreB = 0.004f + 0.028f * u1;
                drawSegmentRibbon(bb, m, pA, pB, hwOuterA, hwOuterB,
                        mt.r * mt.r, mt.g * mt.g, mt.b * mt.b, 0.72f * alphaSeg, 26);
                drawSegmentRibbon(bb, m, pA, pB, hwCoreA, hwCoreB,
                        Math.min(1f, mt.r + 0.55f), Math.min(1f, mt.g + 0.60f), 1.0f,
                        0.96f * alphaSeg, 44);
            }
        }

        // 4. Non-destructive explosion burst shockwaves & radiating plasma lightning arcs
        Iterator<BurstEffect> bit = BURSTS.iterator();
        while (bit.hasNext()) {
            BurstEffect b = bit.next();
            long el = now - b.startMs;
            if (el >= b.durationMs) {
                bit.remove();
                continue;
            }
            float p = (float) el / (float) b.durationMs;
            float ease = 1.0f - (1.0f - p) * (1.0f - p);
            float fade = (float) Math.pow(1.0f - p, 1.35);
            float rad = 0.45f + (b.maxRadius - 0.30f) * ease;
            double bx = b.x - cam.x;
            double by = b.y - cam.y;
            double bz = b.z - cam.z;
            drawHorizontalRing(bb, m, bx, by + 0.06, bz, Math.max(0.12f, rad * 0.60f), rad * 1.12f,
                    b.r * b.r, b.g * b.g, b.b * b.b, fade * 0.92f, 28, 30);
            double bDist = Math.sqrt(bx * bx + by * by + bz * bz);
            if (bDist >= 0.25) {
                float capR = (float) Math.max(0.15, bDist * 0.48);
                float nearCut = bDist < b.maxRadius * 1.15
                        ? Math.min(1.0f, (float) (bDist / Math.max(0.1, b.maxRadius * 1.15)))
                        : 1.0f;
                drawRadialOrb(bb, m, (float) bx, (float) by, (float) bz, lookDir, Math.min(rad * 1.05f, capR),
                        b.r * 0.85f, b.g * 0.95f, Math.min(1f, b.b + 0.15f), fade * 0.70f * nearCut, 18, 32);
                drawRadialOrb(bb, m, (float) bx, (float) by, (float) bz, lookDir, Math.min(rad * 0.58f, capR * 0.60f),
                        Math.min(1f, b.r + 0.55f), Math.min(1f, b.g + 0.55f), Math.min(1f, b.b + 0.55f),
                        fade * 0.95f * nearCut, 16, 44);
            }
            // Radiating electric arcs from detonation center
            long bSeed = (b.startMs / 35L) * 41L + (now / 45L) * 19L;
            Vec3 origin = new Vec3(bx, by, bz);
            for (int k = 0; k < 6; k++) {
                double theta = (2.0 * Math.PI * k) / 6.0 + hashFloat(b.startMs + k * 13L) * 0.35;
                double phi = 0.35 * hashFloat(b.startMs + k * 29L);
                double arcLen = rad * (1.05 + 0.25 * (1.0 - p));
                Vec3 tip = new Vec3(
                        bx + Math.cos(theta) * Math.cos(phi) * arcLen,
                        by + Math.sin(phi) * arcLen + 0.15,
                        bz + Math.sin(theta) * Math.cos(phi) * arcLen
                );
                drawJaggedBolt(bb, m, origin, tip, 0.042f, 6, 0.14f, bSeed + k * 67L,
                        b.r, b.g, b.b, fade * 0.94f, 0.45f);
            }
        }

        // 5. Spinning melee whirlwind projectiles (wide horizontal rotating plasma blade disc)
        Iterator<WhirlwindEffect> wit = WHIRLWINDS.iterator();
        while (wit.hasNext()) {
            WhirlwindEffect w = wit.next();
            long el = now - w.startMs;
            if (el >= w.durationMs) {
                wit.remove();
                continue;
            }
            float dtSec = el / 1000.0f;
            Vec3 start = new Vec3(w.x, w.y, w.z);
            Vec3 target = new Vec3(
                    w.x + w.vx * 20.0 * dtSec,
                    w.y + w.vy * 20.0 * dtSec,
                    w.z + w.vz * 20.0 * dtSec
            );
            float impactFade = 1.0f;
            BlockHitResult clip = mc.level.clip(new ClipContext(
                    start, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
            if (clip.getType() == HitResult.Type.BLOCK && !clip.isInside()) {
                double hitDist = clip.getLocation().distanceTo(start);
                double speedSec = Math.hypot(w.vx, Math.hypot(w.vy, w.vz)) * 20.0;
                if (speedSec > 0.1) {
                    float hitSec = (float) (hitDist / speedSec);
                    float overSec = Math.max(0f, dtSec - hitSec);
                    if (overSec > 0.15f) {
                        wit.remove();
                        continue;
                    }
                    impactFade = 1.0f - (overSec / 0.15f);
                }
                target = clip.getLocation();
            }
            float inFade = Math.min(1.0f, el / 80.0f);
            float remainMs = Math.max(0f, (float) (w.durationMs - el));
            float outFade = remainMs < 220.0f ? (remainMs / 220.0f) : 1.0f;
            float fade = inFade * outFade * impactFade;
            if (fade <= 0.01f) continue;

            double cx = target.x - cam.x;
            double cy = target.y - cam.y;
            double cz = target.z - cam.z;
            float R = w.radius;
            float spinPhase = dtSec * 18.0f;

            drawRadialOrb(bb, m, (float) cx, (float) cy, (float) cz, lookDir, R * 0.95f,
                    w.r * w.r, w.g * w.g, w.b * w.b, fade * 0.55f, 16, 28);
            drawRadialOrb(bb, m, (float) cx, (float) cy, (float) cz, lookDir, R * 0.46f,
                    w.r2, w.g2, w.b2, fade * 0.96f, 16, 44);

            // Wide primary spinning blade disc & bright cyan-white twin sweeping blade arcs
            drawHorizontalRing(bb, m, cx, cy, cz, R * 0.35f, R * 1.38f,
                    w.r, w.g, w.b, fade * 0.88f, 28, 34);
            drawOrientedRing(bb, m, cx, cy + 0.03, cz, R * 0.48f, R * 1.32f,
                    w.r2, w.g2, w.b2, fade * 0.98f, 20, 44,
                    0.04f, 0.0f, spinPhase, 2.25f);
            drawOrientedRing(bb, m, cx, cy - 0.03, cz, R * 0.48f, R * 1.32f,
                    w.r2, w.g2, w.b2, fade * 0.98f, 20, 44,
                    -0.04f, 0.0f, spinPhase + (float) Math.PI, 2.25f);

            long seedBase = (now / 35L) * 31L;
            for (int k = 0; k < 6; k++) {
                double ang0 = spinPhase + k * (Math.PI / 3.0);
                double ang1 = ang0 + 1.55;
                double radArc = R * 1.14;
                Vec3 a0 = new Vec3(cx + Math.cos(ang0) * radArc, cy - 0.22, cz + Math.sin(ang0) * radArc);
                Vec3 a1 = new Vec3(cx + Math.cos(ang1) * radArc, cy + 0.22, cz + Math.sin(ang1) * radArc);
                drawJaggedBolt(bb, m, a0, a1, 0.045f, 6, 0.10f, seedBase + k * 97L,
                        w.r, w.g, w.b, fade * 0.94f, 1.0f);
            }
        }

        BufferBuilder.RenderedBuffer built = bb.end();
        if (built.isEmpty()) {
            built.release();
            if (ownScene && !FxParticles.hasPendingAfterHand()) {
                FxSceneCapture.endFrame();
            }
            return;
        }

        SAVED_VIEW.set(RenderSystem.getModelViewMatrix());
        SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
        VertexSorting previousSorting = RenderSystem.getVertexSorting();
        ShaderInstance previousShader = RenderSystem.getShader();
        int oldTex0 = RenderSystem.getShaderTexture(0);
        int oldTex1 = RenderSystem.getShaderTexture(1);
        int oldTex2 = RenderSystem.getShaderTexture(2);
        boolean usedScene = false;
        try {
            OculusStateGuard.ensureUnlockedForComposite();
            if (FxSceneCapture.isActive()) {
                usedScene = FxSceneCapture.beginAfterHand();
            }
            RenderSystem.getModelViewStack().last().pose().set(MODEL_VIEW);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(PROJECTION, capturedSorting);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.setShaderTexture(0, WHITE_TEX);
            RenderSystem.setShader(() -> shader);
            BufferUploader.drawWithShader(built);
            if (usedScene) {
                FxSceneCapture.presentColorKeepDepth();
                usedScene = false;
            }
        } finally {
            if (usedScene) {
                FxSceneCapture.presentColorKeepDepth();
            }
            RenderSystem.setShaderTexture(0, oldTex0);
            RenderSystem.setShaderTexture(1, oldTex1);
            RenderSystem.setShaderTexture(2, oldTex2);
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
            RenderSystem.getModelViewStack().last().pose().set(SAVED_VIEW);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(SAVED_PROJECTION, previousSorting);
            RenderSystem.setShader(() -> previousShader);
            OculusStateGuard.resetVanillaBlendModeCache();
            if (ownScene && !FxParticles.hasPendingAfterHand()) {
                FxSceneCapture.endFrame();
            }
        }
    }

    private static void putV(BufferBuilder bb, Matrix4f m, float x, float y, float z,
                             float r, float g, float b, float a, float u, float v, int hdrLight) {
        bb.vertex(m, x, y, z)
                .color(r, g, b, a)
                .uv(u, v)
                .overlayCoords(33, 0)
                .uv2(hdrLight, 0)
                .normal(0f, 0f, 1f)
                .endVertex();
    }

    private static void drawJaggedBolt(BufferBuilder bb, Matrix4f m, Vec3 start, Vec3 end,
                                       float halfWidth, int segments, float jitterAmp, long seed,
                                       float r, float g, float b, float alpha) {
        drawJaggedBolt(bb, m, start, end, halfWidth, segments, jitterAmp, seed, r, g, b, alpha, 1.0f);
    }

    private static void drawJaggedBolt(BufferBuilder bb, Matrix4f m, Vec3 start, Vec3 end,
                                       float halfWidth, int segments, float jitterAmp, long seed,
                                       float r, float g, float b, float alpha, float startWidthScale) {
        Vec3 diff = end.subtract(start);
        double len = diff.length();
        if (len < 1e-4) return;
        Vec3 dir = diff.scale(1.0 / len);
        Vec3 upRef = Math.abs(dir.y) > 0.92 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 side1 = dir.cross(upRef).normalize();
        Vec3 side2 = dir.cross(side1).normalize();

        Vec3 prev = start;
        float prevScale = startWidthScale;
        for (int i = 1; i <= segments; i++) {
            double t = i / (double) segments;
            Vec3 base = start.add(diff.scale(t));
            if (i < segments) {
                double env = Math.sin(t * Math.PI);
                float h1 = hashFloat(seed * 73856093L ^ (i * 19349663L));
                float h2 = hashFloat(seed * 83492791L ^ (i * 2971215073L));
                base = base.add(side1.scale(h1 * jitterAmp * env))
                        .add(side2.scale(h2 * jitterAmp * env));
            }
            float ramp = Math.min(1.0f, (float) i / 3.0f);
            float currScale = startWidthScale + (1.0f - startWidthScale) * ramp;
            float hwA = halfWidth * prevScale;
            float hwB = halfWidth * currScale;
            drawSegmentRibbon(bb, m, prev, base, hwA, hwB, r * r, g * g, b * b, alpha * 0.72f, 24);
            drawSegmentRibbon(bb, m, prev, base, hwA * 0.36f, hwB * 0.36f,
                    Math.min(1f, r + 0.65f), Math.min(1f, g + 0.65f), Math.min(1f, b + 0.65f), alpha, 44);
            prev = base;
            prevScale = currScale;
        }
    }

    private static void drawSegmentRibbon(BufferBuilder bb, Matrix4f m, Vec3 a, Vec3 b, float hwA, float hwB,
                                          float r, float g, float bl, float alpha, int hdrLight) {
        Vec3 seg = b.subtract(a);
        if (seg.lengthSqr() < 1e-6) return;
        Vec3 view = a.add(b).scale(-0.5);
        Vec3 perp = seg.cross(view);
        if (perp.lengthSqr() < 1e-6) {
            perp = seg.cross(new Vec3(0, 1, 0));
            if (perp.lengthSqr() < 1e-6) perp = new Vec3(1, 0, 0);
        }
        Vec3 perpNorm = perp.normalize();
        Vec3 perpA = perpNorm.scale(hwA);
        Vec3 perpB = perpNorm.scale(hwB);

        putV(bb, m, (float) (a.x - perpA.x), (float) (a.y - perpA.y), (float) (a.z - perpA.z), r, g, bl, alpha, 0, 0, hdrLight);
        putV(bb, m, (float) (a.x + perpA.x), (float) (a.y + perpA.y), (float) (a.z + perpA.z), r, g, bl, alpha, 1, 0, hdrLight);
        putV(bb, m, (float) (b.x + perpB.x), (float) (b.y + perpB.y), (float) (b.z + perpB.z), r, g, bl, alpha, 1, 1, hdrLight);
        putV(bb, m, (float) (b.x - perpB.x), (float) (b.y - perpB.y), (float) (b.z - perpB.z), r, g, bl, alpha, 0, 1, hdrLight);
    }

    private static void drawHorizontalRing(BufferBuilder bb, Matrix4f m, double cx, double cy, double cz,
                                           float rIn, float rOut, float r, float g, float b, float alpha,
                                           int segs, int hdrLight) {
        drawOrientedRing(bb, m, cx, cy, cz, rIn, rOut, r, g, b, alpha, segs, hdrLight,
                0f, 0f, 0f, (float) (2.0 * Math.PI));
    }

    private static void drawOrientedRing(BufferBuilder bb, Matrix4f m, double cx, double cy, double cz,
                                         float rIn, float rOut, float r, float g, float b, float alpha,
                                         int segs, int hdrLight, float tiltX, float tiltZ,
                                         float phaseRad, float arcSpanRad) {
        boolean partial = arcSpanRad < (float) (2.0 * Math.PI - 1e-3);
        for (int i = 0; i < segs; i++) {
            double f0 = i / (double) segs;
            double f1 = (i + 1) / (double) segs;
            double a0 = phaseRad + arcSpanRad * f0;
            double a1 = phaseRad + arcSpanRad * f1;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float yOff0 = (c0 * tiltX + s0 * tiltZ) * rOut;
            float yOff1 = (c1 * tiltX + s1 * tiltZ) * rOut;
            float yIn0 = (c0 * tiltX + s0 * tiltZ) * rIn;
            float yIn1 = (c1 * tiltX + s1 * tiltZ) * rIn;
            float edge0 = partial ? (float) Math.sin(Math.PI * f0) : 1.0f;
            float edge1 = partial ? (float) Math.sin(Math.PI * f1) : 1.0f;
            float aOut0 = alpha * edge0;
            float aOut1 = alpha * edge1;
            putV(bb, m, (float) (cx + c0 * rIn), (float) (cy + yIn0), (float) (cz + s0 * rIn), r, g, b, 0f, 0, 0, hdrLight);
            putV(bb, m, (float) (cx + c0 * rOut), (float) (cy + yOff0), (float) (cz + s0 * rOut), r, g, b, aOut0, 1, 0, hdrLight);
            putV(bb, m, (float) (cx + c1 * rOut), (float) (cy + yOff1), (float) (cz + s1 * rOut), r, g, b, aOut1, 1, 1, hdrLight);
            putV(bb, m, (float) (cx + c1 * rIn), (float) (cy + yIn1), (float) (cz + s1 * rIn), r, g, b, 0f, 0, 1, hdrLight);
        }
    }

    private static void drawRadialOrb(BufferBuilder bb, Matrix4f m, float cx, float cy, float cz,
                                      Vector3f camLook, float radius, float r, float g, float b,
                                      float centerAlpha, int segs, int hdrLight) {
        Vector3f look = new Vector3f(camLook).normalize();
        Vector3f upRef = Math.abs(look.y) > 0.92f ? new Vector3f(1, 0, 0) : new Vector3f(0, 1, 0);
        Vector3f right = new Vector3f(upRef).cross(look).normalize().mul(radius);
        Vector3f up = new Vector3f(look).cross(right).normalize().mul(radius);

        for (int i = 0; i < segs; i++) {
            double a0 = (2.0 * Math.PI * i) / segs;
            double a1 = (2.0 * Math.PI * (i + 1)) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float x0 = cx + right.x * c0 + up.x * s0;
            float y0 = cy + right.y * c0 + up.y * s0;
            float z0 = cz + right.z * c0 + up.z * s0;
            float x1 = cx + right.x * c1 + up.x * s1;
            float y1 = cy + right.y * c1 + up.y * s1;
            float z1 = cz + right.z * c1 + up.z * s1;
            putV(bb, m, cx, cy, cz, r, g, b, centerAlpha, 0.5f, 0.5f, hdrLight);
            putV(bb, m, x0, y0, z0, r, g, b, 0f, 0, 0, hdrLight);
            putV(bb, m, x1, y1, z1, r, g, b, 0f, 1, 0, hdrLight);
            putV(bb, m, cx, cy, cz, r, g, b, centerAlpha, 0.5f, 0.5f, hdrLight);
        }
    }

    private static void drawFeatheredRibbon(BufferBuilder bb, Matrix4f m,
                                            Vec3 a, Vec3 b, float hwA, float hwB,
                                            float rIn, float gIn, float bIn, float alphaA, float alphaB,
                                            float rOut, float gOut, float bOut,
                                            int hdrIn, int hdrOut) {
        if (alphaA <= 1e-4f && alphaB <= 1e-4f) return;
        Vec3 seg = b.subtract(a);
        if (seg.lengthSqr() < 1e-6) return;
        Vec3 view = a.add(b).scale(-0.5);
        Vec3 perp = seg.cross(view);
        if (perp.lengthSqr() < 1e-6) {
            perp = seg.cross(new Vec3(0, 1, 0));
            if (perp.lengthSqr() < 1e-6) perp = new Vec3(1, 0, 0);
        }
        Vec3 perpNorm = perp.normalize();
        Vec3 pA = perpNorm.scale(hwA);
        Vec3 pB = perpNorm.scale(hwB);

        // Upper feathered half: spine (alpha) -> +perp (0)
        putV(bb, m, (float) a.x, (float) a.y, (float) a.z, rIn, gIn, bIn, alphaA, 0.5f, 0, hdrIn);
        putV(bb, m, (float) (a.x + pA.x), (float) (a.y + pA.y), (float) (a.z + pA.z), rOut, gOut, bOut, 0f, 1, 0, hdrOut);
        putV(bb, m, (float) (b.x + pB.x), (float) (b.y + pB.y), (float) (b.z + pB.z), rOut, gOut, bOut, 0f, 1, 1, hdrOut);
        putV(bb, m, (float) b.x, (float) b.y, (float) b.z, rIn, gIn, bIn, alphaB, 0.5f, 1, hdrIn);

        // Lower feathered half: -perp (0) -> spine (alpha)
        putV(bb, m, (float) (a.x - pA.x), (float) (a.y - pA.y), (float) (a.z - pA.z), rOut, gOut, bOut, 0f, 0, 0, hdrOut);
        putV(bb, m, (float) a.x, (float) a.y, (float) a.z, rIn, gIn, bIn, alphaA, 0.5f, 0, hdrIn);
        putV(bb, m, (float) b.x, (float) b.y, (float) b.z, rIn, gIn, bIn, alphaB, 0.5f, 1, hdrIn);
        putV(bb, m, (float) (b.x - pB.x), (float) (b.y - pB.y), (float) (b.z - pB.z), rOut, gOut, bOut, 0f, 0, 1, hdrOut);
    }

    private static void drawCrescentEnergyWave(BufferBuilder bb, Matrix4f m,
                                               double cx, double cy, double cz,
                                               Vec3 vel, Vector3f camLook, double dist,
                                               float orbScale, float r, float g, float b, float nearFade) {
        Vec3 fwdV = (vel != null && vel.lengthSqr() > 1e-6)
                ? vel.normalize()
                : new Vec3(camLook.x, camLook.y, camLook.z).normalize();
        Vec3 upRef = Math.abs(fwdV.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 rightV = fwdV.cross(upRef).normalize();
        Vec3 upV = rightV.cross(fwdV).normalize();

        float fullW = Math.max(0.68f, orbScale * 1.65f);
        float expandT = Math.min(1.0f, Math.max(0.0f, (float) ((dist - 2.05) / 3.20)));
        float w = Math.min(fullW * (0.28f + 0.72f * expandT), (float) (dist * 0.28));
        int segs = 24;
        Vec3[] pLead = new Vec3[segs + 1];
        Vec3[] pMid = new Vec3[segs + 1];
        Vec3[] pTrail = new Vec3[segs + 1];
        float[] envArr = new float[segs + 1];

        for (int i = 0; i <= segs; i++) {
            float u = -1.0f + (2.0f * i) / segs;
            float u2 = u * u;
            float oneMinusU2 = Math.max(0f, 1.0f - u2);
            float env = (float) Math.pow(oneMinusU2, 1.10);
            envArr[i] = env;

            double lat = u * w;
            double lead = (0.44f - 0.96f * u2) * w;
            double chord = 0.54f * w * env;
            double arch = (0.09f * oneMinusU2 - 0.03f) * w;

            double bx = cx + rightV.x * lat;
            double by = cy + rightV.y * lat;
            double bz = cz + rightV.z * lat;

            pLead[i] = new Vec3(
                    bx + fwdV.x * lead + upV.x * arch,
                    by + fwdV.y * lead + upV.y * arch,
                    bz + fwdV.z * lead + upV.z * arch);
            double midFwd = lead - chord * 0.35;
            double midArch = arch * 0.95;
            pMid[i] = new Vec3(
                    bx + fwdV.x * midFwd + upV.x * midArch,
                    by + fwdV.y * midFwd + upV.y * midArch,
                    bz + fwdV.z * midFwd + upV.z * midArch);
            double trFwd = lead - chord;
            double trArch = arch * 0.86;
            pTrail[i] = new Vec3(
                    bx + fwdV.x * trFwd + upV.x * trArch,
                    by + fwdV.y * trFwd + upV.y * trArch,
                    bz + fwdV.z * trFwd + upV.z * trArch);
        }

        // Preserve vibrant ocean-cyan chromaticity under both vanilla and Oculus HDR tonemapping (avoid UV2 over-saturation)
        float rOcean = r * r * 0.42f;
        float gOcean = g * 0.78f;
        float bOcean = b;
        float rAqua = Math.min(1f, r * 0.72f + 0.06f);
        float gAqua = Math.min(1f, g * 0.96f);
        float bAqua = 1.0f;
        float rIce = Math.min(1f, r + 0.46f);
        float gIce = Math.min(1f, g + 0.54f);

        for (int i = 0; i < segs; i++) {
            Vec3 l0 = pLead[i], l1 = pLead[i + 1];
            Vec3 m0 = pMid[i], m1 = pMid[i + 1];
            Vec3 t0 = pTrail[i], t1 = pTrail[i + 1];
            float v0 = envArr[i], v1 = envArr[i + 1];
            float e0 = (float) Math.sqrt(v0);
            float e1 = (float) Math.sqrt(v1);

            // 1. Cohesive swept-back 3D crescent blade wake (single shared leading spine l0..l1 -> m0..m1 -> t0..t1 fade to 0)
            putV(bb, m, (float) l0.x, (float) l0.y, (float) l0.z, rAqua, gAqua, bAqua, 0.58f * nearFade * e0, 0, 0, 24);
            putV(bb, m, (float) l1.x, (float) l1.y, (float) l1.z, rAqua, gAqua, bAqua, 0.58f * nearFade * e1, 1, 0, 24);
            putV(bb, m, (float) m1.x, (float) m1.y, (float) m1.z, rOcean, gOcean, bOcean, 0.34f * nearFade * e1, 1, 0.4f, 20);
            putV(bb, m, (float) m0.x, (float) m0.y, (float) m0.z, rOcean, gOcean, bOcean, 0.34f * nearFade * e0, 0, 0.4f, 20);

            putV(bb, m, (float) m0.x, (float) m0.y, (float) m0.z, rOcean, gOcean, bOcean, 0.34f * nearFade * e0, 0, 0.4f, 20);
            putV(bb, m, (float) m1.x, (float) m1.y, (float) m1.z, rOcean, gOcean, bOcean, 0.34f * nearFade * e1, 1, 0.4f, 20);
            putV(bb, m, (float) t1.x, (float) t1.y, (float) t1.z, rOcean, gOcean, bOcean, 0f, 1, 1, 18);
            putV(bb, m, (float) t0.x, (float) t0.y, (float) t0.z, rOcean, gOcean, bOcean, 0f, 0, 1, 18);

            // 2. Softly-feathered camera-facing half-moon aura & razor ice-cyan core along the exact same spine l0..l1 (zero hard edges!)
            float hwOuter0 = w * (0.012f + 0.135f * v0);
            float hwOuter1 = w * (0.012f + 0.135f * v1);
            float hwMid0 = w * (0.006f + 0.068f * v0);
            float hwMid1 = w * (0.006f + 0.068f * v1);
            float hwCore0 = w * (0.002f + 0.024f * v0);
            float hwCore1 = w * (0.002f + 0.024f * v1);

            drawFeatheredRibbon(bb, m, l0, l1, hwOuter0, hwOuter1,
                    rOcean, gOcean, bOcean, 0.56f * nearFade * e0, 0.56f * nearFade * e1,
                    rOcean, gOcean, bOcean, 22, 18);
            drawFeatheredRibbon(bb, m, l0, l1, hwMid0, hwMid1,
                    rAqua, gAqua, bAqua, 0.78f * nearFade * e0, 0.78f * nearFade * e1,
                    rOcean, gOcean, bOcean, 26, 20);
            drawFeatheredRibbon(bb, m, l0, l1, hwCore0, hwCore1,
                    rIce, gIce, 1.0f, 0.90f * nearFade * e0, 0.90f * nearFade * e1,
                    rAqua, gAqua, bAqua, 30, 24);
        }
    }

    private static float hashFloat(long v) {
        v ^= (v >>> 30);
        v *= 0xbf58476d1ce4e5b9L;
        v ^= (v >>> 27);
        v *= 0x94d049bb133111ebL;
        v ^= (v >>> 31);
        return ((v & 0xFFFFL) / 32767.5f) - 1.0f;
    }
}
