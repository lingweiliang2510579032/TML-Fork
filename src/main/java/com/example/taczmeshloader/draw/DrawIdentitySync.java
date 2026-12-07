package com.example.taczmeshloader.draw;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
/** Bounded by currently online inventory size; no world/container/global armed table. */
public final class DrawIdentitySync {
 private static final DrawIdentityIndex INDEX=new DrawIdentityIndex();
 private static final List<ItemStack> STACKS=new ArrayList<>();
 private static final Map<ServerPlayer,Integer> changes=new WeakHashMap<>();
 private static final Map<ServerPlayer,ItemStack> held=new WeakHashMap<>();
 private static int revision=-1;
 private DrawIdentitySync(){}
 public static void tick(MinecraftServer server){
  if(DrawProfileRegistry.gunIds().isEmpty())return;
  boolean dirty=revision!=DrawProfileRegistry.revision();
  for(ServerPlayer p:server.getPlayerList().getPlayers())dirty|=!Objects.equals(changes.get(p),p.getInventory().getTimesChanged())||held.get(p)!=p.getMainHandItem();
  // Low-frequency safety catches third-party direct NBT/setItem mutations that omit setChanged.
  if(dirty||server.getTickCount()%20==0)synchronize(server);
 }
 public static void synchronize(MinecraftServer server){
  if(DrawProfileRegistry.gunIds().isEmpty())return;STACKS.clear();
  for(ServerPlayer p:server.getPlayerList().getPlayers())for(int i=0;i<p.getInventory().getContainerSize();i++){ItemStack stack=p.getInventory().getItem(i);if(DrawProfileServer.opted(stack))STACKS.add(stack);}
  int updated=INDEX.synchronize(STACKS);STACKS.clear();
  for(ServerPlayer p:server.getPlayerList().getPlayers()){
   if(updated>0){p.getInventory().setChanged();p.inventoryMenu.broadcastChanges();}
   changes.put(p,p.getInventory().getTimesChanged());held.put(p,p.getMainHandItem());
  }
  revision=DrawProfileRegistry.revision();
 }
 public static void clear(){INDEX.clear();STACKS.clear();changes.clear();held.clear();revision=-1;}
}
