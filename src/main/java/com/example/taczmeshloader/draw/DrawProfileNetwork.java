package com.example.taczmeshloader.draw;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.network.Connection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
public final class DrawProfileNetwork {
 private DrawProfileNetwork(){}
 public record ConfigSync(Set<String> gunIds){public ConfigSync{gunIds=Set.copyOf(gunIds);}}
 public record Selected(long nonce,int slot,int entityId,String stackId,String gunId,String animation,double durationSeconds,String soundMode,boolean accepted){}
 private record Request(long nonce,int slot,String expectedStackId){}
 public static Supplier<Connection> serverConnection=()->null;
 public static boolean accepts(String v){return "1".equals(v)||NetworkRegistry.ABSENT.version().equals(v)||NetworkRegistry.ACCEPTVANILLA.equals(v);}
 public static boolean available(Connection c){return c!=null&&CHANNEL.isRemotePresent(c);}
 public static boolean hasBridge(ServerPlayer p){return available(p.connection.connection);}
 public static Consumer<ConfigSync> configReceiver=x->{};
 public static Consumer<Selected> selectionReceiver=x->{};
 private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(new ResourceLocation("taczmeshloader","draw_profile"),()->"1",DrawProfileNetwork::accepts,DrawProfileNetwork::accepts);
 public static void register(){
  CHANNEL.messageBuilder(Request.class,0,NetworkDirection.PLAY_TO_SERVER).encoder((m,b)->{b.writeLong(m.nonce);b.writeVarInt(m.slot);b.writeUtf(m.expectedStackId);}).decoder(b->new Request(b.readLong(),b.readVarInt(),b.readUtf(64))).consumerMainThread((m,c)->{ServerPlayer p=c.get().getSender();if(p!=null)DrawProfileServer.request(p,m.nonce,m.slot,m.expectedStackId);c.get().setPacketHandled(true);}).add();
  CHANNEL.messageBuilder(ConfigSync.class,1,NetworkDirection.PLAY_TO_CLIENT).encoder((m,b)->{b.writeVarInt(m.gunIds.size());m.gunIds.forEach(b::writeUtf);}).decoder(b->{int n=b.readVarInt();if(n<0||n>4096)throw new IllegalArgumentException("draw registry too large");Set<String>s=new HashSet<>();for(int i=0;i<n;i++)s.add(b.readUtf(256));return new ConfigSync(s);}).consumerMainThread((m,c)->{configReceiver.accept(m);c.get().setPacketHandled(true);}).add();
  CHANNEL.messageBuilder(Selected.class,2,NetworkDirection.PLAY_TO_CLIENT).encoder(DrawProfileNetwork::encode).decoder(DrawProfileNetwork::decode).consumerMainThread((m,c)->{selectionReceiver.accept(m);c.get().setPacketHandled(true);}).add();
 }
 public static void request(long nonce,int selectedSlot,String expectedStackId){if(available(serverConnection.get()))CHANNEL.sendToServer(new Request(nonce,selectedSlot,expectedStackId));}
 public static void sync(ServerPlayer p){if(!hasBridge(p))return;CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new ConfigSync(DrawProfileRegistry.gunIds()));}
 public static void reply(ServerPlayer p,Selected s){if(!hasBridge(p))return;CHANNEL.send(PacketDistributor.PLAYER.with(()->p),s);}
 public static void selected(ServerPlayer p,Selected s){reply(p,s);if(s.accepted)for(ServerPlayer target:DrawProfileServer.trackers(p))if(hasBridge(target))CHANNEL.send(PacketDistributor.PLAYER.with(()->target),s);}
 private static void encode(Selected m,FriendlyByteBuf b){b.writeLong(m.nonce);b.writeVarInt(m.slot);b.writeVarInt(m.entityId);b.writeUtf(m.stackId);b.writeUtf(m.gunId);b.writeUtf(m.animation);b.writeDouble(m.durationSeconds);b.writeUtf(m.soundMode);b.writeBoolean(m.accepted);}
 private static Selected decode(FriendlyByteBuf b){return new Selected(b.readLong(),b.readVarInt(),b.readVarInt(),b.readUtf(64),b.readUtf(256),b.readUtf(128),b.readDouble(),b.readUtf(32),b.readBoolean());}
}

