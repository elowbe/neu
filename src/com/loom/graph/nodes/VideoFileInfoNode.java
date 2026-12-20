package com.loom.graph.nodes;

import java.io.File;

import org.bytedeco.javacv.*;
import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avcodec.AVCodecParameters;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class VideoFileInfoNode extends Node {
    {
        nodeDescription = "Probes a video file with FFmpegFrameGrabber and returns dimensions, frame rate/count, duration, source path, and audio codec/format metadata without loading all frames into a Video.";
    }

    public VideoFileInfoNode(Graph graph) {
        super(graph);
        // Input attribute
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));

        // Output attributes - basic info
        addAttribute(new Attribute(this, Integer.class, "width", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "height", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Float.class, "frameRate", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Double.class, "duration", IOState.OUTPUT, false));

        // Output attributes - frame info
        addAttribute(new Attribute(this, Integer.class, "frameType", IOState.OUTPUT, false));

        // Output attributes - audio info
        addAttribute(new Attribute(this, Boolean.class, "hasAudio", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Float.class, "audioSampleRate", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "audioChannels", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "audioBitsPerSample", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "audioEncoding", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "audioDataSize", IOState.OUTPUT, false));

        // Output attributes - source info
        addAttribute(new Attribute(this, String.class, "sourcePath", IOState.OUTPUT, false));

        // Error output
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = getAttributeValueAs("filePath", String.class);

        if (filePath == null || filePath.trim().isEmpty()) {
            setError("Input file path must be provided");
            return;
        }

        File videoFile = new File(filePath);
        if (!videoFile.exists()) {
            setError("Video file does not exist: " + filePath);
            return;
        }

        FFmpegFrameGrabber grabber = null;
        try {
            // Initialize the grabber for the input video file
            grabber = new FFmpegFrameGrabber(videoFile);
            grabber.start();

            // Get basic video information
            int width = grabber.getImageWidth();
            int height = grabber.getImageHeight();
            double frameRate = grabber.getVideoFrameRate();
            double duration = grabber.getLengthInTime() / 1000000.0; // Convert from microseconds to seconds
            int frameCount = grabber.getLengthInFrames();

            // Set basic video information
            getAttribute("width").setValue(width);
            getAttribute("height").setValue(height);
            getAttribute("frameRate").setValue((float) frameRate);
            getAttribute("duration").setValue(duration);
            getAttribute("frameCount").setValue(frameCount);

            // Get audio information
            boolean hasAudio = grabber.getAudioChannels() > 0;
            getAttribute("hasAudio").setValue(hasAudio);

            if (hasAudio) {
                float audioSampleRate = grabber.getSampleRate();
                int audioChannels = grabber.getAudioChannels();
                
                // Get audio format information
                AVFormatContext formatContext = grabber.getFormatContext();
                String audioEncoding = "";
                int bitsPerSample = 16; // default
                long audioDataSize = 0;
                
                // Find the audio stream
                for (int i = 0; i < formatContext.nb_streams(); i++) {
                    if (formatContext.streams(i).codecpar().codec_type() == avutil.AVMEDIA_TYPE_AUDIO) {
                        AVCodecParameters codecpar = formatContext.streams(i).codecpar();
                        audioEncoding = avcodec.avcodec_get_name(codecpar.codec_id()).getString();
                        
                        // Try to determine bits per sample based on format
                        switch (codecpar.format()) {
                            case avutil.AV_SAMPLE_FMT_U8:
                            case avutil.AV_SAMPLE_FMT_U8P:
                                bitsPerSample = 8;
                                break;
                            case avutil.AV_SAMPLE_FMT_S16:
                            case avutil.AV_SAMPLE_FMT_S16P:
                                bitsPerSample = 16;
                                break;
                            case avutil.AV_SAMPLE_FMT_S32:
                            case avutil.AV_SAMPLE_FMT_S32P:
                            case avutil.AV_SAMPLE_FMT_FLT:
                            case avutil.AV_SAMPLE_FMT_FLTP:
                                bitsPerSample = 32;
                                break;
                            case avutil.AV_SAMPLE_FMT_DBL:
                            case avutil.AV_SAMPLE_FMT_DBLP:
                                bitsPerSample = 64;
                                break;
                        }
                        
                        // Calculate audio data size (bitrate * duration / 8)
                        if (formatContext.streams(i).codecpar().bit_rate() > 0) {
                            audioDataSize = (long) (formatContext.streams(i).codecpar().bit_rate() * duration / 8);
                        }
                        break;
                    }
                }
                
                // Set audio information
                getAttribute("audioSampleRate").setValue(audioSampleRate);
                getAttribute("audioChannels").setValue(audioChannels);
                getAttribute("audioBitsPerSample").setValue(bitsPerSample);
                getAttribute("audioEncoding").setValue(audioEncoding);
                getAttribute("audioDataSize").setValue(audioDataSize);
            }

            // Set source path
            getAttribute("sourcePath").setValue(filePath);

            // Clear any previous error
            getAttribute("error").setValue(null);

        } catch (Exception e) {
            e.printStackTrace();
            setError("Error analyzing video: " + e.getMessage());
        } finally {
            // Always close the grabber
            if (grabber != null) {
                try {
                    grabber.stop();
                    grabber.release();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    private void setError(String errorMessage) {
        // Set error message
        getAttribute("error").setValue(errorMessage);
    }
}