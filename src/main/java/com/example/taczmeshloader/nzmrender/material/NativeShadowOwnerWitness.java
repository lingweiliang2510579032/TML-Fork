package com.example.taczmeshloader.nzmrender.material;

import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import static org.lwjgl.opengl.GL40.*;

/** Diagnostic-only resource census. Capture before close; inspect before allocating a new owner. */
public final class NativeShadowOwnerWitness {
    private record Handle(int kind,int id) {
        boolean alive(){return switch(kind){case 0->glIsBuffer(id);case 1->glIsTexture(id);
            case 2->glIsTransformFeedback(id);case 3->glIsVertexArray(id);case 4->glIsProgram(id);
            default->throw new IllegalArgumentException("OWNER_WITNESS_KIND");};}
    }
    private final List<Handle> handles=new ArrayList<>();
    private final List<NativeShadowGpuOwner.Entry> entries;
    private final boolean[] borrowedBefore;
    private final int[] borrowed;
    private NativeShadowOwnerWitness(Collection<NativeShadowGpuOwner.Entry> values,int[] borrowed){
        entries=List.copyOf(values);this.borrowed=borrowed.clone();borrowedBefore=new boolean[borrowed.length];
        for(int i=0;i<borrowed.length;i++)borrowedBefore[i]=glIsProgram(borrowed[i]);
    }
    public static NativeShadowOwnerWitness capture(NativeShadowGpuOwner owner,
            Collection<NativeShadowGpuOwner.Entry> entries,int[] borrowed)throws ReflectiveOperationException {
        NativeShadowOwnerWitness witness=new NativeShadowOwnerWitness(entries,borrowed);
        if(!entries.isEmpty()) {
            NativeShadowGpuMesh.Programs programs=(NativeShadowGpuMesh.Programs)typed(owner,NativeShadowGpuMesh.Programs.class);
            for(String name:new String[]{"skin","encode"})witness.add(4,integer(programs,name));
        }
        for(NativeShadowGpuOwner.Entry entry:entries){
            NativeShadowGpuMesh mesh=(NativeShadowGpuMesh)typed(entry,NativeShadowGpuMesh.class);
            for(int kind=0;kind<3;kind++)for(int id:(int[])field(mesh,new String[]{"buffers","textures","feedback"}[kind]))witness.add(kind,id);
            witness.add(3,integer(mesh,"prepareVao"));witness.add(3,integer(mesh,"drawVao"));
        }
        return witness;
    }
    private void add(int kind,int id){
        Handle h=new Handle(kind,id);if(id==0||!h.alive())throw new IllegalStateException("OWNER_WITNESS_NOT_LIVE");
        if(handles.contains(h))throw new IllegalStateException("OWNER_WITNESS_DUPLICATE");handles.add(h);
    }
    public JsonObject afterClose(){
        int[] counts=new int[5];int alive=0,rejected=0;for(Handle h:handles){counts[h.kind]++;if(h.alive())alive++;}
        for(NativeShadowGpuOwner.Entry entry:entries){
            boolean dataRejected=false,paletteRejected=false;
            try{entry.data();}catch(IllegalStateException expected){dataRejected=true;}
            try{entry.paletteSnapshot();}catch(IllegalStateException expected){paletteRejected=true;}
            if(dataRejected&&paletteRejected)rejected++;
        }
        boolean borrowedPreserved=true;for(int i=0;i<borrowed.length;i++)borrowedPreserved&=borrowedBefore[i]==glIsProgram(borrowed[i]);
        JsonObject r=new JsonObject();String[] names={"buffers","textures","feedbacks","vaos","programs"};
        for(int i=0;i<5;i++)r.addProperty(names[i],counts[i]);
        r.addProperty("handlesAliveAfterClose",alive);r.addProperty("entries",entries.size());r.addProperty("staleEntriesRejected",rejected);
        r.addProperty("borrowedProgramLivenessPreserved",borrowedPreserved);
        r.addProperty("ownedObjectsReleased",alive==0&&rejected==entries.size()&&borrowedPreserved);
        return r;
    }
    private static Object typed(Object owner,Class<?> type)throws ReflectiveOperationException {
        Field match=null;for(Field field:owner.getClass().getDeclaredFields())if(field.getType()==type){if(match!=null)throw new IllegalStateException("OWNER_WITNESS_AMBIGUOUS_FIELD");match=field;}
        if(match==null)throw new IllegalStateException("OWNER_WITNESS_MISSING_FIELD");match.setAccessible(true);Object result=match.get(owner);
        if(result==null)throw new IllegalStateException("OWNER_WITNESS_NULL_FIELD");return result;
    }
    private static Object field(Object owner,String name)throws ReflectiveOperationException {Field field=owner.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(owner);}
    private static int integer(Object owner,String name)throws ReflectiveOperationException{return (Integer)field(owner,name);}
}
