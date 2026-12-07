package com.example.taczmeshloader.core;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.google.gson.*;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.joml.Matrix3f;
import org.joml.Vector3f;
import java.util.*;

/** Explicit carrier-local bind coordinates; raw weights are never renormalized. */
public final class WeightedSkin {
    private final IPolyMeshBone[] ownerPath, carrierPath;
    private final IPolyMeshBone[][] jointPaths;
    private final Matrix4f[] inverseBind, palette;
    private final Matrix3f[] normalPalette;
    private final float[] rest, bindNormals, weight, origin = new float[3];
    private final int[] joints, count;
    private final PoseStack scratch = new PoseStack();
    private final Matrix4f ownerInverse = new Matrix4f(), correction = new Matrix4f();
    private final Vector3f position = new Vector3f(), direction = new Vector3f();

    public WeightedSkin(JsonObject json, int positionCount, IPolyMeshBone root, String owner) {
        if (!"carrier_local_blocks".equals(json.get("space").getAsString())) throw new IllegalArgumentException("Unsupported skin space");
        var paths = new HashMap<String,IPolyMeshBone[]>();
        collect(root,new ArrayList<>(),paths);
        ownerPath = path(paths,owner); carrierPath = path(paths,json.get("carrier").getAsString());
        if (carrierPath.length > ownerPath.length) throw new IllegalArgumentException("Skin carrier must be owner ancestor");
        for(int i=0;i<carrierPath.length;i++)if(carrierPath[i]!=ownerPath[i])throw new IllegalArgumentException("Skin carrier is not owner ancestor");
        JsonArray js = json.getAsJsonArray("joints");
        if(js==null||js.isEmpty()||js.size()>128)throw new IllegalArgumentException("Skin joint budget");
        jointPaths=new IPolyMeshBone[js.size()][];inverseBind=new Matrix4f[js.size()];palette=new Matrix4f[js.size()];normalPalette=new Matrix3f[js.size()];
        var names=new HashSet<String>();
        for(int i=0;i<js.size();i++){
            JsonObject j=js.get(i).getAsJsonObject();String name=j.get("bone").getAsString();
            if(!names.add(name))throw new IllegalArgumentException("Duplicate skin joint");
            jointPaths[i]=path(paths,name);
            if(jointPaths[i].length<carrierPath.length)throw new IllegalArgumentException("Skin joint outside carrier");
            for(int k=0;k<carrierPath.length;k++)if(jointPaths[i][k]!=carrierPath[k])throw new IllegalArgumentException("Skin joint outside carrier");
            float[] m=numbers(j.getAsJsonArray("inverse_bind"),16);
            inverseBind[i]=new Matrix4f().set(m).transpose();
            if(m[12]!=0||m[13]!=0||m[14]!=0||m[15]!=1||Math.abs(inverseBind[i].determinant())<1e-12f)throw new IllegalArgumentException("Skin inverse bind must be invertible affine");
            palette[i]=new Matrix4f();normalPalette[i]=new Matrix3f();
        }
        if(positionCount<1||positionCount>65536)throw new IllegalArgumentException("Skin position budget");
        JsonArray p=json.getAsJsonArray("bind_positions"),w=json.getAsJsonArray("weights");
        if(p==null||w==null||p.size()!=positionCount||w.size()!=positionCount)throw new IllegalArgumentException("Skin positions/weights length");
        rest=new float[positionCount*3];bindNormals=new float[positionCount*3];weight=new float[positionCount*4];joints=new int[positionCount*4];count=new int[positionCount];
        JsonArray normals=json.getAsJsonArray("bind_normals");if(normals==null||normals.size()!=positionCount)throw new IllegalArgumentException("Skin bind normals length");
        float[] o=numbers(json.getAsJsonArray("weight_origin"),3);System.arraycopy(o,0,origin,0,3);
        for(int i=0;i<positionCount;i++){
            float[] v=numbers(p.get(i).getAsJsonArray(),3);System.arraycopy(v,0,rest,i*3,3);
            float[] normal=numbers(normals.get(i).getAsJsonArray(),3);float normalLength=(float)Math.sqrt(normal[0]*normal[0]+normal[1]*normal[1]+normal[2]*normal[2]);
            if(normalLength<1e-12f)throw new IllegalArgumentException("Skin bind normal is zero");for(int k=0;k<3;k++)bindNormals[i*3+k]=normal[k]/normalLength;
            JsonArray row=w.get(i).getAsJsonArray();if(row.isEmpty()||row.size()>4)throw new IllegalArgumentException("Skin influence budget");count[i]=row.size();
            float sum=0;
            for(int k=0;k<row.size();k++){
                JsonArray inf=row.get(k).getAsJsonArray();if(inf.size()!=2)throw new IllegalArgumentException("Invalid skin influence");
                double ix=inf.get(0).getAsDouble();float value=finite(inf.get(1));
                if(ix!=Math.rint(ix)||ix<0||ix>=js.size()||value<=0||value>1)throw new IllegalArgumentException("Invalid skin weight/joint");
                for(int previous=0;previous<k;previous++)if(joints[i*4+previous]==(int)ix)throw new IllegalArgumentException("Duplicate influence");
                joints[i*4+k]=(int)ix;weight[i*4+k]=value;sum+=value;
            }
            if(Math.abs(sum-1)>1e-4f)throw new IllegalArgumentException("Skin source weights do not sum near one");
        }
    }
    private static float finite(JsonElement e){if(!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("Skin requires numeric values");float f=e.getAsFloat();if(!Float.isFinite(f))throw new IllegalArgumentException("Nonfinite skin value");return f;}
    private static float[] numbers(JsonArray a,int n){if(a==null||a.size()!=n)throw new IllegalArgumentException("Skin vector/matrix dimension");float[] f=new float[n];for(int i=0;i<n;i++)f[i]=finite(a.get(i));return f;}
    private static IPolyMeshBone[] path(Map<String,IPolyMeshBone[]> p,String n){IPolyMeshBone[] v=p.get(n);if(v==null)throw new IllegalArgumentException("Missing skin bone: "+n);return v;}
    private static void collect(IPolyMeshBone b,List<IPolyMeshBone> parents,Map<String,IPolyMeshBone[]> out){
        parents.add(b);if(out.put(b.getName(),parents.toArray(IPolyMeshBone[]::new))!=null)throw new IllegalArgumentException("Ambiguous skin bone: "+b.getName());
        for(IPolyMeshBone child:b.getChildren())collect(child,parents,out);parents.remove(parents.size()-1);
    }
    private void evaluate(IPolyMeshBone[] path,Matrix4f output){
        scratch.last().pose().identity();scratch.last().normal().identity();
        for(int i=0;i<path.length;i++)path[i].applyTransform(scratch);
        output.set(scratch.last().pose());
        if(!Float.isFinite(output.determinant())||Math.abs(output.determinant())<1e-12f)throw new IllegalStateException("Singular/nonfinite animated skin pose");
    }
    /** Called immediately before this mesh is submitted, with the live animated tree. */
    public void updatePalette(){
        evaluate(ownerPath,ownerInverse);ownerInverse.invert();
        evaluate(carrierPath,correction);ownerInverse.mul(correction,correction);
        for(int i=0;i<palette.length;i++){
            evaluate(jointPaths[i],palette[i]);ownerInverse.mul(palette[i],palette[i]);palette[i].mul(inverseBind[i]);palette[i].normal(normalPalette[i]);
        }
    }
    /** Writes in current rigid owner's local space, cancelling its transform exactly once. */
    public void skin(int sourcePosition,float[] out,int offset){int p=sourcePosition*3;skin(sourcePosition,bindNormals[p],bindNormals[p+1],bindNormals[p+2],out,offset);}
    public void skin(int sourcePosition,float nx,float ny,float nz,float[] out,int offset){
        float x=0,y=0,z=0,dx=0,dy=0,dz=0,sum=0;int p=sourcePosition*3;
        for(int k=0;k<count[sourcePosition];k++){
            int idx=sourcePosition*4+k,j=joints[idx];float w=weight[idx];sum+=w;
            palette[j].transformPosition(position.set(rest[p],rest[p+1],rest[p+2]));
            x+=w*position.x;y+=w*position.y;z+=w*position.z;
            normalPalette[j].transform(direction.set(nx,ny,nz));dx+=w*direction.x;dy+=w*direction.y;dz+=w*direction.z;
        }
        correction.transformPosition(position.set(origin[0],origin[1],origin[2]));
        out[offset]=x+(1-sum)*position.x;out[offset+1]=y+(1-sum)*position.y;out[offset+2]=z+(1-sum)*position.z;
        float n=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);if(n<1e-12f)throw new IllegalStateException("Degenerate weighted normal");
        out[offset+3]=dx/n;out[offset+4]=dy/n;out[offset+5]=dz/n;
    }

