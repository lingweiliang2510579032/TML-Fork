package com.example.taczmeshloader.lrtactical;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.bus.api.SubscribeEvent;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Renders 360° world-space shockwave rings, energy walls, and radial lightning arcs
 * for data-driven {@code tml_melee_skill} burst activations.
 */
@OnlyIn(Dist.CLIENT)
public final class MeleeSkillVfxRenderer {

    private static final ResourceLocation WHITE_FALLBACK =
            ResourceLocation.fromNamespaceAndPath("minecraft", "textures/misc/white.png");

    private static final class ActiveBurst {
        final double x, y, z;
        final double surfX, surfY, surfZ;
        final int surfaceFace;
        final float yawRad;
        final boolean hasGround;
        final float maxRadius;
        final float crackRadius;
        final float slashLength;
        final float slashWidth;
        final boolean legacyRing;
        final boolean voidRift;
        final boolean voidSlash;
        final boolean whirlwindProj;
        final boolean meleeRush;
        final float r1, g1, b1;
        final float r2, g2, b2;
        final long startMs;
        final long durationMs;
        final long fissureDurationMs;
        final boolean forwardWave;
        final ResourceLocation burstTex;
        final ResourceLocation lightTex;

        ActiveBurst(double x, double y, double z,
                    double surfX, double surfY, double surfZ, int surfaceFace,
                    float yawRad,
                    float maxRadius, float crackRadius,
                    float slashLength, float slashWidth, String impactStyle,
                    float r1, float g1, float b1,
                    float r2, float g2, float b2,
                    int durationTicks, int fissureTicks, boolean forwardWave,
                    @Nullable ResourceLocation burstTex,
                    @Nullable ResourceLocation lightTex) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.surfX = surfX;
            this.surfY = surfY;
            this.surfZ = surfZ;
            this.surfaceFace = surfaceFace;
            this.yawRad = yawRad;
            this.hasGround = surfaceFace == Direction.UP.get3DDataValue();
            this.whirlwindProj = "whirlwind_proj".equalsIgnoreCase(impactStyle);
            this.meleeRush = "melee_rush".equalsIgnoreCase(impactStyle);
            this.maxRadius = (this.whirlwindProj || this.meleeRush) ? Math.max(0.35f, maxRadius) : Math.max(1.5f, maxRadius);
            this.crackRadius = Math.max(0.5f, crackRadius);
            this.slashLength = Math.max(0.5f, slashLength);
            this.slashWidth = Math.max(0.1f, slashWidth);
            this.voidRift = "void_rift".equalsIgnoreCase(impactStyle);
            this.voidSlash = "void_slash".equalsIgnoreCase(impactStyle);
            this.legacyRing = "radial_ring".equalsIgnoreCase(impactStyle);
            this.r1 = r1; this.g1 = g1; this.b1 = b1;
            this.r2 = r2; this.g2 = g2; this.b2 = b2;
            this.startMs = System.currentTimeMillis();
            this.durationMs = Math.max(200L, durationTicks * 50L);
            this.fissureDurationMs = fissureTicks > 0 ? (fissureTicks * 50L) : 0L;
            this.forwardWave = forwardWave;
            this.burstTex = burstTex != null ? burstTex : WHITE_FALLBACK;
            this.lightTex = lightTex != null ? lightTex : WHITE_FALLBACK;
        }

