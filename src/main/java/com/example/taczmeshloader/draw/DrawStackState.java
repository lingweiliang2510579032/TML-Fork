package com.example.taczmeshloader.draw;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import java.util.UUID;
public final class DrawStackState {
 public static final String TAG="tml_draw_profile";
 private DrawStackState(){}
 public static boolean armed(ItemStack stack){CompoundTag t=stack.getTag();return t==null||!t.contains(TAG,10)||!t.getCompound(TAG).contains("armed",1)||t.getCompound(TAG).getBoolean("armed");}
 public static String id(ItemStack stack){CompoundTag t=stack.getTag();return t==null?"":t.getCompound(TAG).getString("id");}
 public static String assignFreshId(ItemStack stack){String id=UUID.randomUUID().toString();state(stack).putString("id",id);return id;}
 public static boolean validId(String id){try{return !id.isEmpty()&&UUID.fromString(id).toString().equals(id);}catch(IllegalArgumentException ex){return false;}}
 public static String consume(ItemStack stack){CompoundTag t=state(stack);if(t.getString("id").isEmpty())t.putString("id",UUID.randomUUID().toString());t.putBoolean("armed",false);return t.getString("id");}
 public static void rearm(ItemStack stack){CompoundTag t=state(stack);t.putBoolean("armed",true);t.putLong("ground_epoch",t.getLong("ground_epoch")+1);}
 /** Precondition: caller verified an opted-in count-one, unstackable gun. */
 public static boolean transferGround(net.minecraft.world.entity.player.Inventory inventory,ItemStack stack){
  CompoundTag old=stack.getTag()==null?null:stack.getTag().copy();rearm(stack);
  try{boolean ok=inventory.add(stack);if(!ok||!stack.isEmpty())stack.setTag(old);return ok;}catch(RuntimeException ex){stack.setTag(old);throw ex;}
 }
 private static CompoundTag state(ItemStack stack){CompoundTag t=stack.getOrCreateTag();if(!t.contains(TAG,10))t.put(TAG,new CompoundTag());return t.getCompound(TAG);}
}

