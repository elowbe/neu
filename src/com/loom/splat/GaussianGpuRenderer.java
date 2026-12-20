package com.loom.splat;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL31.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.*;
import java.nio.*;
import org.lwjgl.system.MemoryUtil;
import com.loom.GLContextManager;
import com.loom.gpu.Shader;

/** GPU covariance projection, SH shading and alpha blending. CPU depth sorting on camera changes. */
public final class GaussianGpuRenderer implements AutoCloseable {
    private final GaussianPly model;
    private final int[] order;
    private final float[] depths;
    private final double[] distancesSquared;
    private final double[] center=new double[3];
    private final double maxDistanceSquared;
    private int visibleCount;
    private int program, vao, dataBuffer, dataTexture, orderBuffer, orderTexture, framebuffer, colorTexture;
    private int width, height;
    private IntBuffer readback;
    private boolean closed;
    private String backend;
    public GaussianGpuRenderer(GaussianPly model) {
        this.model=model;
        order=new int[model.count]; depths=new float[model.count];
        distancesSquared=new double[model.count];
        // The orbit pivot is the normalized origin, or the training camera's scene-depth target.
        if(model.camera!=null) {
            GaussianCamera c=model.camera;
            for(int a=0;a<3;a++) center[a]=-(c.rotation[a*3]*(double)c.translation[0]
                    +c.rotation[a*3+1]*(double)c.translation[1]
                    +c.rotation[a*3+2]*((double)c.translation[2]+c.distance));
        }
        double farthest=0;
        for(int i=0;i<model.count;i++) {
            int b=i*GaussianPly.STRIDE;
            double x=model.data[b]-center[0],y=model.data[b+1]-center[1],z=model.data[b+2]-center[2];
            distancesSquared[i]=x*x+y*y+z*z;farthest=Math.max(farthest,distancesSquared[i]);
        }
        maxDistanceSquared=farthest;
        GLContextManager.ensureContext();
        try {
            backend="OpenGL / "+glGetString(GL_RENDERER);
            if((long)model.count*15>glGetInteger(GL_MAX_TEXTURE_BUFFER_SIZE)) throw new IllegalArgumentException("Splat exceeds this GPU's texture-buffer limit");
            program=Shader.link(shaderSource("gaussian.vert"), shaderSource("gaussian.frag")); vao=glGenVertexArrays();
            dataBuffer=glGenBuffers(); glBindBuffer(GL_TEXTURE_BUFFER,dataBuffer);
            glBufferData(GL_TEXTURE_BUFFER,model.data,GL_STATIC_DRAW);
            dataTexture=glGenTextures(); glBindTexture(GL_TEXTURE_BUFFER,dataTexture); glTexBuffer(GL_TEXTURE_BUFFER,GL_RGBA32F,dataBuffer);
            orderBuffer=glGenBuffers(); glBindBuffer(GL_TEXTURE_BUFFER,orderBuffer);
            glBufferData(GL_TEXTURE_BUFFER,(long)model.count*4,GL_DYNAMIC_DRAW);
            orderTexture=glGenTextures(); glBindTexture(GL_TEXTURE_BUFFER,orderTexture); glTexBuffer(GL_TEXTURE_BUFFER,GL_R32I,orderBuffer);
        } catch (RuntimeException|LinkageError e) { close(); throw e; }
    }
    public String backend() { return backend; }
    public int getVisibleCount() { return visibleCount; }
    public BufferedImage render(int width,int height,double pitch,double yaw,double zoom) {
        return render(width,height,pitch,yaw,zoom,1);
    }
    /** Cull centers outside this fraction (0..1) of the maximum distance from the orbit pivot. */
    public BufferedImage render(int width,int height,double pitch,double yaw,double zoom,double cullRadius) {
        return render(width,height,pitch,yaw,zoom,cullRadius,false,false,false);
    }
    /** Reflect model axes about the orbit pivot before applying the camera transform. */
    public BufferedImage render(int width,int height,double pitch,double yaw,double zoom,double cullRadius,
            boolean flipX,boolean flipY,boolean flipZ) {
        if(closed) throw new IllegalStateException("Renderer is closed");
        if(!Double.isFinite(cullRadius)||cullRadius<0||cullRadius>1) throw new IllegalArgumentException("Cull radius must be from 0 to 1");
        if(width<16||height<16||width>4096||height>4096||!Double.isFinite(zoom)||zoom<.1||zoom>20
                || !Double.isFinite(pitch)||!Double.isFinite(yaw)) throw new IllegalArgumentException("Invalid viewer dimensions/camera");
        resize(width,height);
        float cx=(float)Math.cos(pitch),sx=(float)Math.sin(pitch),cy=(float)Math.cos(yaw),sy=(float)Math.sin(yaw);
        // Rx * Ry, column major.
        float[] rotation={cy,sx*sy,-cx*sy, 0,cx,sx, sy,-sx*cy,cx*cy};
        float[] translation={0,0,(float)(-3.5/zoom)};
        float fx=height*.9f,fy=fx,px=0,py=0;
        if(model.camera!=null) {
            GaussianCamera camera=model.camera;
            float[] combined=new float[9];
            for(int c=0;c<3;c++)for(int r=0;r<3;r++)for(int k=0;k<3;k++)combined[c*3+r]+=rotation[k*3+r]*camera.rotation[c*3+k];
            for(int r=0;r<3;r++) translation[r]=rotation[r]*camera.translation[0]+rotation[3+r]*camera.translation[1]
                    +rotation[6+r]*(camera.translation[2]+camera.distance);
            translation[2]-=camera.distance/(float)zoom;
            rotation=combined;
            float fit=Math.min(width/camera.imageWidth,height/camera.imageHeight);
            fx=camera.focalX*fit;fy=camera.focalY*fit;
            px=(camera.centerX-camera.imageWidth/2)*fit;py=(camera.imageHeight/2-camera.centerY)*fit;
        }
        boolean[] flips={flipX,flipY,flipZ};
        for(int axis=0;axis<3;axis++) if(flips[axis]) for(int row=0;row<3;row++) {
            int index=axis*3+row;
            translation[row]+=(float)(2*rotation[index]*center[axis]);
            rotation[index]=-rotation[index];
        }
        visibleCount=0;
        double cutoff=maxDistanceSquared*cullRadius*cullRadius;
        for(int i=0;i<model.count;i++) {
            if(distancesSquared[i]>cutoff) continue;
            order[visibleCount++]=i; int base=i*GaussianPly.STRIDE;
            depths[i]=rotation[2]*model.data[base]+rotation[5]*model.data[base+1]+rotation[8]*model.data[base+2];
        }
        sort(0,visibleCount-1); // Ascending camera Z: back to front.
        glBindBuffer(GL_TEXTURE_BUFFER,orderBuffer); glBufferSubData(GL_TEXTURE_BUFFER,0,order);
        glBindFramebuffer(GL_FRAMEBUFFER,framebuffer); glViewport(0,0,width,height);
        glClearColor(.04f,.05f,.07f,1); glClear(GL_COLOR_BUFFER_BIT);
        glDisable(GL_DEPTH_TEST); glDisable(GL_CULL_FACE); glEnable(GL_BLEND);
        glBlendFuncSeparate(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA,GL_ONE,GL_ONE_MINUS_SRC_ALPHA);
        glUseProgram(program); glBindVertexArray(vao);
        glUniformMatrix3fv(glGetUniformLocation(program,"rotation"),false,rotation);
        glUniform2f(glGetUniformLocation(program,"viewport"),width,height);
        glUniform3fv(glGetUniformLocation(program,"translation"),translation);
        glUniform2f(glGetUniformLocation(program,"focal"),fx,fy);
        glUniform2f(glGetUniformLocation(program,"principal"),px,py);
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_BUFFER,dataTexture); glUniform1i(glGetUniformLocation(program,"splats"),0);
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_BUFFER,orderTexture); glUniform1i(glGetUniformLocation(program,"order"),1);
        glDrawArraysInstanced(GL_TRIANGLE_STRIP,0,4,visibleCount);
        glReadPixels(0,0,width,height,GL_BGRA,GL_UNSIGNED_INT_8_8_8_8_REV,readback);
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)image.getRaster().getDataBuffer()).getData();
        for(int y=0;y<height;y++) readback.get((height-1-y)*width,pixels,y*width,width);
        glBindFramebuffer(GL_FRAMEBUFFER,0); glBindVertexArray(0); glUseProgram(0); glActiveTexture(GL_TEXTURE0);
        int error=glGetError();
        if(error!=GL_NO_ERROR) throw new IllegalStateException("Gaussian GPU error: 0x"+Integer.toHexString(error));
        return image;
    }
    private void sort(int lo,int hi) {
        // Balanced partition even for equal depths; bounded recursion by recursing on the smaller side.
        while(lo<hi) {
            int i=lo,j=hi; float pivot=depths[order[(lo+hi)>>>1]];
            while(i<=j) {
                while(depths[order[i]]<pivot) i++;
                while(depths[order[j]]>pivot) j--;
                if(i<=j) { int t=order[i]; order[i++]=order[j]; order[j--]=t; }
            }
            if(j-lo<hi-i) { if(lo<j) sort(lo,j); lo=i; } else { if(i<hi) sort(i,hi); hi=j; }
        }
    }
    private void resize(int w,int h) {
        if(w==width&&h==height) return;
        releaseFrame(); width=w;height=h;
        framebuffer=glGenFramebuffers(); glBindFramebuffer(GL_FRAMEBUFFER,framebuffer);
        colorTexture=glGenTextures(); glBindTexture(GL_TEXTURE_2D,colorTexture);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,w,h,0,GL_RGBA,GL_UNSIGNED_BYTE,(ByteBuffer)null);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST); glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,colorTexture,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("Cannot create Gaussian framebuffer");
        readback=MemoryUtil.memAllocInt(w*h);
    }
    private static String shaderSource(String resource) {
        try(var input=GaussianGpuRenderer.class.getResourceAsStream(resource)) {
            if(input==null) throw new IOException("Missing shader "+resource);
            return new String(input.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
        } catch(IOException e) { throw new IllegalStateException(e); }
    }
    private void releaseFrame() {
        if(framebuffer!=0) glDeleteFramebuffers(framebuffer);
        if(colorTexture!=0) glDeleteTextures(colorTexture);
        if(readback!=null) MemoryUtil.memFree(readback);
        framebuffer=colorTexture=0; readback=null;
    }
    @Override public void close() {
        if(closed) return; closed=true;
        releaseFrame();
        if(program!=0) glDeleteProgram(program);
        if(vao!=0) glDeleteVertexArrays(vao);
        if(dataTexture!=0) glDeleteTextures(dataTexture);
        if(orderTexture!=0) glDeleteTextures(orderTexture);
        if(dataBuffer!=0) glDeleteBuffers(dataBuffer);
        if(orderBuffer!=0) glDeleteBuffers(orderBuffer);
    }
}
