package com.loom.graph.render;

import static com.loom.graph.render.Model3d.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import javax.imageio.ImageIO;
import groovy.json.JsonSlurper;

/** Offline OBJ/MTL, STL and static glTF 2 GLB loader. Failures never produce a partial scene. */
public final class Model3dLoader {
    private Model3dLoader() {}
    private static final ThreadLocal<ThumbnailBudget> THUMBNAIL = new ThreadLocal<>();
    private static final class ThumbnailBudget { int triangles, textures; int assetBytesRemaining = 16 * 1024 * 1024; }

    /** Bounded hover-preview loading; normal full-scene loading retains its existing behavior. */
    public static Model3d loadThumbnail(byte[] data, String format, Path base) throws IOException {
        if (data != null && data.length > 16 * 1024 * 1024) throw new IOException("Model exceeds 16 MiB thumbnail limit");
        THUMBNAIL.set(new ThumbnailBudget());
        try { return load(data, format, base); } finally { THUMBNAIL.remove(); }
    }
    private static void previewCheck(int elements) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Model preview cancelled");
        if (THUMBNAIL.get() != null && elements > 300_000) throw new IOException("Model exceeds thumbnail geometry limit");
    }
    private static void previewTriangles(int count) throws IOException {
        ThumbnailBudget budget = THUMBNAIL.get();
        if (budget != null && (budget.triangles += count) > 100_000)
            throw new IOException("Model exceeds 100,000 triangle thumbnail limit");
        previewCheck(0);
    }
    private static byte[] assetBytes(Path path) throws IOException {
        if (THUMBNAIL.get() == null) return Files.readAllBytes(path);
        try (var input = Files.newInputStream(path)) {
            ThumbnailBudget budget = THUMBNAIL.get();
            byte[] bytes = input.readNBytes(budget.assetBytesRemaining + 1);
            if (bytes.length > budget.assetBytesRemaining) throw new IOException("Model assets exceed 16 MiB thumbnail limit");
            budget.assetBytesRemaining -= bytes.length;
            return bytes;
        }
    }
    public static Model3d load(byte[] data,String format,Path base) throws IOException {
        if(data==null || data.length==0) throw new IOException("Empty model data");
        try {
            Model3d model=switch(format.toLowerCase(Locale.ROOT).replace(".","")) {
                case "obj" -> obj(new String(data,StandardCharsets.UTF_8),base);
                case "stl" -> stl(data);
                case "glb" -> new Glb(data,base).load();
                default -> throw new IOException("Unsupported model format: "+format);
            };
            model.normalize();
            return model;
        } catch (RuntimeException ex) { throw new IOException("Invalid "+format+" model: "+ex.getMessage(),ex); }
    }
    public static BufferedImage image(Path path) throws IOException { return image(assetBytes(path)); }
    private static BufferedImage image(byte[] data) throws IOException {
        ThumbnailBudget budget = THUMBNAIL.get();
        if (budget != null) {
            if (++budget.textures > 16) throw new IOException("Model exceeds 16 texture thumbnail limit");
            try (var input = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
                var readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw new IOException("Unsupported texture image");
                var reader = readers.next();
                try {
                    reader.setInput(input, true, true);
                    var params = reader.getDefaultReadParam();
                    int sample = Math.max(1, (int)Math.ceil(Math.max(reader.getWidth(0), reader.getHeight(0)) / 256.0));
                    params.setSourceSubsampling(sample, sample, 0, 0);
                    return reader.read(0, params);
                } finally { reader.dispose(); }
            }
        }
        BufferedImage image=ImageIO.read(new ByteArrayInputStream(data));
        if(image==null) throw new IOException("Unsupported or corrupt texture image (use PNG/JPEG)");
        return image;
    }
    private static Path resolve(Path base,String name) throws IOException {
        if(base==null) throw new IOException("External asset requires model-file-path or resource-directory: "+name);
        return base.resolve(unquote(name).replace('\\', '/')).normalize();
    }
    private static String unquote(String s) {
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length()-1);
        return s;
    }
    private static String rest(String[] p, int start) {
        return unquote(String.join(" ", Arrays.copyOfRange(p, start, p.length)));
    }
    private static Model3d obj(String text,Path base) throws IOException {
        Model3d model=new Model3d(); List<Vec> positions=new ArrayList<>(),normals=new ArrayList<>(); List<double[]> uv=new ArrayList<>();
        Map<String,Material> materials=new HashMap<>();
        Material fallback = new Material(), current = fallback;
        List<Vec> colors = new ArrayList<>();
        boolean usesMaterials = false;
        // Load libraries before faces, including files with usemtl before mtllib.
        for(Iterator<String> lines=text.lines().iterator(); lines.hasNext();) {
            String line=lines.next();
            String[] p=tokens(line);
            if (p.length > 1 && p[0].equals("usemtl")) usesMaterials = true;
            if (p.length > 1 && p[0].equals("mtllib")) {
                Path whole = resolve(base, rest(p,1));
                if (p.length == 2 || Files.isRegularFile(whole)) mtl(whole, materials);
                else for (int i=1; i<p.length; i++) mtl(resolve(base,p[i]),materials);
            }
        }
        // Some single-material exporters omit the redundant usemtl directive.
        if (!usesMaterials && materials.size() == 1) current = materials.values().iterator().next();
        for(Iterator<String> lines=text.lines().iterator(); lines.hasNext();) {
            String line=lines.next();
            previewCheck(Math.max(positions.size(), Math.max(normals.size(), uv.size())));
            String[] p=tokens(line); if(p.length==0) continue;
            switch(p[0]) {
                case "v" -> {
                    positions.add(vec(p,1));
                    // Scanned OBJ meshes often store RGB directly after XYZ.
                    if (p.length == 7) {
                        colors.add(vec(p,4));
                        fallback.r = fallback.g = fallback.b = 1;
                    } else colors.add(Vertex.WHITE);
                }
                case "vn" -> normals.add(vec(p,1).unit());
                case "vt" -> uv.add(new double[]{Double.parseDouble(p[1]),Double.parseDouble(p[2])});
                case "usemtl" -> { current=materials.get(rest(p,1)); if(current==null) throw new IOException("Unknown OBJ material: "+p[1]); }
                case "f" -> {
                    if(p.length<4) throw new IOException("OBJ face needs at least three vertices");
                    if(THUMBNAIL.get()!=null && p.length>1025) throw new IOException("OBJ polygon exceeds thumbnail complexity limit");
                    List<Vertex> face=new ArrayList<>();
                    for(int i=1;i<p.length;i++) {
                        String[] ref=p[i].split("/",-1);
                        int position = index(ref[0],positions.size());
                        double[] tex=ref.length>1&&!ref[1].isEmpty()?uv.get(index(ref[1],uv.size())):new double[]{Double.NaN,Double.NaN};
                        Vec n=ref.length>2&&!ref[2].isEmpty()?normals.get(index(ref[2],normals.size())):null;
                        face.add(new Vertex(positions.get(position),n,tex[0],tex[1],tex[0],tex[1],colors.get(position),1));
                    }
                    triangulate(model,face,current);
                }
                default -> { }
            }
        }
        model.vertexCount=positions.size(); return model;
    }
    // Ear clipping handles concave planar OBJ polygons as well as triangles/quads.
    private static void triangulate(Model3d model,List<Vertex> polygon,Material material) throws IOException {
        previewTriangles(polygon.size() - 2);
        List<Vertex> face=new ArrayList<>(polygon); Vec normal=new Vec(0,0,0);
        for(int i=0;i<face.size();i++) normal=normal.add(face.get(i).position().cross(face.get((i+1)%face.size()).position()));
        normal=normal.unit();
        while(face.size()>3) {
            boolean clipped=false;
            for(int i=0;i<face.size();i++) {
                Vertex a=face.get((i+face.size()-1)%face.size()),b=face.get(i),c=face.get((i+1)%face.size());
                if(b.position().sub(a.position()).cross(c.position().sub(b.position())).dot(normal)<=1e-12) continue;
                boolean inside=false;
                for(Vertex p:face) if(p!=a&&p!=b&&p!=c) {
                    Vec q=p.position();
                    if(b.position().sub(a.position()).cross(q.sub(a.position())).dot(normal)>=0 &&
                       c.position().sub(b.position()).cross(q.sub(b.position())).dot(normal)>=0 &&
                       a.position().sub(c.position()).cross(q.sub(c.position())).dot(normal)>=0) { inside=true; break; }
                }
                if(!inside) { model.add(a,b,c,material); face.remove(i); clipped=true; break; }
            }
            if(!clipped) throw new IOException("Cannot triangulate degenerate or non-simple OBJ polygon");
        }
        model.add(face.get(0),face.get(1),face.get(2),material);
    }
    private static String[] tokens(String line) { String s=line.split("#",2)[0].trim(); return s.isEmpty()?new String[0]:s.split("\\s+"); }
    private static int index(String s,int size) { int n=Integer.parseInt(s); if(n==0) throw new IllegalArgumentException("OBJ indices cannot be zero"); return n>0?n-1:size+n; }
    private static Vec vec(String[] p,int i) { return new Vec(Double.parseDouble(p[i]),Double.parseDouble(p[i+1]),Double.parseDouble(p[i+2])); }
    private static void mtl(Path file,Map<String,Material> materials) throws IOException {
        Material m=null;
        for(Iterator<String> lines=new String(assetBytes(file), StandardCharsets.UTF_8).lines().iterator(); lines.hasNext();) {
            previewCheck(0);
            String line=lines.next();
            String[] p=tokens(line); if(p.length<2) continue;
            if(p[0].equals("newmtl")) { m=new Material(); m.r=m.g=m.b=1; materials.put(rest(p,1),m); continue; }
            if(m==null) continue;
            switch(p[0]) {
                case "Kd" -> { m.r=Double.parseDouble(p[1]); m.g=Double.parseDouble(p[2]); m.b=Double.parseDouble(p[3]); }
                case "Ke" -> m.emissive=vec(p,1);
                case "Ns" -> m.roughness=Math.sqrt(2/(Double.parseDouble(p[1])+2));
                case "Pr" -> m.roughness=Double.parseDouble(p[1]);
                case "Pm" -> m.metallic=Double.parseDouble(p[1]);
                case "d", "Tr" -> { m.alpha=Double.parseDouble(p[1]); if(p[0].equals("Tr")) m.alpha=1-m.alpha; m.alphaMode=m.alpha<1?"BLEND":"OPAQUE"; }
                case "map_Kd" -> {
                    int i = 1;
                    double[] scale = {1,1,1}, offset = {0,0,0};
                    while (i < p.length && p[i].startsWith("-")) {
                        String option = p[i++];
                        switch (option) {
                            case "-clamp" -> m.wrapS = m.wrapT = p[i++].equalsIgnoreCase("on") ? 33071 : 10497;
                            case "-s", "-o" -> {
                                double[] values = option.equals("-s") ? scale : offset;
                                for (int k=0; k<3 && i<p.length-1; k++) {
                                    try { values[k] = Double.parseDouble(p[i]); i++; }
                                    catch (NumberFormatException end) { break; }
                                }
                            }
                            default -> throw new IOException("Unsupported map_Kd option: " + option);
                        }
                    }
                    if (i >= p.length) throw new IOException("Missing map_Kd image path");
                    m.uv = new UvTransform(0,scale[0],0,0,scale[1],offset[0],offset[1]);
                    m.texture = image(resolve(file.toAbsolutePath().getParent(), rest(p,i)));
                }
                default -> { }
            }
        }
    }
    private static Model3d stl(byte[] data) throws IOException {
        Model3d model=new Model3d(); Material m=new Material(); ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        long count=data.length>=84?Integer.toUnsignedLong(b.getInt(80)):-1;
        if(count>=0 && 84+50*count==data.length) {
            previewCheck((int) count);
            previewTriangles((int) count);
            b.position(84);
            for(int i=0;i<count;i++) { previewCheck(0); b.position(b.position()+12); Vertex[] v=new Vertex[3]; for(int j=0;j<3;j++) v[j]=stlVertex(new Vec(b.getFloat(),b.getFloat(),b.getFloat())); b.getShort(); model.add(v[0],v[1],v[2],m); }
        } else {
            String text=new String(data,StandardCharsets.US_ASCII).trim();
            if(!text.startsWith("solid") || !text.contains("endsolid")) throw new IOException("Invalid or truncated STL");
            List<Vertex> face=new ArrayList<>();
            for(Iterator<String> lines=text.lines().iterator(); lines.hasNext();) {
                String line=lines.next();
                String[] p=tokens(line);
                if(p.length>0&&p[0].equals("vertex")) face.add(stlVertex(vec(p,1)));
                if(p.length>0&&p[0].equals("endfacet")) { previewTriangles(1); if(face.size()!=3) throw new IOException("STL facet needs three vertices"); model.add(face.get(0),face.get(1),face.get(2),m); face.clear(); }
            }
            if(!face.isEmpty()) throw new IOException("Incomplete STL facet");
        }
        model.vertexCount=model.triangles.size()*3; return model;
    }
    private static Vertex stlVertex(Vec p) { return new Vertex(p,null,Double.NaN,Double.NaN); }

    @SuppressWarnings("unchecked")
    private static final class Glb {
        final Map<String,Object> root; final byte[] bin; final Path base;
        final Model3d model=new Model3d(); final List<Material> materials=new ArrayList<>();
        final Map<Integer, BufferedImage> images = new HashMap<>();
        Glb(byte[] data,Path base) throws IOException {
            this.base=base; ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            if(data.length<20||b.getInt()!=0x46546c67||b.getInt()!=2||b.getInt()!=data.length) throw new IOException("Invalid GLB 2 header/length");
            String json=null; byte[] binary=new byte[0];
            while(b.remaining()>0) {
                if(b.remaining()<8) throw new IOException("Truncated GLB chunk");
                int length=b.getInt(),type=b.getInt(); if(length<0||length>b.remaining()||length%4!=0) throw new IOException("Invalid GLB chunk length");
                byte[] chunk=new byte[length]; b.get(chunk);
                if(type==0x4e4f534a) { if(json!=null) throw new IOException("Duplicate JSON chunk"); json=new String(chunk,StandardCharsets.UTF_8); }
                else if(type==0x004e4942) binary=chunk;
            }
            if(json==null) throw new IOException("Missing GLB JSON");
            root=(Map<String,Object>)new JsonSlurper().parseText(json); bin=binary;
        }
        List<Object> list(String key) { return (List<Object>)root.getOrDefault(key,List.of()); }
        Map<String,Object> item(String key,int i) { return (Map<String,Object>)list(key).get(i); }
        Map<String,Object> map(Map<String,Object> m,String key) { return (Map<String,Object>)m.getOrDefault(key,Map.of()); }
        int integer(Map<String,Object> m,String key,int fallback) { return ((Number)m.getOrDefault(key,fallback)).intValue(); }
        double number(Map<String,Object> m,String key,double fallback) { return ((Number)m.getOrDefault(key,fallback)).doubleValue(); }
        double[] values(Map<String,Object> m,String key,double... fallback) {
            List<Number> a=(List<Number>)m.get(key); return a==null?fallback:a.stream().mapToDouble(Number::doubleValue).toArray();
        }
        TextureMap texture(Map<String,Object> info) throws IOException {
            if (info.isEmpty()) return null;
            Map<String,Object> tex = item("textures", integer(info,"index",-1));
            int source = integer(tex,"source",-1);
            BufferedImage pixels = images.get(source);
            if (pixels == null) {
                var img = item("images",source);
                pixels = image(img.containsKey("uri") ? uri((String)img.get("uri")) : view(integer(img,"bufferView",-1)));
                images.put(source,pixels);
            }
            Map<String,Object> sampler = tex.containsKey("sampler") ? item("samplers",integer(tex,"sampler",-1)) : Map.of();
            var transform = map(map(info,"extensions"),"KHR_texture_transform");
            int set = integer(transform,"texCoord",integer(info,"texCoord",0));
            if (set < 0 || set > 1) throw new IOException("Unsupported glTF texture coordinate set: " + set);
            double[] scale = values(transform,"scale",1,1), offset = values(transform,"offset",0,0);
            double angle = number(transform,"rotation",0), c = Math.cos(angle), s = Math.sin(angle);
            UvTransform uv = new UvTransform(set,c*scale[0],-s*scale[1],s*scale[0],c*scale[1],offset[0],offset[1]);
            return new TextureMap(pixels,integer(sampler,"wrapS",10497),integer(sampler,"wrapT",10497),uv);
        }

        Model3d load() throws IOException {
            for(Object ext:list("extensionsRequired")) if(!ext.equals("KHR_materials_unlit") && !ext.equals("KHR_texture_transform")) throw new IOException("Unsupported required glTF extension: "+ext);
            for(Object value:list("materials")) {
                Map<String,Object> definition=(Map<String,Object>)value,pbr=map(definition,"pbrMetallicRoughness"); Material m=new Material();
                double[] color=values(pbr,"baseColorFactor",1,1,1,1); m.r=color[0];m.g=color[1];m.b=color[2];m.alpha=color[3];
                m.metallic=number(pbr,"metallicFactor",1);m.roughness=number(pbr,"roughnessFactor",1);
                double[] e=values(definition,"emissiveFactor",0,0,0);m.emissive=new Vec(e[0],e[1],e[2]);
                m.alphaMode=(String)definition.getOrDefault("alphaMode","OPAQUE"); m.alphaCutoff=number(definition,"alphaCutoff",.5);
                m.doubleSided=Boolean.TRUE.equals(definition.get("doubleSided"));m.unlit=map(definition,"extensions").containsKey("KHR_materials_unlit");
                m.flipV = false;
                m.linearColor = true;
                TextureMap baseMap = texture(map(pbr,"baseColorTexture"));
                if (baseMap != null) {
                    m.texture = baseMap.image();
                    m.wrapS = baseMap.wrapS();
                    m.wrapT = baseMap.wrapT();
                    m.uv = baseMap.uv();
                }
                m.metallicRoughnessMap = texture(map(pbr,"metallicRoughnessTexture"));
                m.normalMap = texture(map(definition,"normalTexture"));
                m.normalScale = number(map(definition,"normalTexture"),"scale",1);
                m.emissiveMap = texture(map(definition,"emissiveTexture"));
                m.occlusionMap = texture(map(definition,"occlusionTexture"));
                m.occlusionStrength = number(map(definition,"occlusionTexture"),"strength",1);
                materials.add(m);
            }
            if(!list("scenes").isEmpty()) {
                Map<String,Object> scene=item("scenes",integer(root,"scene",0));
                for(Object node:(List<Object>)scene.getOrDefault("nodes",List.of())) node(((Number)node).intValue(),identity(),new HashSet<>());
            } else if(!list("nodes").isEmpty()) {
                Set<Integer> children=new HashSet<>();
                for(Object value:list("nodes")) for(Object child:(List<Object>)((Map<String,Object>)value).getOrDefault("children",List.of())) children.add(((Number)child).intValue());
                for(int i=0;i<list("nodes").size();i++) if(!children.contains(i)) node(i,identity(),new HashSet<>());
            } else for(int i=0;i<list("meshes").size();i++) mesh(i,identity());
            return model;
        }
        byte[] uri(String uri) throws IOException {
            if(uri.startsWith("data:")) { int comma=uri.indexOf(','); if(comma<0||!uri.substring(0,comma).endsWith(";base64")) throw new IOException("Expected base64 data URI"); return Base64.getDecoder().decode(uri.substring(comma+1)); }
            java.net.URI parsed=java.net.URI.create(uri);
            if(parsed.isAbsolute()||parsed.getAuthority()!=null) throw new IOException("Only local relative asset URIs are supported");
            return assetBytes(resolve(base,parsed.getPath()));
        }
        byte[] buffer(int index) throws IOException { Map<String,Object> buffer=item("buffers",index);return buffer.containsKey("uri")?uri((String)buffer.get("uri")):bin; }
        byte[] view(int index) throws IOException {
            Map<String,Object> view=item("bufferViews",index);byte[] data=buffer(integer(view,"buffer",0));int offset=integer(view,"byteOffset",0),length=integer(view,"byteLength",0);
            if(offset<0||length<0||(long)offset+length>data.length) throw new IOException("Buffer view outside buffer");return Arrays.copyOfRange(data,offset,offset+length);
        }
        double[][] accessor(int index,int dimensions) throws IOException {
            Map<String,Object> a=item("accessors",index);
            if(a.containsKey("sparse")) throw new IOException("Sparse GLB accessors are not supported");
            String type=dimensions==1?"SCALAR":"VEC"+dimensions;
            if(!type.equals(a.get("type"))) throw new IOException("Unexpected accessor type");
            Map<String,Object> view=item("bufferViews",integer(a,"bufferView",-1));
            int component=integer(a,"componentType",0),size=switch(component) {case 5120,5121->1;case 5122,5123->2;case 5125,5126->4;default->throw new IOException("Unsupported accessor component");};
            byte[] data=view(integer(a,"bufferView",-1)); int offset=integer(a,"byteOffset",0),count=integer(a,"count",0),stride=integer(view,"byteStride",size*dimensions);
            if(count<0||offset<0||stride<size*dimensions||(long)offset+(long)Math.max(0,count-1)*stride+(count>0?size*dimensions:0)>data.length) throw new IOException("Accessor outside buffer view");
            previewCheck(count);
            ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);double[][] result=new double[count][dimensions];boolean normalized=Boolean.TRUE.equals(a.get("normalized"));
            for(int i=0;i<count;i++) for(int j=0;j<dimensions;j++) {
                int at=offset+i*stride+j*size;double v=switch(component) {case 5120->b.get(at);case 5121->Byte.toUnsignedInt(b.get(at));case 5122->b.getShort(at);case 5123->Short.toUnsignedInt(b.getShort(at));case 5125->Integer.toUnsignedLong(b.getInt(at));default->b.getFloat(at);};
                if(normalized) v=switch(component) {case 5120->Math.max(-1,v/127);case 5121->v/255;case 5122->Math.max(-1,v/32767);case 5123->v/65535;default->v;};result[i][j]=v;
            }
            return result;
        }
        void node(int index,double[] parent,Set<Integer> active) throws IOException {
            if(!active.add(index)) throw new IOException("Cyclic GLB node hierarchy");Map<String,Object> n=item("nodes",index);
            if(n.containsKey("skin")) throw new IOException("Skinned GLB meshes are not supported; export a static mesh");
            double[] local=values(n,"matrix");
            if(local.length==0) {
                double[] t=values(n,"translation",0,0,0),s=values(n,"scale",1,1,1),q=values(n,"rotation",0,0,0,1);
                double x=q[0],y=q[1],z=q[2],w=q[3];
                local=new double[]{(1-2*y*y-2*z*z)*s[0],(2*x*y+2*w*z)*s[0],(2*x*z-2*w*y)*s[0],0,(2*x*y-2*w*z)*s[1],(1-2*x*x-2*z*z)*s[1],(2*y*z+2*w*x)*s[1],0,(2*x*z+2*w*y)*s[2],(2*y*z-2*w*x)*s[2],(1-2*x*x-2*y*y)*s[2],0,t[0],t[1],t[2],1};
            }
            double[] world=multiply(parent,local);if(n.containsKey("mesh")) mesh(integer(n,"mesh",-1),world);
            for(Object child:(List<Object>)n.getOrDefault("children",List.of())) node(((Number)child).intValue(),world,active);active.remove(index);
        }
        void mesh(int index,double[] matrix) throws IOException {
            for(Object value:(List<Object>)item("meshes",index).get("primitives")) {
                Map<String,Object> p=(Map<String,Object>)value,a=map(p,"attributes");
                if(p.containsKey("targets")) throw new IOException("Morph targets are not supported; export a static mesh");
                double[][] positions=accessor(integer(a,"POSITION",-1),3),normals=a.containsKey("NORMAL")?accessor(integer(a,"NORMAL",-1),3):null,uv=a.containsKey("TEXCOORD_0")?accessor(integer(a,"TEXCOORD_0",-1),2):null;
                double[][] uv1 = a.containsKey("TEXCOORD_1") ? accessor(integer(a,"TEXCOORD_1",-1),2) : null;
                double[][] colors = null;
                if (a.containsKey("COLOR_0")) {
                    int color = integer(a,"COLOR_0",-1);
                    colors = accessor(color, "VEC4".equals(item("accessors",color).get("type")) ? 4 : 3);
                }
                Vertex[] vertices = new Vertex[positions.length];
                for (int i=0; i<vertices.length; i++) {
                    double u = uv == null ? Double.NaN : uv[i][0], v = uv == null ? Double.NaN : uv[i][1];
                    Vec color = colors == null ? Vertex.WHITE : new Vec(colors[i][0],colors[i][1],colors[i][2]);
                    vertices[i] = new Vertex(transform(matrix,positions[i]),normals == null ? null : normal(matrix,normals[i]),
                            u,v,uv1 == null ? u : uv1[i][0],uv1 == null ? v : uv1[i][1],
                            color,colors != null && colors[i].length == 4 ? colors[i][3] : 1);
                }
                double[][] refs=p.containsKey("indices")?accessor(integer(p,"indices",-1),1):null;int count=refs==null?vertices.length:refs.length;
                int[] indices=new int[count];for(int i=0;i<count;i++) { double ref=refs==null?i:refs[i][0];if(ref<0||ref>=vertices.length||ref!=Math.floor(ref)) throw new IOException("Invalid mesh index");indices[i]=(int)ref; }
                Material material=p.containsKey("material")?materials.get(integer(p,"material",-1)):new Material();
                if (!p.containsKey("material")) {
                    material.r = material.g = material.b = 1;
                    material.flipV = false;
                    material.linearColor = true;
                }
                int mode=integer(p,"mode",4); if(mode<4||mode>6) throw new IOException("Only triangle GLB primitives are supported");
                if(mode==4 && count%3!=0) throw new IOException("Incomplete triangle indices");
                previewTriangles(mode == 4 ? count / 3 : Math.max(0, count - 2));
                for(int i=2;i<count;i+=mode==4?3:1) {
                    int ia=mode==6?0:mode==5?i-2:i-2,ib=i-1;
                    if(mode==5&&i%2==1) { int swap=ia;ia=ib;ib=swap; }
                    if(determinant(matrix)<0) model.add(vertices[indices[ib]],vertices[indices[ia]],vertices[indices[i]],material);
                    else model.add(vertices[indices[ia]],vertices[indices[ib]],vertices[indices[i]],material);
                }
                model.vertexCount+=vertices.length;
            }
        }
        static double[] identity() { return new double[]{1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1}; }
        static double[] multiply(double[] a,double[] b) { double[] c=new double[16];for(int col=0;col<4;col++)for(int row=0;row<4;row++)for(int k=0;k<4;k++)c[col*4+row]+=a[k*4+row]*b[col*4+k];return c; }
        static Vec transform(double[] m,double[] p) { return new Vec(m[0]*p[0]+m[4]*p[1]+m[8]*p[2]+m[12],m[1]*p[0]+m[5]*p[1]+m[9]*p[2]+m[13],m[2]*p[0]+m[6]*p[1]+m[10]*p[2]+m[14]); }
        static double determinant(double[] m) { return new Vec(m[0],m[1],m[2]).dot(new Vec(m[4],m[5],m[6]).cross(new Vec(m[8],m[9],m[10]))); }
        static Vec normal(double[] m,double[] n) {
            Vec a=new Vec(m[0],m[1],m[2]),b=new Vec(m[4],m[5],m[6]),c=new Vec(m[8],m[9],m[10]);double det=determinant(m);
            if(Math.abs(det)<1e-12) throw new IllegalArgumentException("Singular node transform");
            return b.cross(c).mul(n[0]).add(c.cross(a).mul(n[1])).add(a.cross(b).mul(n[2])).mul(1/det).unit();
        }
    }
}
