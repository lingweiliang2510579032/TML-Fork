package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.gunext.client.GunExtWorldVfxRenderer;
import com.example.taczmeshloader.render.KnifeMarks;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.glfw.GLFW;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side state tracker for data-driven LRTactical melee special skills:
 * zero-NBT energy sync, smooth HUD display, booming animation trigger routing, and shatter burst VFX.
 */
@OnlyIn(Dist.CLIENT)
public final class LrMeleeSkillClient {

    private static final Map<ResourceLocation, Float> ENERGY_BY_ID = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Long> RUSH_COOLDOWN_END_MS = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Long> RUSH_COOLDOWN_TOTAL_MS = new ConcurrentHashMap<>();
    private static long rushActiveEndMs = 0L;
    private static long rushExitBoostEndMs = 0L;
    private static ResourceLocation rushExitBoostWeaponId = null;
    private static long lastRushSendMs = 0L;
    private static float smoothedEnergy = 0f;
    private static float prevSmoothedEnergy = 0f;
    private static ResourceLocation trackedWeaponId = null;
    private static long readyPulseStartMs = 0L;
    private static ResourceLocation suppressNormalHeavyWeapon = null;
    private static long suppressNormalHeavyUntilMs = 0L;

    private LrMeleeSkillClient() {}

    public static void onEnergySync(MeleeSkillNetwork.EnergySyncS2CPacket pkt) {
        if (pkt == null || pkt.weaponId == null) return;
        ENERGY_BY_ID.put(pkt.weaponId, pkt.energy);
        if (pkt.justReady) {
            readyPulseStartMs = System.currentTimeMillis();
        }
    }

    public static void onRushSync(MeleeSkillNetwork.RushSyncS2CPacket pkt) {
        if (pkt == null || pkt.weaponId == null) return;
        long now = System.currentTimeMillis();
        if (pkt.cooldownTicks > 0) {
            long cdMs = pkt.cooldownTicks * 50L;
            RUSH_COOLDOWN_END_MS.put(pkt.weaponId, now + cdMs);
            if (pkt.triggered || !RUSH_COOLDOWN_TOTAL_MS.containsKey(pkt.weaponId)) {
                MeleeSkillRegistry.RushSpec spec = MeleeSkillRegistry.getRush(pkt.weaponId);
                long totalMs = spec != null ? Math.max(cdMs, spec.cooldownTicks * 50L) : cdMs;
                RUSH_COOLDOWN_TOTAL_MS.put(pkt.weaponId, totalMs);
            }
        } else {
            RUSH_COOLDOWN_END_MS.remove(pkt.weaponId);
        }
        if (pkt.triggered && pkt.activeTicks > 0) {
            rushActiveEndMs = now + pkt.activeTicks * 50L;
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
            triggerClientRushAnimation(pkt.weaponId);
        } else if (!pkt.triggered && pkt.activeTicks > 0) {
            // Clean non-wall rush exit: arm a brief client-side long-jump momentum window.
            rushExitBoostEndMs = now + pkt.activeTicks * 50L;
            rushExitBoostWeaponId = pkt.weaponId;
        } else if (pkt.activeTicks == 0) {
            rushActiveEndMs = 0L;
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
        }
    }

    private static void triggerClientRushAnimation(ResourceLocation weaponId) {
        MeleeSkillRegistry.RushSpec spec = MeleeSkillRegistry.getRush(weaponId);
        if (spec == null || spec.animationInput.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty() || !(held.getItem() instanceof IMeleeWeapon melee)
                || !weaponId.equals(melee.getId(held))) {
            return;
        }
        try {
            var renderer = IClientItemExtensions.of(held).getCustomRenderer();
            if (renderer instanceof com.tacz.guns.client.renderer.item.AnimateGeoItemRenderer<?, ?> animRenderer) {
                animRenderer.triggerAnimation(held, spec.animationInput);
            }
        } catch (Throwable ignored) {
        }
    }

    public static long getRushCooldownRemainingMs(ResourceLocation weaponId) {
        if (weaponId == null) return 0L;
        Long end = RUSH_COOLDOWN_END_MS.get(weaponId);
        if (end == null) return 0L;
        long rem = end - System.currentTimeMillis();
        return Math.max(0L, rem);
    }

    public static float getRushCooldownFraction(ResourceLocation weaponId, MeleeSkillRegistry.RushSpec spec) {
        long rem = getRushCooldownRemainingMs(weaponId);
        if (rem <= 0L) return 0f;
        long total = RUSH_COOLDOWN_TOTAL_MS.getOrDefault(weaponId, spec != null ? spec.cooldownTicks * 50L : 5000L);
        return Math.max(0f, Math.min(1f, (float) rem / (float) Math.max(1L, total)));
    }

