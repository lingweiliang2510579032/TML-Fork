package com.example.taczmeshloader.nzmrender.material;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.opengl.GL40.*;

/** Candidate backend. Caller owns admission, material setup and reload lifetime. No game hook is installed. */
public final class NativeShadowGpuMesh implements AutoCloseable {
    public static final class Programs implements AutoCloseable {
        private final long thread=Thread.currentThread().getId();
        private int skin,encode,users;
        public Programs(String skinVertex,String filterVertex,String encodeGeometry) {
            try {
                skin=link(skinVertex,null,"PosedBits","WorldBits");
                encode=link(filterVertex,encodeGeometry,"Word0","Word1","Word2","Word3");
            } catch(RuntimeException|Error failure) {close();throw failure;}
        }
        private void require() {if(thread!=Thread.currentThread().getId()||skin==0||encode==0)throw new IllegalStateException("SHADOW_PROGRAM_OWNER");}
        @Override public void close() {
            if(thread!=Thread.currentThread().getId()||users!=0)throw new IllegalStateException("SHADOW_PROGRAMS_IN_USE");
            if(skin!=0){glDeleteProgram(skin);skin=0;}if(encode!=0){glDeleteProgram(encode);encode=0;}
        }
    }
    /** A verified applied-program ABI, recreated by its owner on every resource generation. */
    public static final class AppliedProgram {
        private final int id;
        private final long thread = Thread.currentThread().getId();
        private final ActiveAttr[] attrs;
        public AppliedProgram(int id) {
            if (id == 0 || glGetInteger(GL_CURRENT_PROGRAM) != id || !glIsProgram(id)) {
                throw new IllegalArgumentException("SHADOW_PROGRAM_NOT_APPLIED");
            }
            ActiveAttr[] resolved = resolveEntityAttributes(id);
            if (resolved == null) throw new IllegalArgumentException("SHADOW_ATTRIBUTE_ABI");
            this.id = id;
            this.attrs = resolved;
        }
        int id() { return id; }
        ActiveAttr[] attrs() { return attrs; }
        private void require() {
            if (thread != Thread.currentThread().getId() || glGetInteger(GL_CURRENT_PROGRAM) != id || !glIsProgram(id)) {
                throw new IllegalStateException("SHADOW_APPLIED_PROGRAM_CHANGED");
            }
        }
    }

    public record ActiveAttr(int location, int count, int glType, boolean normalized, boolean integer, long offset) {}

    public static ActiveAttr[] resolveEntityAttributes(int programId) {
        if (programId == 0 || !glIsProgram(programId)) return null;
        int activeCount = glGetProgrami(programId, GL_ACTIVE_ATTRIBUTES);
        if (activeCount <= 0) return null;
        java.util.List<ActiveAttr> list = new java.util.ArrayList<>(activeCount);
        boolean hasPosition = false;
        var size = org.lwjgl.BufferUtils.createIntBuffer(1);
        var type = org.lwjgl.BufferUtils.createIntBuffer(1);
        for (int i = 0; i < activeCount; i++) {
            size.clear(); type.clear();
            String name = glGetActiveAttrib(programId, i, size, type);
            if (name == null || name.isEmpty() || name.startsWith("gl_")) continue;
            if ("at_midBlock".equals(name)) continue;
            int loc = glGetAttribLocation(programId, name);
            if (loc < 0 || loc >= 16 || size.get(0) != 1) return null;
            int glslType = type.get(0);
            ActiveAttr mapped = mapEntityAttribute(name, loc, glslType);
            if (mapped == null) return null;
            if ("iris_Position".equals(name)) hasPosition = true;
            list.add(mapped);
        }
        return hasPosition ? list.toArray(new ActiveAttr[0]) : null;
    }

