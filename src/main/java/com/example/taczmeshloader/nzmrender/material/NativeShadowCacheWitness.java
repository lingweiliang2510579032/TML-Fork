package com.example.taczmeshloader.nzmrender.material;

import com.google.gson.*;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.ShaderInstance;
import java.lang.reflect.*;
import java.util.*;

/** One diagnostic transaction. No Minecraft/Iris setters and no draw to a borrowed FBO. */
public final class NativeShadowCacheWitness {
    static final class Snapshot {
        final JsonObject data=new JsonObject();final List<Object> references=new ArrayList<>();
        boolean same(Snapshot other){if(!data.equals(other.data)||references.size()!=other.references.size())return false;for(int i=0;i<references.size();i++)if(references.get(i)!=other.references.get(i))return false;return true;}
    }
    static Snapshot caches()throws Exception {
        ClassLoader loader = NativeShadowCacheWitness.class.getClassLoader();
        Class<?> extendedShader = Class.forName("net.irisshaders.iris.pipeline.programs.ExtendedShader", false, loader);
        Class<?> depthColorStorage = Class.forName("net.irisshaders.iris.gl.blending.DepthColorStorage", false, loader);
        Class<?> immediateState = Class.forName("net.irisshaders.iris.vertices.ImmediateState", false, loader);
        Snapshot snapshot=new Snapshot();JsonObject r=snapshot.data;
        for(Class<?> c:new Class<?>[]{GlStateManager.class,BufferUploader.class,VertexBuffer.class,ShaderInstance.class,extendedShader,depthColorStorage,immediateState})r.add(c.getName(),fields(c,null,4,true,snapshot));
        JsonObject render=new JsonObject();
        for(Field f:RenderSystem.class.getDeclaredFields())if(Modifier.isStatic(f.getModifiers())&&(f.getName().startsWith("shader")||f.getName().contains("Matrix")||f.getName().startsWith("sharedSequential"))){f.setAccessible(true);render.add(f.getName(),value(f.get(null),3,snapshot));}
        r.add(RenderSystem.class.getName(),render);
        requireFields(r,GlStateManager.class,"activeTexture","TEXTURES","iris$program","iris$drawFramebuffer","iris$readFramebuffer");
        requireFields(r,BufferUploader.class,"f_231201_");requireFields(r,VertexBuffer.class,"current","saved");requireFields(r,ShaderInstance.class,"f_173326_","f_173327_");requireFields(r,extendedShader,"lastApplied");requireFields(r,RenderSystem.class,"shader","shaderTextures");requireFields(r,immediateState,"usingTessellation","renderWithExtendedVertexFormat");
        return snapshot;
    }
    private static void requireFields(JsonObject snapshot,Class<?> c,String... names){for(String name:names)if(!snapshot.getAsJsonObject(c.getName()).has(name))throw new IllegalStateException("CACHE_FIELD_NOT_OBSERVED_"+c.getSimpleName()+"_"+name);}
    private static JsonObject fields(Class<?> c,Object object,int depth,boolean statics,Snapshot snapshot)throws Exception {
        JsonObject r=new JsonObject();Field[] fs=c.getDeclaredFields();Arrays.sort(fs,Comparator.comparing(Field::getName));
        for(Field f:fs)if(!f.isSynthetic()&&Modifier.isStatic(f.getModifiers())==statics){f.setAccessible(true);r.add(f.getName(),value(f.get(object),depth,snapshot));}
        return r;
    }
    private static JsonElement value(Object v,int depth,Snapshot snapshot)throws Exception {
        if(v==null)return JsonNull.INSTANCE;if(v instanceof Float f)return new JsonPrimitive(Float.floatToRawIntBits(f));if(v instanceof Double d)return new JsonPrimitive(Double.doubleToRawLongBits(d));
        if(v instanceof Number n)return new JsonPrimitive(n);if(v instanceof Boolean b)return new JsonPrimitive(b);if(v instanceof Enum<?> e)return new JsonPrimitive(e.name());
        snapshot.references.add(v);Class<?> c=v.getClass();if(c.isArray()&&depth>0){int length=Array.getLength(v);if(length>256)throw new IllegalStateException("CACHE_ARRAY_TOO_LARGE");JsonArray a=new JsonArray();for(int i=0;i<length;i++)a.add(value(Array.get(v,i),depth-1,snapshot));return a;}
        JsonObject r=new JsonObject();r.addProperty("class",c.getName());r.addProperty("identity",System.identityHashCode(v));
        if(depth>0&&(c.getName().startsWith("com.mojang.blaze3d.platform.GlStateManager$")||c.getName().startsWith("com.mojang.blaze3d.systems.RenderSystem$AutoStorageIndexBuffer")||c.getName().startsWith("org.joml.Matrix")||c.getName().equals("org.joml.Vector3f")))r.add("fields",fields(c,v,depth-1,false,snapshot));
        return r;
    }
}
