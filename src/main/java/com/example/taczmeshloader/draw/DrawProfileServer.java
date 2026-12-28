package com.example.taczmeshloader.draw;
import java.util.*;
import java.util.function.Supplier;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.TimelessAPI;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.nbt.CompoundTag;
public final class DrawProfileServer {
 private DrawProfileServer(){}
 private static final Map<ServerPlayer,Set<ServerPlayer>> tracking=new WeakHashMap<>();
 public static void startTracking(ServerPlayer watcher,ServerPlayer target){tracking.computeIfAbsent(target,k->Collections.newSetFromMap(new WeakHashMap<>())).add(watcher);}
 public static void stopTracking(ServerPlayer watcher,ServerPlayer target){Set<ServerPlayer> s=tracking.get(target);if(s!=null)s.remove(watcher);}
 public static Set<ServerPlayer> trackers(ServerPlayer target){return tracking.getOrDefault(target,Set.of());}
 public static void clearTracking(){tracking.clear();}
 private static final Map<ServerPlayer,Session> sessions=new WeakHashMap<>();
 private static final class Session {final DrawRequestGate gate=new DrawRequestGate();ItemStack prepared;ItemStack active;DrawProfile.Variant variant;boolean entered;boolean busy;}
 public static String gunId(ItemStack stack){return stack.getItem() instanceof IGun g?g.getGunId(stack).toString():"";}
 public static boolean opted(ItemStack s){return !s.isEmpty()&&DrawProfileRegistry.get(gunId(s))!=null;}
 public static void clearSelections(){for(Session s:sessions.values()){s.prepared=null;s.active=null;s.variant=null;}}
 public static void logout(ServerPlayer p){sessions.remove(p);tracking.remove(p);tracking.values().forEach(s->s.remove(p));}
 public static void request(ServerPlayer p,long nonce,int slot,String expectedStackId){
  if(!DrawProfileNetwork.hasBridge(p))return;
  DrawIdentitySync.synchronize(p.server);
  Session s=sessions.computeIfAbsent(p,k->new Session());
  if(s.busy){DrawProfileNetwork.reply(p,reject(p,nonce,slot));return;}
  int classify=s.gate.classify(nonce,slot);
  if(classify==0){DrawProfileNetwork.reply(p,s.gate.cached());return;}
  DrawProfileNetwork.Selected result=reject(p,nonce,slot);
  if(classify>0&&p.isAlive()&&slot>=0&&slot<9&&p.getInventory().selected==slot){
   ItemStack stack=p.getInventory().getItem(slot);DrawProfile profile=DrawProfileRegistry.get(gunId(stack));
   if(profile!=null&&DrawIdentityIndex.matches(stack,expectedStackId)&&stack.getCount()==1&&stack.getMaxStackSize()==1&&TimelessAPI.getCommonGunIndex(((IGun)stack.getItem()).getGunId(stack)).isPresent()){
    DrawProfile.Variant v=DrawStackState.armed(stack)?profile.first():profile.normal();
    IGunOperator operator=IGunOperator.fromLivingEntity(p);com.tacz.guns.entity.shooter.ShooterDataHolder holder=operator.getDataHolder();
    Supplier<ItemStack> fixed=()->stack; // callbacks cannot turn this request's source into another slot's stack.
    s.prepared=stack;s.entered=false;s.busy=true;boolean committed=false;
    try{operator.draw(fixed);
     Supplier<ItemStack> source=holder.currentGunItem;
     if(s.entered&&p.isAlive()&&DrawCommitGuard.matches(stack,slot,expectedStackId,profile.gunId(),p.getInventory().selected,p.getMainHandItem(),source==null?ItemStack.EMPTY:source.get(),gunId(p.getMainHandItem()))){
      String id=DrawStackState.consume(stack);holder.currentGunItem=()->p.getInventory().getItem(slot);s.active=stack;s.variant=v;committed=true;
      result=new DrawProfileNetwork.Selected(nonce,slot,p.getId(),id,profile.gunId(),v.animation(),v.durationSeconds(),v.soundMode(),true);
      p.getInventory().setChanged();p.inventoryMenu.broadcastChanges();
     }
    }catch(RuntimeException ex){org.slf4j.LoggerFactory.getLogger(DrawProfileServer.class).warn("Draw transaction failed: {}",ex.getClass().getSimpleName());}
    finally{if(!committed){s.active=null;s.variant=null;if(holder.currentGunItem==fixed)holder.currentGunItem=null;}s.prepared=null;s.entered=false;s.busy=false;}
   }
  }
  if(classify>0)s.gate.commit(nonce,slot,result);DrawProfileNetwork.selected(p,result);
 }
 private static DrawProfileNetwork.Selected reject(ServerPlayer p,long n,int slot){return new DrawProfileNetwork.Selected(n,slot,p.getId(),"","","",0,"",false);}
 /** HEAD gate blocks legacy empty packets bypassing opt-in transaction. */
 public static boolean enter(LivingEntity entity,Supplier<ItemStack> supplier){
  if(!(entity instanceof ServerPlayer p))return true;ItemStack stack=supplier.get();Session s=sessions.get(p);
  if(s!=null&&s.busy&&s.entered)return false; // no nested draw from synchronous callbacks.
  if(!opted(stack)){if(s!=null){s.active=null;s.variant=null;}return true;}
  if(!DrawProfileNetwork.hasBridge(p)){p.displayClientMessage(net.minecraft.network.chat.Component.literal("此枪首次掏枪需要支持 Draw Profile 的 TML 客户端。"),true);return false;}
  if(s==null||s.prepared!=stack||p.getMainHandItem()!=stack)return false;s.entered=true;return true;
 }
 public static double duration(LivingEntity entity,ItemStack stack){if(!(entity instanceof ServerPlayer p))return Double.NaN;Session s=sessions.get(p);return s!=null&&s.active==stack&&s.variant!=null?s.variant.durationSeconds():Double.NaN;}
 public static long cooldown(double seconds,long now,long timestamp){return Math.max(0,(long)(seconds*1000)-(now-timestamp)-5);}
 /** Called exclusively at actual ItemEntity.playerTouch Inventory.add invocation. */
 public static boolean pickup(Inventory inventory,ItemStack stack){
  if(!opted(stack)||stack.getCount()!=1||stack.getMaxStackSize()!=1)return inventory.add(stack);
  return DrawStackState.transferGround(inventory,stack);
 }
}