    private static ActiveAttr mapEntityAttribute(String name, int loc, int glslType) {
        return switch (name) {
            case "iris_Position" -> glslType == GL_FLOAT_VEC3
                    ? new ActiveAttr(loc, 3, GL_FLOAT, false, false, 0L) : null;
            case "iris_Color" -> glslType == GL_FLOAT_VEC4
                    ? new ActiveAttr(loc, 4, GL_UNSIGNED_BYTE, true, false, 12L) : null;
            case "iris_UV0" -> glslType == GL_FLOAT_VEC2
                    ? new ActiveAttr(loc, 2, GL_FLOAT, false, false, 16L) : null;
            case "iris_UV1" -> glslType == GL_INT_VEC2
                    ? new ActiveAttr(loc, 2, GL_SHORT, false, true, 24L) : null;
            case "iris_UV2" -> glslType == GL_INT_VEC2
                    ? new ActiveAttr(loc, 2, GL_SHORT, false, true, 28L) : null;
            case "iris_Normal" -> glslType == GL_FLOAT_VEC3
                    ? new ActiveAttr(loc, 3, GL_BYTE, true, false, 32L) : null;
            case "mc_Entity", "iris_Entity" -> {
                if (glslType == GL_FLOAT_VEC4 || glslType == GL_FLOAT_VEC3) {
                    yield new ActiveAttr(loc, 3, GL_SHORT, false, false, 36L);
                }
                if (glslType == GL_INT_VEC4 || glslType == GL_INT_VEC3) {
                    yield new ActiveAttr(loc, 3, GL_SHORT, false, true, 36L);
                }
                yield null;
            }
            case "mc_midTexCoord" -> (glslType == GL_FLOAT_VEC2 || glslType == GL_FLOAT_VEC4)
                    ? new ActiveAttr(loc, 2, GL_FLOAT, false, false, 42L) : null;
            case "at_tangent" -> glslType == GL_FLOAT_VEC4
                    ? new ActiveAttr(loc, 4, GL_BYTE, true, false, 50L) : null;
            default -> null;
        };
    }
    private final Programs programs;
    private final long thread=Thread.currentThread().getId();
    private final int vertices,triangles,bones;
    private final boolean hasFma;
    private final int[] buffers=new int[8],textures=new int[7],feedback=new int[2];
    private final int[] sourceLocations=new int[4],encodeLocations=new int[3];
    private int prepareVao,drawVao,fmaLocation,drawOverrideLocation,drawWordsLocation;
    private int boundProgramId = -1;
    private ActiveAttr[] boundAttrs;
    private ByteBuffer paletteUpload,modelUpload;
    private boolean closed,registered;

