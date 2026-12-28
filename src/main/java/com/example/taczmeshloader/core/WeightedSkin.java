package com.example.taczmeshloader.core;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.google.gson.*;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import java.util.*;

/** Explicit carrier-local bind coordinates; raw weights are never renormalized. */
public final class WeightedSkin {
    private final IPolyMeshBone[] ownerPath, carrierPath;
    private final IPolyMeshBone[][] jointPaths;
    private final IPolyMeshBone[] topoBones;
    private final int[] topoParent;
    private final Matrix4f[] topoWorld;
    private final int ownerNode, carrierNode;
    private final int[] jointNodes;
    private final Matrix4f[] inverseBind, palette;
    private final Matrix3f[] normalPalette;
    private final float[] palMat, normMat, prevPalMat, prevNormMat;
    private final float[] prevOrigin = new float[3];
    private float originX, originY, originZ;
    private long paletteVersion = 0L;
    private final float[] rest, bindNormals, weight, origin = new float[3];
    private final int[] joints, count;
    private final int positionCount;
    private final PoseStack scratch = new PoseStack();
    private final Matrix4f ownerInverse = new Matrix4f(), correction = new Matrix4f();
    private final Vector3f position = new Vector3f(), direction = new Vector3f();

    public WeightedSkin(JsonObject json, int positionCount, IPolyMeshBone root, String owner) {
        if (!"carrier_local_blocks".equals(json.get("space").getAsString())) throw new IllegalArgumentException("Unsupported skin space");
        this.positionCount = positionCount;
        var paths = new HashMap<String,IPolyMeshBone[]>();
        collect(root,new ArrayList<>(),paths);
        ownerPath = path(paths,owner); carrierPath = path(paths,json.get("carrier").getAsString());
        if (carrierPath.length > ownerPath.length) throw new IllegalArgumentException("Skin carrier must be owner ancestor");
        for(int i=0;i<carrierPath.length;i++)if(carrierPath[i]!=ownerPath[i])throw new IllegalArgumentException("Skin carrier is not owner ancestor");
        JsonArray js = json.getAsJsonArray("joints");
        if(js==null||js.isEmpty()||js.size()>128)throw new IllegalArgumentException("Skin joint budget");
        jointPaths=new IPolyMeshBone[js.size()][];inverseBind=new Matrix4f[js.size()];palette=new Matrix4f[js.size()];normalPalette=new Matrix3f[js.size()];
        palMat=new float[js.size()*12];normMat=new float[js.size()*9];
        prevPalMat=new float[js.size()*12];prevNormMat=new float[js.size()*9];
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
        // Build minimal parent-first topological DAG covering owner, carrier, and all joints.
        Set<IPolyMeshBone> needed = Collections.newSetFromMap(new IdentityHashMap<>());
        for (IPolyMeshBone b : ownerPath) needed.add(b);
        for (IPolyMeshBone b : carrierPath) needed.add(b);
        for (IPolyMeshBone[] jp : jointPaths) for (IPolyMeshBone b : jp) needed.add(b);
        List<IPolyMeshBone> order = new ArrayList<>(needed.size());
        List<Integer> parentsList = new ArrayList<>(needed.size());
        Map<IPolyMeshBone, Integer> boneToNode = new IdentityHashMap<>(needed.size() * 2);
        collectTopo(root, -1, needed, order, parentsList, boneToNode);
        topoBones = order.toArray(IPolyMeshBone[]::new);
        topoParent = new int[parentsList.size()];
        topoWorld = new Matrix4f[parentsList.size()];
        for (int i = 0; i < topoParent.length; i++) {
            topoParent[i] = parentsList.get(i);
            topoWorld[i] = new Matrix4f();
        }
        ownerNode = boneToNode.get(ownerPath[ownerPath.length - 1]);
        carrierNode = boneToNode.get(carrierPath[carrierPath.length - 1]);
        jointNodes = new int[js.size()];
        for (int i = 0; i < js.size(); i++) {
            jointNodes[i] = boneToNode.get(jointPaths[i][jointPaths[i].length - 1]);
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
    private static void collectTopo(IPolyMeshBone bone, int parentIdx, Set<IPolyMeshBone> needed,
                                    List<IPolyMeshBone> order, List<Integer> parents,
                                    Map<IPolyMeshBone, Integer> boneToNode) {
        if (!needed.contains(bone)) return;
        int idx = order.size();
        order.add(bone);
        parents.add(parentIdx);
        boneToNode.put(bone, idx);
        for (IPolyMeshBone child : bone.getChildren()) {
            collectTopo(child, idx, needed, order, parents, boneToNode);
        }
    }
    private static float finite(JsonElement e){if(!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isNumber())throw new IllegalArgumentException("Skin requires numeric values");float f=e.getAsFloat();if(!Float.isFinite(f))throw new IllegalArgumentException("Nonfinite skin value");return f;}
    private static float[] numbers(JsonArray a,int n){if(a==null||a.size()!=n)throw new IllegalArgumentException("Skin vector/matrix dimension");float[] f=new float[n];for(int i=0;i<n;i++)f[i]=finite(a.get(i));return f;}
    private static IPolyMeshBone[] path(Map<String,IPolyMeshBone[]> p,String n){IPolyMeshBone[] v=p.get(n);if(v==null)throw new IllegalArgumentException("Missing skin bone: "+n);return v;}
    private static void collect(IPolyMeshBone b,List<IPolyMeshBone> parents,Map<String,IPolyMeshBone[]> out){
        parents.add(b);if(out.put(b.getName(),parents.toArray(IPolyMeshBone[]::new))!=null)throw new IllegalArgumentException("Ambiguous skin bone: "+b.getName());
        for(IPolyMeshBone child:b.getChildren())collect(child,parents,out);parents.remove(parents.size()-1);
    }
    public int getPositionCount(){return positionCount;}
    public long getPaletteVersion(){return paletteVersion;}
    /** Single-pass topological DAG evaluation with flat float packing and bit-exact change detection. */
    public void updatePalette(){
        PoseStack.Pose top = scratch.last();
        Matrix4f poseMat = top.pose();
        Matrix3f normScratch = top.normal();
        for(int i=0;i<topoBones.length;i++){
            poseMat.identity();normScratch.identity();
            topoBones[i].applyTransform(scratch);
            int p=topoParent[i];
            Matrix4f dst=topoWorld[i];
            if(p<0) dst.set(poseMat); else topoWorld[p].mul(poseMat,dst);
            float det=dst.determinant();
            if(!Float.isFinite(det)||Math.abs(det)<1e-12f)throw new IllegalStateException("Singular/nonfinite animated skin pose");
        }
        ownerInverse.set(topoWorld[ownerNode]).invert();
        ownerInverse.mul(topoWorld[carrierNode],correction);
        for(int i=0;i<palette.length;i++){
            ownerInverse.mul(topoWorld[jointNodes[i]],palette[i]);
            palette[i].mul(inverseBind[i]);
            palette[i].normal(normalPalette[i]);
        }
        packAndBumpVersion();
    }
    private void packAndBumpVersion(){
        correction.transformPosition(position.set(origin[0],origin[1],origin[2]));
        originX=position.x;originY=position.y;originZ=position.z;
        boolean changed=(paletteVersion==0L)
                || Float.floatToRawIntBits(originX)!=Float.floatToRawIntBits(prevOrigin[0])
                || Float.floatToRawIntBits(originY)!=Float.floatToRawIntBits(prevOrigin[1])
                || Float.floatToRawIntBits(originZ)!=Float.floatToRawIntBits(prevOrigin[2]);
        for(int i=0;i<palette.length;i++){
            Matrix4f m=palette[i];
            int b=i*12;
            float m00=m.m00(),m10=m.m10(),m20=m.m20(),m30=m.m30();
            float m01=m.m01(),m11=m.m11(),m21=m.m21(),m31=m.m31();
            float m02=m.m02(),m12=m.m12(),m22=m.m22(),m32=m.m32();
            palMat[b]=m00;palMat[b+1]=m10;palMat[b+2]=m20;palMat[b+3]=m30;
            palMat[b+4]=m01;palMat[b+5]=m11;palMat[b+6]=m21;palMat[b+7]=m31;
            palMat[b+8]=m02;palMat[b+9]=m12;palMat[b+10]=m22;palMat[b+11]=m32;
            if(!changed){
                if(Float.floatToRawIntBits(m00)!=Float.floatToRawIntBits(prevPalMat[b])
                        || Float.floatToRawIntBits(m10)!=Float.floatToRawIntBits(prevPalMat[b+1])
                        || Float.floatToRawIntBits(m20)!=Float.floatToRawIntBits(prevPalMat[b+2])
                        || Float.floatToRawIntBits(m30)!=Float.floatToRawIntBits(prevPalMat[b+3])
                        || Float.floatToRawIntBits(m01)!=Float.floatToRawIntBits(prevPalMat[b+4])
                        || Float.floatToRawIntBits(m11)!=Float.floatToRawIntBits(prevPalMat[b+5])
                        || Float.floatToRawIntBits(m21)!=Float.floatToRawIntBits(prevPalMat[b+6])
                        || Float.floatToRawIntBits(m31)!=Float.floatToRawIntBits(prevPalMat[b+7])
                        || Float.floatToRawIntBits(m02)!=Float.floatToRawIntBits(prevPalMat[b+8])
                        || Float.floatToRawIntBits(m12)!=Float.floatToRawIntBits(prevPalMat[b+9])
                        || Float.floatToRawIntBits(m22)!=Float.floatToRawIntBits(prevPalMat[b+10])
                        || Float.floatToRawIntBits(m32)!=Float.floatToRawIntBits(prevPalMat[b+11])){
                    changed=true;
                }
            }
            Matrix3f n=normalPalette[i];
            int nb=i*9;
            float n00=n.m00(),n10=n.m10(),n20=n.m20();
            float n01=n.m01(),n11=n.m11(),n21=n.m21();
            float n02=n.m02(),n12=n.m12(),n22=n.m22();
            normMat[nb]=n00;normMat[nb+1]=n10;normMat[nb+2]=n20;
            normMat[nb+3]=n01;normMat[nb+4]=n11;normMat[nb+5]=n21;
            normMat[nb+6]=n02;normMat[nb+7]=n12;normMat[nb+8]=n22;
            if(!changed){
                if(Float.floatToRawIntBits(n00)!=Float.floatToRawIntBits(prevNormMat[nb])
                        || Float.floatToRawIntBits(n10)!=Float.floatToRawIntBits(prevNormMat[nb+1])
                        || Float.floatToRawIntBits(n20)!=Float.floatToRawIntBits(prevNormMat[nb+2])
                        || Float.floatToRawIntBits(n01)!=Float.floatToRawIntBits(prevNormMat[nb+3])
                        || Float.floatToRawIntBits(n11)!=Float.floatToRawIntBits(prevNormMat[nb+4])
                        || Float.floatToRawIntBits(n21)!=Float.floatToRawIntBits(prevNormMat[nb+5])
                        || Float.floatToRawIntBits(n02)!=Float.floatToRawIntBits(prevNormMat[nb+6])
                        || Float.floatToRawIntBits(n12)!=Float.floatToRawIntBits(prevNormMat[nb+7])
                        || Float.floatToRawIntBits(n22)!=Float.floatToRawIntBits(prevNormMat[nb+8])){
                    changed=true;
                }
            }
        }
        if(changed){
            prevOrigin[0]=originX;prevOrigin[1]=originY;prevOrigin[2]=originZ;
            System.arraycopy(palMat,0,prevPalMat,0,palMat.length);
            System.arraycopy(normMat,0,prevNormMat,0,normMat.length);
            paletteVersion++;
        }
    }
    /** Batch-skins all unique bind positions and normals using flat float palettes (no JOML calls in inner loop). */
    public void skinAllUnique(float[] outPos, float[] outNorm){
        final float[] pm=this.palMat, nm=this.normMat;
        final float[] r=this.rest, bn=this.bindNormals, wt=this.weight;
        final int[] jt=this.joints, ct=this.count;
        final float ox=this.originX, oy=this.originY, oz=this.originZ;
        for(int i=0;i<positionCount;i++){
            int p=i*3, idx=i*4, c=ct[i];
            float rx=r[p], ry=r[p+1], rz=r[p+2];
            float nx=bn[p], ny=bn[p+1], nz=bn[p+2];
            float x,y,z,dx,dy,dz;
            if(c==1){
                int j=jt[idx]; float w0=wt[idx];
                int b=j*12, nb=j*9;
                x=w0*(pm[b]*rx+pm[b+1]*ry+pm[b+2]*rz+pm[b+3]);
                y=w0*(pm[b+4]*rx+pm[b+5]*ry+pm[b+6]*rz+pm[b+7]);
                z=w0*(pm[b+8]*rx+pm[b+9]*ry+pm[b+10]*rz+pm[b+11]);
                dx=w0*(nm[nb]*nx+nm[nb+1]*ny+nm[nb+2]*nz);
                dy=w0*(nm[nb+3]*nx+nm[nb+4]*ny+nm[nb+5]*nz);
                dz=w0*(nm[nb+6]*nx+nm[nb+7]*ny+nm[nb+8]*nz);
                float rem=1f-w0;
                if(Math.abs(rem)>1e-6f){x+=rem*ox;y+=rem*oy;z+=rem*oz;}
            } else if(c==2){
                int j0=jt[idx], j1=jt[idx+1];
                float w0=wt[idx], w1=wt[idx+1];
                int b0=j0*12, nb0=j0*9, b1=j1*12, nb1=j1*9;
                x=w0*(pm[b0]*rx+pm[b0+1]*ry+pm[b0+2]*rz+pm[b0+3])+w1*(pm[b1]*rx+pm[b1+1]*ry+pm[b1+2]*rz+pm[b1+3]);
                y=w0*(pm[b0+4]*rx+pm[b0+5]*ry+pm[b0+6]*rz+pm[b0+7])+w1*(pm[b1+4]*rx+pm[b1+5]*ry+pm[b1+6]*rz+pm[b1+7]);
                z=w0*(pm[b0+8]*rx+pm[b0+9]*ry+pm[b0+10]*rz+pm[b0+11])+w1*(pm[b1+8]*rx+pm[b1+9]*ry+pm[b1+10]*rz+pm[b1+11]);
                dx=w0*(nm[nb0]*nx+nm[nb0+1]*ny+nm[nb0+2]*nz)+w1*(nm[nb1]*nx+nm[nb1+1]*ny+nm[nb1+2]*nz);
                dy=w0*(nm[nb0+3]*nx+nm[nb0+4]*ny+nm[nb0+5]*nz)+w1*(nm[nb1+3]*nx+nm[nb1+4]*ny+nm[nb1+5]*nz);
                dz=w0*(nm[nb0+6]*nx+nm[nb0+7]*ny+nm[nb0+8]*nz)+w1*(nm[nb1+6]*nx+nm[nb1+7]*ny+nm[nb1+8]*nz);
                float rem=1f-(w0+w1);
                if(Math.abs(rem)>1e-6f){x+=rem*ox;y+=rem*oy;z+=rem*oz;}
            } else {
                x=0f;y=0f;z=0f;dx=0f;dy=0f;dz=0f;float sum=0f;
                for(int k=0;k<c;k++){
                    int j=jt[idx+k]; float w=wt[idx+k]; sum+=w;
                    int b=j*12, nb=j*9;
                    x+=w*(pm[b]*rx+pm[b+1]*ry+pm[b+2]*rz+pm[b+3]);
                    y+=w*(pm[b+4]*rx+pm[b+5]*ry+pm[b+6]*rz+pm[b+7]);
                    z+=w*(pm[b+8]*rx+pm[b+9]*ry+pm[b+10]*rz+pm[b+11]);
                    dx+=w*(nm[nb]*nx+nm[nb+1]*ny+nm[nb+2]*nz);
                    dy+=w*(nm[nb+3]*nx+nm[nb+4]*ny+nm[nb+5]*nz);
                    dz+=w*(nm[nb+6]*nx+nm[nb+7]*ny+nm[nb+8]*nz);
                }
                float rem=1f-sum;
                if(Math.abs(rem)>1e-6f){x+=rem*ox;y+=rem*oy;z+=rem*oz;}
            }
            float nLen=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(nLen<1e-12f)throw new IllegalStateException("Degenerate weighted normal");
            float inv=1f/nLen;
            outPos[p]=x;outPos[p+1]=y;outPos[p+2]=z;
            outNorm[p]=dx*inv;outNorm[p+1]=dy*inv;outNorm[p+2]=dz*inv;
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
        float rem=1f-sum;
        out[offset]=x+rem*originX;out[offset+1]=y+rem*originY;out[offset+2]=z+rem*originZ;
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
        packAndBumpVersion();
    }
}