    public static boolean isRushActive() {
        return System.currentTimeMillis() < rushActiveEndMs;
    }

    @SubscribeEvent
    public static void onLivingJump(LivingEvent.LivingJumpEvent event) {
        if (rushExitBoostEndMs <= 0L) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || event.getEntity() != player) return;
        long now = System.currentTimeMillis();
        ResourceLocation boostWeapon = rushExitBoostWeaponId;
        if (now > rushExitBoostEndMs || boostWeapon == null) {
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
            return;
        }
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty() || !(held.getItem() instanceof IMeleeWeapon melee)
                || !boostWeapon.equals(melee.getId(held))) {
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
            return;
        }
        MeleeSkillRegistry.RushSpec spec = MeleeSkillRegistry.getRush(boostWeapon);
        if (spec == null) {
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
            return;
        }
        rushExitBoostEndMs = 0L;
        rushExitBoostWeaponId = null;
        double boostSpeed = Math.max(0.55, Math.min(0.95, spec.speed * 0.65));
        Vec3 vel = player.getDeltaMovement();
        double horiz = Math.hypot(vel.x, vel.z);
        double dirX;
        double dirZ;
        if (horiz > 0.05) {
            dirX = vel.x / horiz;
            dirZ = vel.z / horiz;
        } else {
            double[] look = LrMeleeSkillServer.RushSessionState.computeHorizontalDirection(player.getYRot());
            dirX = look[0];
            dirZ = look[1];
        }
        double targetSpeed = Math.max(horiz, boostSpeed);
        player.setDeltaMovement(dirX * targetSpeed, Math.max(vel.y, 0.44), dirZ * targetSpeed);
    }

    @SubscribeEvent
    public static void onMouseInput(InputEvent.MouseButton.Post event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        if (!LrMeleeRushKey.matchesMouseButton(event.getButton())) return;
        tryRequestRush();
    }

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        if (!LrMeleeRushKey.matchesKeyboardKey(event.getKey(), event.getScanCode())) return;
        tryRequestRush();
    }

    private static void tryRequestRush() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.isPaused() || mc.level == null) return;
        LocalPlayer player = mc.player;
        if (player == null || !player.isAlive() || player.isSpectator() || player.isPassenger()) return;
        ItemStack held = player.getMainHandItem();
        if (held.isEmpty() || !(held.getItem() instanceof IMeleeWeapon melee)) return;
        ResourceLocation weaponId = melee.getId(held);
        if (MeleeSkillRegistry.getRush(weaponId) == null) return;
        long now = System.currentTimeMillis();
        if (now - lastRushSendMs < 100L) return;
        if (isRushActive() || getRushCooldownRemainingMs(weaponId) > 0L) return;
        lastRushSendMs = now;
        MeleeSkillNetwork.sendRushTrigger();
    }

    public static void onSkillBurst(MeleeSkillNetwork.SkillBurstS2CPacket pkt) {
        if (pkt == null) return;
        if ("whirlwind_proj".equalsIgnoreCase(pkt.impactStyle)) {
            GunExtWorldVfxRenderer.addWhirlwind(
                    pkt.x, pkt.y, pkt.z,
                    pkt.surfX, pkt.surfY, pkt.surfZ,
                    pkt.radius,
                    pkt.r1, pkt.g1, pkt.b1,
                    pkt.r2, pkt.g2, pkt.b2,
                    pkt.durationTicks
            );
            return;
        }
        if ("radial_ring".equalsIgnoreCase(pkt.impactStyle) && pkt.surfaceFace < 0) {
            GunExtWorldVfxRenderer.addExplosionBurst(
                    pkt.x, pkt.y, pkt.z,
                    pkt.radius,
                    pkt.r1, pkt.g1, pkt.b1
            );
            return;
        }
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(pkt.weaponId);
        MeleeSkillRegistry.WhirlwindSpec wSpec = spec == null ? MeleeSkillRegistry.getWhirlwind(pkt.weaponId) : null;
        ResourceLocation burstTex = spec != null ? spec.vfx.burstTexture
                : (wSpec != null ? wSpec.burstTexture : null);
        ResourceLocation lightTex = spec != null ? spec.vfx.lightningTexture
                : (wSpec != null ? wSpec.lightningTexture : null);

        MeleeSkillVfxRenderer.spawnBurst(
                pkt.x, pkt.y, pkt.z,
                pkt.surfX, pkt.surfY, pkt.surfZ, pkt.surfaceFace,
                pkt.yawRad,
                pkt.radius, pkt.crackRadius, pkt.slashLength, pkt.slashWidth, pkt.impactStyle,
                pkt.r1, pkt.g1, pkt.b1,
                pkt.r2, pkt.g2, pkt.b2,
                pkt.durationTicks, pkt.fissureTicks, pkt.forwardWave,
                burstTex, lightTex
        );

        if (pkt.surfaceFace >= 0 && (pkt.crackRadius > 0.2f || pkt.slashLength > 0.2f)) {
            KnifeMarks.emitSurfaceImpact(pkt.surfX, pkt.surfY, pkt.surfZ, pkt.surfaceFace, pkt.yawRad,
                    pkt.crackRadius, pkt.crackCount,
                    pkt.slashLength, pkt.slashWidth, pkt.impactStyle);
        }

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player != null && mc.level != null && player.getId() != pkt.entityId
                && spec != null && spec.sound != null
                && !"whirlwind_proj".equalsIgnoreCase(pkt.impactStyle)) {
            mc.level.playLocalSound(pkt.x, pkt.y, pkt.z,
                    SoundEvent.createVariableRangeEvent(spec.sound), SoundSource.PLAYERS,
                    1.25f, 1.0f, false);
        }
    }

    public static String resolveAndConsumeBoomingAnim(String originalAnim) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return originalAnim;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return originalAnim;
        ResourceLocation id = melee.getId(stack);
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(id);
        if (spec == null) return originalAnim;

        float current = readAuthoritativeEnergy(stack, id, spec);
        if (current >= spec.maxEnergy - 0.01f) {
            ENERGY_BY_ID.put(id, 0f);
            smoothedEnergy = 0f;
            prevSmoothedEnergy = 0f;
            suppressNormalHeavyWeapon = id;
            suppressNormalHeavyUntilMs = System.currentTimeMillis() + Math.max(400L, (spec.triggerDelayTicks + 8L) * 50L);
            return "attack_booming";
        }
        return originalAnim;
    }

    public static boolean shouldSuppressNormalHeavyMark(ResourceLocation weaponId) {
        return weaponId != null
                && weaponId.equals(suppressNormalHeavyWeapon)
                && System.currentTimeMillis() <= suppressNormalHeavyUntilMs;
    }

    public static float readAuthoritativeEnergy(ItemStack stack, ResourceLocation id, MeleeSkillRegistry.SkillSpec spec) {
        if (id != null && ENERGY_BY_ID.containsKey(id)) {
            return Math.max(0f, Math.min(spec.maxEnergy, ENERGY_BY_ID.get(id)));
        }
        return 0f;
    }

    public static float getInterpolatedEnergy(ItemStack stack, ResourceLocation id,
                                              MeleeSkillRegistry.SkillSpec spec, float partialTick) {
        if (!id.equals(trackedWeaponId)) {
            float init = readAuthoritativeEnergy(stack, id, spec);
            trackedWeaponId = id;
            smoothedEnergy = init;
            prevSmoothedEnergy = init;
            return init;
        }
        return prevSmoothedEnergy + (smoothedEnergy - prevSmoothedEnergy) * Math.max(0f, Math.min(1f, partialTick));
    }

    public static long getReadyPulseStartMs() {
        return readyPulseStartMs;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            ENERGY_BY_ID.clear();
            RUSH_COOLDOWN_END_MS.clear();
            RUSH_COOLDOWN_TOTAL_MS.clear();
            rushActiveEndMs = 0L;
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
            lastRushSendMs = 0L;
            trackedWeaponId = null;
            smoothedEnergy = 0f;
            prevSmoothedEnergy = 0f;
            suppressNormalHeavyWeapon = null;
            suppressNormalHeavyUntilMs = 0L;
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) {
            trackedWeaponId = null;
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
            return;
        }
        ResourceLocation id = melee.getId(stack);
        if (rushExitBoostWeaponId != null && (!id.equals(rushExitBoostWeaponId) || System.currentTimeMillis() > rushExitBoostEndMs)) {
            rushExitBoostEndMs = 0L;
            rushExitBoostWeaponId = null;
        }
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(id);
        if (spec == null) {
            trackedWeaponId = null;
            return;
        }
        float target = readAuthoritativeEnergy(stack, id, spec);
        if (!id.equals(trackedWeaponId)) {
            trackedWeaponId = id;
            smoothedEnergy = target;
            prevSmoothedEnergy = target;
        } else {
            prevSmoothedEnergy = smoothedEnergy;
            if (target < smoothedEnergy - spec.maxEnergy * 0.5f) {
                smoothedEnergy = target;
            } else {
                smoothedEnergy += (target - smoothedEnergy) * 0.45f;
                if (Math.abs(target - smoothedEnergy) < 0.05f) smoothedEnergy = target;
            }
        }
    }
}
