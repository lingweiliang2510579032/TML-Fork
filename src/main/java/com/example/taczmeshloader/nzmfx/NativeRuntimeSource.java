package com.example.taczmeshloader.nzmfx;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import java.util.Map;

/** A runtime resource belongs to the currently equipped gun's explicit script metadata. */
public final class NativeRuntimeSource {
    private NativeRuntimeSource() {}
    public static ResourceLocation current(Player owner) {
        Player player=owner!=null?owner:Minecraft.getInstance().player;
        if(player==null)return null;
        var stack=player.getMainHandItem();
        if(stack.isEmpty() || !(stack.getItem() instanceof IGun gun))return null;
        var source=TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).map(index->index.getGunData()).orElse(null);
        if(source==null)return null;
        String location=resourceName(source.getScriptParam());
        return location==null?null:ResourceLocation.tryParse(location);
    }
    public static String resourceName(Map<String,Object> parameters) {
        if(parameters==null)return null;
        Object value=parameters.get("tml_native_runtime");
        return value instanceof String text && !text.isBlank()?text:null;
    }
}
