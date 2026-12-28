package com.example.taczmeshloader.draw;
import java.util.*;
import net.minecraft.world.item.ItemStack;
/** Server-thread physical-stack network identity only. Never stores armed/profile/cooldown.
 * Actual Minecraft 1.20.1 ItemStack inherits Object equality; weak keys do not retain containers/stacks.
 * Every newly observed physical object receives a fresh ID, including deserialized/equal-NBT copies.
 */
public final class DrawIdentityIndex {
 private final Map<ItemStack,String> issued=new WeakHashMap<>();
 public int synchronize(List<ItemStack> stacks){
  int changed=0;
  for(ItemStack stack:stacks){String id=DrawStackState.id(stack);String known=issued.get(stack);
   if(known==null||!known.equals(id)||!DrawStackState.validId(id)){id=DrawStackState.assignFreshId(stack);issued.put(stack,id);changed++;}
  }
  return changed;
 }
 public void clear(){issued.clear();}
 public static boolean matches(ItemStack stack,String expected){return DrawStackState.validId(expected)&&expected.equals(DrawStackState.id(stack));}
}
