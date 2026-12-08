package com.example.taczmeshloader.lrtactical;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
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
            new ResourceLocation("minecraft", "textures/misc/white.png");

    private static final class ActiveBurst {
        final double x, y, z;
        final float yawRad;
        final boolean hasGround;
        final float maxRadius;
        final float crackRadius;
        final float r1, g1, b1;
        final float r2, g2, b2;
        final long startMs;
        final long durationMs;
        final long fissureDurationMs;
        final boolean forwardWave;
        final ResourceLocation burstTex;
        final ResourceLocation lightTex;

        ActiveBurst(double x, double y, double z, float yawRad, boolean hasGround,
                    float maxRadius, float crackRadius,
                    float r1, float g1, float b1,
                    float r2, float g2, float b2,
                    int durationTicks, int fissureTicks, boolean forwardWave,
                    @Nullable ResourceLocation burstTex,
                    @Nullable ResourceLocation lightTex) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.yawRad = yawRad;
            this.hasGround = hasGround;
            this.maxRadius = Math.max(1.5f, maxRadius);
            this.crackRadius = Math.max(0.5f, crackRadius);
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

    public static synchronized void spawnBurst(double x, double y, double z, float yawRad, boolean hasGround,
                                               float maxRadius, float crackRadius,
                                               float r1, float g1, float b1,
                                               float r2, float g2, float b2,
                                               int durationTicks, int fissureTicks, boolean forwardWave,
                                               @Nullable ResourceLocation burstTex,
                                               @Nullable ResourceLocation lightTex) {
        if (BURSTS.size() >= 16) BURSTS.remove(0);
        BURSTS.add(new ActiveBurst(x, y, z, yawRad, hasGround, maxRadius, crackRadius,
                r1, g1, b1, r2, g2, b2, durationTicks, fissureTicks, forwardWave, burstTex, lightTex));
    }

    @SubscribeEvent
    public static synchronized void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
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
        BufferBuilder bb = tess.getBuilder();

        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.enableDepthTest();
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.setShader(GameRenderer::getPositionColorTexShader);

        try {
            for (ActiveBurst b : BURSTS) {
                long elapsed = Math.max(0L, now - b.startMs);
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
                        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
                        drawRing(bb, m, 0.06f, innerRadius, curRadius, b.r1, b.g1, b.b1, fade * 0.95f, 28);
                        drawRing(bb, m, 0.14f, Math.max(0.15f, curRadius * 0.42f), curRadius * 0.78f,
                                b.r2, b.g2, b.b2, fade * 0.78f, 28);
                        tess.end();

                        RenderSystem.setShaderTexture(0, b.lightTex);
                        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
                        float wallH = 1.85f * (1.0f - 0.40f * ease);
                        drawCylinder(bb, m, 0.04f, 0.04f + wallH, curRadius * 0.92f,
                                b.r1, b.g1, b.b1, fade * 0.80f, p * 0.5f, 24);
                        drawRadialBlades(bb, m, curRadius * 0.96f, 0.42f + 0.50f * (1.0f - ease),
                                b.r1, b.g1, b.b1, b.r2, b.g2, b.b2, fade * 0.95f, 12);
                        tess.end();
                    }
                }

                // 2. Glowing ground shatter fissures cooling from hot white-gold to electric cyan
                if (b.hasGround && b.fissureDurationMs > 0L && elapsed < b.fissureDurationMs) {
                    float fp = (float) elapsed / (float) b.fissureDurationMs;
                    float fFade = fp < 0.25f ? 1.0f : (float) Math.pow(1.0f - (fp - 0.25f) / 0.75f, 1.35);
                    if (fFade > 0.01f) {
                        RenderSystem.setShaderTexture(0, b.burstTex);
                        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
                        drawGroundFissures(bb, m, b, fp, fFade);
                        tess.end();
                    }
                }

                // 3. Forward-surging vertical crescent laser wave launched from the overhead slam
                if (b.forwardWave && elapsed < 550L) {
                    float wp = (float) elapsed / 550.0f;
                    float wFade = (float) Math.pow(1.0f - wp, 1.25);
                    if (wFade > 0.01f) {
                        RenderSystem.setShaderTexture(0, b.burstTex);
                        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
                        drawForwardSlashWave(bb, m, b, wp, wFade);
                        tess.end();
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
        // Central blazing forward cleave fissure + V-flank glowing seams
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

        // 8 segmented zigzag radial glow fissures around crater center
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
        bb.vertex(m, x0 - nx * hw0, y, z0 - nz * hw0).color(r, g, b, a).uv(0f, 0f).endVertex();
        bb.vertex(m, x0 + nx * hw0, y, z0 + nz * hw0).color(r, g, b, a).uv(0f, 1f).endVertex();
        bb.vertex(m, x1 + nx * hw1, y, z1 + nz * hw1).color(r, g, b, a / 3).uv(1f, 1f).endVertex();
        bb.vertex(m, x1 - nx * hw1, y, z1 - nz * hw1).color(r, g, b, a / 3).uv(1f, 0f).endVertex();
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
            bb.vertex(m, bowX0 - fwdX * trailLen + sideX * lean, y0, bowZ0 - fwdZ * trailLen + sideZ * lean)
                    .color(r1, g1, b1, 0).uv(0f, u0).endVertex();
            bb.vertex(m, bowX0 + sideX * lean, y0, bowZ0 + sideZ * lean)
                    .color(r1, g1, b1, iaOuter).uv(1f, u0).endVertex();
            bb.vertex(m, bowX1 + sideX * lean, y1, bowZ1 + sideZ * lean)
                    .color(r1, g1, b1, iaOuter).uv(1f, u1).endVertex();
            bb.vertex(m, bowX1 - fwdX * trailLen + sideX * lean, y1, bowZ1 - fwdZ * trailLen + sideZ * lean)
                    .color(r1, g1, b1, 0).uv(0f, u1).endVertex();

            // Hot gold-white leading edge
            bb.vertex(m, bowX0 - fwdX * (trailLen * 0.42f) - sideX * lean * 0.5f, y0, bowZ0 - fwdZ * (trailLen * 0.42f) - sideZ * lean * 0.5f)
                    .color(r2, g2, b2, iaCore / 2).uv(0.3f, u0).endVertex();
            bb.vertex(m, bowX0 - sideX * lean * 0.5f, y0, bowZ0 - sideZ * lean * 0.5f)
                    .color(r2, g2, b2, iaCore).uv(1f, u0).endVertex();
            bb.vertex(m, bowX1 - sideX * lean * 0.5f, y1, bowZ1 - sideZ * lean * 0.5f)
                    .color(r2, g2, b2, iaCore).uv(1f, u1).endVertex();
            bb.vertex(m, bowX1 - fwdX * (trailLen * 0.42f) - sideX * lean * 0.5f, y1, bowZ1 - fwdZ * (trailLen * 0.42f) - sideZ * lean * 0.5f)
                    .color(r2, g2, b2, iaCore / 2).uv(0.3f, u1).endVertex();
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

            bb.vertex(m, c0 * rIn, y, s0 * rIn).color(ir, ig, ib, ia / 3).uv(u0, 0.1f).endVertex();
            bb.vertex(m, c0 * rOut, y, s0 * rOut).color(ir, ig, ib, ia).uv(u0, 0.9f).endVertex();
            bb.vertex(m, c1 * rOut, y, s1 * rOut).color(ir, ig, ib, ia).uv(u1, 0.9f).endVertex();
            bb.vertex(m, c1 * rIn, y, s1 * rIn).color(ir, ig, ib, ia / 3).uv(u1, 0.1f).endVertex();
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

            bb.vertex(m, x0, y0, z0).color(ir, ig, ib, ia).uv(u0, vOff).endVertex();
            bb.vertex(m, x0, y1, z0).color(ir, ig, ib, 0).uv(u0, vOff + 1.0f).endVertex();
            bb.vertex(m, x1, y1, z1).color(ir, ig, ib, 0).uv(u1, vOff + 1.0f).endVertex();
            bb.vertex(m, x1, y0, z1).color(ir, ig, ib, ia).uv(u1, vOff).endVertex();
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

            bb.vertex(m, dx * 0.4f - sx, yMid - halfH, dz * 0.4f - sz).color(ir, ig, ib, ia).uv(0f, 0f).endVertex();
            bb.vertex(m, dx * 0.4f + sx, yMid + halfH, dz * 0.4f + sz).color(ir, ig, ib, ia).uv(0f, 1f).endVertex();
            bb.vertex(m, dx * len + sx,  yMid + halfH * 0.35f, dz * len + sz).color(ir, ig, ib, 0).uv(1f, 1f).endVertex();
            bb.vertex(m, dx * len - sx,  yMid - halfH * 0.35f, dz * len - sz).color(ir, ig, ib, 0).uv(1f, 0f).endVertex();
        }
    }
}
