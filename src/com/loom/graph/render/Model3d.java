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
    record UvTransform(int set, double a, double b, double c, double d, double x, double y) {
        static final UvTransform IDENTITY = new UvTransform(0, 1, 0, 0, 1, 0, 0);
        double u(Vertex v) { return a * (set == 0 ? v.u : v.u1) + b * (set == 0 ? v.v : v.v1) + x; }
        double v(Vertex v) { return c * (set == 0 ? v.u : v.u1) + d * (set == 0 ? v.v : v.v1) + y; }
    }
    record TextureMap(BufferedImage image, int wrapS, int wrapT, UvTransform uv) {}
    public static final class Material implements Cloneable {
        public double r=.7, g=.7, b=.75, alpha=1, metallic=0, roughness=.6;
        public Vec emissive=new Vec(0,0,0);
        public BufferedImage texture;
        public boolean flipV=true, doubleSided=false, unlit=false;
        public String alphaMode="OPAQUE";
        public double alphaCutoff=.5;
        public int wrapS=10497, wrapT=10497;
        UvTransform uv = UvTransform.IDENTITY;
        TextureMap metallicRoughnessMap, normalMap, emissiveMap, occlusionMap;
        double normalScale = 1, occlusionStrength = 1;
        public boolean linearColor;

        TextureMap baseMap() { return texture == null ? null : new TextureMap(texture, wrapS, wrapT, uv); }
        private Material copy() {
            try { return (Material)super.clone(); }
            catch (CloneNotSupportedException impossible) { throw new AssertionError(impossible); }
        }
    }
    public record Vertex(Vec position, Vec normal, double u, double v, double u1, double v1, Vec color, double alpha) {
        static final Vec WHITE = new Vec(1, 1, 1);
        public Vertex(Vec position, Vec normal, double u, double v) {
            this(position, normal, u, v, u, v, WHITE, 1);
        }
        Vertex transformed(Vec p, Vec n) { return new Vertex(p, n, u, v, u1, v1, color, alpha); }
    }
    public record Triangle(Vertex a, Vertex b, Vertex c, Material material) {}
    public final List<Triangle> triangles=new ArrayList<>();
    public final List<Material> materials=new ArrayList<>();
    public int vertexCount;
    public void add(Vertex a, Vertex b, Vertex c, Material material) {
        Vec normal=b.position.sub(a.position).cross(c.position.sub(a.position)).unit();
        triangles.add(new Triangle(withNormal(a,normal),withNormal(b,normal),withNormal(c,normal),material));
        if (!materials.contains(material)) materials.add(material);
    }
    private static Vertex withNormal(Vertex v, Vec n) { return v.normal==null ? v.transformed(v.position,n) : v; }

    public int textureCount() {
        var images = new java.util.HashSet<BufferedImage>();
        for (Material m : materials) {
            for (TextureMap map : new TextureMap[]{m.baseMap(), m.metallicRoughnessMap, m.normalMap, m.emissiveMap, m.occlusionMap})
                if (map != null) images.add(map.image);
        }
        return images.size();
    }

    /** Isolate viewer overrides while sharing immutable geometry and decoded images. */
    public Model3d copyMaterials() {
        Model3d result = new Model3d();
        var copies = new java.util.IdentityHashMap<Material, Material>();
        for (Material m : materials) {
            Material copy = m.copy();
            copies.put(m, copy);
            result.materials.add(copy);
        }
        for (Triangle t : triangles)
            result.triangles.add(new Triangle(t.a, t.b, t.c, copies.get(t.material)));
        result.vertexCount = vertexCount;
        return result;
    }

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
        triangles.replaceAll(t -> {
            Vec face = Double.isNaN(t.a.u) || Double.isNaN(t.b.u) || Double.isNaN(t.c.u)
                    ? t.b.position.sub(t.a.position).cross(t.c.position.sub(t.a.position)) : null;
            return new Triangle(normalize(t.a,center,size,face),normalize(t.b,center,size,face),
                    normalize(t.c,center,size,face),t.material);
        });
    }

    private static Vertex normalize(Vertex v, Vec center, double size, Vec face) {
        Vec p = v.position.sub(center).mul(2 / size);
        if (!Double.isNaN(v.u)) return v.transformed(p, v.normal);
        // Missing UVs (including STL): box projection in normalized space. Choose
        // one plane per face so vertical faces don't collapse to a single row.
        double x = Math.abs(face.x), y = Math.abs(face.y), z = Math.abs(face.z);
        double u = x > y && x > z ? -p.z : p.x;
        double t = y >= x && y > z ? -p.z : p.y;
        u = .5 + .5*u;
        t = .5 + .5*t;
        return new Vertex(p, v.normal, u, t, Double.isNaN(v.u1) ? u : v.u1,
                Double.isNaN(v.v1) ? t : v.v1, v.color, v.alpha);
    }
}
