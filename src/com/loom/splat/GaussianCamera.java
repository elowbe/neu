package com.loom.splat;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import org.json.*;

/** A training-camera sidecar keeps the initial view independent of background outliers. */
public final class GaussianCamera {
    public final float[] rotation, translation;
    public final float focalX, focalY, centerX, centerY, imageWidth, imageHeight, distance;
    private GaussianCamera(float[] r,float[] t,float fx,float fy,float cx,float cy,float w,float h,float d) {
        rotation=r;translation=t;focalX=fx;focalY=fy;centerX=cx;centerY=cy;imageWidth=w;imageHeight=h;distance=d;
    }
    public static Path sidecar(Path ply) {return ply.resolveSibling(ply.getFileName()+".camera.json");}
    public static void exportColmap(Path model,Path ply) throws IOException {
        Map<Integer,JSONObject> cameras=new HashMap<>();
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(model.resolve("cameras.bin"))))) {
            long count=readLong(in);
            if(count<1||count>1000000) throw new IOException("Invalid COLMAP camera count");
            for(long i=0;i<count;i++) {
                int id=readInt(in),type=readInt(in);long w=readLong(in),h=readLong(in);
                int[] lengths={3,4,4,5,8,8,12,5,4,5,12,16};
                if(type<0||type>=lengths.length) throw new IOException("Unsupported COLMAP camera model "+type);
                double[] p=new double[lengths[type]];for(int k=0;k<p.length;k++)p[k]=readDouble(in);
                if(type==0||type==1) cameras.put(id,new JSONObject().put("width",w).put("height",h)
                    .put("fx",p[0]).put("fy",type==0?p[0]:p[1]).put("cx",p[type==0?1:2]).put("cy",p[type==0?2:3]));
            }
        }
        JSONObject first=null;String firstName=null;
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(model.resolve("images.bin"))))) {
            long count=readLong(in);
            if(count<1||count>10000000) throw new IOException("Invalid COLMAP image count");
            for(long i=0;i<count;i++) {
                readInt(in);double[] q=new double[4],t=new double[3];
                for(int k=0;k<4;k++)q[k]=readDouble(in);for(int k=0;k<3;k++)t[k]=readDouble(in);
                JSONObject camera=cameras.get(readInt(in));var name=new ByteArrayOutputStream();int b;
                while((b=in.readUnsignedByte())!=0) {if(name.size()>65536)throw new IOException("Invalid COLMAP image name");name.write(b);}
                long points=readLong(in);if(points<0||points>100000000)throw new IOException("Invalid COLMAP observation count");in.skipNBytes(points*24);
                String n=name.toString(java.nio.charset.StandardCharsets.UTF_8);
                if(camera!=null&&(firstName==null||n.compareTo(firstName)<0)) {
                    firstName=n;first=new JSONObject(camera.toString()).put("quaternion",q).put("translation",t).put("image",n).put("version",1);
                }
            }
        }
        if(first==null)throw new IOException("A SIMPLE_PINHOLE or PINHOLE training camera is required for the splat preview");
        Files.writeString(sidecar(ply),first.toString(2));
    }
    static GaussianCamera load(Path ply,double[] center,double scale,float[] data,int count) throws IOException {
        if(!Files.isRegularFile(sidecar(ply)))return null;
        try {
            JSONObject json=new JSONObject(Files.readString(sidecar(ply)));JSONArray q=json.getJSONArray("quaternion"),t=json.getJSONArray("translation");
            double w=q.getDouble(0),x=q.getDouble(1),y=q.getDouble(2),z=q.getDouble(3),norm=Math.sqrt(w*w+x*x+y*y+z*z);
            if(!Double.isFinite(norm)||norm<1e-12)throw new IOException("Invalid preview camera rotation");
            w/=norm;x/=norm;y/=norm;z/=norm;
            // COLMAP camera is +Z forward, +Y down. OpenGL camera is -Z forward, +Y up.
            double[][] rows={{1-2*(y*y+z*z),2*(x*y-w*z),2*(x*z+w*y)},
                {-2*(x*y+w*z),-(1-2*(x*x+z*z)),-2*(y*z-w*x)},
                {-2*(x*z-w*y),-2*(y*z+w*x),-(1-2*(x*x+y*y))}};
            float[] r=new float[9],tr=new float[3];
            for(int a=0;a<3;a++) {
                double v=(a==0?1:-1)*t.getDouble(a);for(int b=0;b<3;b++){r[b*3+a]=(float)rows[a][b];v+=rows[a][b]*center[b];}
                tr[a]=(float)(v*scale);if(!Float.isFinite(tr[a]))throw new IOException("Invalid preview camera translation");
            }
            float[] depths=new float[count];int n=0;
            for(int i=0;i<count;i++){int b=i*GaussianPly.STRIDE;float depth=-(r[2]*data[b]+r[5]*data[b+1]+r[8]*data[b+2]+tr[2]);if(depth>0&&data[b+3]>.1)depths[n++]=depth;}
            Arrays.sort(depths,0,n);float d=n==0?3.5f:depths[n/2];
            float fx=json.getFloat("fx"),fy=json.getFloat("fy"),iw=json.getFloat("width"),ih=json.getFloat("height"),cx=json.getFloat("cx"),cy=json.getFloat("cy");
            if(!(fx>0&&fy>0&&iw>0&&ih>0)||!Float.isFinite(fx+fy+iw+ih+cx+cy))throw new IOException("Invalid preview camera intrinsics");
            return new GaussianCamera(r,tr,fx,fy,cx,cy,iw,ih,d);
        } catch(JSONException e) {throw new IOException("Invalid splat camera sidecar: "+sidecar(ply),e);}
    }
    private static int readInt(DataInputStream in)throws IOException{return Integer.reverseBytes(in.readInt());}
    private static long readLong(DataInputStream in)throws IOException{return Long.reverseBytes(in.readLong());}
    private static double readDouble(DataInputStream in)throws IOException{return Double.longBitsToDouble(readLong(in));}
}
