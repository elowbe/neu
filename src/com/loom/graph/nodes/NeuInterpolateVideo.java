package com.loom.graph.nodes;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class NeuInterpolateVideo extends Node {
    {
        nodeDescription = "Resamples a Video to targetFPS while preserving duration and audio: drops frames for a lower rate or linearly blends adjacent frames for a higher rate.";
    }

    public NeuInterpolateVideo(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        addAttribute(new Attribute(this, Number.class, "targetFPS", IOState.INPUT, true));
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video inputVideo = getAttributeValueAs("inputVideo", Video.class);
        Integer targetFPS = getAttributeValueAs("targetFPS", Number.class).intValue();
        
        // Get relevant values from input video
        List<BufferedImage> frames = inputVideo.getFrames();
        byte[] audioData = inputVideo.getAudioData();
        float frameRate = inputVideo.getFrameRate();
        int width = inputVideo.getWidth();
        int height = inputVideo.getHeight();
        double duration = inputVideo.getDuration();

        // If target FPS matches current FPS, return clone of input
        if (targetFPS == frameRate) {
            getAttribute("outputVideo").setValue(inputVideo.clone());
            return;
        }

        int originalFrameCount = frames.size();
        float frameDuration = 1.0f / frameRate;
        float targetFrameDuration = 1.0f / targetFPS;
        int targetFrameCount = (int) (duration * targetFPS);
        
        List<BufferedImage> outputFrames = new ArrayList<>(targetFrameCount);
        
        if (targetFPS < frameRate) {
            // Reducing frame rate - pick frames at regular intervals
            float frameInterval = frameRate / targetFPS;
            for (int i = 0; i < targetFrameCount; i++) {
                int sourceFrameIndex = (int)(i * frameInterval);
                if (sourceFrameIndex >= originalFrameCount) {
                    sourceFrameIndex = originalFrameCount - 1;
                }
                outputFrames.add(copyFrame(frames.get(sourceFrameIndex), width, height));
            }
        } else {
            // Increasing frame rate - interpolate between frames
            for (int i = 0; i < targetFrameCount; i++) {
                float targetTime = i * targetFrameDuration;
                int originalFrameIndex = (int) (targetTime / frameDuration);
                float alpha = (targetTime % frameDuration) / frameDuration;
                
                if (originalFrameIndex >= originalFrameCount - 1) {
                    outputFrames.add(copyFrame(frames.get(originalFrameCount - 1), width, height));
                    continue;
                }
                
                BufferedImage frame1 = frames.get(originalFrameIndex);
                BufferedImage frame2 = frames.get(originalFrameIndex + 1);
                outputFrames.add(interpolateFrames(frame1, frame2, alpha, width, height));
            }
        }
        
        // Handle audio resampling
        byte[] outputAudio = null;
        if (audioData != null && inputVideo.getAudioFormat() != null) {
            int bytesPerSample = inputVideo.getAudioFormat().getFrameSize();
            float audioScale = (float)targetFPS / frameRate;
            int newAudioLength = (int) (audioData.length * audioScale);
            outputAudio = new byte[newAudioLength];
            
            for (int i = 0; i < newAudioLength; i += bytesPerSample) {
                float sourcePos = i / audioScale;
                int sourceIndex = (int) (sourcePos / bytesPerSample) * bytesPerSample;
                
                if (sourceIndex + bytesPerSample <= audioData.length) {
                    System.arraycopy(audioData, sourceIndex, outputAudio, i, bytesPerSample);
                }
            }
        }
        
        Video outputVideo = new Video(
            outputFrames,
            outputAudio,
            targetFPS,
            inputVideo.getAudioFormat(),
            width,
            height,
            duration
        );
        
        getAttribute("outputVideo").setValue(outputVideo);
    }

    private BufferedImage interpolateFrames(BufferedImage frame1, BufferedImage frame2, float alpha, int width, int height) {
        BufferedImage result = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = result.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                int rgb1 = frame1.getRGB(x, y);
                int rgb2 = frame2.getRGB(x, y);
                
                int r1 = (rgb1 >> 16) & 0xFF;
                int g1 = (rgb1 >> 8) & 0xFF;
                int b1 = rgb1 & 0xFF;
                
                int r2 = (rgb2 >> 16) & 0xFF;
                int g2 = (rgb2 >> 8) & 0xFF;
                int b2 = rgb2 & 0xFF;
                
                int r = (int) (r1 + alpha * (r2 - r1));
                int g = (int) (g1 + alpha * (g2 - g1));
                int b = (int) (b1 + alpha * (b2 - b1));
                
                result.setRGB(x, y, (r << 16) | (g << 8) | b);
            }
        }
        
        g2d.dispose();
        return result;
    }

    private BufferedImage copyFrame(BufferedImage frame, int width, int height) {
        BufferedImage copy = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = copy.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.drawImage(frame, 0, 0, null);
        g2d.dispose();
        return copy;
    }
}