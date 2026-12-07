package com.example.taczmeshloader.draw;
import net.minecraft.world.item.ItemStack;
public final class DrawCommitGuard {
 private DrawCommitGuard(){}
 public static boolean matches(ItemStack requested,int slot,String id,String gun,int actualSlot,ItemStack mainHand,ItemStack source,String actualGun){
  return requested==mainHand&&requested==source&&actualSlot==slot&&requested.getCount()==1&&DrawIdentityIndex.matches(requested,id)&&gun.equals(actualGun);
 }
}
