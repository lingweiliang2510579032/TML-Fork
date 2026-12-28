package com.example.taczmeshloader.draw;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
@Mod.EventBusSubscriber(modid="taczmeshloader",bus=Mod.EventBusSubscriber.Bus.MOD)
public final class DrawProfileBootstrap {
 @SubscribeEvent public static void setup(FMLCommonSetupEvent e){DrawProfileNetwork.register();}
}
