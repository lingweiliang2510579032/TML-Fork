package com.example.taczmeshloader.render;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Render-thread-only source world directions. Source basis includes units; directions do not. */
public final class FxSourceCoordinates {
 private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new ByteBufferBuilder(65536));
 private static final Matrix3f BASIS=new Matrix3f(),VIEW_TO_SOURCE=new Matrix3f(),TEMP=new Matrix3f(),EVENT=new Matrix3f();
 private static final Matrix4f LAST_BASIS=new Matrix4f();
 private static final Vector3f X=new Vector3f(),Y=new Vector3f(),Z=new Vector3f();
 private static RenderType currentType;private static boolean ready;
 private static long submissions,particles;
 private FxSourceCoordinates(){}
 public static VertexConsumer buffer(Matrix4f sourceToMc,Matrix4f modelView,Matrix4f event,RenderType type){
  if(sourceToMc==null||!sourceToMc.isFinite())return null;
  if(currentType==type&&LAST_BASIS.equals(sourceToMc)){particles++;return BUFFER.getBuffer(type);}
  finish();
  BASIS.set(sourceToMc);BASIS.getColumn(0,X);BASIS.getColumn(1,Y);BASIS.getColumn(2,Z);
  float sx=X.length(),sy=Y.length(),sz=Z.length();
  if(!Float.isFinite(sx)||sx<1e-8f||Math.abs(sx-sy)>sx*1e-4f||Math.abs(sx-sz)>sx*1e-4f)return null;
  X.normalize();Y.normalize();Z.normalize();
  if(Math.abs(X.dot(Y))>1e-4f||Math.abs(X.dot(Z))>1e-4f||Math.abs(Y.dot(Z))>1e-4f)return null;
  BASIS.setColumn(0,X).setColumn(1,Y).setColumn(2,Z).invert();
  TEMP.set(modelView).mul(EVENT.set(event)).invert();
  VIEW_TO_SOURCE.set(BASIS).mul(TEMP);
  if(!VIEW_TO_SOURCE.isFinite())return null;
  LAST_BASIS.set(sourceToMc);currentType=type;ready=true;particles++;
  return BUFFER.getBuffer(type);
 }
 public static void uniforms(ShaderInstance shader){
  shader.safeGetUniform("FxSourceBasisReady").set(ready?1:0);
  shader.safeGetUniform("FxSourceLocalBasisReady").set(0);
  shader.safeGetUniform("FxSourceObjectReady").set(0);
  if(ready)shader.safeGetUniform("FxSourceViewToWorld").set(VIEW_TO_SOURCE);
 }
 public static void finish(){
  if(currentType==null){ready=false;return;}
  try{BUFFER.endBatch(currentType);submissions++;}finally{currentType=null;ready=false;}
 }
 public static long submissions(){return submissions;}
 public static long particles(){return particles;}
}
