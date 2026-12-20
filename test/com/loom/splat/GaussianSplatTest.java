package com.loom.splat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import com.loom.GLContextManager;
import com.loom.graph.*;
import com.loom.graph.nodes.*;

/** Standalone regression suite. Pass --gpu to exercise a real OpenGL context. */
public final class GaussianSplatTest {
    static final String[] PROPS={"x","y","z","opacity","scale_0","scale_1","scale_2","rot_0","rot_1","rot_2","rot_3","f_dc_0","f_dc_1","f_dc_2"};
    static String header(String format,int count) {
        String s="ply\nformat "+format+" 1.0\nelement vertex "+count+"\n";
        for(String prop:PROPS) s+="property float "+prop+"\n";
        return s+="end_header\n";
    }
    static void check(boolean value,String message) {if(!value) throw new AssertionError(message);}
    static void fail(Path file,int limit) throws Exception {try {GaussianPly.load(file,limit);throw new AssertionError("Expected rejection");}catch(IOException expected) {}}
    @Tag("external")
    @Test
    void regression() throws Exception {
        main(new String[] {});
    }

    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory("gaussian-regression-");
        float[][] rows={{-.4f,0,0,3,-1,-3,-3,1,0,0,0,1.7f,-1.7f,-1.7f},{.4f,.2f,.4f,2,-2,-2,-2,1,0,0,0,-1.7f,-1.7f,1.7f}};
        Path ascii=root.resolve("scene.ply");
        String text=header("ascii",2);
        for(float[] row:rows) {for(float v:row) text+=v+" ";text+="\n";}
        Files.writeString(ascii,text);
        GaussianPly expected=GaussianPly.load(ascii,2);
        check(expected.count==2,"ASCII count");
        check(expected.data[4]>expected.data[5]*20,"Anisotropic covariance");
        for(ByteOrder order:List.of(ByteOrder.LITTLE_ENDIAN,ByteOrder.BIG_ENDIAN)) {
            ByteArrayOutputStream output=new ByteArrayOutputStream();
            output.write(header(order==ByteOrder.LITTLE_ENDIAN?"binary_little_endian":"binary_big_endian",2).getBytes());
            ByteBuffer buffer=ByteBuffer.allocate(rows.length*PROPS.length*4).order(order);
            for(float[] row:rows) for(float v:row) buffer.putFloat(v);
            output.write(buffer.array());Path file=root.resolve("binary.ply");Files.write(file,output.toByteArray());
            check(Arrays.equals(expected.data,GaussianPly.load(file,2).data),"Binary endian parsing matches ASCII");
            Files.write(file,Arrays.copyOf(output.toByteArray(),output.size()-1));fail(file,2);
        }
        fail(ascii,1);
        Path bad=root.resolve("bad.ply");Files.writeString(bad,text.replace("property float opacity","property float density"));fail(bad,2);
        Files.writeString(bad,text.replace("-0.4 ","NaN "));fail(bad,2);
        Path tool=root.resolve("fake tool");Files.writeString(tool,"#!/bin/sh\necho tool-failed\nexit 7\n");tool.toFile().setExecutable(true);
        try {SplatTools.run(List.of(tool.toString()),root,root.resolve("failure.log"),3,()->false,Map.of());throw new AssertionError("Exit failure");}
        catch(IOException e) {check(e.getMessage().contains("tool-failed"),"Process diagnostics");}
        Files.writeString(tool,"#!/bin/sh\nexec sleep 20\n");
        long start=System.nanoTime();
        try {SplatTools.run(List.of(tool.toString()),root,root.resolve("timeout.log"),1,()->false,Map.of());throw new AssertionError("Timeout");}
        catch(IOException e) {check(e.getMessage().contains("timed out"),"Timeout diagnostics");}
        check(System.nanoTime()-start<5_000_000_000L,"Timeout terminates promptly");
        start=System.nanoTime(); final long started=start;
        try {SplatTools.run(List.of(tool.toString()),root,root.resolve("cancel.log"),30,()->System.nanoTime()-started>300_000_000L,Map.of());throw new AssertionError("Cancellation");}
        catch(InterruptedException expectedCancel) {}
        VideoFramesToDirectoryNode video=new VideoFramesToDirectoryNode(new Graph());
        video.setAttributeValue("images-directory","stale");video.execute();
        check(video.getAttribute("images-directory").getValue()==null,"Failure clears stale output");
        check(Boolean.FALSE.equals(video.getAttribute("success").getValue()),"Failure status");
        java.util.List<BufferedImage> videoFrames=List.of(new BufferedImage(12,10,BufferedImage.TYPE_INT_RGB),new BufferedImage(12,10,BufferedImage.TYPE_INT_RGB));
        com.jinteractive.media.Video edited=new com.jinteractive.media.Video(videoFrames,null,12,null,12,10,2.0/12);
        edited.trimVideo(1,1);edited.resize(8,6);
        video.setAttributeValue("video",edited);video.setAttributeValue("video-path","nonexistent-path-must-not-override-video");
        video.setAttributeValue("output-directory",root.toString());video.execute();
        check(Boolean.TRUE.equals(video.getAttribute("success").getValue()),"Video input takes priority");
        check(((Number)video.getAttribute("frame-count").getValue()).intValue()==1,"Trimmed video count");
        BufferedImage saved=ImageIO.read(Path.of(video.getAttribute("images-directory").getValue().toString()).resolve("frame_00000001.png").toFile());
        check(saved.getWidth()==8&&saved.getHeight()==6,"Video resize preserved");
        check(SplatTools.option("--total-steps", "total-train-iters", "total-steps").equals("--total-steps"),"Legacy Brush flags");
        check(SplatTools.option("--FeatureExtraction.use_gpu", "FeatureExtraction.use_gpu", "SiftExtraction.use_gpu").equals("--FeatureExtraction.use_gpu"),"Modern COLMAP flags");
        check(com.loom.NodeLoader.findNodeClass("BrushAppNode")==BrushAppNode.class,"Runtime discovery");
        if(Arrays.asList(args).contains("--gpu")) {
            try(GaussianGpuRenderer renderer=new GaussianGpuRenderer(expected)) {
                BufferedImage a=renderer.render(400,300,0,0,1),b=renderer.render(400,300,.4,.8,1);
                int changed=0,colored=0;
                for(int y=0;y<300;y++) for(int x=0;x<400;x++) {
                    if(a.getRGB(x,y)!=b.getRGB(x,y)) changed++;
                    if((a.getRGB(x,y)&0xffffff)!=0x0a0d12) colored++;
                }
                check(changed>100,"Orbit changes GPU image");check(colored>100,"GPU emits visible Gaussian pixels");
                check(renderer.render(200,200,0,0,1).getWidth()==200,"Framebuffer resize");
                BufferedImage empty=renderer.render(400,300,0,0,1,0);
                check(renderer.getVisibleCount()==0,"Zero radius removes every off-center splat");
                for(int y=0;y<300;y++)for(int x=0;x<400;x++)check(empty.getRGB(x,y)==empty.getRGB(0,0),"Fully culled frame is empty");
                BufferedImage restored=renderer.render(400,300,0,0,1,1);
                check(renderer.getVisibleCount()==expected.count,"Full radius restores every splat");
                for(int y=0;y<300;y++)for(int x=0;x<400;x++)check(a.getRGB(x,y)==restored.getRGB(x,y),"Restoring radius preserves original rendering");
                ImageIO.write(a,"png",root.resolve("gpu.png").toFile());
                System.out.println(renderer.backend()+"; preview "+root.resolve("gpu.png"));
            } finally {GLContextManager.cleanupThread();}
            // An offscreen Gaussian close to the eye must not stretch over the visible subject.
            Path outlier=root.resolve("outlier.ply");
            Files.writeString(outlier,text.replace("element vertex 2","element vertex 3")+"0 0 0 3 -1 -1 -1 1 0 0 0 1 1 1\n");
            GaussianPly withOutlier=GaussianPly.load(outlier,3);
            System.arraycopy(expected.data,0,withOutlier.data,0,expected.data.length);
            int base=2*GaussianPly.STRIDE;Arrays.fill(withOutlier.data,base,withOutlier.data.length,0);
            withOutlier.data[base]=100;withOutlier.data[base+2]=3.49f;withOutlier.data[base+3]=.99f;
            withOutlier.data[base+4]=withOutlier.data[base+5]=.000001f;withOutlier.data[base+6]=400;
            BufferedImage reference,actual;
            try(GaussianGpuRenderer renderer=new GaussianGpuRenderer(expected)){reference=renderer.render(400,300,0,0,1);}
            try(GaussianGpuRenderer renderer=new GaussianGpuRenderer(withOutlier)){actual=renderer.render(400,300,0,0,1);}
            finally {GLContextManager.cleanupThread();}
            for(int y=0;y<300;y++)for(int x=0;x<400;x++)check(reference.getRGB(x,y)==actual.getRGB(x,y),"Offscreen perspective covariance must stay bounded");
            GaussianPly radial=GaussianPly.load(outlier,3);
            for(int i=0;i<3;i++)Arrays.fill(radial.data,i*GaussianPly.STRIDE,i*GaussianPly.STRIDE+3,0);
            radial.data[0]=-2;radial.data[2*GaussianPly.STRIDE]=1;
            checkRadius(radial);
            // Identity COLMAP camera at (0,0,-4) targets the scene center at median depth 4.
            Files.writeString(GaussianCamera.sidecar(outlier),"{\"quaternion\":[1,0,0,0],\"translation\":[0,0,4],\"fx\":300,\"fy\":300,\"cx\":200,\"cy\":150,\"width\":400,\"height\":300}");
            GaussianPly training=GaussianPly.load(outlier,3);
            GaussianCamera c=training.camera;
            double[] pivot=new double[3];
            for(int a=0;a<3;a++)pivot[a]=-(c.rotation[a*3]*(double)c.translation[0]+c.rotation[a*3+1]*(double)c.translation[1]
                    +c.rotation[a*3+2]*((double)c.translation[2]+c.distance));
            for(int i=0;i<3;i++)for(int a=0;a<3;a++)training.data[i*GaussianPly.STRIDE+a]=(float)pivot[a];
            training.data[0]-=2;training.data[2*GaussianPly.STRIDE]+=1;
            checkRadius(training);
            checkFlips(ascii);
            checkFlips(outlier);
            checkDisplay(ascii);
        }
        System.out.println("Gaussian regression checks passed: "+root);
    }
    private static void checkRadius(GaussianPly model) {
        try(GaussianGpuRenderer renderer=new GaussianGpuRenderer(model)) {
            renderer.render(200,200,0,0,1,.5);
            check(renderer.getVisibleCount()==2,"Radius retains the center and boundary, culls the outlier");
            renderer.render(200,200,.4,.8,2,.5);
            check(renderer.getVisibleCount()==2,"Orbit and zoom preserve radial culling");
            renderer.render(200,200,.4,.8,2,.5,true,true,true);
            check(renderer.getVisibleCount()==2,"Axis flips preserve radial culling");
            renderer.render(200,200,0,0,1,.49);
            check(renderer.getVisibleCount()==1,"Reducing radius excludes the previous boundary");
            renderer.render(200,200,0,0,1,1);
            check(renderer.getVisibleCount()==3,"Full radius restores the outlier");
        } finally {GLContextManager.cleanupThread();}
    }
    private static void checkFlips(Path ply) throws Exception {
        GaussianPly source=GaussianPly.load(ply,3);
        // Include tilted covariance and directional color to catch position-only reflections.
        for(int b=0;b<source.data.length;b+=GaussianPly.STRIDE) {
            source.data[b+7]=.2f*(float)Math.sqrt(source.data[b+4]*source.data[b+5]);
            source.data[b+8]=.2f*(float)Math.sqrt(source.data[b+4]*source.data[b+6]);
            source.data[b+9]=.2f*(float)Math.sqrt(source.data[b+5]*source.data[b+6]);
            for(int k=15;k<24;k++)source.data[b+k]=.25f;
        }
        double[] center=new double[3];
        GaussianCamera camera=source.camera;
        if(camera!=null) for(int a=0;a<3;a++)center[a]=-(camera.rotation[a*3]*(double)camera.translation[0]
                +camera.rotation[a*3+1]*(double)camera.translation[1]+camera.rotation[a*3+2]*((double)camera.translation[2]+camera.distance));
        try(GaussianGpuRenderer renderer=new GaussianGpuRenderer(source)) {
            BufferedImage original=renderer.render(240,180,.3,.5,1);
            for(int mask=1;mask<8;mask++) {
                int[] sign={(mask&1)==0?1:-1,(mask&2)==0?1:-1,(mask&4)==0?1:-1};
                GaussianPly reflected=GaussianPly.load(ply,3);
                System.arraycopy(source.data,0,reflected.data,0,source.data.length);
                for(int b=0;b<reflected.data.length;b+=GaussianPly.STRIDE) {
                    for(int a=0;a<3;a++)reflected.data[b+a]=(float)(center[a]+sign[a]*(source.data[b+a]-center[a]));
                    reflected.data[b+7]*=sign[0]*sign[1];reflected.data[b+8]*=sign[0]*sign[2];reflected.data[b+9]*=sign[1]*sign[2];
                    for(int channel=0;channel<3;channel++) {
                        reflected.data[b+15+channel]*=sign[1];reflected.data[b+18+channel]*=sign[2];reflected.data[b+21+channel]*=sign[0];
                    }
                }
                BufferedImage actual=renderer.render(240,180,.3,.5,1,1,sign[0]<0,sign[1]<0,sign[2]<0);
                try(GaussianGpuRenderer reference=new GaussianGpuRenderer(reflected)) {
                    BufferedImage expected=reference.render(240,180,.3,.5,1);
                    int changed=0;
                    for(int y=0;y<180;y++)for(int x=0;x<240;x++) {
                        int a=actual.getRGB(x,y),e=expected.getRGB(x,y);
                        if(a!=original.getRGB(x,y))changed++;
                        for(int shift=0;shift<24;shift+=8)check(Math.abs(((a>>shift)&255)-((e>>shift)&255))<=2,"Flip matches reflected geometry, covariance and SH color: "+mask);
                    }
                    check(changed>100,"Flips visibly change the model: "+mask);
                }
            }
            BufferedImage restored=renderer.render(240,180,.3,.5,1);
            for(int y=0;y<180;y++)for(int x=0;x<240;x++)check(original.getRGB(x,y)==restored.getRGB(x,y),"Unchecking flips restores original rendering");
        } finally {GLContextManager.cleanupThread();}
    }
    private static void checkDisplay(Path ply) throws Exception {
        com.jinteractive.main.GraphicsPanel[] panel=new com.jinteractive.main.GraphicsPanel[1];
        GaussianSplatDisplay[] display=new GaussianSplatDisplay[1];
        int[] listeners=new int[2];
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            panel[0]=new com.jinteractive.main.GraphicsPanel(60) {
                @Override public void init() {}
                @Override public void drawGui(java.awt.Graphics2D g) {}
                @Override public void draw(java.awt.Graphics2D g) {}
                @Override public void update(float delta) {}
                @Override public void onMouseDrag(com.jinteractive.main.ButtonType button) {}
            };
            listeners[0]=panel[0].getMouseListeners().length;listeners[1]=panel[0].getMouseMotionListeners().length;
            display[0]=new GaussianSplatDisplay(panel[0],400,300,2);
            check(panel[0].getDisplays().size()==1,"Slider is integrated into the viewer, without a separate display");
            check(display[0].bounds.getHeight()==300,"Controls fit inside the configured viewer height");
            display[0].bounds.position=new com.jinteractive.math.Vector2D(50,30);
            display[0].getCamera().zoom=2;
        });
        try {
            display[0].setValue(ply);
            awaitCount(display[0],2);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_PRESSED,16,246);
            });
            awaitCount(display[0],0);
            check(display[0].getCullRadius()==0,"Slider updates the worker's cull radius");
            check(Arrays.equals(display[0].getRotation(),new double[]{0,0}),"Slider leaves orbit unchanged");
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_DRAGGED,450,246);
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_RELEASED,450,246);
            });
            awaitCount(display[0],2);
            check(display[0].getSplatCount()==2,"Culling preserves the loaded splat count");
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                check(Arrays.equals(display[0].getFlips(),new boolean[3]),"Flip checkboxes start unchecked");
                for(int axis=0;axis<3;axis++) {
                    sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_PRESSED,24+axis*368/3,278);
                    sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_DRAGGED,16,246);
                    sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_RELEASED,16,246);
                    boolean[] states=display[0].getFlips();
                    for(int a=0;a<3;a++)check(states[a]==(a<=axis),"Each checkbox toggles only its axis");
                    check(display[0].getCullRadius()==1,"Checkbox clicks do not drag the radius slider");
                    check(Arrays.equals(display[0].getRotation(),new double[]{0,0}),"Checkbox clicks do not orbit");
                }
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_PRESSED,24,278);
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_RELEASED,24,278);
                check(Arrays.equals(display[0].getFlips(),new boolean[]{false,true,true}),"Clicking a checked box clears it");
            });
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_DRAGGED,16,246);
                check(display[0].getCullRadius()==1,"Release stops slider dragging");
                display[0].setEnabled(false);
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_PRESSED,16,246);
                check(display[0].getCullRadius()==1,"Disabled slider ignores clicks");
                sendMouse(display[0],java.awt.event.MouseEvent.MOUSE_PRESSED,24,278);
                check(!display[0].getFlips()[0],"Disabled flip checkbox ignores clicks");
                display[0].setEnabled(true);
            });
            BufferedImage image=new BufferedImage(400,300,BufferedImage.TYPE_INT_ARGB);
            javax.swing.SwingUtilities.invokeAndWait(() -> {
                java.awt.Graphics2D g=image.createGraphics();
                try {display[0].draw(g);} finally {g.dispose();}
            });
            check(image.getRGB(200,246)==com.loom.gui.LoomUiTheme.ACCENT.getRGB(),"Viewer draw includes the slider track");
            ImageIO.write(image,"png",ply.resolveSibling("viewer-controls.png").toFile());
        } finally {
            javax.swing.SwingUtilities.invokeAndWait(display[0]::destroy);
            check(panel[0].getMouseListeners().length==listeners[0]&&panel[0].getMouseMotionListeners().length==listeners[1],
                    "Destroying the viewer releases its interaction listeners");
        }
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            UiGaussianSplatNode node=new UiGaussianSplatNode(new Graph());
            for(String axis:List.of("x","y","z"))check(Boolean.FALSE.equals(node.getAttribute("flip-"+axis).getValue()),"Node flip defaults are false");
            node.setAttributeValue("camera",panel[0].getCamera(1));
            node.setAttributeValue("flip-x",true);node.setAttributeValue("flip-z",true);
            node.execute();
            check(Arrays.equals(((GaussianSplatDisplay)node.getUIOutput()).getFlips(),new boolean[]{true,false,true}),"Node terminals initialize checkbox states");
        });
    }
    private static void sendMouse(GaussianSplatDisplay display,int type,int x,int y) {
        com.jinteractive.gui.Display.setHovered(display);
        com.jinteractive.math.Vector2D screen=display.getCamera().worldToScreen(display.bounds.position.add(new com.jinteractive.math.Vector2D(x,y)));
        java.awt.event.MouseEvent event=new java.awt.event.MouseEvent(display.graphicsPanel,type,System.currentTimeMillis(),0,
                Math.round(screen.x),Math.round(screen.y),Math.round(screen.x),Math.round(screen.y),1,false,java.awt.event.MouseEvent.BUTTON1);
        if(type==java.awt.event.MouseEvent.MOUSE_DRAGGED) {
            for(var listener:display.graphicsPanel.getMouseMotionListeners())listener.mouseDragged(event);
        } else for(var listener:display.graphicsPanel.getMouseListeners()) {
            if(type==java.awt.event.MouseEvent.MOUSE_PRESSED)listener.mousePressed(event);else listener.mouseReleased(event);
        }
    }
    private static void awaitCount(GaussianSplatDisplay display,int count) throws Exception {
        long deadline=System.nanoTime()+10_000_000_000L;
        while(!display.isReady()||display.getVisibleSplatCount()!=count) {
            check(display.getError().isBlank(),"Display renderer failed: "+display.getError());
            check(System.nanoTime()<deadline,"Timed out waiting for the display's culled frame");
            Thread.sleep(10);
        }
    }
}
