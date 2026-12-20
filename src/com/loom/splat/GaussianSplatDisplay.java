package com.loom.splat;

import com.jinteractive.gui.*;
import com.jinteractive.main.*;
import com.jinteractive.math.Vector2D;
import com.loom.GLContextManager;
import com.loom.gui.LoomUiTheme;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.concurrent.*;

/** Embedded Neu/Loom display; file IO and GL resources belong to one worker. */
public final class GaussianSplatDisplay extends Display implements ValuableDisplay {
    private static final long serialVersionUID=1L;
    private static final int CONTROLS_HEIGHT=96;
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r -> { Thread t=new Thread(r,"GaussianSplat-GPU");t.setDaemon(true);return t; });
    private final int width,previewHeight,maxSplats;
    private final MouseAdapter mouse;
    private volatile BufferedImage frame;
    private volatile String error="",backend="";
    private volatile int count,visibleCount;
    private volatile boolean closed;
    private String path="";
    private double pitch,yaw,zoom=1,cullRadius=1;
    private long revision;
    private boolean dirty,queued,replace,dragging,sliding;
    private boolean flipX,flipY,flipZ;
    private int mouseX,mouseY;
    private GaussianGpuRenderer renderer;

    public GaussianSplatDisplay(GraphicsPanel panel,int width,int height,int maxSplats) {
        super(panel,panel.getCamera(1),new Box(0,0,width,checkedHeight(height)));
        this.width=width;this.previewHeight=height-CONTROLS_HEIGHT;this.maxSplats=maxSplats;movable=false;
        mouse=new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { synchronized(GaussianSplatDisplay.this) {
                if(closed||!isHovered()||!isEnabled()||!isEffectivelyVisible()||e.getButton()!=MouseEvent.BUTTON1) return;
                Vector2D local=localMouse(e);
                if(local.x<0||local.x>=width||local.y<0||local.y>=bounds.size.y) return;
                if(local.y>=previewHeight) {
                    dragging=sliding=false;
                    for(int axis=0;axis<3;axis++) if(flipBounds(axis).contains(local.x,local.y)) {
                        setFlips(axis==0?!flipX:flipX,axis==1?!flipY:flipY,axis==2?!flipZ:flipZ);
                        return;
                    }
                    if(local.y<previewHeight+56) {sliding=true;slide(local.x);}
                } else {
                    dragging=true;mouseX=e.getX();mouseY=e.getY();
                    if(e.getClickCount()==2) {pitch=yaw=0;zoom=1;request();}
                }
            }}
            @Override public void mouseReleased(MouseEvent e) { synchronized(GaussianSplatDisplay.this) {dragging=sliding=false;} }
            @Override public void mouseDragged(MouseEvent e) { synchronized(GaussianSplatDisplay.this) {
                if(closed||!isEnabled()||!isEffectivelyVisible()) {dragging=sliding=false;return;}
                if(sliding) slide(localMouse(e).x);
                else if(dragging) {yaw+=(e.getX()-mouseX)*.01;pitch+=(e.getY()-mouseY)*.01;mouseX=e.getX();mouseY=e.getY();request();}
            }}
        };
        panel.addMouseListener(mouse);panel.addMouseMotionListener(mouse);
    }
    private static int checkedHeight(int height) {
        if(height<CONTROLS_HEIGHT+16||height>4096) throw new IllegalArgumentException("Viewer height must be from 112 to 4096 (including controls)");
        return height;
    }
    private Vector2D localMouse(MouseEvent e) {
        return getCamera().screenToWorld(new Vector2D(e.getX(),e.getY())).sub(bounds.position);
    }
    private int sliderInset() {return Math.min(16,width/4);}
    private int sliderWidth() {return width-2*sliderInset();}
    private Rectangle flipBounds(int axis) {
        int start=sliderInset()+axis*sliderWidth()/3,end=sliderInset()+(axis+1)*sliderWidth()/3;
        return new Rectangle(start,previewHeight+62,end-start,26);
    }
    private void slide(float x) {setCullRadius(Math.max(0,Math.min(1,(x-sliderInset())/sliderWidth())));}
    @Override public synchronized Object getValue() { return path; }
    @Override public synchronized void setValue(Object value) {
        if(closed) return;
        path=value==null ? "" : value instanceof Path p ? p.toString() : value instanceof File f ? f.getPath() : value instanceof String s ? s : invalidValue();
        revision++;replace=true;frame=null;error=backend="";count=visibleCount=0;request();
    }
    private static String invalidValue() { throw new IllegalArgumentException("Splat value must be a PLY path, File, or Path"); }
    private synchronized void request() {
        if(closed) return;dirty=true;
        if(!queued) {queued=true;worker.execute(this::render);}
    }
    private void render() {
        while(true) {
            String nextPath;boolean reload,fx,fy,fz;double x,y,z,radius;long rev;
            synchronized(this) {
                if(!dirty||closed) {queued=false;return;}
                dirty=false;reload=replace;replace=false;nextPath=path;x=pitch;y=yaw;z=zoom;radius=cullRadius;rev=revision;
                fx=flipX;fy=flipY;fz=flipZ;
            }
            try {
                if(reload) {
                    release();
                    if(!nextPath.isBlank()) {
                        GaussianPly model=GaussianPly.load(Path.of(nextPath),maxSplats);
                        synchronized(this) { if(closed||rev!=revision) continue; }
                        renderer=new GaussianGpuRenderer(model);
                        synchronized(this) { if(rev==revision) count=model.count; }
                    }
                }
                if(renderer!=null) {
                    BufferedImage image=renderer.render(width,previewHeight,x,y,z,radius,fx,fy,fz);
                    synchronized(this) {if(!closed&&rev==revision) {frame=image;visibleCount=renderer.getVisibleCount();backend=renderer.backend();error="";}}
                }
            } catch(Exception|LinkageError e) {
                release();
                synchronized(this) {if(rev==revision) {error=e.getMessage()==null?e.toString():e.getMessage();frame=null;backend="";count=visibleCount=0;}}
            }
            graphicsPanel.repaint();
        }
    }
    public boolean isReady() {return !closed&&frame!=null&&error.isBlank();}
    public String getError() {return error;}
    public String getBackend() {return backend;}
    public int getSplatCount() {return count;}
    public int getVisibleSplatCount() {return visibleCount;}
    public synchronized double getCullRadius() {return cullRadius;}
    public synchronized boolean[] getFlips() {return new boolean[]{flipX,flipY,flipZ};}
    public synchronized void setFlips(boolean x,boolean y,boolean z) {
        if(closed||(flipX==x&&flipY==y&&flipZ==z)) return;
        flipX=x;flipY=y;flipZ=z;request();graphicsPanel.repaint();
    }
    public synchronized void setCullRadius(double radius) {
        if(!Double.isFinite(radius)||radius<0||radius>1) throw new IllegalArgumentException("Cull radius must be from 0 to 1");
        if(closed||cullRadius==radius) return;
        cullRadius=radius;request();graphicsPanel.repaint();
    }
    public synchronized double[] getRotation() {return new double[]{pitch,yaw};}
    /** Programmatic orbit control uses the same asynchronous GPU renderer as mouse input. */
    public synchronized void setView(double pitch,double yaw,double zoom) {
        if(!Double.isFinite(pitch)||!Double.isFinite(yaw)||!Double.isFinite(zoom)||zoom<.1||zoom>20)
            throw new IllegalArgumentException("Invalid splat camera");
        this.pitch=pitch;this.yaw=yaw;this.zoom=zoom;request();
    }
    @Override public void draw(Graphics2D g) {
        g.setColor(new Color(10,13,18));g.fillRect(0,previewHeight,width,CONTROLS_HEIGHT);
        BufferedImage image=frame;
        if(image!=null) g.drawImage(image,0,0,null);
        else {g.setColor(new Color(10,13,18));g.fillRect(0,0,width,previewHeight);g.setColor(Color.LIGHT_GRAY);
            g.drawString(error.isBlank()?"Load a Gaussian PLY to preview":error,16,32);}
        g.setColor(new Color(210,215,225));g.drawString("Drag to orbit  ·  Scroll to zoom  ·  Double-click to reset",16,previewHeight-16);
        drawCullSlider(g);
    }
    private void drawCullSlider(Graphics2D graphics) {
        Graphics2D g=(Graphics2D)graphics.create();
        try {
            g.clipRect(0,previewHeight,width,CONTROLS_HEIGHT);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            int inset=sliderInset(),trackWidth=sliderWidth(),trackY=previewHeight+42;
            double radius=getCullRadius();
            String label=String.format(java.util.Locale.ROOT,"Cull radius  %.1f%%",radius*100);
            g.setColor(isEnabled()?LoomUiTheme.TEXT:LoomUiTheme.DIM);g.drawString(label,inset,previewHeight+22);
            g.setColor(LoomUiTheme.BORDER);g.fillRoundRect(inset,trackY-3,trackWidth,6,6,6);
            int filled=(int)Math.round(radius*trackWidth),knobX=inset+filled;
            g.setColor(isEnabled()?LoomUiTheme.ACCENT:LoomUiTheme.DIM);
            g.fillRoundRect(inset,trackY-3,filled,6,6,6);g.fillOval(knobX-6,trackY-6,12,12);
            boolean[] flips=getFlips();
            for(int axis=0;axis<3;axis++) {
                Rectangle box=flipBounds(axis);
                Graphics2D checkbox=(Graphics2D)g.create();
                try {
                    checkbox.clip(box);
                    int x=box.x,y=box.y+5;
                    checkbox.setColor(!isEnabled()?LoomUiTheme.DIM:flips[axis]?LoomUiTheme.ACCENT:LoomUiTheme.BORDER);
                    checkbox.fillRoundRect(x,y,16,16,4,4);
                    if(flips[axis]) {
                        checkbox.setColor(LoomUiTheme.TEXT);checkbox.setStroke(new BasicStroke(2));
                        checkbox.drawLine(x+3,y+8,x+7,y+12);checkbox.drawLine(x+7,y+12,x+13,y+4);
                    }
                    checkbox.setColor(isEnabled()?LoomUiTheme.TEXT:LoomUiTheme.DIM);
                    checkbox.drawString("Flip "+"XYZ".charAt(axis),x+23,y+13);
                } finally {checkbox.dispose();}
            }
        } finally {g.dispose();}
    }
    @Override public void think(Float delta) {}
    @Override public void onFocus() {}
    @Override public void onMouseDown(Vector2D mouse,ButtonType button) {}
    @Override public synchronized void onMouseUp(Vector2D mouse,ButtonType button) {dragging=sliding=false;}
    @Override public synchronized void onScroll(Vector2D mouse,int amount) {if(isHovered()&&isEnabled()
            &&getCamera().getWorldMouse().y<bounds.position.y+previewHeight) {zoom=Math.max(.1,Math.min(20,zoom*Math.exp(amount*.1)));request();}}
    private void release() {try {if(renderer!=null) renderer.close();} finally {renderer=null;GLContextManager.cleanupThread();}}
    @Override public synchronized void destroy() {
        if(closed) return;closed=true;
        dragging=sliding=false;super.destroy();graphicsPanel.removeMouseListener(mouse);graphicsPanel.removeMouseMotionListener(mouse);
        worker.execute(this::release);worker.shutdown();frame=null;
    }
}
