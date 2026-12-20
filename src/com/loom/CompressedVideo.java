package com.loom;

import com.jinteractive.media.Video;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.plugins.jpeg.JPEGImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;

public class CompressedVideo extends Video {
    private final float quality; // 0.0f to 1.0f
    private final int targetWidth;
    private final int targetHeight;
    
    // Cache for decompressed frames
    private List<SoftFrameReference> frameCache;
    private List<byte[]> compressedFrames;
    
    private static class SoftFrameReference extends java.lang.ref.SoftReference<BufferedImage> {
        private final int index;
        
        public SoftFrameReference(BufferedImage frame, int index) {
            super(frame);
            this.index = index;
        }
        
        public int getIndex() {
            return index;
        }
    }

    public CompressedVideo(List<BufferedImage> frames, float frameRate, int width, int height, float quality) {
        super(null, null, frameRate, null, width, height, frames.size() / frameRate);
        this.quality = Math.max(0.0f, Math.min(1.0f, quality));
        
        // Calculate target dimensions based on quality
        float scaleFactor = 0.25f + (0.75f * quality); // Scale from 25% to 100% based on quality
        this.targetWidth = Math.max(32, (int)(width * scaleFactor));
        this.targetHeight = Math.max(32, (int)(height * scaleFactor));
        
        this.frameCache = new ArrayList<>(frames.size());
        for (int i = 0; i < frames.size(); i++) {
            frameCache.add(null);
        }
        
        compressFrames(frames);
    }

    private void compressFrames(List<BufferedImage> frames) {
        compressedFrames = new ArrayList<>(frames.size());
        
        try {
            ImageWriter jpegWriter = ImageIO.getImageWritersByFormatName("jpg").next();
            JPEGImageWriteParam jpegParams = new JPEGImageWriteParam(null);
            jpegParams.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            jpegParams.setCompressionQuality(quality);
            
            for (BufferedImage frame : frames) {
                // Scale down the image if needed
                BufferedImage scaledFrame = frame;
                if (frame.getWidth() != targetWidth || frame.getHeight() != targetHeight) {
                    scaledFrame = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
                    Graphics2D g2d = scaledFrame.createGraphics();
                    g2d.drawImage(frame.getScaledInstance(targetWidth, targetHeight, Image.SCALE_FAST), 0, 0, null);
                    g2d.dispose();
                }
                
                // Compress the frame
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                MemoryCacheImageOutputStream outputStream = new MemoryCacheImageOutputStream(baos);
                jpegWriter.setOutput(outputStream);
                jpegWriter.write(null, new IIOImage(scaledFrame, null, null), jpegParams);
                outputStream.close();
                
                compressedFrames.add(baos.toByteArray());
            }
            
            jpegWriter.dispose();
            
        } catch (IOException e) {
            throw new RuntimeException("Failed to compress frames", e);
        }
    }

    @Override
    public List<BufferedImage> getFrames() {
    	if(compressedFrames == null) return null;
        List<BufferedImage> frames = new ArrayList<>(compressedFrames.size());
        for (int i = 0; i < compressedFrames.size(); i++) {
            frames.add(getFrame(i));
        }
        return frames;
    }
    
    // New method to get a single frame
    public BufferedImage getFrame(int index) {
        if (index < 0 || index >= compressedFrames.size()) {
            throw new IndexOutOfBoundsException("Frame index out of bounds: " + index);
        }
        
        // Check cache first
        SoftFrameReference ref = frameCache.get(index);
        BufferedImage frame = (ref != null) ? ref.get() : null;
        
        if (frame == null) {
            // Cache miss - decompress frame
            try {
                ByteArrayInputStream bais = new ByteArrayInputStream(compressedFrames.get(index));
                frame = ImageIO.read(bais);
                frameCache.set(index, new SoftFrameReference(frame, index));
            } catch (IOException e) {
                throw new RuntimeException("Failed to decompress frame " + index, e);
            }
        }
        
        return frame;
    }

    @Override
    public void dispose() {
        if (compressedFrames != null) {
            compressedFrames.clear();
            compressedFrames = null;
        }
        if (frameCache != null) {
            frameCache.clear();
            frameCache = null;
        }
        super.dispose();
    }

    @Override
    public CompressedVideo clone() {
        List<BufferedImage> clonedFrames = getFrames(); // Will use cache if available
        return new CompressedVideo(clonedFrames, getFrameRate(), getWidth(), getHeight(), quality);
    }

    @Override
    public int getFrameCount() {
        return compressedFrames != null ? compressedFrames.size() : 0;
    }

    @Override
    public String toString() {
        long totalCompressedBytes = 0;
        if (compressedFrames != null) {
            for (byte[] frame : compressedFrames) {
                totalCompressedBytes += frame.length;
            }
        }

        return String.format("CompressedVideo{dimensions=%dx%d, targetDimensions=%dx%d, " +
                           "frameCount=%d, frameRate=%.2f, quality=%.2f, " +
                           "compressedSize=%s, avgFrameSize=%s}",
            getWidth(), getHeight(), targetWidth, targetHeight,
            getFrameCount(),
            getFrameRate(), quality,
            formatBytes(totalCompressedBytes),
            formatBytes(compressedFrames != null && !compressedFrames.isEmpty() ? 
                totalCompressedBytes / compressedFrames.size() : 0));
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }

    public float getQuality() {
        return quality;
    }

    public int getTargetWidth() {
        return targetWidth;
    }

    public int getTargetHeight() {
        return targetHeight;
    }
}