package com.loom.graph.render;

import org.junit.jupiter.api.Test;

import static com.loom.graph.render.Model3d.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

import com.jinteractive.gui.ValuableDisplay;
import com.loom.graph.Graph;
import com.loom.graph.nodes.Ui3dModelNode;

/** Headless model rendering regression tests. */
public final class Model3dTest {
    private static final String CUBE="""
        v -1 -1 1
        v 1 -1 1
        v 1 1 1
        v -1 1 1
        v -1 -1 -1
        v 1 -1 -1
        v 1 1 -1
        v -1 1 -1
        f 1 2 3 4
        f 6 5 8 7
        f 5 1 4 8
        f 2 6 7 3
        f 4 3 7 8
        f 5 6 2 1
        """;
    @Test
    void regression() throws Exception {
		check(ValuableDisplay.class.isAssignableFrom(Model3dDisplay.class),
				"Model3dDisplay must implement ValuableDisplay");
		Ui3dModelNode node = new Ui3dModelNode(new Graph());
		check(node.getAttribute("model").getType() == Object.class,
				"Node model input must accept Model3d and file path values");
		check(node.getAttribute("value").getType() == Model3d.class, "Node must expose its Model3d value");
        Path dir=Files.createTempDirectory("model3d-test-");
        try {
            BufferedImage texture=new BufferedImage(2,2,BufferedImage.TYPE_INT_ARGB);
            texture.setRGB(0,0,0xffff0000);texture.setRGB(1,0,0xff00ff00);texture.setRGB(0,1,0xff0000ff);texture.setRGB(1,1,0xffffffff);
            ImageIO.write(texture,"png",dir.resolve("texture.png").toFile());
            Files.writeString(dir.resolve("test.mtl"),"newmtl paint\nKd 1 0.5 0.25\nNs 30\nmap_Kd texture.png\n");
            Path objPath=dir.resolve("test.obj");
            Files.writeString(objPath,"mtllib test.mtl\nusemtl paint\n"+CUBE);
            Model3d obj=Model3dDisplay.loadModel(objPath);
            check(obj.triangles.size()==12&&obj.vertexCount==8,"OBJ quads");check(obj.textureCount()==1&&obj.materials.get(0).g==.5,"MTL color/texture");
			check(Model3dDisplay.loadModel(objPath.toFile()).triangles.size()==12,"File display value");
			check(Model3dDisplay.loadModel(objPath.toString()).triangles.size()==12,"String path display value");
            check(load("v 0 0 0\nv 2 0 0\nv 2 2 0\nv 1 1 0\nv 0 2 0\nf -5 -4 -3 -2 -1","obj",null).triangles.size()==3,"Concave negative-index face");
            String ascii="solid test\nfacet normal 0 0 1\nouter loop\nvertex 0 0 0\nvertex 1 0 0\nvertex 0 1 0\nendloop\nendfacet\nendsolid test";
            check(load(ascii,"stl",null).triangles.size()==1,"ASCII STL");
            ByteBuffer stl=ByteBuffer.allocate(134).order(ByteOrder.LITTLE_ENDIAN);stl.put("solid binary".getBytes(StandardCharsets.US_ASCII));stl.position(80);stl.putInt(1).putFloat(0).putFloat(0).putFloat(1);for(float f:new float[]{0,0,0,1,0,0,0,1,0})stl.putFloat(f);
            check(Model3dLoader.load(stl.array(),"stl",null).triangles.size()==1,"Binary STL with solid header");
            byte[] glb=glb(Files.readAllBytes(dir.resolve("texture.png")));
            Model3d gltf=Model3dLoader.load(glb,"glb",null);
            check(Model3dLoader.loadThumbnail(glb,"glb",null).triangles.size()==2,"GLB thumbnail loader");
            check(Model3dLoader.loadThumbnail(stl.array(),"stl",null).triangles.size()==1,"STL thumbnail loader");
            ByteBuffer oversized=ByteBuffer.allocate(84+50*100001).order(ByteOrder.LITTLE_ENDIAN);
            oversized.putInt(80,100001);
            try { Model3dLoader.loadThumbnail(oversized.array(),"stl",null); throw new AssertionError("Missing triangle limit"); }
            catch(IOException expected) { check(expected.getMessage().contains("100,000"),"Thumbnail triangle budget error"); }
            check(gltf.triangles.size()==2&&gltf.vertexCount==6,"GLB scene mesh instances and indices");check(gltf.textureCount()==1,"GLB embedded texture");
            check(gltf.materials.get(0).metallic==.2&&!gltf.materials.get(0).flipV,"GLB material and UV orientation");
            check(Math.abs(gltf.triangles.get(0).a().position().x()+1)<1e-6,"GLB hierarchy transforms");
            expectFailure(Arrays.copyOf(glb,glb.length-1),"glb",null);
            expectFailure(Arrays.copyOf(stl.array(),130),"stl",null);
            expectFailure("v 0 0 0\nf 0 1 2".getBytes(),"obj",null);
            expectFailure("mtllib missing.mtl\n".getBytes(),"obj",dir);
            expectFailure(new byte[0],"obj",null);
            Model3d cube=load(CUBE,"obj",null);
            BufferedImage lit=render(cube,true,true),unshadowed=render(cube,true,false),unlit=render(cube,false,false);
            check(difference(lit,unshadowed)>30,"Shadow map must change visible pixels");check(difference(unshadowed,unlit)>100,"Lighting must change visible pixels");
            BufferedImage textured=render(obj,true,true);check(difference(lit,textured)>100,"Texture/material must affect pixels");
            Model3d depth=new Model3d();Material red=new Material(),blue=new Material();red.r=1;red.g=red.b=0;blue.r=blue.g=0;blue.b=1;
            Vec n=new Vec(0,0,1);
            for(int i=0;i<2;i++) { double z=i==0?.4:0;depth.add(new Vertex(new Vec(-1,-1,z),n,0,0),new Vertex(new Vec(1,-1,z),n,0,0),new Vertex(new Vec(0,1,z),n,0,0),i==0?red:blue); }
            BufferedImage occlusion=render(depth,false,false);check((occlusion.getRGB(160,120)&0xffffff)==0xff0000,"Depth buffer preserves front triangle");
            System.out.println("Model3dTest passed: OBJ/MTL, GLB, ASCII/binary STL, errors, textures, lighting, depth, shadows.");
        } finally { try(var files=Files.walk(dir)) { for(Path path:files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); } }
    }
    private static Model3d load(String text,String format,Path base) throws IOException { return Model3dLoader.load(text.getBytes(StandardCharsets.UTF_8),format,base); }
    private static BufferedImage render(Model3d model,boolean lighting,boolean shadows) {
        return new Model3dRenderer(new Model3dRenderer.Settings(320,240,0,0,0,1,lighting,true,shadows,true,true,.2,1,new Vec(-3,5,4),0xff20242b)).render(model);
    }
    private static int difference(BufferedImage a,BufferedImage b) { int count=0;for(int y=0;y<a.getHeight();y++)for(int x=0;x<a.getWidth();x++)if(a.getRGB(x,y)!=b.getRGB(x,y))count++;return count; }
    private static void check(boolean condition,String message) { if(!condition)throw new AssertionError(message); }
    private static void expectFailure(byte[] data,String format,Path base) throws Exception { try { Model3dLoader.load(data,format,base);throw new AssertionError("Accepted invalid "+format); }catch(IOException expected){} }
    @Test
    void glbMaterialChannelsAndTextureTransform() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2,2,BufferedImage.TYPE_INT_RGB),"png",bytes);
        byte[] scene = glb(bytes.toByteArray(), json -> json
                .replace("\"asset\":", "\"extensionsRequired\":[\"KHR_texture_transform\"],\"asset\":")
                .replace("\"TEXCOORD_0\":1", "\"TEXCOORD_1\":1,\"COLOR_0\":0")
                .replace("\"baseColorTexture\":{\"index\":0}", """
                    "metallicRoughnessTexture":{"index":0,"texCoord":1},
                    "baseColorTexture":{"index":0,"extensions":{"KHR_texture_transform":{
                        "texCoord":1,"scale":[0.5,0.25],"offset":[0.1,0.2]}}}
                    """)
                .replace("\"pbrMetallicRoughness\":", """
                    "normalTexture":{"index":0,"texCoord":1,"scale":0.5},
                    "emissiveTexture":{"index":0,"texCoord":1},
                    "occlusionTexture":{"index":0,"texCoord":1,"strength":0.25},
                    "pbrMetallicRoughness":
                    """));
        Model3d model = Model3dLoader.load(scene,"glb",null);
        Material m = model.materials.getFirst();
        check(model.textureCount()==1 && m.texture==m.normalMap.image() && m.texture==m.occlusionMap.image()
                && m.texture==m.emissiveMap.image() && m.texture==m.metallicRoughnessMap.image(), "Shared GLB image");
        check(m.normalScale==.5 && m.occlusionStrength==.25 && !m.flipV, "Material map controls");
        Vertex b = model.triangles.getFirst().b();
        check(Math.abs(m.uv.u(b)-.6)<1e-6 && Math.abs(m.uv.v(b)-.2)<1e-6, "Transformed second UV set");
        check(b.color().equals(new Vec(1,0,0)), "Vertex colors survive normalization");
    }

    private static byte[] glb(byte[] png) {
        return glb(png, java.util.function.UnaryOperator.identity());
    }

    private static byte[] glb(byte[] png, java.util.function.UnaryOperator<String> edit) {
        ByteBuffer bin=ByteBuffer.allocate(68+png.length).order(ByteOrder.LITTLE_ENDIAN);
        for(float f:new float[]{0,0,0,0,0,1,0,0,1,0,0,1,0,0,1})bin.putFloat(f);
        bin.putShort((short)0).putShort((short)1).putShort((short)2).putShort((short)0).put(png);
        String json="""
            {"asset":{"version":"2.0"},"buffers":[{"byteLength":%d}],
             "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":60,"byteStride":20},{"buffer":0,"byteOffset":60,"byteLength":6},{"buffer":0,"byteOffset":68,"byteLength":%d}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":0,"byteOffset":12,"componentType":5126,"count":3,"type":"VEC2"},{"bufferView":1,"componentType":5123,"count":3,"type":"SCALAR"}],
             "images":[{"bufferView":2,"mimeType":"image/png"}],"textures":[{"source":0}],
             "materials":[{"pbrMetallicRoughness":{"baseColorFactor":[1,1,1,1],"metallicFactor":0.2,"roughnessFactor":0.4,"baseColorTexture":{"index":0}}}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1},"indices":2,"material":0}]}],
             "nodes":[{"translation":[5,0,0],"children":[1,2]},{"mesh":0},{"mesh":0,"translation":[2,0,0],"scale":[2,1,1]}],"scenes":[{"nodes":[0]}],"scene":0}
            """.formatted(bin.capacity(),png.length);
        byte[] raw=edit.apply(json).getBytes(StandardCharsets.UTF_8);int jsonLength=(raw.length+3)/4*4,binLength=(bin.capacity()+3)/4*4;
        ByteBuffer result=ByteBuffer.allocate(28+jsonLength+binLength).order(ByteOrder.LITTLE_ENDIAN);
        result.putInt(0x46546c67).putInt(2).putInt(result.capacity()).putInt(jsonLength).putInt(0x4e4f534a).put(raw);while(result.position()<20+jsonLength)result.put((byte)' ');
        result.putInt(binLength).putInt(0x004e4942).put(bin.array());return result.array();
    }
}
