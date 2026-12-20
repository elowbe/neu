package com.loom.graph.render;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** Shared, normalized triangle scene used by all model formats. */
public final class Model3d {
    public record Vec(double x, double y, double z) {
        public Vec add(Vec b) { return new Vec(x+b.x, y+b.y, z+b.z); }
        public Vec sub(Vec b) { return new Vec(x-b.x, y-b.y, z-b.z); }
        public Vec mul(double s) { return new Vec(x*s, y*s, z*s); }
        public double dot(Vec b) { return x*b.x+y*b.y+z*b.z; }
        public Vec cross(Vec b) { return new Vec(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x); }
        public Vec unit() { double n=Math.sqrt(dot(this)); return n>1e-12 ? mul(1/n) : new Vec(0,0,1); }
    }
    public static final class Material {
        public double r=.7, g=.7, b=.75, alpha=1, metallic=0, roughness=.6;
        public Vec emissive=new Vec(0,0,0);
        public BufferedImage texture;
        public boolean flipV=true, doubleSided=false, unlit=false;
        public String alphaMode="OPAQUE";
        public double alphaCutoff=.5;
        public int wrapS=10497, wrapT=10497;
    }
    public record Vertex(Vec position, Vec normal, double u, double v) {}
    public record Triangle(Vertex a, Vertex b, Vertex c, Material material) {}
    public final List<Triangle> triangles=new ArrayList<>();
    public final List<Material> materials=new ArrayList<>();
    public int vertexCount;
    public void add(Vertex a, Vertex b, Vertex c, Material material) {
        Vec normal=b.position.sub(a.position).cross(c.position.sub(a.position)).unit();
        triangles.add(new Triangle(withNormal(a,normal),withNormal(b,normal),withNormal(c,normal),material));
        if (!materials.contains(material)) materials.add(material);
    }
    private static Vertex withNormal(Vertex v, Vec n) { return v.normal==null ? new Vertex(v.position,n,v.u,v.v) : v; }
    public int textureCount() { return (int)materials.stream().map(m->m.texture).filter(t->t!=null).distinct().count(); }
    public void normalize() {
        if (triangles.isEmpty()) throw new IllegalArgumentException("Model contains no triangles");
        double[] min={Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] max={Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for (Triangle t:triangles) for (Vertex v:List.of(t.a,t.b,t.c)) {
            double[] p={v.position.x,v.position.y,v.position.z};
            for(int i=0;i<3;i++) { if(!Double.isFinite(p[i])) throw new IllegalArgumentException("Non-finite vertex"); min[i]=Math.min(min[i],p[i]); max[i]=Math.max(max[i],p[i]); }
        }
        Vec center=new Vec((min[0]+max[0])/2,(min[1]+max[1])/2,(min[2]+max[2])/2);
        double size=Math.max(max[0]-min[0],Math.max(max[1]-min[1],max[2]-min[2]));
        if(size<1e-12) throw new IllegalArgumentException("Model has zero size");
        triangles.replaceAll(t->new Triangle(normalize(t.a,center,size),normalize(t.b,center,size),normalize(t.c,center,size),t.material));
    }
    private static Vertex normalize(Vertex v,Vec center,double size) { return new Vertex(v.position.sub(center).mul(2/size),v.normal,v.u,v.v); }
}