    public NativeShadowGpuMesh(Programs programs,int vertices,int triangles,int bones,ByteBuffer source,
                               ByteBuffer influences,ByteBuffer attributes,ByteBuffer triangleMeta,boolean hasFma) {
        programs.require();
        if(vertices<=0||triangles<0||bones<=0)throw new IllegalArgumentException("SHADOW_COUNTS");
        exact(source,(long)vertices*20);exact(attributes,(long)vertices*32);exact(triangleMeta,(long)triangles*20);
        if(influences.remaining()%8!=0)throw new IllegalArgumentException("SHADOW_INFLUENCE_BYTES");
        long paletteBytes=(long)bones*64,posedBytes=(long)vertices*24,outputBytes=Math.max(168L,(long)triangles*168);
        if(paletteBytes>Integer.MAX_VALUE||posedBytes>Integer.MAX_VALUE||outputBytes>Integer.MAX_VALUE)throw new IllegalArgumentException("SHADOW_BUFFER_CAPACITY");
        int maximum=glGetInteger(GL_MAX_TEXTURE_BUFFER_SIZE);
        for(long bytes:new long[]{source.remaining(),influences.remaining(),paletteBytes,64,posedBytes,triangleMeta.remaining(),attributes.remaining()})
            if((bytes+3)/4>maximum)throw new IllegalArgumentException("SHADOW_TBO_CAPACITY");
        if(glGetInteger(GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS)<4||glGetInteger(GL_MAX_GEOMETRY_TEXTURE_IMAGE_UNITS)<3||glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS)<7)throw new IllegalArgumentException("SHADOW_TEXTURE_UNITS");
        this.programs=programs;this.vertices=vertices;this.triangles=triangles;this.bones=bones;this.hasFma=hasFma;
        try(Scope ignored=new Scope()) {
            prepareVao=glGenVertexArrays();drawVao=glGenVertexArrays();glBindVertexArray(prepareVao);
            ByteBuffer[] inputs={source,influences,null,null,null,triangleMeta,attributes};
            long[] sizes={source.remaining(),Math.max(4,influences.remaining()),paletteBytes,64,posedBytes,Math.max(4,triangleMeta.remaining()),attributes.remaining()};
            for(int i=0;i<7;i++) {
                buffers[i]=glGenBuffers();glBindBuffer(GL_TEXTURE_BUFFER,buffers[i]);
                glBufferData(GL_TEXTURE_BUFFER,sizes[i],i==2||i==3?GL_STREAM_DRAW:GL_STATIC_DRAW);
                if(inputs[i]!=null&&inputs[i].hasRemaining())upload(GL_TEXTURE_BUFFER,inputs[i]);
                textures[i]=glGenTextures();glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_BUFFER,textures[i]);glTexBuffer(GL_TEXTURE_BUFFER,GL_R32UI,buffers[i]);
            }
            buffers[7]=glGenBuffers();glBindBuffer(GL_ARRAY_BUFFER,buffers[7]);glBufferData(GL_ARRAY_BUFFER,outputBytes,GL_STREAM_DRAW);
            for(int i=0;i<2;i++){feedback[i]=glGenTransformFeedbacks();glBindTransformFeedback(GL_TRANSFORM_FEEDBACK,feedback[i]);glBindBufferBase(GL_TRANSFORM_FEEDBACK_BUFFER,0,buffers[i==0?4:7]);}
            glBindVertexArray(drawVao);glBindBuffer(GL_ARRAY_BUFFER,buffers[7]);
            String[] s={"SourceWords","InfluenceWords","PaletteWords","ModelWords"},e={"PosedWords","TriangleWords","AttributeWords"};
            for(int i=0;i<4;i++)sourceLocations[i]=uniform(programs.skin,s[i]);for(int i=0;i<3;i++)encodeLocations[i]=uniform(programs.encode,e[i]);
            fmaLocation=uniform(programs.skin,"HasFma");
            drawOverrideLocation=uniform(programs.encode,"DrawOverride");drawWordsLocation=uniform(programs.encode,"DrawWords");
            paletteUpload=MemoryUtil.memAlloc((int)paletteBytes).order(ByteOrder.LITTLE_ENDIAN);modelUpload=MemoryUtil.memAlloc(64).order(ByteOrder.LITTLE_ENDIAN);
            programs.users++;registered=true;
        } catch(RuntimeException|Error failure) {close();throw failure;}
    }
    /** The currently applied Iris program/FBO/material remain the draw target. No readback or shader apply/clear. */
    public void drawApplied(AppliedProgram target,ByteBuffer palette,ByteBuffer model) {
        drawApplied(target,palette,model,false,0,0,0,0);
    }
    /** Draw constants are captured with the command; static source attributes remain immutable. */
    public void drawApplied(AppliedProgram target,ByteBuffer palette,ByteBuffer model,
                            int overlay,int light,short entity,short blockEntity,short item) {
        drawApplied(target,palette,model,true,overlay,light,(entity&65535)|((blockEntity&65535)<<16),item&65535);
    }
    private void drawApplied(AppliedProgram target,ByteBuffer palette,ByteBuffer model,
                             boolean override,int overlay,int light,int entities,int item) {
long nzmWorkStarted=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{
        require();target.require();exact(palette,(long)bones*64);exact(model,64);finite(palette);finite(model);
        paletteUpload.clear().put(palette.duplicate()).flip();modelUpload.clear().put(model.duplicate()).flip();
        try(Scope saved=new Scope()) {
            glBindVertexArray(prepareVao);glEnable(GL_RASTERIZER_DISCARD);
            for(int i=0;i<7;i++){glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_BUFFER,textures[i]);}
long nzmShadowUpload=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{            glBindBuffer(GL_TEXTURE_BUFFER,buffers[2]);glBufferSubData(GL_TEXTURE_BUFFER,0,paletteUpload);
            glBindBuffer(GL_TEXTURE_BUFFER,buffers[3]);glBufferSubData(GL_TEXTURE_BUFFER,0,modelUpload);}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(13,nzmShadowUpload);}
long nzmShadowPrepare=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{            glUseProgram(programs.skin);for(int i=0;i<4;i++)glUniform1i(sourceLocations[i],i);glUniform1i(fmaLocation,hasFma?1:0);
            glBindTransformFeedback(GL_TRANSFORM_FEEDBACK,feedback[0]);glBeginTransformFeedback(GL_POINTS);
            try{glDrawArrays(GL_POINTS,0,vertices);}finally{glEndTransformFeedback();}
            glUseProgram(programs.encode);for(int i=0;i<3;i++)glUniform1i(encodeLocations[i],i+4);
            glUniform1i(drawOverrideLocation,override?1:0);glUniform4ui(drawWordsLocation,overlay,light,entities,item);
            glBindTransformFeedback(GL_TRANSFORM_FEEDBACK,feedback[1]);glBeginTransformFeedback(GL_TRIANGLES);
            try{glDrawArrays(GL_POINTS,0,triangles);}finally{glEndTransformFeedback();}}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(14,nzmShadowPrepare);}
        }