    /** Small pooled skin-palette snapshot; never retains the mutable bone tree. */
    public static final class PoseSnapshot {
        private final Matrix4f[] palette;
        private final Matrix3f[] normals;
        private final Matrix4f correction = new Matrix4f();
        private PoseSnapshot(int size) {
            palette=new Matrix4f[size];normals=new Matrix3f[size];
            for(int i=0;i<size;i++){palette[i]=new Matrix4f();normals[i]=new Matrix3f();}
        }
    }
    /** Sample at the same render moment as the captured rigid owner's matrix. */
    public PoseSnapshot capturePalette(PoseSnapshot reuse) {
        updatePalette();
        PoseSnapshot target=reuse!=null&&reuse.palette.length==palette.length?reuse:new PoseSnapshot(palette.length);
        for(int i=0;i<palette.length;i++){target.palette[i].set(palette[i]);target.normals[i].set(normalPalette[i]);}
        target.correction.set(correction);return target;
    }
    /** Replay the copied palette without reading or modifying any live bone. */
    public void restorePalette(PoseSnapshot pose) {
        if(pose==null||pose.palette.length!=palette.length)throw new IllegalArgumentException("Skin snapshot shape mismatch");
        for(int i=0;i<palette.length;i++){palette[i].set(pose.palette[i]);normalPalette[i].set(pose.normals[i]);}
        correction.set(pose.correction);
    }
}
