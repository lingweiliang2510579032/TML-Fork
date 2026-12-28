package com.example.taczmeshloader.render;
import com.example.taczmeshloader.core.PolyMesh;
import com.example.taczmeshloader.core.WeightedPolyMesh;
import com.example.taczmeshloader.core.WeightedSkin;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import org.joml.Matrix4f;
/** Reusable draw commands. Geometry and light-key VBOs remain owned by PolyMesh. */
public final class SurfaceOpaqueQueue {
 private static final ArrayList<Entry> pool=new ArrayList<>();
 private static int count;
 private static GunSurfacePlan.Material capturing;
 private static final class Entry {PolyMesh mesh;GunSurfacePlan.Material material;int light;WeightedSkin.PoseSnapshot snapshot;final Matrix4f pose=new Matrix4f();}
 private SurfaceOpaqueQueue(){}
 public static void capture(PolyMeshModel model,PoseStack pose,GunSurfacePlan.Material material,int light){
  if(capturing!=null)throw new IllegalStateException("Nested surface capture");
  capturing=material;
  try{model.renderSurfaceSubsetVbo(pose,material.bones,light);}finally{capturing=null;}
 }
 public static void drawOrCapture(PolyMesh mesh,Matrix4f pose,int light){
  if(capturing==null){mesh.drawVBO(pose,light);return;}
  Entry e;if(count==pool.size()){e=new Entry();pool.add(e);}else e=pool.get(count);
  e.mesh=mesh;e.material=capturing;e.light=light;e.pose.set(pose);
  if(mesh instanceof WeightedPolyMesh weighted){e.snapshot=weighted.captureSurfacePose(e.snapshot);if(e.snapshot==null){e.mesh=null;e.material=null;return;}}
  count++;
 }
 public static boolean hasDraws(){return count!=0;}
 public static int size(){return count;}
 public static int pooledRecords(){return pool.size();}
 public static GunSurfacePlan.Material materialAt(int index){if(index<0||index>=count)throw new IndexOutOfBoundsException();return pool.get(index).material;}
 public static void drawAt(int index){if(index<0||index>=count)throw new IndexOutOfBoundsException();Entry e=pool.get(index);if(e.mesh instanceof WeightedPolyMesh weighted)weighted.drawCapturedVBO(e.pose,e.light,e.snapshot);else e.mesh.drawVBO(e.pose,e.light);}
 public static void clear(){for(int i=0;i<count;i++){Entry e=pool.get(i);e.mesh=null;e.material=null;}count=0;capturing=null;}
}
