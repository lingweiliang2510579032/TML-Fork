package com.example.taczmeshloader.render;
import org.lwjgl.opengl.*;
/** One independent scene snapshot per active gun pass. Disabled callers never enter GL. */
public final class SurfaceSceneSnapshot implements AutoCloseable {
    private int fbo,color,depth,width,height,format;
    public long copies,allocations;
    public int color(){return color;} public int depth(){return depth;}
    public boolean capture(int[] viewport) {
        int draw=GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int read=GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING),readBuffer=GL11.glGetInteger(GL11.GL_READ_BUFFER);
        int active=GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE),bound=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int rb=GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING),unpack=GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean scissor=GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);int sourceReadBuffer=-1;
        try {
            if(draw==0||viewport[2]<=0||viewport[3]<=0||GL11.glGetInteger(GL13.GL_SAMPLES)!=0)return false;
            int type=GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int object=GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            int internal;
            if(object==0)return false;
            if(type==GL11.GL_TEXTURE){
                if(GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE)!=0)return false;
                int level=GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_DEPTH_ATTACHMENT,GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,object);internal=GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D,level,GL11.GL_TEXTURE_INTERNAL_FORMAT);
            }else if(type==GL30.GL_RENDERBUFFER){GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,object);internal=GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER,GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);}
            else return false;
            if(internal!=GL14.GL_DEPTH_COMPONENT16&&internal!=GL14.GL_DEPTH_COMPONENT24&&internal!=GL30.GL_DEPTH_COMPONENT32F&&internal!=GL30.GL_DEPTH24_STENCIL8&&internal!=GL30.GL_DEPTH32F_STENCIL8)return false;
            int sourceBuffer=GL11.glGetInteger(GL20.GL_DRAW_BUFFER0);if(sourceBuffer==GL11.GL_NONE)return false;
            ensure(viewport[2],viewport[3],internal);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,draw);sourceReadBuffer=GL11.glGetInteger(GL11.GL_READ_BUFFER);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            boolean colorOk = FramebufferCompatLayer.copyColorChecked(draw, sourceBuffer, fbo, GL30.GL_COLOR_ATTACHMENT0,
                    viewport[0], viewport[1], viewport[0]+width, viewport[1]+height, width, height, "SurfaceSceneSnapshot");
            boolean depthOk = FramebufferCompatLayer.blitDepthChecked(draw, fbo,
                    viewport[0], viewport[1], viewport[0]+width, viewport[1]+height, 0, 0, width, height, "SurfaceSceneSnapshot");
            if (!colorOk || !depthOk) return false;
            copies++;return true;
        }finally{
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,draw);
            if(sourceReadBuffer>=0){GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,draw);GL11.glReadBuffer(sourceReadBuffer);}
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);GL11.glReadBuffer(readBuffer);
            SurfaceGlState.safeBindTexture2D(bound);GL13.glActiveTexture(active);GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER,rb);GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER,unpack);
            if(scissor)GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }
    private void ensure(int w,int h,int depthFormat){
        if(fbo!=0&&w==width&&h==height&&format==depthFormat)return;
        close();width=w;height=h;format=depthFormat;
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER,0);
        fbo=GL30.glGenFramebuffers();color=texture(GL11.GL_RGBA8,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE);
        boolean packed=depthFormat==GL30.GL_DEPTH24_STENCIL8||depthFormat==GL30.GL_DEPTH32F_STENCIL8;
        depth=texture(depthFormat,packed?GL30.GL_DEPTH_STENCIL:GL11.GL_DEPTH_COMPONENT,packed?(depthFormat==GL30.GL_DEPTH32F_STENCIL8?GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV:GL30.GL_UNSIGNED_INT_24_8):GL11.GL_FLOAT);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER,fbo);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER,GL30.GL_COLOR_ATTACHMENT0,GL11.GL_TEXTURE_2D,color,0);
        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER,packed?GL30.GL_DEPTH_STENCIL_ATTACHMENT:GL30.GL_DEPTH_ATTACHMENT,GL11.GL_TEXTURE_2D,depth,0);
        if(GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER)!=GL30.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Surface scene framebuffer incomplete");
        allocations++;
    }
    private int texture(int internal,int dataFormat,int dataType){
        int id=GL11.glGenTextures();GL11.glBindTexture(GL11.GL_TEXTURE_2D,id);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_S,GL12.GL_CLAMP_TO_EDGE);GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_WRAP_T,GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D,0,internal,width,height,0,dataFormat,dataType,(java.nio.ByteBuffer)null);return id;
    }
    public void close(){if(fbo!=0)GL30.glDeleteFramebuffers(fbo);if(color!=0)GL11.glDeleteTextures(color);if(depth!=0)GL11.glDeleteTextures(depth);fbo=color=depth=0;}
}
