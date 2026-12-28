package com.example.taczmeshloader.nzmrender.material;

import com.google.gson.*;
import java.nio.*;
import java.util.*;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL40.*;

/** Diagnostic-only raw GL transaction. Calls no Minecraft/Iris state setters. */
final class ShadowRawGlScope implements AutoCloseable {
    private static final int[] FLAGS={GL_DEPTH_TEST,GL_CULL_FACE,GL_DITHER,GL_SCISSOR_TEST,GL_MULTISAMPLE,
        GL_RASTERIZER_DISCARD,GL_FRAMEBUFFER_SRGB,GL_SAMPLE_ALPHA_TO_COVERAGE,GL_SAMPLE_ALPHA_TO_ONE,
        GL_SAMPLE_COVERAGE,GL_COLOR_LOGIC_OP,GL_POLYGON_OFFSET_FILL,GL_POLYGON_OFFSET_LINE,
        GL_POLYGON_OFFSET_POINT,GL_DEPTH_CLAMP,GL_PRIMITIVE_RESTART,GL_SAMPLE_MASK,GL_SAMPLE_SHADING};
    private static final int[] PIXELS={GL_PACK_ALIGNMENT,GL_PACK_ROW_LENGTH,GL_PACK_SKIP_ROWS,GL_PACK_SKIP_PIXELS,
        GL_PACK_SWAP_BYTES,GL_PACK_LSB_FIRST,GL_UNPACK_ALIGNMENT,GL_UNPACK_ROW_LENGTH,
        GL_UNPACK_SKIP_ROWS,GL_UNPACK_SKIP_PIXELS,GL_UNPACK_SWAP_BYTES,GL_UNPACK_LSB_FIRST};
    private static final int[] BINDINGS={GL_CURRENT_PROGRAM,GL_VERTEX_ARRAY_BINDING,GL_ARRAY_BUFFER_BINDING,
        GL_TEXTURE_BUFFER,GL_TRANSFORM_FEEDBACK_BINDING,GL_TRANSFORM_FEEDBACK_BUFFER_BINDING,
        GL_PIXEL_PACK_BUFFER_BINDING,GL_PIXEL_UNPACK_BUFFER_BINDING,GL_DRAW_FRAMEBUFFER_BINDING,
        GL_READ_FRAMEBUFFER_BINDING,GL_ACTIVE_TEXTURE,GL_ELEMENT_ARRAY_BUFFER_BINDING};
    private final int[] bindings=new int[BINDINGS.length],pixels=new int[PIXELS.length],viewport=new int[4],polygon=new int[1];
    private final long[][] feedbackBindings;
    private final int[][] textures=new int[7][3];
    private final boolean[] flags=new boolean[FLAGS.length],blend,clip;
    private final byte[][] masks;
    private final boolean depthMask;
    private final int depthFunc,cull,front,provoking;
    private final double[] depthRange=new double[2];
    private final double clearDepth;
    private boolean closed;
    ShadowRawGlScope() {
        if((glGetInteger(GL_CONTEXT_PROFILE_MASK)&GL_CONTEXT_CORE_PROFILE_BIT)==0)throw new IllegalStateException("CORE_PROFILE_REQUIRED");
        if(glGetBoolean(GL_TRANSFORM_FEEDBACK_BUFFER_ACTIVE))throw new IllegalStateException("ACTIVE_TRANSFORM_FEEDBACK");
        for(int target:new int[]{GL_SAMPLES_PASSED,GL_ANY_SAMPLES_PASSED,GL_TIME_ELAPSED,GL_PRIMITIVES_GENERATED,GL_TRANSFORM_FEEDBACK_PRIMITIVES_WRITTEN})
            if(glGetQueryi(target,GL_CURRENT_QUERY)!=0)throw new IllegalStateException("ACTIVE_QUERY_"+target);
        for(int i=0;i<BINDINGS.length;i++)bindings[i]=glGetInteger(BINDINGS[i]);
        feedbackBindings=new long[glGetInteger(GL_MAX_TRANSFORM_FEEDBACK_BUFFERS)][3];
        for(int i=0;i<feedbackBindings.length;i++){feedbackBindings[i][0]=glGetIntegeri(GL_TRANSFORM_FEEDBACK_BUFFER_BINDING,i);feedbackBindings[i][1]=glGetInteger64i(GL_TRANSFORM_FEEDBACK_BUFFER_START,i);feedbackBindings[i][2]=glGetInteger64i(GL_TRANSFORM_FEEDBACK_BUFFER_SIZE,i);}
        for(int i=0;i<PIXELS.length;i++)pixels[i]=glGetInteger(PIXELS[i]);
        for(int i=0;i<FLAGS.length;i++)flags[i]=glIsEnabled(FLAGS[i]);
        int count=glGetInteger(GL_MAX_DRAW_BUFFERS);blend=new boolean[count];masks=new byte[count][4];
        for(int i=0;i<count;i++){blend[i]=glIsEnabledi(GL_BLEND,i);ByteBuffer b=BufferUtils.createByteBuffer(4);glGetBooleani_v(GL_COLOR_WRITEMASK,i,b);b.get(masks[i]);}
        clip=new boolean[glGetInteger(GL_MAX_CLIP_DISTANCES)];for(int i=0;i<clip.length;i++)clip[i]=glIsEnabled(GL_CLIP_DISTANCE0+i);
        glGetIntegerv(GL_VIEWPORT,viewport);glGetIntegerv(GL_POLYGON_MODE,polygon);glGetDoublev(GL_DEPTH_RANGE,depthRange);
        depthMask=glGetBoolean(GL_DEPTH_WRITEMASK);depthFunc=glGetInteger(GL_DEPTH_FUNC);cull=glGetInteger(GL_CULL_FACE_MODE);front=glGetInteger(GL_FRONT_FACE);provoking=glGetInteger(GL_PROVOKING_VERTEX);
        clearDepth=glGetDouble(GL_DEPTH_CLEAR_VALUE);
        try {for(int i=0;i<7;i++){glActiveTexture(GL_TEXTURE0+i);textures[i][0]=glGetInteger(GL_TEXTURE_BINDING_2D);textures[i][1]=glGetInteger(GL_TEXTURE_BINDING_BUFFER);textures[i][2]=glGetInteger(GL_SAMPLER_BINDING);}}
        finally{glActiveTexture(bindings[10]);}
    }
    JsonObject snapshot() {
        JsonObject j=new JsonObject();Gson g=new Gson();j.add("bindings",g.toJsonTree(bindings));j.add("feedbackBindings",g.toJsonTree(feedbackBindings));j.add("pixelStore",g.toJsonTree(pixels));j.add("flags",g.toJsonTree(flags));j.add("blend",g.toJsonTree(blend));j.add("masks",g.toJsonTree(masks));j.add("clip",g.toJsonTree(clip));j.add("textures",g.toJsonTree(textures));j.add("viewport",g.toJsonTree(viewport));j.add("polygon",g.toJsonTree(polygon));j.add("depthRange",g.toJsonTree(depthRange));j.addProperty("clearDepth",clearDepth);j.addProperty("depthMask",depthMask);j.addProperty("depthFunc",depthFunc);j.addProperty("cull",cull);j.addProperty("front",front);j.addProperty("provoking",provoking);return j;
    }
    static void controlledState() {
        for(int flag:FLAGS)glDisable(flag);
        for(int i=0;i<glGetInteger(GL_MAX_CLIP_DISTANCES);i++)glDisable(GL_CLIP_DISTANCE0+i);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
        for(int pixel:PIXELS)glPixelStorei(pixel,pixel==GL_PACK_ALIGNMENT||pixel==GL_UNPACK_ALIGNMENT?1:0);
        for(int i=0;i<7;i++)glBindSampler(i,0);
        glDepthRange(0,1);glPolygonMode(GL_FRONT_AND_BACK,GL_FILL);
    }
    private static void enabled(int flag,boolean value){if(value)glEnable(flag);else glDisable(flag);}
    @Override public void close() {
        if(closed)return;closed=true;
        glBindTransformFeedback(GL_TRANSFORM_FEEDBACK,bindings[4]);glBindBuffer(GL_TRANSFORM_FEEDBACK_BUFFER,bindings[5]);
        glBindVertexArray(bindings[1]);glBindBuffer(GL_ARRAY_BUFFER,bindings[2]);glBindBuffer(GL_TEXTURE_BUFFER,bindings[3]);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,bindings[6]);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,bindings[7]);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,bindings[8]);glBindFramebuffer(GL_READ_FRAMEBUFFER,bindings[9]);
        for(int i=0;i<7;i++){glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,textures[i][0]);glBindTexture(GL_TEXTURE_BUFFER,textures[i][1]);glBindSampler(i,textures[i][2]);}glActiveTexture(bindings[10]);
        for(int i=0;i<FLAGS.length;i++)enabled(FLAGS[i],flags[i]);
        for(int i=0;i<clip.length;i++)enabled(GL_CLIP_DISTANCE0+i,clip[i]);
        for(int i=0;i<blend.length;i++){if(blend[i])glEnablei(GL_BLEND,i);else glDisablei(GL_BLEND,i);glColorMaski(i,masks[i][0]!=0,masks[i][1]!=0,masks[i][2]!=0,masks[i][3]!=0);}
        for(int i=0;i<PIXELS.length;i++)glPixelStorei(PIXELS[i],pixels[i]);
        glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);glDepthRange(depthRange[0],depthRange[1]);glDepthMask(depthMask);glDepthFunc(depthFunc);glCullFace(cull);glFrontFace(front);glProvokingVertex(provoking);
        glClearDepth(clearDepth);
        glPolygonMode(GL_FRONT_AND_BACK,polygon[0]);
        glUseProgram(bindings[0]);
    }
}