        long maxLifeMs() {
            return Math.max(durationMs, fissureDurationMs);
        }
    }

    private static final List<ActiveBurst> BURSTS = new ArrayList<>();

    private MeleeSkillVfxRenderer() {}

    public static synchronized void spawnBurst(double x, double y, double z,
                                               double surfX, double surfY, double surfZ, int surfaceFace,
                                               float yawRad,
                                               float maxRadius, float crackRadius,
                                               float slashLength, float slashWidth, String impactStyle,
                                               float r1, float g1, float b1,
                                               float r2, float g2, float b2,
                                               int durationTicks, int fissureTicks, boolean forwardWave,
                                               @Nullable ResourceLocation burstTex,
                                               @Nullable ResourceLocation lightTex) {
        if (BURSTS.size() >= 16) BURSTS.remove(0);
        BURSTS.add(new ActiveBurst(x, y, z, surfX, surfY, surfZ, surfaceFace, yawRad,
                maxRadius, crackRadius, slashLength, slashWidth, impactStyle,
                r1, g1, b1, r2, g2, b2, durationTicks, fissureTicks, forwardWave, burstTex, lightTex));
    }

    @SubscribeEvent
    public static synchronized void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            BURSTS.clear();
            return;
        }
        long now = System.currentTimeMillis();
        Iterator<ActiveBurst> it = BURSTS.iterator();
        while (it.hasNext()) {
            ActiveBurst b = it.next();
            if ((now - b.startMs) >= b.maxLifeMs()) {
                it.remove();
            }
        }
    }

    @SubscribeEvent
    public static synchronized void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || BURSTS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;

        long now = System.currentTimeMillis();
        BURSTS.removeIf(b -> (now - b.startMs) >= b.maxLifeMs());
        if (BURSTS.isEmpty()) return;

        Vec3 cam = event.getCamera().getPosition();
        PoseStack poseStack = event.getPoseStack();
        Tesselator tess = Tesselator.getInstance();
        BufferBuilder bb = null;

        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);

        try {
            for (ActiveBurst b : BURSTS) {
                long elapsed = Math.max(0L, now - b.startMs);
                if (b.whirlwindProj) {
                    renderWhirlwindProj(poseStack, tess, bb, mc, cam, b, elapsed);
                    continue;
                }
                if (b.meleeRush) {
                    renderMeleeRushVfx(poseStack, tess, bb, cam, b, elapsed);
                    continue;
                }
                poseStack.pushPose();
                poseStack.translate(b.x - cam.x, b.y - cam.y, b.z - cam.z);
                Matrix4f m = poseStack.last().pose();

                // 1. Expanding 360° shockwave rings, energy wall & radial lightning arcs above ground
                if (elapsed < b.durationMs) {
                    float p = Math.max(0f, Math.min(1f, (float) elapsed / (float) b.durationMs));
                    float ease = 1.0f - (1.0f - p) * (1.0f - p) * (1.0f - p);
                    float fade = (float) Math.pow(1.0f - p, 1.35);
                    if (fade > 0.01f) {
                        float curRadius = 0.65f + (b.maxRadius - 0.65f) * ease;
                        float innerRadius = Math.max(0.25f, curRadius * (0.62f + 0.12f * ease));

                        RenderSystem.setShaderTexture(0, b.burstTex);
                        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                        drawRing(bb, m, 0.06f, innerRadius, curRadius, b.r1, b.g1, b.b1, fade * 0.95f, 28);
                        drawRing(bb, m, 0.14f, Math.max(0.15f, curRadius * 0.42f), curRadius * 0.78f,
                                b.r2, b.g2, b.b2, fade * 0.78f, 28);
                        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }

                        RenderSystem.setShaderTexture(0, b.lightTex);
                        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                        float wallH = 1.85f * (1.0f - 0.40f * ease);
                        drawCylinder(bb, m, 0.04f, 0.04f + wallH, curRadius * 0.92f,
                                b.r1, b.g1, b.b1, fade * 0.80f, p * 0.5f, 24);
                        drawRadialBlades(bb, m, curRadius * 0.96f, 0.42f + 0.50f * (1.0f - ease),
                                b.r1, b.g1, b.b1, b.r2, b.g2, b.b2, fade * 0.95f, 12);
                        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
                    }
                }

                // 2. Ground/wall impact VFX: Void Rift spatial tear & levitating glass shards OR glowing stone fissures
                if (b.surfaceFace >= 0 && b.fissureDurationMs > 0L && elapsed < b.fissureDurationMs) {
                    float fp = (float) elapsed / (float) b.fissureDurationMs;
                    float fFade = fp < 0.25f ? 1.0f : (float) Math.pow(1.0f - (fp - 0.25f) / 0.75f, 1.35);
                    if (fFade > 0.01f) {
                        if (b.voidRift || b.voidSlash) {
                            poseStack.pushPose();
                            poseStack.translate(b.surfX - b.x, b.surfY - b.y, b.surfZ - b.z);
                            Matrix4f sm = poseStack.last().pose();
                            RenderSystem.setShaderTexture(0, WHITE_FALLBACK);
                            bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                            drawVoidRiftVfx(bb, sm, b, fp, fFade, !b.voidSlash);
                            { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
                            poseStack.popPose();
                        } else if (b.hasGround) {
                            RenderSystem.setShaderTexture(0, b.burstTex);
                            bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                            drawGroundFissures(bb, m, b, fp, fFade);
                            { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
                        }
                    }
                }

                // 3. Forward-surging vertical crescent laser wave launched from the overhead slam
                if (b.forwardWave && elapsed < 550L) {
                    float wp = (float) elapsed / 550.0f;
                    float wFade = (float) Math.pow(1.0f - wp, 1.25);
                    if (wFade > 0.01f) {
                        RenderSystem.setShaderTexture(0, b.burstTex);
                        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
                        drawForwardSlashWave(bb, m, b, wp, wFade);
                        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
                    }
                }

                poseStack.popPose();
            }
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private static void renderMeleeRushVfx(PoseStack poseStack, Tesselator tess, BufferBuilder bb,
                                           Vec3 cam, ActiveBurst b, long elapsed) {
        if (elapsed >= b.durationMs) return;
        float p = Math.max(0f, Math.min(1f, (float) elapsed / (float) b.durationMs));
        float fade = (float) Math.pow(1.0f - p, 1.3);
        if (fade <= 0.01f) return;

        poseStack.pushPose();
        poseStack.translate(b.x - cam.x, b.y - cam.y, b.z - cam.z);
        Matrix4f m = poseStack.last().pose();

        RenderSystem.setShaderTexture(0, WHITE_FALLBACK);
        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);

        // Launch entry ring only (slipstream ribbon quads removed per tester feedback)
        float ringR = 0.45f + p * Math.max(1.0f, b.maxRadius);
        drawRing(bb, m, -0.75f, Math.max(0.15f, ringR * 0.65f), ringR, b.r1, b.g1, b.b1, fade * 0.65f, 20);
        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
        poseStack.popPose();
    }

    private static void renderWhirlwindProj(PoseStack poseStack, Tesselator tess, BufferBuilder bb,
                                            Minecraft mc, Vec3 cam, ActiveBurst b, long elapsed) {
        if (elapsed >= b.durationMs) return;
        float dtSec = elapsed / 1000.0f;
        Vec3 start = new Vec3(b.x, b.y, b.z);
        Vec3 target = new Vec3(
                b.x + b.surfX * 20.0 * dtSec,
                b.y + b.surfY * 20.0 * dtSec,
                b.z + b.surfZ * 20.0 * dtSec
        );
        float impactFade = 1.0f;
        BlockHitResult clip = mc.level.clip(new ClipContext(
                start, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        if (clip.getType() == HitResult.Type.BLOCK && !clip.isInside()) {
            double hitDist = clip.getLocation().distanceTo(start);
            double speedSec = Math.hypot(b.surfX, Math.hypot(b.surfY, b.surfZ)) * 20.0;
            if (speedSec > 0.1) {
                float hitSec = (float) (hitDist / speedSec);
                float overSec = Math.max(0f, dtSec - hitSec);
                if (overSec > 0.15f) return;
                impactFade = 1.0f - (overSec / 0.15f);
            }
            target = clip.getLocation();
        }
        float inFade = Math.min(1.0f, elapsed / 100.0f);
        float remainMs = Math.max(0f, (float) (b.durationMs - elapsed));
        float outFade = remainMs < 250.0f ? (remainMs / 250.0f) : 1.0f;
        float fade = inFade * outFade * impactFade;
        if (fade <= 0.01f) return;

        float R = b.maxRadius;
        poseStack.pushPose();
        poseStack.translate(target.x - cam.x, target.y - cam.y, target.z - cam.z);

        // 1. 3 stacked horizontal spinning disc rings
        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotation(dtSec * 14.0f));
        Matrix4f mh = poseStack.last().pose();
        RenderSystem.setShaderTexture(0, b.burstTex);
        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        drawRing(bb, mh, -0.32f, 0.38f * R, 0.78f * R, b.r1, b.g1, b.b1, fade * 0.85f, 24);
        drawRing(bb, mh,  0.00f, 0.52f * R, 1.05f * R, b.r2, b.g2, b.b2, fade * 0.95f, 24);
        drawRing(bb, mh,  0.32f, 0.35f * R, 0.72f * R, b.r1, b.g1, b.b1, fade * 0.85f, 24);
        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
        poseStack.popPose();

        // 2. Counter-tilted orbital lightning rings + vertical vortex shell + inner core blades
        RenderSystem.setShaderTexture(0, b.lightTex);

        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotation(dtSec * 16.0f));
        poseStack.mulPose(Axis.XP.rotationDegrees(52.0f));
        Matrix4f m1 = poseStack.last().pose();
        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        drawRing(bb, m1, 0.0f, 0.48f * R, 1.02f * R, b.r1, b.g1, b.b1, fade * 0.90f, 22);
        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
        poseStack.popPose();

        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotation(-dtSec * 16.0f));
        poseStack.mulPose(Axis.ZP.rotationDegrees(-52.0f));
        Matrix4f m2 = poseStack.last().pose();
        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        drawRing(bb, m2, 0.0f, 0.44f * R, 0.96f * R, b.r2, b.g2, b.b2, fade * 0.85f, 22);
        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
        poseStack.popPose();

        poseStack.pushPose();
        poseStack.mulPose(Axis.YP.rotation(-dtSec * 11.0f));
        Matrix4f mcyl = poseStack.last().pose();
        bb = tess.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        drawCylinder(bb, mcyl, -0.55f, 0.55f, 0.78f * R, b.r1, b.g1, b.b1, fade * 0.75f, dtSec * 1.8f, 20);
        drawRadialBlades(bb, mcyl, 0.95f * R, 0.26f, b.r1, b.g1, b.b1, b.r2, b.g2, b.b2, fade * 0.95f, 8);
        { MeshData mesh = bb.build(); if (mesh != null) BufferUploader.drawWithShader(mesh); }
        poseStack.popPose();

        poseStack.popPose();
    }

    private static void drawVoidRiftVfx(BufferBuilder bb, Matrix4f m, ActiveBurst b, float fp, float fade,
                                        boolean drawShards) {
        if (b.surfaceFace < 0 || b.surfaceFace >= 6) return;
        Direction d = Direction.from3DDataValue(b.surfaceFace);
        float nx = d.getStepX(), ny = d.getStepY(), nz = d.getStepZ();
        float ax, ay, az;
        float centerAlong;
        if (d.getAxis() == Direction.Axis.Y) {
            ax = (float) -Math.sin(b.yawRad);
            ay = 0f;
            az = (float) Math.cos(b.yawRad);
            centerAlong = b.slashLength * 0.14f;
        } else {
            ax = 0f;
            ay = 1f;
            az = 0f;
            centerAlong = -0.15f;
        }
        float cx = ay * nz - az * ny;
        float cy = az * nx - ax * nz;
        float cz = ax * ny - ay * nx;
        float cLen = (float) Math.hypot(cx, Math.hypot(cy, cz));
        if (cLen < 1e-4f) return;
        cx /= cLen; cy /= cLen; cz /= cLen;

        // 1. Blazing spatial tear core seam along the sword cut (hovering slightly off the surface)
        float halfLen = b.slashLength * 0.46f;
        float hover = 0.035f;
        float cR = Math.min(1f, 0.78f + b.r2 * 0.22f);
        float cG = Math.min(1f, 0.94f + b.g2 * 0.06f);
        float cB = 1.0f;
        int iaCore = Math.max(0, Math.min(255, Math.round(fade * 240f)));
        int irCore = Math.round(cR * 255f), igCore = Math.round(cG * 255f), ibCore = Math.round(cB * 255f);
        int irEdge = Math.round(b.r1 * 255f), igEdge = Math.round(b.g1 * 255f), ibEdge = Math.round(b.b1 * 255f);

        int segs = 10;
        for (int i = 0; i < segs; i++) {
            float u0 = (float) i / segs;
            float u1 = (float) (i + 1) / segs;
            float l0 = centerAlong + (u0 - 0.5f) * 2.0f * halfLen;
            float l1 = centerAlong + (u1 - 0.5f) * 2.0f * halfLen;
            float tap0 = (float) Math.sin(u0 * Math.PI);
            float tap1 = (float) Math.sin(u1 * Math.PI);
            float hw0 = 0.12f * tap0;
            float hw1 = 0.12f * tap1;
            float px0 = nx * hover + ax * l0, py0 = ny * hover + ay * l0, pz0 = nz * hover + az * l0;
            float px1 = nx * hover + ax * l1, py1 = ny * hover + ay * l1, pz1 = nz * hover + az * l1;

            bb.addVertex(m, px0 - cx * hw0, py0 - cy * hw0, pz0 - cz * hw0).setUv(u0, 0f).setColor(irEdge, igEdge, ibEdge, 0);
            bb.addVertex(m, px0, py0, pz0).setUv(u0, 0.5f).setColor(irCore, igCore, ibCore, iaCore);
            bb.addVertex(m, px1, py1, pz1).setUv(u1, 0.5f).setColor(irCore, igCore, ibCore, iaCore);
            bb.addVertex(m, px1 - cx * hw1, py1 - cy * hw1, pz1 - cz * hw1).setUv(u1, 0f).setColor(irEdge, igEdge, ibEdge, 0);

            bb.addVertex(m, px0, py0, pz0).setUv(u0, 0.5f).setColor(irCore, igCore, ibCore, iaCore);
            bb.addVertex(m, px0 + cx * hw0, py0 + cy * hw0, pz0 + cz * hw0).setUv(u0, 1f).setColor(irEdge, igEdge, ibEdge, 0);
            bb.addVertex(m, px1 + cx * hw1, py1 + cy * hw1, pz1 + cz * hw1).setUv(u1, 1f).setColor(irEdge, igEdge, ibEdge, 0);
            bb.addVertex(m, px1, py1, pz1).setUv(u1, 0.5f).setColor(irCore, igCore, ibCore, iaCore);
        }

        if (!drawShards) return;

        // 2. 14 floating crystalline blue spatial-glass shards peeling off both flanks of the cut
        int shards = 14;
        float drift = (1.0f - (1.0f - fp) * (1.0f - fp));
        for (int i = 0; i < shards; i++) {
            float frac = ((float) i + 0.5f) / shards - 0.5f;
            float sideSgn = (i & 1) == 0 ? 1.0f : -1.0f;
            float seedA = (float) Math.sin(i * 19.73 + 4.1);
            float seedB = (float) Math.cos(i * 31.17 + 1.3);
            float posAl = centerAlong + frac * (b.slashLength * 0.80f);
            float baseAc = sideSgn * (0.14f + 0.22f * Math.abs(seedA) + 0.18f * drift);
            float riseN = 0.045f + (0.14f + 0.14f * Math.abs(seedB)) * drift;

            float sx = nx * riseN + ax * posAl + cx * baseAc;
            float sy = ny * riseN + ay * posAl + cy * baseAc;
            float sz = nz * riseN + az * posAl + cz * baseAc;

            float spin = fp * 2.4f * sideSgn + seedA * 2.0f;
            float cs = (float) Math.cos(spin), sn = (float) Math.sin(spin);
            float szLong = 0.13f + 0.07f * Math.abs(seedA);
            float szShort = 0.055f + 0.025f * Math.abs(seedB);
            float uAx = ax * cs + cx * sn, uAy = ay * cs + cy * sn, uAz = az * cs + cz * sn;
            float vAx = cx * cs - ax * sn, vAy = cy * cs - ay * sn, vAz = cz * cs - az * sn;
            float tiltN = 0.03f * seedB;

            int iaS = Math.max(0, Math.min(255, Math.round(fade * 220f)));
            int rS = Math.round((0.35f + 0.45f * Math.abs(seedA)) * 255f);
            int gS = Math.round((0.82f + 0.16f * Math.abs(seedB)) * 255f);

            bb.addVertex(m, sx + uAx * szLong + nx * tiltN, sy + uAy * szLong + ny * tiltN, sz + uAz * szLong + nz * tiltN)
                    .setUv(0.5f, 0f).setColor(230, 250, 255, iaS);
            bb.addVertex(m, sx + vAx * szShort, sy + vAy * szShort, sz + vAz * szShort)
                    .setUv(1f, 0.5f).setColor(rS, gS, 255, iaS);
            bb.addVertex(m, sx - uAx * szLong - nx * tiltN, sy - uAy * szLong - ny * tiltN, sz - uAz * szLong - nz * tiltN)
                    .setUv(0.5f, 1f).setColor(rS / 2, gS, 255, iaS / 2);
            bb.addVertex(m, sx - vAx * szShort, sy - vAy * szShort, sz - vAz * szShort)
                    .setUv(0f, 0.5f).setColor(rS, gS, 255, iaS);
        }
    }

    private static void drawGroundFissures(BufferBuilder bb, Matrix4f m, ActiveBurst b, float fp, float fade) {
        float fwdX = (float) -Math.sin(b.yawRad);
        float fwdZ = (float) Math.cos(b.yawRad);
        float sideX = -fwdZ;
        float sideZ = fwdX;
        float heat = Math.max(0f, 1.0f - fp * 2.2f);
        float rr = b.r1 + (b.r2 - b.r1) * heat;
        float gg = b.g1 + (b.g2 - b.g1) * heat;
        float bbC = b.b1 + (b.b2 - b.b1) * heat;
        int ia = Math.max(0, Math.min(255, Math.round(fade * 255f)));
        int ir = Math.max(0, Math.min(255, Math.round(rr * 255f)));
        int ig = Math.max(0, Math.min(255, Math.round(gg * 255f)));
        int ib = Math.max(0, Math.min(255, Math.round(bbC * 255f)));

        float y = 0.045f;
        if (!b.legacyRing) {
            // Single bold cooling cleave seam matching the blade-aligned ground slash
            float centerShift = b.slashLength * 0.16f;
            float halfLen = b.slashLength * 0.48f;
            float sx0 = fwdX * (centerShift - halfLen);
            float sz0 = fwdZ * (centerShift - halfLen);
            float sx1 = fwdX * (centerShift + halfLen);
            float sz1 = fwdZ * (centerShift + halfLen);
            drawGroundCrackLine(bb, m, y + 0.004f, sx0, sz0, sx1, sz1,
                    Math.max(0.08f, b.slashWidth * 0.30f), Math.max(0.04f, b.slashWidth * 0.12f),
                    ir, ig, ib, ia);

            // Brief impact pit glow + cohesive radial cooling fracture lines matching crater geometry
            double[] rayOffsets = {0.36, 0.78, 1.24, 1.82, 2.52, -0.39, -0.92, -1.48, -2.26};
            double cleaveWorldAng = Math.atan2(fwdZ, fwdX);
            for (int i = 0; i < rayOffsets.length; i++) {
                double baseAng = cleaveWorldAng + rayOffsets[i];
                float len = b.crackRadius * (0.64f + 0.26f * (0.5f + 0.5f * (float) Math.sin(i * 19.31 + 51.83)));
                float px0 = 0f, pz0 = 0f;
                int segs = 3;
                for (int seg = 1; seg <= segs; seg++) {
                    float t = (float) seg / segs;
                    double jit = baseAng + ((seg & 1) == 1 ? 0.10 : -0.10) * ((i & 1) == 0 ? 1.0 : -1.0);
                    float rDist = len * t;
                    float px1 = (float) Math.cos(jit) * rDist;
                    float pz1 = (float) Math.sin(jit) * rDist;
                    float w0 = 0.095f * (1.0f - (t - 0.33f) * 0.72f);
                    float w1 = 0.095f * (1.0f - t * 0.85f);
                    drawGroundCrackLine(bb, m, y + 0.0015f * seg, px0, pz0, px1, pz1,
                            Math.max(0.02f, w0), Math.max(0.012f, w1), ir, ig, ib, (ia * (4 - seg)) / 4);
                    px0 = px1;
                    pz0 = pz1;
                }
            }
            return;
        }

        // Legacy V-flank + radial ring fissures
        float mainLen = b.crackRadius * 1.25f;
        drawGroundCrackLine(bb, m, y, -fwdX * 0.35f, -fwdZ * 0.35f,
                fwdX * mainLen, fwdZ * mainLen, 0.24f, 0.08f, ir, ig, ib, ia);

        for (int sgn : new int[]{-1, 1}) {
            double ang = b.yawRad + sgn * 0.38;
            float fx = (float) -Math.sin(ang);
            float fz = (float) Math.cos(ang);
            drawGroundCrackLine(bb, m, y + 0.004f, sideX * sgn * 0.12f, sideZ * sgn * 0.12f,
                    fx * (b.crackRadius * 0.88f), fz * (b.crackRadius * 0.88f), 0.14f, 0.04f, ir, ig, ib, (ia * 4) / 5);
        }

        int rays = 8;
        for (int i = 0; i < rays; i++) {
            double baseAng = (2.0 * Math.PI * i) / rays + Math.sin(i * 2.39996) * 0.22;
            float len = b.crackRadius * (0.78f + 0.44f * ((i * 37) % 10) / 9.0f);
            float px0 = 0f, pz0 = 0f;
            int segs = 3;
            for (int seg = 1; seg <= segs; seg++) {
                float t = (float) seg / segs;
                double jit = baseAng + ((seg & 1) == 1 ? 0.14 : -0.14) * ((i & 1) == 0 ? 1.0 : -1.0);
                float rDist = len * t;
                float px1 = (float) Math.cos(jit) * rDist;
                float pz1 = (float) Math.sin(jit) * rDist;
                float w0 = 0.14f * (1.0f - (t - 0.33f) * 0.65f);
                float w1 = 0.14f * (1.0f - t * 0.78f);
                drawGroundCrackLine(bb, m, y + 0.002f * seg, px0, pz0, px1, pz1,
                        Math.max(0.03f, w0), Math.max(0.02f, w1), ir, ig, ib, (ia * (4 - seg)) / 3);
                px0 = px1;
                pz0 = pz1;
            }
        }
    }

    private static void drawGroundCrackLine(BufferBuilder bb, Matrix4f m, float y,
                                            float x0, float z0, float x1, float z1,
                                            float hw0, float hw1,
                                            int r, int g, int b, int a) {
        float dx = x1 - x0;
        float dz = z1 - z0;
        float len = (float) Math.hypot(dx, dz);
        if (len < 1e-4f) return;
        float nx = -dz / len;
        float nz = dx / len;
        bb.addVertex(m, x0 - nx * hw0, y, z0 - nz * hw0).setUv(0f, 0f).setColor(r, g, b, a);
        bb.addVertex(m, x0 + nx * hw0, y, z0 + nz * hw0).setUv(0f, 1f).setColor(r, g, b, a);
        bb.addVertex(m, x1 + nx * hw1, y, z1 + nz * hw1).setUv(1f, 1f).setColor(r, g, b, a / 3);
        bb.addVertex(m, x1 - nx * hw1, y, z1 - nz * hw1).setUv(1f, 0f).setColor(r, g, b, a / 3);
    }

    private static void drawForwardSlashWave(BufferBuilder bb, Matrix4f m, ActiveBurst b, float wp, float fade) {
        float ease = 1.0f - (1.0f - wp) * (1.0f - wp);
        float fwdX = (float) -Math.sin(b.yawRad);
        float fwdZ = (float) Math.cos(b.yawRad);
        float sideX = -fwdZ;
        float sideZ = fwdX;

        float dist = 0.35f + ease * 4.85f;
        float height = 2.4f;
        float trailLen = 1.15f * (1.0f - 0.35f * wp);
        int segs = 14;

        int iaOuter = Math.max(0, Math.min(255, Math.round(fade * 225f)));
        int iaCore = Math.max(0, Math.min(255, Math.round(fade * 255f)));
        int r1 = Math.round(b.r1 * 255f), g1 = Math.round(b.g1 * 255f), b1 = Math.round(b.b1 * 255f);
        int r2 = Math.round(b.r2 * 255f), g2 = Math.round(b.g2 * 255f), b2 = Math.round(b.b2 * 255f);

        for (int i = 0; i < segs; i++) {
            float u0 = (float) i / segs;
            float u1 = (float) (i + 1) / segs;
            float y0 = 0.08f + u0 * height;
            float y1 = 0.08f + u1 * height;
            float curve0 = (float) Math.sin(u0 * Math.PI) * 0.72f;
            float curve1 = (float) Math.sin(u1 * Math.PI) * 0.72f;
            float bowX0 = fwdX * (dist + curve0);
            float bowZ0 = fwdZ * (dist + curve0);
            float bowX1 = fwdX * (dist + curve1);
            float bowZ1 = fwdZ * (dist + curve1);
            float lean = 0.14f;

            // Cyan outer blade crescent
            bb.addVertex(m, bowX0 - fwdX * trailLen + sideX * lean, y0, bowZ0 - fwdZ * trailLen + sideZ * lean)
                    .setUv(0f, u0).setColor(r1, g1, b1, 0);
            bb.addVertex(m, bowX0 + sideX * lean, y0, bowZ0 + sideZ * lean)
                    .setUv(1f, u0).setColor(r1, g1, b1, iaOuter);
            bb.addVertex(m, bowX1 + sideX * lean, y1, bowZ1 + sideZ * lean)
                    .setUv(1f, u1).setColor(r1, g1, b1, iaOuter);
            bb.addVertex(m, bowX1 - fwdX * trailLen + sideX * lean, y1, bowZ1 - fwdZ * trailLen + sideZ * lean)
                    .setUv(0f, u1).setColor(r1, g1, b1, 0);

            // Hot gold-white leading edge
            bb.addVertex(m, bowX0 - fwdX * (trailLen * 0.42f) - sideX * lean * 0.5f, y0, bowZ0 - fwdZ * (trailLen * 0.42f) - sideZ * lean * 0.5f)
                    .setUv(0.3f, u0).setColor(r2, g2, b2, iaCore / 2);
            bb.addVertex(m, bowX0 - sideX * lean * 0.5f, y0, bowZ0 - sideZ * lean * 0.5f)
                    .setUv(1f, u0).setColor(r2, g2, b2, iaCore);
            bb.addVertex(m, bowX1 - sideX * lean * 0.5f, y1, bowZ1 - sideZ * lean * 0.5f)
                    .setUv(1f, u1).setColor(r2, g2, b2, iaCore);
            bb.addVertex(m, bowX1 - fwdX * (trailLen * 0.42f) - sideX * lean * 0.5f, y1, bowZ1 - fwdZ * (trailLen * 0.42f) - sideZ * lean * 0.5f)
                    .setUv(0.3f, u1).setColor(r2, g2, b2, iaCore / 2);
        }
    }

    private static void drawRing(BufferBuilder bb, Matrix4f m, float y, float rIn, float rOut,
                                 float r, float g, float b, float a, int segs) {
        int ia = Math.max(0, Math.min(255, Math.round(a * 255f)));
        int ir = Math.max(0, Math.min(255, Math.round(r * 255f)));
        int ig = Math.max(0, Math.min(255, Math.round(g * 255f)));
        int ib = Math.max(0, Math.min(255, Math.round(b * 255f)));
        for (int i = 0; i < segs; i++) {
            double a0 = (2.0 * Math.PI * i) / segs;
            double a1 = (2.0 * Math.PI * (i + 1)) / segs;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0);
            float c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float u0 = (float) i / segs;
            float u1 = (float) (i + 1) / segs;

            bb.addVertex(m, c0 * rIn, y, s0 * rIn).setUv(u0, 0.1f).setColor(ir, ig, ib, ia / 3);
            bb.addVertex(m, c0 * rOut, y, s0 * rOut).setUv(u0, 0.9f).setColor(ir, ig, ib, ia);
            bb.addVertex(m, c1 * rOut, y, s1 * rOut).setUv(u1, 0.9f).setColor(ir, ig, ib, ia);
            bb.addVertex(m, c1 * rIn, y, s1 * rIn).setUv(u1, 0.1f).setColor(ir, ig, ib, ia / 3);
        }
    }

    private static void drawCylinder(BufferBuilder bb, Matrix4f m, float y0, float y1, float rad,
                                     float r, float g, float b, float a, float vOff, int segs) {
        int ia = Math.max(0, Math.min(255, Math.round(a * 255f)));
        int ir = Math.max(0, Math.min(255, Math.round(r * 255f)));
        int ig = Math.max(0, Math.min(255, Math.round(g * 255f)));
        int ib = Math.max(0, Math.min(255, Math.round(b * 255f)));
        for (int i = 0; i < segs; i++) {
            double a0 = (2.0 * Math.PI * i) / segs;
            double a1 = (2.0 * Math.PI * (i + 1)) / segs;
            float x0 = (float) Math.cos(a0) * rad, z0 = (float) Math.sin(a0) * rad;
            float x1 = (float) Math.cos(a1) * rad, z1 = (float) Math.sin(a1) * rad;
            float u0 = ((float) i / segs) * 3.0f;
            float u1 = ((float) (i + 1) / segs) * 3.0f;

            bb.addVertex(m, x0, y0, z0).setUv(u0, vOff).setColor(ir, ig, ib, ia);
            bb.addVertex(m, x0, y1, z0).setUv(u0, vOff + 1.0f).setColor(ir, ig, ib, 0);
            bb.addVertex(m, x1, y1, z1).setUv(u1, vOff + 1.0f).setColor(ir, ig, ib, 0);
            bb.addVertex(m, x1, y0, z1).setUv(u1, vOff).setColor(ir, ig, ib, ia);
        }
    }

    private static void drawRadialBlades(BufferBuilder bb, Matrix4f m, float len, float halfH,
                                         float r1, float g1, float b1,
                                         float r2, float g2, float b2,
                                         float a, int count) {
        int ia = Math.max(0, Math.min(255, Math.round(a * 255f)));
        for (int i = 0; i < count; i++) {
            double ang = (2.0 * Math.PI * i) / count;
            float dx = (float) Math.cos(ang), dz = (float) Math.sin(ang);
            float sx = -dz * 0.14f, sz = dx * 0.14f;
            boolean gold = (i & 1) == 0;
            int ir = Math.round((gold ? r2 : r1) * 255f);
            int ig = Math.round((gold ? g2 : g1) * 255f);
            int ib = Math.round((gold ? b2 : b1) * 255f);
            float yMid = -0.15f + (i % 3) * 0.18f;

            bb.addVertex(m, dx * 0.4f - sx, yMid - halfH, dz * 0.4f - sz).setUv(0f, 0f).setColor(ir, ig, ib, ia);
            bb.addVertex(m, dx * 0.4f + sx, yMid + halfH, dz * 0.4f + sz).setUv(0f, 1f).setColor(ir, ig, ib, ia);
            bb.addVertex(m, dx * len + sx,  yMid + halfH * 0.35f, dz * len + sz).setUv(1f, 1f).setColor(ir, ig, ib, 0);
            bb.addVertex(m, dx * len - sx,  yMid - halfH * 0.35f, dz * len - sz).setUv(1f, 0f).setColor(ir, ig, ib, 0);
        }
    }
}
