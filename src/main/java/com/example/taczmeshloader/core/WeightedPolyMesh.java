package com.example.taczmeshloader.core;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.google.gson.*;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix4f;

/** Only meshes with explicit skin JSON use this live-palette dynamic batch. */
public final class WeightedPolyMesh extends PolyMesh {
    private final WeightedSkin skin;
    private final int[] positionIndex;
    private final float[] result = new float[6];
    private BufferBuilder builder;
    private VertexBuffer dynamic;
    private float starR = 1f, starG = 1f, starB = 1f, starA = 1f;
    private int starLight = 15728880;
    public WeightedPolyMesh(JsonObject mesh,float tw,float th,float[] pivot,IPolyMeshBone root,String owner){
        super(mesh,tw,th,pivot);
        skin=new WeightedSkin(mesh.getAsJsonObject("skin"),mesh.getAsJsonArray("positions").size(),root,owner);
        positionIndex=new int[getVertexCount()];
        int at=0;
        for(JsonElement element:mesh.getAsJsonArray("polys")){
            JsonArray face=element.getAsJsonArray();if(face.size()<3)continue;
            int n=hasSmoothNormals()?3:face.size()==3?4:face.size();
            for(int i=0;i<n;i++)positionIndex[at++]=face.get(Math.min(i,face.size()-1)).getAsJsonArray().get(0).getAsInt();
        }

    }
    private boolean poseValid;
    private boolean update(){
        try { if(capturedPose==null)skin.updatePalette();else skin.restorePalette(capturedPose); } catch (IllegalStateException invalidPose) { poseValid=false; return false; }
        poseValid=true;
        for(int i=0;i<getVertexCount();i++){
            skin.skin(positionIndex[i],result,0);
            bakedX[i]=result[0];bakedY[i]=result[1];bakedZ[i]=result[2];bakedNX[i]=result[3];bakedNY[i]=result[4];bakedNZ[i]=result[5];
        }
        return true;
    }
    @Override public void ensureUploaded(int light) { /* Upload with the actual live pose at submission. */ }
    @Override public boolean isVboReady(int light){return true;}
    @Override public void drawVBO(Matrix4f pose,int light){drawVBO(pose,light,1f,1f,1f,1f);}
    @Override public void drawVBO(Matrix4f pose,int light,float r,float g,float b,float a){
        if(!update())return;if(dynamic==null)dynamic=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        if(builder==null)builder=new BufferBuilder(Math.max(256,getVertexCount()*DefaultVertexFormat.NEW_ENTITY.getVertexSize()));
        builder.begin(getDrawMode(),DefaultVertexFormat.NEW_ENTITY);
        fillDynamicBuffer(builder,light,r,g,b,a);
        dynamic.bind();dynamic.upload(builder.end());dynamic.drawWithShader(pose,RenderSystem.getProjectionMatrix(),RenderSystem.getShader());VertexBuffer.unbind();
    }
    /** Same attributes used by both real dynamic VBO uploads; package access for capture tests. */
    void fillDynamicBuffer(VertexConsumer output,int light,float r,float g,float b,float a){
        for(int i=0;i<getVertexCount();i++)output.vertex(bakedX[i],bakedY[i],bakedZ[i]).color(r,g,b,a)
            .uv(bakedU[i],bakedV[i]).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(bakedNX[i],bakedNY[i],bakedNZ[i]).endVertex();
    }
    @Override public void compileConsumer(PoseStack.Pose pose,VertexConsumer consumer,int light,int overlay,float r,float g,float b,float a,float u,float v){
        if(!update())return;emit(pose,consumer,light,overlay,r,g,b,a,u,v,false);
    }
    @Override public void compileTrianglesConsumer(PoseStack.Pose pose,VertexConsumer consumer,int light,int overlay,float r,float g,float b,float a){
        if(!hasSmoothNormals())throw new IllegalStateException("Triangle consumer requires smooth_normals");
        if(!update())return;emit(pose,consumer,light,overlay,r,g,b,a,0,0,true);
    }
    private void emit(PoseStack.Pose pose,VertexConsumer consumer,int light,int overlay,float r,float g,float b,float a,float u,float v,boolean triangles){
        boolean expand=hasSmoothNormals()&&!triangles;int n=expand?getVertexCount()/3*4:getVertexCount();
        for(int output=0;output<n;output++){int i=expand?output/4*3+Math.min(output%4,2):output;
            consumer.vertex(pose.pose(),bakedX[i],bakedY[i],bakedZ[i]).color(r,g,b,a).uv(bakedU[i]+u,bakedV[i]+v).overlayCoords(overlay).uv2(light)
                .normal(pose.normal(),bakedNX[i],bakedNY[i],bakedNZ[i]).endVertex();
        }
    }
    @Override public void ensureStarflowUploaded(float r,float g,float b,float a,int light){
        starR=r;starG=g;starB=b;starA=a;starLight=light;
    }
    @Override public void drawStarflowVbo(Matrix4f pose){drawVBO(pose,starLight,starR,starG,starB,starA);}
    @Override public void drawStarflowVbo(Matrix4f pose,float r,float g,float b,float a,int light){drawVBO(pose,light,r,g,b,a);}
    @Override public void invalidateStarflowVbo(){super.invalidateStarflowVbo();}
    @Override public void invalidateVboCache(){if(dynamic!=null){closeVboSafely(dynamic);dynamic=null;}builder=null;super.invalidateVboCache();}
    @Override public void close(){if(dynamic!=null){closeVboSafely(dynamic);dynamic=null;}builder=null;super.close();}
    @Override public int getUploadedVboCount(){return dynamic!=null?1:0;}

    private WeightedSkin.PoseSnapshot capturedPose;
    public WeightedSkin.PoseSnapshot captureSurfacePose(WeightedSkin.PoseSnapshot reuse) {
        try{return skin.capturePalette(reuse);}catch(IllegalStateException invalidPose){return null;}
    }
    public void drawCapturedVBO(Matrix4f pose,int light,WeightedSkin.PoseSnapshot snapshot) {
        if(snapshot==null)return;
        capturedPose=snapshot;
        try{drawVBO(pose,light);}finally{capturedPose=null;}
    }
}
