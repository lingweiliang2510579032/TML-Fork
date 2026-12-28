package com.example.taczmeshloader.network;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** TML network channel for skins, charms, killfx, bow, melee mode/skill, and dual-wield sync. */
public final class GunSkinNetwork {

    private GunSkinNetwork() {}

    private static final String VERSION = "7";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(TacZMeshLoaderMod.MOD_ID, "main"),
            () -> VERSION, VERSION::equals, VERSION::equals);

    public static void register() {
        int id = 0;
        CHANNEL.registerMessage(id++, SetGunSkinMessage.class,
                SetGunSkinMessage::encode, SetGunSkinMessage::decode, SetGunSkinMessage::handle);
        CHANNEL.registerMessage(id++, SecondaryFireMessage.class,
                SecondaryFireMessage::encode, SecondaryFireMessage::decode, SecondaryFireMessage::handle);
        CHANNEL.registerMessage(id++,
                com.example.taczmeshloader.charm.ManageGunCharmC2SPacket.class,
                com.example.taczmeshloader.charm.ManageGunCharmC2SPacket::encode,
                com.example.taczmeshloader.charm.ManageGunCharmC2SPacket::decode,
                com.example.taczmeshloader.charm.ManageGunCharmC2SPacket::handle);
        CHANNEL.registerMessage(id++,
                com.example.taczmeshloader.charm.UpdateGunCharmTransformC2SPacket.class,
                com.example.taczmeshloader.charm.UpdateGunCharmTransformC2SPacket::encode,
                com.example.taczmeshloader.charm.UpdateGunCharmTransformC2SPacket::decode,
                com.example.taczmeshloader.charm.UpdateGunCharmTransformC2SPacket::handle);
        CHANNEL.registerMessage(id++,
                com.example.taczmeshloader.killfx.ManageWeaponKillFxC2SPacket.class,
                com.example.taczmeshloader.killfx.ManageWeaponKillFxC2SPacket::encode,
                com.example.taczmeshloader.killfx.ManageWeaponKillFxC2SPacket::decode,
                com.example.taczmeshloader.killfx.ManageWeaponKillFxC2SPacket::handle);
        com.example.taczmeshloader.killfx.KillFxModule.registerPackets(CHANNEL, id++);
        CHANNEL.registerMessage(id++,
                com.example.taczmeshloader.killicon.ManageWeaponKillIconC2SPacket.class,
                com.example.taczmeshloader.killicon.ManageWeaponKillIconC2SPacket::encode,
                com.example.taczmeshloader.killicon.ManageWeaponKillIconC2SPacket::decode,
                com.example.taczmeshloader.killicon.ManageWeaponKillIconC2SPacket::handle);
        com.example.taczmeshloader.killicon.KillIconModule.registerPackets(CHANNEL, id++);
        com.example.taczmeshloader.bow.ChargeWeaponNetwork.register(CHANNEL, id);
        id += 2;
        com.example.taczmeshloader.lrtactical.MeleeModeSwitchNetwork.register(CHANNEL, id);
        id += 2;
        com.example.taczmeshloader.lrtactical.MeleeSkillNetwork.register(CHANNEL, id);
        id += 2;
        com.example.taczmeshloader.gunext.GunExtNetwork.register(CHANNEL, id);
        id += 4;
        com.example.taczmeshloader.lrtactical.MeleeSkillNetwork.registerRush(CHANNEL, id);
        id += 2;
        com.example.taczmeshloader.scorpion.ScorpionNetwork.register();
    }
}
