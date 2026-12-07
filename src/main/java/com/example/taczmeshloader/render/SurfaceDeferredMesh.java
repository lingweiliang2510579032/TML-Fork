package com.example.taczmeshloader.render;
import com.example.taczmeshloader.core.PolyMeshModel;import com.mojang.blaze3d.vertex.*;import net.minecraft.client.renderer.ShaderInstance;import org.joml.*;
/** Captures the actual current static/weighted consumer pose; one shared staging buffer and one reusable GPU VBO per glass group. */
public final class SurfaceDeferredMesh implements AutoCloseable{
 private static final BufferBuilder builder=new BufferBuilder(65536);private VertexBuffer vbo;private boolean ready;private final Matrix4f identity=new Matrix4f();public final Vector3f centerView=new Vector3f();
 public boolean capture(PolyMeshModel model,PoseStack pose,GunSurfacePlan.Material m,int light){
  ready=false;builder.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.NEW_ENTITY);try{model.renderSurfaceSubsetConsumer(pose,m.bones,builder,light);}catch(RuntimeException ex){builder.discard();throw ex;}
  BufferBuilder.RenderedBuffer result=builder.endOrDiscardIfEmpty();if(result==null)return false;
  if(vbo==null)vbo=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);vbo.bind();try{vbo.upload(result);}finally{VertexBuffer.unbind();}
  if(m.objectCenter!=null)pose.last().pose().transformPosition(centerView.set(m.objectCenter[0],m.objectCenter[1],m.objectCenter[2]));ready=true;return true;
 }
 public boolean isReady(){return ready;}
 public void draw(Matrix4f projection,ShaderInstance shader){if(!ready)return;vbo.bind();try{vbo.drawWithShader(identity,projection,shader);}finally{VertexBuffer.unbind();}}
 public void close(){ready=false;if(vbo!=null){vbo.close();vbo=null;}}
}
