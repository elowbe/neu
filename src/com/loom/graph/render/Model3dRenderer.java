package com.loom.graph.render;

import static com.loom.graph.render.Model3d.*;
import java.awt.image.BufferedImage;
import java.util.*;

/** Orthographic CPU rasterizer with a depth buffer and directional shadow map. */
public final class Model3dRenderer {
    public record Settings(int width,int height,double rotationX,double rotationY,double rotationZ,double zoom,
            boolean lighting,boolean textures,boolean shadows,boolean ground,boolean culling,
            double ambient,double intensity,Vec light,int background) {}
    private record Face(Vertex a,Vertex b,Vertex c,Material material) {}
    private static final int SHADOW_SIZE=512;
    private static final double SHADOW_SCALE=SHADOW_SIZE/6.0;
    private final Settings settings;
    private final Vec light,right,up;
    private final Model3dCamera camera;
    private final double[] shadow;
    private final double[] depth;
    private final BufferedImage image;
    public Model3dRenderer(Settings settings) {
        camera=Model3dCamera.from(settings);
        this.settings=settings;shadow=settings.shadows?new double[SHADOW_SIZE*SHADOW_SIZE]:null;light=settings.light.unit();
        right=(Math.abs(light.y())>.95?new Vec(1,0,0):new Vec(0,1,0)).cross(light).unit();up=light.cross(right);
        image=new BufferedImage(settings.width,settings.height,BufferedImage.TYPE_INT_ARGB);
        depth=new double[settings.width*settings.height];Arrays.fill(depth,Double.NEGATIVE_INFINITY);if(shadow!=null) Arrays.fill(shadow,Double.NEGATIVE_INFINITY);
    }
    public BufferedImage render(Model3d model) {
        List<Face> faces=new ArrayList<>(); double bottom=Double.POSITIVE_INFINITY;
        for(Triangle t:model.triangles) {
            Face f=new Face(rotate(t.a()),rotate(t.b()),rotate(t.c()),t.material());faces.add(f);
            bottom=Math.min(bottom,Math.min(f.a.position().y(),Math.min(f.b.position().y(),f.c.position().y())));
        }
        if(settings.shadows) for(Face f:faces) raster(f,true);
        if(settings.ground && camera.view().y() >= 0) {
            Material ground=new Material();ground.r=.35;ground.g=.37;ground.b=.4;ground.roughness=1;ground.doubleSided=true;
            Vec n=new Vec(0,1,0); double y=bottom-.035;
            Vertex a=new Vertex(new Vec(-2,y,-2),n,0,0),b=new Vertex(new Vec(-2,y,2),n,0,1),c=new Vertex(new Vec(2,y,2),n,1,1),d=new Vertex(new Vec(2,y,-2),n,1,0);
            faces.add(new Face(a,b,c,ground));faces.add(new Face(a,c,d,ground));
        }
        int[] pixels=new int[settings.width*settings.height];Arrays.fill(pixels,settings.background|0xff000000);image.setRGB(0,0,settings.width,settings.height,pixels,0,settings.width);
        // Opaque first, then approximate back-to-front blending for transparent surfaces.
        faces.sort(Comparator.<Face>comparingInt(f->f.material.alphaMode.equals("BLEND")?1:0).thenComparingDouble(f->(f.a.position().dot(camera.view())+f.b.position().dot(camera.view())+f.c.position().dot(camera.view()))/3));
        for(Face f:faces) { if(Thread.currentThread().isInterrupted()) break; raster(f,false); }
        return image;
    }
    private Vec rotate(Vec p) {
        double c=Math.cos(settings.rotationZ),s=Math.sin(settings.rotationZ);
        return new Vec(c*p.x()-s*p.y(),s*p.x()+c*p.y(),p.z());
    }
    private Vertex rotate(Vertex v) { return v.transformed(rotate(v.position()),rotate(v.normal())); }
    private Vec project(Vec p,boolean shadowPass) {
        if(shadowPass) return new Vec(p.dot(right)*SHADOW_SCALE+SHADOW_SIZE/2.,SHADOW_SIZE/2.-p.dot(up)*SHADOW_SCALE,p.dot(light));
        double scale=Math.min(settings.width,settings.height)*.34*settings.zoom;
        return new Vec(p.dot(camera.right())*scale+settings.width/2.,settings.height/2.-p.dot(camera.up())*scale,p.dot(camera.view()));
    }
    private static double edge(Vec a,Vec b,double x,double y) { return (b.x()-a.x())*(y-a.y())-(b.y()-a.y())*(x-a.x()); }
    private void raster(Face f,boolean shadowPass) {
        Vec a=project(f.a.position(),shadowPass),b=project(f.b.position(),shadowPass),c=project(f.c.position(),shadowPass);
        double area=edge(a,b,c.x(),c.y());if(Math.abs(area)<1e-10) return;
        if(!shadowPass&&settings.culling&&!f.material.doubleSided&&area>0) return;
        int width=shadowPass?SHADOW_SIZE:settings.width,height=shadowPass?SHADOW_SIZE:settings.height;
        int minX=Math.max(0,(int)Math.floor(Math.min(a.x(),Math.min(b.x(),c.x())))),maxX=Math.min(width-1,(int)Math.ceil(Math.max(a.x(),Math.max(b.x(),c.x()))));
        int minY=Math.max(0,(int)Math.floor(Math.min(a.y(),Math.min(b.y(),c.y())))),maxY=Math.min(height-1,(int)Math.ceil(Math.max(a.y(),Math.max(b.y(),c.y()))));
        Material m=f.material;
        double ua=m.uv.u(f.a), ub=m.uv.u(f.b), uc=m.uv.u(f.c);
        double va=m.uv.v(f.a), vb=m.uv.v(f.b), vc=m.uv.v(f.c);
        for(int y=minY;y<=maxY;y++) {
            if(Thread.currentThread().isInterrupted()) return;
            for(int x=minX;x<=maxX;x++) {
                double wa=edge(b,c,x+.5,y+.5)/area,wb=edge(c,a,x+.5,y+.5)/area,wc=1-wa-wb;
                if(wa<0||wb<0||wc<0) continue;
                double z=wa*a.z()+wb*b.z()+wc*c.z();int at=y*width+x;
                if(z<=(shadowPass?shadow[at]:depth[at])) continue;
                double u=ua*wa+ub*wb+uc*wc,v=va*wa+vb*wb+vc*wc;
                int tex=settings.textures&&m.texture!=null?sample(m,u,v):0xffffffff;
                double alpha=m.alpha*((tex>>>24)/255.0)*(f.a.alpha()*wa+f.b.alpha()*wb+f.c.alpha()*wc);
                if(m.alphaMode.equals("MASK")&&alpha<m.alphaCutoff) continue;
                if(m.alphaMode.equals("OPAQUE")||m.alphaMode.equals("MASK")) alpha=1;
                if(alpha<=.001) continue;
                if(shadowPass) { if(alpha>=.5) shadow[at]=z;continue; }
                Vec ca=f.a.color(), cb=f.b.color(), cc=f.c.color();
                Vec color=new Vec(tint(m.r,ca.x()*wa+cb.x()*wb+cc.x()*wc,m)*((tex>>16)&255)/255.,
                        tint(m.g,ca.y()*wa+cb.y()*wb+cc.y()*wc,m)*((tex>>8)&255)/255.,
                        tint(m.b,ca.z()*wa+cb.z()*wb+cc.z()*wc,m)*(tex&255)/255.);
                if(settings.lighting&&!m.unlit) {
                    Vec n=f.a.normal().mul(wa).add(f.b.normal().mul(wb)).add(f.c.normal().mul(wc)).unit();
                    if(m.doubleSided&&n.dot(camera.view())<0) n=n.mul(-1);
                    Vec point=f.a.position().mul(wa).add(f.b.position().mul(wb)).add(f.c.position().mul(wc));
                    double diffuse=Math.max(0,n.dot(light));double visibility=settings.shadows?visibility(point,n,diffuse):1;
                    double rough=clamp(m.roughness,.04,1),metal=clamp(m.metallic,0,1);
                    double spec=Math.pow(Math.max(0,n.dot(light.add(camera.view()).unit())),Math.max(2,2/(rough*rough)-2));
                    Vec reflect=new Vec(.04,.04,.04).mul(1-metal).add(color.mul(metal));
                    color=color.mul(settings.ambient+settings.intensity*diffuse*visibility*(1-metal)).add(reflect.mul(spec*settings.intensity*visibility)).add(m.emissive);
                }
                int previous=image.getRGB(x,y);int r=channel(color.x()*alpha+((previous>>16)&255)/255.*(1-alpha));int g=channel(color.y()*alpha+((previous>>8)&255)/255.*(1-alpha));int bl=channel(color.z()*alpha+(previous&255)/255.*(1-alpha));
                image.setRGB(x,y,0xff000000|(r<<16)|(g<<8)|bl);if(!m.alphaMode.equals("BLEND")) depth[at]=z;
            }
        }
    }
    private double visibility(Vec p,Vec normal,double diffuse) {
        Vec q=project(p,true);
        int x=(int)Math.floor(q.x()),y=(int)Math.floor(q.y());
        double visible=0,denominator=normal.dot(light);
        // Compare against the receiver plane at each PCF tap, avoiding self-shadow
        // stripes on sloping surfaces without a large, detached-shadow bias.
        double slopeX=Math.abs(denominator)>.05 ? -normal.dot(right)/denominator : 0;
        double slopeY=Math.abs(denominator)>.05 ? normal.dot(up)/denominator : 0;
        for(int dy=-1;dy<=1;dy++) for(int dx=-1;dx<=1;dx++) {
            int sx=x+dx,sy=y+dy;
            double receiver=q.z()+slopeX*(sx+.5-q.x())/SHADOW_SCALE+slopeY*(sy+.5-q.y())/SHADOW_SCALE;
            if(sx<0||sy<0||sx>=SHADOW_SIZE||sy>=SHADOW_SIZE||receiver+.004>=shadow[sy*SHADOW_SIZE+sx]) visible++;
        }
        return visible/9;
    }
    private static double tint(double base, double vertex, Material material) {
        if (!material.linearColor && vertex == 1) return base;
        double c = material.linearColor ? base*vertex : vertex;
        double srgb = c <= .0031308 ? 12.92*c : 1.055*Math.pow(c,1/2.4)-.055;
        return material.linearColor ? srgb : base*srgb;
    }
    private static int sample(Material m,double u,double v) {
        u=wrap(u,m.wrapS);v=wrap(v,m.wrapT);if(m.flipV) v=1-v;
        return m.texture.getRGB((int)Math.round(u*(m.texture.getWidth()-1)),(int)Math.round(v*(m.texture.getHeight()-1)));
    }
    private static double wrap(double v,int mode) { if(mode==33071) return clamp(v,0,1);if(mode==33648) { double t=v-Math.floor(v/2)*2;return t<=1?t:2-t; }return v-Math.floor(v); }
    private static double clamp(double v,double min,double max) { return Math.max(min,Math.min(max,v)); }
    private static int channel(double v) { return (int)Math.round(clamp(v,0,1)*255); }
}