long nzmShadowReplay=com.example.taczmeshloader.nzmrender.NativeWorkTiming.start();try{        target.require();int originalVao=glGetInteger(GL_VERTEX_ARRAY_BINDING);
        try{
            glBindVertexArray(drawVao);
            configureDrawVaoIfNeeded(target);
            glDrawTransformFeedback(GL_TRIANGLES,feedback[1]);
        }
        finally{glBindVertexArray(originalVao);}
    }finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(15,nzmShadowReplay);}

}finally{com.example.taczmeshloader.nzmrender.NativeWorkTiming.end(12,nzmWorkStarted);}
}
    private void require(){programs.require();if(closed||thread!=Thread.currentThread().getId())throw new IllegalStateException("SHADOW_MESH_OWNER");}
    @Override public void close() {
        if(closed)return;if(thread!=Thread.currentThread().getId())throw new IllegalStateException("SHADOW_MESH_OWNER");closed=true;
        for(int i=0;i<2;i++)if(feedback[i]!=0){glDeleteTransformFeedbacks(feedback[i]);feedback[i]=0;}
        if(prepareVao!=0){glDeleteVertexArrays(prepareVao);prepareVao=0;}if(drawVao!=0){glDeleteVertexArrays(drawVao);drawVao=0;}
        for(int i=0;i<7;i++)if(textures[i]!=0){glDeleteTextures(textures[i]);textures[i]=0;}
        for(int i=0;i<8;i++)if(buffers[i]!=0){glDeleteBuffers(buffers[i]);buffers[i]=0;}
        if(paletteUpload!=null){MemoryUtil.memFree(paletteUpload);paletteUpload=null;}if(modelUpload!=null){MemoryUtil.memFree(modelUpload);modelUpload=null;}
        if(registered){programs.users--;registered=false;}
    }
    private static void exact(ByteBuffer data,long bytes){if(bytes>Integer.MAX_VALUE||data.remaining()!=bytes)throw new IllegalArgumentException("SHADOW_BYTE_COUNT");}
    private static void finite(ByteBuffer data){ByteBuffer view=data.duplicate().order(ByteOrder.LITTLE_ENDIAN);while(view.hasRemaining())if(!Float.isFinite(view.getFloat()))throw new IllegalArgumentException("SHADOW_NONFINITE_MATRIX");}
    private void configureDrawVaoIfNeeded(AppliedProgram target) {
        if (boundProgramId == target.id() && boundAttrs == target.attrs()) return;
        for (int loc = 0; loc < 16; loc++) glDisableVertexAttribArray(loc);
        glBindBuffer(GL_ARRAY_BUFFER, buffers[7]);
        for (ActiveAttr attr : target.attrs()) {
            glEnableVertexAttribArray(attr.location());
            if (attr.integer()) {
                glVertexAttribIPointer(attr.location(), attr.count(), attr.glType(), 56, attr.offset());
            } else {
                glVertexAttribPointer(attr.location(), attr.count(), attr.glType(), attr.normalized(), 56, attr.offset());
            }
        }
        boundProgramId = target.id();
        boundAttrs = target.attrs();
    }
    private static void upload(int target,ByteBuffer data){ByteBuffer direct=MemoryUtil.memAlloc(data.remaining());try{direct.put(data.duplicate()).flip();glBufferSubData(target,0,direct);}finally{MemoryUtil.memFree(direct);}}
    private static int uniform(int program,String name){int location=glGetUniformLocation(program,name);if(location<0)throw new IllegalArgumentException("SHADOW_MISSING_UNIFORM_"+name);return location;}
    private static int link(String vertex,String geometry,String...varyings) {
        int[] shaders=new int[2];int program=0;
        try {
            program=glCreateProgram();if(program==0)throw new IllegalStateException("SHADOW_PROGRAM_CREATE_FAILED");
            for(int i=0;i<(geometry==null?1:2);i++){
                shaders[i]=glCreateShader(i==0?GL_VERTEX_SHADER:GL_GEOMETRY_SHADER);
                if(shaders[i]==0)throw new IllegalStateException("SHADOW_SHADER_CREATE_FAILED");
                glShaderSource(shaders[i],i==0?vertex:geometry);glCompileShader(shaders[i]);
                if(glGetShaderi(shaders[i],GL_COMPILE_STATUS)==GL_FALSE)throw new IllegalStateException(glGetShaderInfoLog(shaders[i]));
                glAttachShader(program,shaders[i]);
            }
            glTransformFeedbackVaryings(program,varyings,GL_INTERLEAVED_ATTRIBS);glLinkProgram(program);
            if(glGetProgrami(program,GL_LINK_STATUS)==GL_FALSE)throw new IllegalStateException(glGetProgramInfoLog(program));
            return program;
        } catch(RuntimeException|Error failure){if(program!=0)glDeleteProgram(program);throw failure;}
        finally{for(int shader:shaders)if(shader!=0)glDeleteShader(shader);}
    }
    /** Only raw states touched by preparation; private VAOs/TF objects protect engine-owned associations. */
    private static final class Scope implements AutoCloseable {
        private final int program,vao,array,tbo,feedback,feedbackBuffer,active;
        private final int[] textureBuffers=new int[7];
        private final boolean discard;
        Scope() {
            if(glGetBoolean(GL_TRANSFORM_FEEDBACK_BUFFER_ACTIVE))throw new IllegalStateException("SHADOW_ACTIVE_FEEDBACK");
            for(int query:new int[]{GL_PRIMITIVES_GENERATED,GL_TRANSFORM_FEEDBACK_PRIMITIVES_WRITTEN})if(glGetQueryi(query,GL_CURRENT_QUERY)!=0)throw new IllegalStateException("SHADOW_ACTIVE_STATISTICS_QUERY");
            program=glGetInteger(GL_CURRENT_PROGRAM);vao=glGetInteger(GL_VERTEX_ARRAY_BINDING);array=glGetInteger(GL_ARRAY_BUFFER_BINDING);tbo=glGetInteger(GL_TEXTURE_BUFFER);
            feedback=glGetInteger(GL_TRANSFORM_FEEDBACK_BINDING);feedbackBuffer=glGetInteger(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING);active=glGetInteger(GL_ACTIVE_TEXTURE);discard=glIsEnabled(GL_RASTERIZER_DISCARD);
            try{for(int i=0;i<7;i++){glActiveTexture(GL_TEXTURE0+i);textureBuffers[i]=glGetInteger(GL_TEXTURE_BINDING_BUFFER);}}finally{glActiveTexture(active);}
        }
        @Override public void close(){glBindTransformFeedback(GL_TRANSFORM_FEEDBACK,feedback);glBindBuffer(GL_TRANSFORM_FEEDBACK_BUFFER,feedbackBuffer);glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,array);glBindBuffer(GL_TEXTURE_BUFFER,tbo);for(int i=0;i<7;i++){glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_BUFFER,textureBuffers[i]);}glActiveTexture(active);if(discard)glEnable(GL_RASTERIZER_DISCARD);else glDisable(GL_RASTERIZER_DISCARD);glUseProgram(program);}
    }
}
