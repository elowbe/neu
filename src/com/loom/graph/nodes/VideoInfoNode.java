package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import javax.sound.sampled.AudioFormat;

import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoInfoNode extends Node {
    {
        nodeDescription = "Returns a Video object's dimensions, frame count/rate, duration, source path, image type, audio format details, and estimated frame/total memory usage.";
    }

    public VideoInfoNode(Graph graph) {
        super(graph);
        // Input attribute
        addAttribute(new Attribute(this, Video.class, "inputVideo", IOState.INPUT, true));
        
        // Output attributes - basic info
        addAttribute(new Attribute(this, Integer.class, "width", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Double.class, "duration", IOState.OUTPUT, false));
        
        // Output attributes - frame info
        addAttribute(new Attribute(this, Integer.class, "frameType", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "estimatedFrameMemory", IOState.OUTPUT, false));
        
        // Output attributes - audio info
        addAttribute(new Attribute(this, Boolean.class, "hasAudio", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Float.class, "audioSampleRate", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "audioChannels", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "audioBitsPerSample", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "audioEncoding", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "audioDataSize", IOState.OUTPUT, false));
        
        // Output attributes - memory usage
        addAttribute(new Attribute(this, Long.class, "totalEstimatedMemory", IOState.OUTPUT, false));
        
        // Output attributes - source info
        addAttribute(new Attribute(this, String.class, "sourcePath", IOState.OUTPUT, false));
        
        // Error output
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        Video video = getAttributeValueAs("inputVideo", Video.class);

        if (video == null) {
            setError("Input video must be provided");
            return;
        }

        try {
            // Basic video information
            getAttribute("width").setValue(video.getWidth());
            getAttribute("height").setValue(video.getHeight());
            getAttribute("frameCount").setValue(video.getFrameCount());
            getAttribute("frameRate").setValue(video.getFrameRate());
            getAttribute("duration").setValue(video.getDuration());
            
            // Frame information
            BufferedImage firstFrame = video.getFrames().get(0);
            getAttribute("frameType").setValue(firstFrame.getType());
            long bytesPerFrame = (long) video.getWidth() * video.getHeight() * 4; // Assuming 4 bytes per pixel
            getAttribute("estimatedFrameMemory").setValue(bytesPerFrame);
            
            // Audio information
            AudioFormat audioFormat = video.getAudioFormat();
            byte[] audioData = video.getAudioData();
            boolean hasAudio = (audioFormat != null && audioData != null);
            getAttribute("hasAudio").setValue(hasAudio);
            
            if (hasAudio) {
                getAttribute("audioSampleRate").setValue(audioFormat.getSampleRate());
                getAttribute("audioChannels").setValue(audioFormat.getChannels());
                getAttribute("audioBitsPerSample").setValue(audioFormat.getSampleSizeInBits());
                getAttribute("audioEncoding").setValue(audioFormat.getEncoding().toString());
                getAttribute("audioDataSize").setValue((long) audioData.length);
            } else {
                getAttribute("audioSampleRate").setValue(null);
                getAttribute("audioChannels").setValue(null);
                getAttribute("audioBitsPerSample").setValue(null);
                getAttribute("audioEncoding").setValue(null);
                getAttribute("audioDataSize").setValue(null);
            }
            
            // Memory usage
            long totalMemory = bytesPerFrame * video.getFrameCount();
            if (hasAudio) {
                totalMemory += audioData.length;
            }
            getAttribute("totalEstimatedMemory").setValue(totalMemory);
            
            // Source information
            getAttribute("sourcePath").setValue(video.getSourcePath());
            
            // Clear any previous error
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            setError("Error analyzing video: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        // Clear all outputs
        getAttribute("width").setValue(null);
        getAttribute("height").setValue(null);
        getAttribute("frameCount").setValue(null);
        getAttribute("frameRate").setValue(null);
        getAttribute("duration").setValue(null);
        getAttribute("frameType").setValue(null);
        getAttribute("estimatedFrameMemory").setValue(null);
        getAttribute("hasAudio").setValue(null);
        getAttribute("audioSampleRate").setValue(null);
        getAttribute("audioChannels").setValue(null);
        getAttribute("audioBitsPerSample").setValue(null);
        getAttribute("audioEncoding").setValue(null);
        getAttribute("audioDataSize").setValue(null);
        getAttribute("totalEstimatedMemory").setValue(null);
        getAttribute("sourcePath").setValue(null);
        
        // Set error message
        getAttribute("error").setValue(errorMessage);
    }
}