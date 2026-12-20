package com.loom.splat;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Standard Gaussian PLY (ASCII or binary, either endian), SH degrees 0 through 3. */
public final class GaussianPly {
    public static final int STRIDE = 60; // center/alpha, symmetric covariance, 16 RGB SH coefficients
    public final float[] data;
    public final int count;
    public final GaussianCamera camera;
    private GaussianPly(float[] data, int count, GaussianCamera camera) { this.data = data; this.count = count; this.camera=camera; }
    private record Property(String type, String name) {}

    public static GaussianPly load(Path path, int maxSplats) throws IOException {
        try (BufferedInputStream input = new BufferedInputStream(Files.newInputStream(path))) {
            if (!"ply".equals(line(input))) throw new IOException("Not a PLY file: " + path);
            String format = "";
            int count = -1, headerBytes = 4;
            boolean vertex = false, firstElement = true;
            List<Property> properties = new ArrayList<>();
            while (true) {
                String line = line(input);
                headerBytes += line.length() + 1;
                if (headerBytes > 65536) throw new IOException("PLY header exceeds 64 KiB");
                String[] parts = line.trim().split("\\s+");
                if (parts[0].equals("end_header")) break;
                if (parts[0].equals("format") && parts.length == 3) format = parts[1];
                if (parts[0].equals("element") && parts.length == 3) {
                    vertex = parts[1].equals("vertex");
                    if (vertex) {
                        if (!firstElement || count != -1) throw new IOException("Expected vertex as the first PLY element; compressed PLY is not supported");
                        try { count = Integer.parseInt(parts[2]); } catch (NumberFormatException e) { throw new IOException("Invalid vertex count", e); }
                    }
                    firstElement = false;
                }
                if (parts[0].equals("property") && vertex) {
                    if (parts.length != 3 || parts[1].equals("list")) throw new IOException("Unsupported vertex property");
                    if (properties.stream().anyMatch(p -> p.name.equals(parts[2]))) throw new IOException("Duplicate PLY property: " + parts[2]);
                    properties.add(new Property(parts[1], parts[2]));
                    if (properties.size() > 128) throw new IOException("Too many vertex properties");
                }
            }
            if (count < 1 || count > maxSplats || count > Integer.MAX_VALUE / STRIDE) throw new IOException("PLY vertex count must be 1.." + maxSplats);
            if (!List.of("ascii", "binary_little_endian", "binary_big_endian").contains(format)) throw new IOException("Unsupported PLY format: " + format);
            Map<String,Integer> index = new HashMap<>();
            for (int i=0; i<properties.size(); i++) index.put(properties.get(i).name, i);
            for (String required : List.of("x", "y", "z", "opacity", "scale_0", "scale_1", "scale_2", "rot_0", "rot_1", "rot_2", "rot_3", "f_dc_0", "f_dc_1", "f_dc_2"))
                if (!index.containsKey(required)) throw new IOException("Missing Gaussian property " + required + "; a point-cloud PLY is not a trained splat");
            int rest = 0;
            while (index.containsKey("f_rest_" + rest)) rest++;
            final int restCount = rest;
            if (!List.of(0,9,24,45).contains(rest) || index.keySet().stream().filter(s -> s.startsWith("f_rest_")).count() != restCount)
                throw new IOException("Incomplete or unsupported spherical harmonics");
            float[] data = new float[Math.multiplyExact(count, STRIDE)];
            double[] values = new double[properties.size()];
            double[] lo = {Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
            double[] hi = {Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
            DataInputStream binary = new DataInputStream(input);
            Scanner ascii = format.equals("ascii") ? new Scanner(input, StandardCharsets.US_ASCII).useLocale(Locale.ROOT) : null;
            for (int i=0; i<count; i++) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("PLY loading cancelled");
                for (int j=0; j<values.length; j++) {
                    if (ascii != null) {
                        if (!ascii.hasNextDouble()) throw new IOException("Truncated or invalid ASCII vertex " + i);
                        values[j] = ascii.nextDouble();
                    } else values[j] = scalar(binary, properties.get(j).type, format.equals("binary_little_endian"));
                    if (!Double.isFinite(values[j]) || Math.abs(values[j]) > Float.MAX_VALUE) throw new IOException("Non-finite/out-of-range PLY value at vertex " + i);
                }
                int offset = i * STRIDE;
                for (int a=0; a<3; a++) {
                    double v=values[index.get(List.of("x","y","z").get(a))];
                    data[offset+a]=(float)v; lo[a]=Math.min(lo[a],v); hi[a]=Math.max(hi[a],v);
                    data[offset+12+a]=(float)values[index.get("f_dc_"+a)];
                    for (int k=0; k<rest/3; k++) data[offset+15+k*3+a]=(float)values[index.get("f_rest_"+(a*(rest/3)+k))];
                }
                data[offset+3]=(float)(1/(1+Math.exp(-values[index.get("opacity")])));
                double w=values[index.get("rot_0")], x=values[index.get("rot_1")], y=values[index.get("rot_2")], z=values[index.get("rot_3")];
                double norm=Math.sqrt(w*w+x*x+y*y+z*z);
                if (norm < 1e-12) throw new IOException("Zero quaternion at vertex " + i);
                w/=norm; x/=norm; y/=norm; z/=norm;
                double[][] r={{1-2*(y*y+z*z),2*(x*y-w*z),2*(x*z+w*y)},
                    {2*(x*y+w*z),1-2*(x*x+z*z),2*(y*z-w*x)}, {2*(x*z-w*y),2*(y*z+w*x),1-2*(x*x+y*y)}};
                int[][] components={{0,0},{1,1},{2,2},{0,1},{0,2},{1,2}};
                double[] scale=new double[3];
                for(int a=0;a<3;a++) {
                    double logScale=values[index.get("scale_"+a)];
                    if (logScale < -40 || logScale > 40) throw new IOException("Gaussian scale outside supported range");
                    scale[a]=Math.exp(2*logScale);
                }
                for(int k=0;k<6;k++) {
                    double c=0; for(int a=0;a<3;a++) c+=r[components[k][0]][a]*r[components[k][1]][a]*scale[a];
                    data[offset+4+k]=(float)c;
                }
            }
            double extent=Math.max(hi[0]-lo[0],Math.max(hi[1]-lo[1],hi[2]-lo[2]));
            if (extent < 1e-12) extent = 1;
            double factor=2/extent;
            double[] center={lo[0]/2+hi[0]/2,lo[1]/2+hi[1]/2,lo[2]/2+hi[2]/2};
            for(int i=0;i<count;i++) {
                int offset=i*STRIDE;
                for(int a=0;a<3;a++) data[offset+a]=(float)((data[offset+a]-(lo[a]/2+hi[a]/2))*factor);
                for(int k=0;k<6;k++) {
                    data[offset+4+k]*=(float)(factor*factor);
                    if(!Float.isFinite(data[offset+4+k])) throw new IOException("Gaussian covariance outside supported range");
                }
            }
            return new GaussianPly(data,count,GaussianCamera.load(path,center,factor,data,count));
        } catch (EOFException e) { throw new IOException("Truncated binary PLY: " + path, e); }
    }

    private static String line(InputStream input) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        int c;
        while((c=input.read()) != '\n') {
            if(c<0) throw new EOFException("Truncated PLY header");
            if(c!='\r') bytes.write(c);
            if(bytes.size()>65536) throw new IOException("PLY header line too long");
        }
        return bytes.toString(StandardCharsets.US_ASCII);
    }
    private static double scalar(DataInputStream in, String type, boolean le) throws IOException {
        return switch(type) {
            case "float", "float32" -> Float.intBitsToFloat(le ? Integer.reverseBytes(in.readInt()) : in.readInt());
            case "double", "float64" -> Double.longBitsToDouble(le ? Long.reverseBytes(in.readLong()) : in.readLong());
            case "char", "int8" -> in.readByte();
            case "uchar", "uint8" -> in.readUnsignedByte();
            case "short", "int16" -> le ? Short.reverseBytes(in.readShort()) : in.readShort();
            case "ushort", "uint16" -> Short.toUnsignedInt(le ? Short.reverseBytes(in.readShort()) : in.readShort());
            case "int", "int32" -> le ? Integer.reverseBytes(in.readInt()) : in.readInt();
            case "uint", "uint32" -> Integer.toUnsignedLong(le ? Integer.reverseBytes(in.readInt()) : in.readInt());
            default -> throw new IOException("Unsupported PLY scalar type: " + type);
        };
    }
}
