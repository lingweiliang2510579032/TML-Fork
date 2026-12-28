package com.example.taczmeshloader.render;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.logging.LogUtils;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Bounded, local visual marks. No damage, packets, block edits, or saved-world changes. */
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class KnifeMarks {
    public static final int MAX_MARKS = 256;
    public static final int LIFE_TICKS = 1800;
    private static final int FADE_TICKS = 120;
    private static final double DRAW_DISTANCE_SQUARED = 32 * 32;
    private static final ArrayList<Mark> MARKS = new ArrayList<>(MAX_MARKS);
    private static final BufferBuilder BUFFER = new BufferBuilder(65536);
    private static final Matrix4f VIEW_POSE = new Matrix4f(), MODEL_VIEW = new Matrix4f(), PROJECTION = new Matrix4f();
    private static final Matrix4f SAVED_VIEW = new Matrix4f(), SAVED_PROJECTION = new Matrix4f();
    private static ShaderInstance shader;
    private static VertexSorting sorting;
    private static long viewFrame = -1, created, observed;
    private static int sequence;
    private static boolean enabled = true;
    private static ClientLevel world;
    private static final HashMap<ResourceLocation, ProfileEntry> PROFILES = new HashMap<>();
    private static String lastContact = "none";
    private KnifeMarks() {}

    private static int configuredLifeTicks() {
        return Math.max(0, com.example.taczmeshloader.config.TmlClientConfig.knifeMarkDurationSeconds()) * 20;
    }

    private record Mark(BlockPos pos, BlockState state, long born, float[] vertices, int seed, int shade, int style) {}
    private record ProfileEntry(Object model, KnifeMarkProfiles.Profile profile) {}
    private record Face(int axis, int sign, double plane, double u, double v,
                        double minU, double minV, double maxU, double maxV) {}

    /** Isolated bridge so @Mod.EventBusSubscriber reflection on KnifeMarks never links LRTactical when absent. */
    public static final class LrtBridge {
        private LrtBridge() {}

        public static void onAttack(Player player, ItemStack stack,
                                    me.xjqsh.lrtactical.api.item.IMeleeWeapon weapon,
                                    me.xjqsh.lrtactical.api.melee.MeleeAction action,
                                    int actionCount, List<Entity> targets) {
            Minecraft mc = Minecraft.getInstance();
            if (player != mc.player || mc.level == null || player.isSpectator() || player.isDeadOrDying()) return;
            observed++;
            if (!enabled || targets == null || !targets.isEmpty()) return;
            if (action == me.xjqsh.lrtactical.api.melee.MeleeAction.RIGHT
                    && com.example.taczmeshloader.lrtactical.LrMeleeSkillClient.shouldSuppressNormalHeavyMark(weapon.getId(stack))) {
                return;
            }
            var index = weapon.getMeleeIndex(stack);
            if (index.isEmpty()) return;
            var combat = index.get().getData().getAttackInfo();
            if (combat == null) return;
            var attack = combat.getAttackInfo(action, actionCount);
            if (attack == null || attack.getHitbox() == null) return;
            double reach = attack.getHitbox().getMaxRange();
            if (!Double.isFinite(reach) || reach <= 0 || reach > 16) return;
            Vec3 eye = player.getEyePosition();
            BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(player.getLookAngle().scale(reach)),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return;
            emit(mc, hit, profile(mc, stack, weapon), action == me.xjqsh.lrtactical.api.melee.MeleeAction.RIGHT, actionCount,
                    player.getMainArm() == HumanoidArm.LEFT, 0, 0);
        }

        private static KnifeMarkProfiles.Profile profile(Minecraft mc, ItemStack stack,
                                                         me.xjqsh.lrtactical.api.item.IMeleeWeapon weapon) {
            ResourceLocation id = weapon.getId(stack);
            var display = me.xjqsh.lrtactical.client.resource.LrClientAssetsManager.INSTANCE.getMeleeDisplay(weapon.getDisplayId(stack));
            if (display == null) display = me.xjqsh.lrtactical.client.resource.LrClientAssetsManager.INSTANCE.getMeleeDisplay(id);
            Object model = display == null ? null : display.getModel();
            ProfileEntry cached = PROFILES.get(id);
            if (cached != null && cached.model == model) return cached.profile;
            boolean dual = model instanceof com.example.taczmeshloader.lrtactical.LrPolyMeshModel poly && poly.hasThirdPersonPair();
            ResourceLocation item = ForgeRegistries.ITEMS.getKey(stack.getItem());
            var result = KnifeMarkProfiles.defaults(item == null ? "" : item.getPath(), dual);
            ResourceLocation config = new ResourceLocation(id.getNamespace(), "knife_marks/" + id.getPath() + ".json");
            var resource = mc.getResourceManager().getResource(config);
            if (resource.isPresent()) {
                try (var reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
                    result = KnifeMarkProfiles.parse(JsonParser.parseReader(reader).getAsJsonObject(), result);
                } catch (IOException | RuntimeException invalid) {
                    LogUtils.getLogger().warn("[KnifeMarks] Invalid optional profile {}; using bounded default", config, invalid);
                }
            }
            if (PROFILES.size() >= 256) PROFILES.clear();
            PROFILES.put(id, new ProfileEntry(model, result));
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                LogUtils.getLogger().info("[KnifeMarks] profile type={} dual={} lightPhases={} heavyPhases={}",
                        result.kind(), result.dual(), result.light().length, result.heavy().length);
            }
            return result;
        }
    }

    private static void emit(Minecraft mc, BlockHitResult hit, KnifeMarkProfiles.Profile profile, boolean heavy,
                             int combo, boolean leftMain, double offsetX, double offsetY) {
        var stroke = profile.select(heavy, combo);
        long before = created;
        int hands = 0;
        for (int i = 0; i < KnifeMarkProfiles.handCount(stroke); i++) {
            int hand = KnifeMarkProfiles.hand(stroke, combo, leftMain, i);
            hands |= 1 << hand;
            double mirror = hand == 1 ? -1 : 1;
            double separation = profile.dual() ? mirror * stroke.separation() * .5 : 0;
            for (int j = 0; j < stroke.count(); j++) {
                double spacing = (j - (stroke.count() - 1) * .5) * stroke.spacing();
                create(mc, hit, heavy, profile.style(), mirror * stroke.angle(), stroke.length(), stroke.width(),
                        offsetX + separation + mirror * stroke.offsetX() - Math.sin(mirror * stroke.angle()) * spacing,
                        offsetY + stroke.offsetY() + Math.cos(mirror * stroke.angle()) * spacing);
            }
        }
        lastContact = profile.kind() + "/dual=" + profile.dual() + "/heavy=" + heavy
                + "/combo=" + combo + "/hands=" + hands + "/strokes=" + (created - before);
    }

    /**
     * Stamps ground impact marks on upward-facing terrain around a heavy slam:
     * default mode renders one unified shatter crater plus one blade-aligned forward cleave gouge;
     * legacyRing mode retains the historical radial ring of small slashes when requested.
     */
    public static void emitGroundShatter(double cx, double cy, double cz, float yawRad,
                                         float radius, int radialCount) {
        emitGroundShatter(cx, cy, cz, yawRad, radius, radialCount,
                Math.max(2.0f, Math.min(4.2f, radius * 1.18f)), 0.48f, false);
    }

    public static void emitGroundShatter(double cx, double cy, double cz, float yawRad,
                                         float radius, int radialCount,
                                         float slashLength, float slashWidth, boolean legacyRing) {
        if (!enabled || (radius <= 0.2f && slashLength <= 0.2f)) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        BlockHitResult hit = mc.level.clip(new ClipContext(
                new Vec3(cx, cy + 0.8, cz), new Vec3(cx, cy - 1.2, cz),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP) return;

        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double sideX = -fwdZ;
        double sideZ = fwdX;
        double cleaveAngle = Math.atan2(fwdZ, fwdX);

        if (!legacyRing) {
            if (radius > 0.2f) {
                double craterSpan = radius * 2.0;
                createSurfaceMark(mc, hit, cleaveAngle, craterSpan, craterSpan, 0.0, 0.0, 180, -1);
            }
            if (slashLength > 0.2f && slashWidth > 0.04f) {
                double fwdCenter = slashLength * 0.16;
                createSurfaceMark(mc, hit, cleaveAngle, slashLength, slashWidth,
                        fwdX * fwdCenter, fwdZ * fwdCenter, 100, -1);
            }
            return;
        }

        // Legacy ring mode (when explicitly configured via data-driven JSON)
        createSurfaceMark(mc, hit, cleaveAngle, Math.min(3.0, radius * 0.98), 0.28,
                fwdX * 0.30, fwdZ * 0.30, 0, -1);
        createSurfaceMark(mc, hit, cleaveAngle + Math.toRadians(22.0), Math.min(2.2, radius * 0.72), 0.16,
                (fwdX * 0.18 + sideX * 0.24), (fwdZ * 0.18 + sideZ * 0.24), 0, -1);
        createSurfaceMark(mc, hit, cleaveAngle - Math.toRadians(22.0), Math.min(2.2, radius * 0.72), 0.16,
                (fwdX * 0.18 - sideX * 0.24), (fwdZ * 0.18 - sideZ * 0.24), 0, -1);

        int n = Math.min(16, radialCount);
        for (int i = 0; i < n; i++) {
            double ang = (2.0 * Math.PI * i) / n + Math.sin(i * 2.39996) * 0.20;
            double dx = Math.cos(ang);
            double dz = Math.sin(ang);
            double len = radius * (0.44 + 0.36 * ((i * 37) % 10) / 9.0);
            double wid = 0.11 + 0.06 * ((i * 53) % 5) / 4.0;
            double off = radius * 0.30;
            createSurfaceMark(mc, hit, ang, len, wid, dx * off, dz * off, 255, -1);
        }
    }

    /**
     * Stamps surface impact marks on any colliding terrain face (ground, wall, or ceiling).
     * When impactStyle is {@code "void_rift"}, renders an elongated blue shattered spatial rift
     * aligned with the sword cleave on either horizontal floors or vertical walls;
     * when impactStyle is {@code "void_slash"}, renders only the central blue cosmic blade slash
     * without outer Voronoi glass shards or cracks.
     */
    public static void emitSurfaceImpact(double sx, double sy, double sz, int surfaceFaceId, float yawRad,
                                         float radius, int radialCount,
                                         float slashLength, float slashWidth, String impactStyle) {
        if (!enabled || surfaceFaceId < 0 || surfaceFaceId >= 6) return;
        boolean isVoidRift = "void_rift".equalsIgnoreCase(impactStyle);
        boolean isVoidSlash = "void_slash".equalsIgnoreCase(impactStyle);
        if (!isVoidRift && !isVoidSlash) {
            if (surfaceFaceId == Direction.UP.get3DDataValue()) {
                emitGroundShatter(sx, sy, sz, yawRad, radius, radialCount,
                        slashLength, slashWidth, "radial_ring".equalsIgnoreCase(impactStyle));
            }
            return;
        }
        if (slashLength <= 0.2f || slashWidth <= 0.04f) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        Direction faceDir = Direction.from3DDataValue(surfaceFaceId);
        BlockHitResult hit = mc.level.clip(new ClipContext(
                new Vec3(sx + faceDir.getStepX() * 0.45, sy + faceDir.getStepY() * 0.45, sz + faceDir.getStepZ() * 0.45),
                new Vec3(sx - faceDir.getStepX() * 0.45, sy - faceDir.getStepY() * 0.45, sz - faceDir.getStepZ() * 0.45),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return;

        double localAngle;
        double offU;
        double offV;
        if (hit.getDirection().getAxis() == Direction.Axis.Y) {
            double fwdX = -Math.sin(yawRad);
            double fwdZ = Math.cos(yawRad);
            localAngle = Math.atan2(fwdZ, fwdX);
            offU = fwdX * (slashLength * 0.14);
            offV = fwdZ * (slashLength * 0.14);
        } else {
            localAngle = Math.PI * 0.5;
            offU = 0.0;
            offV = -0.15;
        }
        int styleCode = isVoidSlash ? 204 : 160;
        createSurfaceMark(mc, hit, localAngle, slashLength, slashWidth, offU, offV, styleCode, 255);
    }

    private static boolean createSurfaceMark(Minecraft mc, BlockHitResult hit, double localAngle,
                                             double length, double width,
                                             double offsetU, double offsetV,
                                             int style, int shadeOverride) {
        if (configuredLifeTicks() <= 0) return false;
        resetWorld(mc.level);
        BlockPos pos = hit.getBlockPos();
        if (!mc.level.hasChunkAt(pos)) return false;
        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) return false;
        Face face = face(mc, hit, state);
        if (face == null) return false;

        double centerU = face.u + offsetU;
        double centerV = face.v + offsetV;
        double extentU = (Math.abs(Math.cos(localAngle)) * length + Math.abs(Math.sin(localAngle)) * width) * .5;
        double extentV = (Math.abs(Math.sin(localAngle)) * length + Math.abs(Math.cos(localAngle)) * width) * .5;
        int shade;
        if (shadeOverride >= 0) {
            shade = Math.max(0, Math.min(255, shadeOverride));
        } else {
            int sky = mc.level.getBrightness(LightLayer.SKY, pos.relative(hit.getDirection()));
            int block = mc.level.getBrightness(LightLayer.BLOCK, pos.relative(hit.getDirection()));
            int light = Math.max(block, (int) (sky * (1 - mc.level.getSkyDarken() / 15.0)));
            shade = Math.max(45, (int) (255 * Math.min(1, .18 + light / 18.0)));
        }
        int seed = (sequence * 73) & 255;
        long born = mc.level.getGameTime();
        int fragments = 0;

        for (int du = (int) Math.floor(centerU - extentU); du <= (int) Math.floor(centerU + extentU); du++) {
            for (int dv = (int) Math.floor(centerV - extentV); dv <= (int) Math.floor(centerV + extentV); dv++) {
                BlockPos target = pos.offset(face.axis == 0 ? 0 : du, face.axis == 1 ? 0 : dv,
                        face.axis == 0 ? du : face.axis == 1 ? dv : 0);
                if (!mc.level.hasChunkAt(target)) continue;
                BlockState targetState = mc.level.getBlockState(target);
                if (targetState.isAir() || targetState.getRenderShape() != RenderShape.MODEL) continue;
                for (AABB box : targetState.getCollisionShape(mc.level, target, CollisionContext.of(mc.player)).toAabbs()) {
                    double plane = face.axis == 0 ? (face.sign > 0 ? box.maxX : box.minX)
                            : face.axis == 1 ? (face.sign > 0 ? box.maxY : box.minY)
                            : (face.sign > 0 ? box.maxZ : box.minZ);
                    if (Math.abs(plane - face.plane) > 1e-5) continue;
                    float[] vertices = KnifeMarkGeometry.clippedSlash(face.axis, face.sign, plane,
                            centerU - du, centerV - dv,
                            face.axis == 0 ? box.minZ : box.minX, face.axis == 1 ? box.minZ : box.minY,
                            face.axis == 0 ? box.maxZ : box.maxX, face.axis == 1 ? box.maxZ : box.maxY,
                            localAngle, length, width);
                    if (vertices.length == 0) continue;
                    if (MARKS.size() == MAX_MARKS) MARKS.remove(0);
                    MARKS.add(new Mark(target.immutable(), targetState, born, vertices, seed, shade, style));
                    fragments++;
                }
            }
        }
        if (fragments == 0) return false;
        sequence++;
        created++;
        return true;
    }

    private static Face face(Minecraft mc, BlockHitResult hit, BlockState state) {
        Direction direction = hit.getDirection();
        int axis = direction.getAxis().ordinal(), sign = direction.getAxisDirection().getStep();
        Vec3 p = hit.getLocation().subtract(Vec3.atLowerCornerOf(hit.getBlockPos()));
        double normal = axis == 0 ? p.x : axis == 1 ? p.y : p.z;
        double u = axis == 0 ? p.z : p.x, v = axis == 1 ? p.z : p.y;
        Face best = null;
        double bestArea = Double.POSITIVE_INFINITY;
        for (AABB box : state.getCollisionShape(mc.level, hit.getBlockPos(), CollisionContext.of(mc.player)).toAabbs()) {
            double plane = axis == 0 ? (sign > 0 ? box.maxX : box.minX)
                    : axis == 1 ? (sign > 0 ? box.maxY : box.minY) : (sign > 0 ? box.maxZ : box.minZ);
            double minU = axis == 0 ? box.minZ : box.minX, maxU = axis == 0 ? box.maxZ : box.maxX;
            double minV = axis == 1 ? box.minZ : box.minY, maxV = axis == 1 ? box.maxZ : box.maxY;
            if (Math.abs(normal - plane) > 1e-5 || u < minU - 1e-6 || u > maxU + 1e-6
                    || v < minV - 1e-6 || v > maxV + 1e-6) continue;
            double area = (maxU - minU) * (maxV - minV);
            if (area < bestArea) {
                bestArea = area;
                best = new Face(axis, sign, plane, u, v, minU, minV, maxU, maxV);
            }
        }
        return best;
    }

    private static boolean create(Minecraft mc, BlockHitResult hit, boolean heavy, int style, double angle,
                                  double length, double width, double offsetX, double offsetY) {
        if (configuredLifeTicks() <= 0) return false;
        resetWorld(mc.level);
        BlockPos pos = hit.getBlockPos();
        if (!mc.level.hasChunkAt(pos)) return false;
        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) return false;
        Face face = face(mc, hit, state);
        if (face == null) return false;
        Vector3f right = mc.gameRenderer.getMainCamera().rotation().transform(new Vector3f(-1, 0, 0));
        Vector3f normal = new Vector3f(); normal.setComponent(face.axis, face.sign);
        right.sub(new Vector3f(normal).mul(right.dot(normal)));
        if (right.lengthSquared() < 1e-8f) right.set(face.axis == 0 ? 0 : 1, 0, face.axis == 0 ? 1 : 0);
        right.normalize();
        Vector3f up = normal.cross(right, new Vector3f());
        double ru = face.axis == 0 ? right.z : right.x, rv = face.axis == 1 ? right.z : right.y;
        double uu = face.axis == 0 ? up.z : up.x, uv = face.axis == 1 ? up.z : up.y;
        double localAngle = Math.atan2(rv * Math.cos(angle) + uv * Math.sin(angle),
                ru * Math.cos(angle) + uu * Math.sin(angle));
        double centerU = face.u + ru * offsetX + uu * offsetY;
        double centerV = face.v + rv * offsetX + uv * offsetY;
        double extentU = (Math.abs(Math.cos(localAngle)) * length + Math.abs(Math.sin(localAngle)) * width) * .5;
        double extentV = (Math.abs(Math.sin(localAngle)) * length + Math.abs(Math.cos(localAngle)) * width) * .5;
        int sky = mc.level.getBrightness(LightLayer.SKY, pos.relative(hit.getDirection()));
        int block = mc.level.getBrightness(LightLayer.BLOCK, pos.relative(hit.getDirection()));
        int light = Math.max(block, (int) (sky * (1 - mc.level.getSkyDarken() / 15.0)));
        int shade = Math.max(45, (int) (255 * Math.min(1, .18 + light / 18.0)));
        int seed = (sequence * 73) & 255;
        long born = mc.level.getGameTime();
        int fragments = 0;
        // One slash UV domain and procedural seed, clipped separately to each coplanar face.
        // Validated profiles bound the footprint; never load chunks or wrap onto a corner.
        for (int du = (int) Math.floor(centerU - extentU); du <= (int) Math.floor(centerU + extentU); du++) {
            for (int dv = (int) Math.floor(centerV - extentV); dv <= (int) Math.floor(centerV + extentV); dv++) {
                BlockPos target = pos.offset(face.axis == 0 ? 0 : du, face.axis == 1 ? 0 : dv,
                        face.axis == 0 ? du : face.axis == 1 ? dv : 0);
                if (!mc.level.hasChunkAt(target)) continue;
                BlockState targetState = mc.level.getBlockState(target);
                if (targetState.isAir() || targetState.getRenderShape() != RenderShape.MODEL) continue;
                for (AABB box : targetState.getCollisionShape(mc.level, target, CollisionContext.of(mc.player)).toAabbs()) {
                    double plane = face.axis == 0 ? (face.sign > 0 ? box.maxX : box.minX)
                            : face.axis == 1 ? (face.sign > 0 ? box.maxY : box.minY)
                            : (face.sign > 0 ? box.maxZ : box.minZ);
                    if (Math.abs(plane - face.plane) > 1e-5) continue;
                    float[] vertices = KnifeMarkGeometry.clippedSlash(face.axis, face.sign, plane,
                            centerU - du, centerV - dv,
                            face.axis == 0 ? box.minZ : box.minX, face.axis == 1 ? box.minZ : box.minY,
                            face.axis == 0 ? box.maxZ : box.maxX, face.axis == 1 ? box.maxZ : box.maxY,
                            localAngle, length, width);
                    if (vertices.length == 0) continue;
                    if (MARKS.size() == MAX_MARKS) MARKS.remove(0);
                    MARKS.add(new Mark(target.immutable(), targetState, born, vertices, seed, shade, style));
                    fragments++;
                }
            }
        }
        if (fragments == 0) return false;
        sequence++;
        created++;
        if (created <= 8 && com.example.taczmeshloader.util.TmlDebug.ENABLED) {
            LogUtils.getLogger().info("[KnifeMarks] contact={} face={} heavy={} fragments={} active={}",
                    pos, hit.getDirection(), heavy, fragments, MARKS.size());
        }
        return true;
    }

    private static void resetWorld(ClientLevel level) {
        if (world == level) return;
        MARKS.clear(); world = level; viewFrame = -1;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        resetWorld(mc.level);
        int lifeTicks = configuredLifeTicks();
        if (lifeTicks <= 0) {
            MARKS.clear();
            return;
        }
        if (mc.level == null || MARKS.isEmpty() || mc.isPaused()) return;
        long now = mc.level.getGameTime();
        for (int i = MARKS.size() - 1; i >= 0; i--) {
            Mark mark = MARKS.get(i);
            if (now < mark.born || now - mark.born >= lifeTicks || !mc.level.hasChunkAt(mark.pos)
                    || mc.level.getBlockState(mark.pos) != mark.state) MARKS.remove(i);
        }
    }

    @SubscribeEvent public static void render(RenderLevelStageEvent event) {
        int lifeTicks = configuredLifeTicks();
        if (!enabled || lifeTicks <= 0 || MARKS.isEmpty() || shader == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != world || mc.player == null) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            VIEW_POSE.set(event.getPoseStack().last().pose());
            MODEL_VIEW.set(RenderSystem.getModelViewMatrix());
            PROJECTION.set(RenderSystem.getProjectionMatrix());
            sorting = RenderSystem.getVertexSorting();
            viewFrame = BloomPostProcessor.currentFrameId();
            return;
        }
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL
                || viewFrame != BloomPostProcessor.currentFrameId()) return;
        Vec3 camera = event.getCamera().getPosition();
        long now = mc.level.getGameTime();
        float fadeTicks = Math.max(1.0f, Math.min((float) FADE_TICKS, lifeTicks * 0.25f));
        BUFFER.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR_TEX);
        int count = 0;
        for (int i = 0; i < MARKS.size(); i++) {
            Mark mark = MARKS.get(i);
            double x = mark.pos.getX() - camera.x, y = mark.pos.getY() - camera.y, z = mark.pos.getZ() - camera.z;
            if (x * x + y * y + z * z > DRAW_DISTANCE_SQUARED || !mc.level.hasChunkAt(mark.pos)) continue;
            int alpha = (int) (255 * Math.min(1.0f, (lifeTicks - (now - mark.born) - event.getPartialTick()) / fadeTicks));
            if (alpha <= 0) continue;
            float[] vertices = mark.vertices;
            for (int j = 0; j < vertices.length; j += 5) {
                BUFFER.vertex(VIEW_POSE, (float) (x + vertices[j]), (float) (y + vertices[j + 1]), (float) (z + vertices[j + 2]))
                        .color(mark.seed, mark.shade, mark.style, alpha).uv(vertices[j + 3], vertices[j + 4]).endVertex();
                count++;
            }
        }
        BufferBuilder.RenderedBuffer built = BUFFER.end();
        if (count == 0) { built.release(); return; }
        SAVED_VIEW.set(RenderSystem.getModelViewMatrix());
        SAVED_PROJECTION.set(RenderSystem.getProjectionMatrix());
        VertexSorting previousSorting = RenderSystem.getVertexSorting();
        ShaderInstance previousShader = RenderSystem.getShader();
        try {
            RenderSystem.getModelViewStack().last().pose().set(MODEL_VIEW);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(PROJECTION, sorting);
            MarkRenderType.TYPE.setupRenderState();
            if (shader.GAME_TIME != null) shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
            BufferUploader.drawWithShader(built);
        } finally {
            MarkRenderType.TYPE.clearRenderState();
            RenderSystem.getModelViewStack().last().pose().set(SAVED_VIEW);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(SAVED_PROJECTION, previousSorting);
            RenderSystem.setShader(() -> previousShader);
        }
    }

    @SubscribeEvent public static void commands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("tmlmarks")
                .then(Commands.literal("enabled").then(Commands.argument("value", BoolArgumentType.bool()).executes(c -> {
                    enabled = BoolArgumentType.getBool(c, "value");
                    c.getSource().sendSuccess(() -> Component.literal("Knife marks enabled=" + enabled), false); return 1;
                })))
                .then(Commands.literal("clear").executes(c -> { MARKS.clear(); return 1; }))
                .then(Commands.literal("stats").executes(c -> {
                    c.getSource().sendSuccess(() -> Component.literal("Knife marks active=" + MARKS.size()
                            + " observed=" + observed + " created=" + created + " lastContact=" + lastContact
                            + " durationSec=" + com.example.taczmeshloader.config.TmlClientConfig.knifeMarkDurationSeconds()), false); return 1;
                }))
                .then(Commands.literal("stress").executes(c -> {
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.level == null || mc.player == null) return 0;
                    Vec3 eye = mc.player.getEyePosition();
                    BlockHitResult hit = mc.level.clip(new ClipContext(eye, eye.add(mc.player.getLookAngle().scale(3)),
                            ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
                    if (hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return 0;
                    var stress = KnifeMarkProfiles.defaults("knife", false);
                    for (int i = 0; i < MAX_MARKS; i++) emit(mc, hit, stress, (i & 1) == 0, i, false,
                            ((i % 8) - 3.5) * .06, ((i / 8) - 7.5) * .035);
                    c.getSource().sendSuccess(() -> Component.literal("Synthetic knife mark stress count=" + MARKS.size()), false);
                    return MARKS.size();
                })));
    }

    @Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class ShaderRegistration {
        @SubscribeEvent public static void register(RegisterShadersEvent event) throws IOException {
            PROFILES.clear();
            event.registerShader(new FxShaderInstance(event.getResourceProvider(),
                    new ResourceLocation("taczmeshloader", "knife_mark"), DefaultVertexFormat.POSITION_COLOR_TEX,
                    FxShaderInstance.Blend.ALPHA), value -> shader = value);
        }
    }

    private static final class MarkRenderType extends RenderType {
        private MarkRenderType() { super("tml_knife_marks", DefaultVertexFormat.POSITION_COLOR_TEX,
                VertexFormat.Mode.TRIANGLES, 65536, false, false, () -> {}, () -> {}); }
        private static final RenderType TYPE = create("tml_knife_marks", DefaultVertexFormat.POSITION_COLOR_TEX,
                VertexFormat.Mode.TRIANGLES, 65536, false, false, CompositeState.builder()
                        .setShaderState(new ShaderStateShard(() -> shader)).setCullState(NO_CULL)
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setDepthTestState(LEQUAL_DEPTH_TEST)
                        .setWriteMaskState(COLOR_WRITE).createCompositeState(false));
    }
}
