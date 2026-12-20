package com.loom.graph.nodes;

import com.jinteractive.main.FileTrees;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ReadVideoSliceNode extends Node {
    {
        nodeDescription = "Uses FFprobe/FFmpeg to load frameCount frames starting at zero-based startFrame from a video file, including the corresponding audio segment, into a Video object.";
    }

    public ReadVideoSliceNode(Graph graph) {
        super(graph);
        // Input attributes
        addAttribute(new Attribute(this, String.class, "filePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "startFrame", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "frameCount", IOState.INPUT, true));
        
        // Output attributes
        addAttribute(new Attribute(this, Video.class, "outputVideo", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String filePath = getAttributeValueAs("filePath", String.class);
        Integer startFrame = getAttributeValueAs("startFrame", Integer.class);
        Integer frameCount = getAttributeValueAs("frameCount", Integer.class);

        // Validate inputs
        if (filePath == null || filePath.trim().isEmpty()) {
            setError("Input file path must be provided");
            return;
        }
        if (startFrame == null || startFrame < 0) {
            setError("Start frame must be non-negative");
            return;
        }
        if (frameCount == null || frameCount <= 0) {
            setError("Frame count must be positive");
            return;
        }

        File videoFile = new File(filePath);
        if (!videoFile.exists()) {
            setError("Video file does not exist: " + filePath);
            return;
        }

        try {
            // Create temporary directories
            File framesDir = createTempDirectory("frames");
            File audioFile = File.createTempFile("audio", ".wav");

            try {
                String ffmpegPath = FFmpegUtil.getFFmpegPath();
                String ffprobePath = FFmpegUtil.getFFprobePath();

                // Get video info first to validate frame range
                ProcessBuilder pbInfo = new ProcessBuilder(
                    ffprobePath,
                    "-v", "error","-count_packets",
                    "-select_streams", "v:0",
                    "-show_entries", "stream=nb_read_packets,r_frame_rate",
                    "-of", "default=noprint_wrappers=1",
                    filePath
                );
                
                Process processInfo = pbInfo.start();
                if (!processInfo.waitFor(30, TimeUnit.SECONDS)) {
                    processInfo.destroyForcibly();
                    throw new IOException("FFprobe process timed out");
                }

                // Parse video info
                float frameRate = 30.0f; // default
                int totalFrames = -1;
                BufferedReader reader = new BufferedReader(new InputStreamReader(processInfo.getInputStream()));
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("r_frame_rate=")) {
                        String[] parts = line.split("=")[1].split("/");
                        frameRate = Float.parseFloat(parts[0]) / Float.parseFloat(parts[1]);
                    } else if (line.startsWith("nb_read_packets=")) {
                        try {
                            totalFrames = Integer.parseInt(line.split("=")[1]);
                        } catch (NumberFormatException e) {
                            // Some containers might not provide frame count
                        }
                    }
                }

                // If nb_frames not available, calculate from duration
                

                // Validate frame range
                if (startFrame >= totalFrames) {
                    setError("Start frame is beyond video length");
                    return;
                }
                if (startFrame + frameCount > totalFrames) {
                    frameCount = totalFrames - startFrame;
                }

                // Calculate time values for seeking
                double startTime = startFrame / frameRate;
                double duration = frameCount / frameRate;

                // Extract frames for the specified range
                List<String> frameCommand = new ArrayList<>();
                frameCommand.add(ffmpegPath);
                frameCommand.add("-ss");
                frameCommand.add(String.format("%.3f", startTime));
                frameCommand.add("-t");
                frameCommand.add(String.format("%.3f", duration));
                frameCommand.add("-i");
                frameCommand.add(filePath);
                frameCommand.add("-vf");
                frameCommand.add("fps=" + frameRate);
                frameCommand.add("-frame_pts");
                frameCommand.add("1");
                frameCommand.add(framesDir.getPath() + "/frame_%d.png");

                ProcessBuilder pbFrames = new ProcessBuilder(frameCommand);
                pbFrames.redirectErrorStream(true);
                Process processFrames = pbFrames.start();

                // Monitor frame extraction
                Thread frameMonitor = new Thread(() -> {
                    try (BufferedReader r = new BufferedReader(new InputStreamReader(processFrames.getInputStream()))) {
                        String l;
                        while ((l = r.readLine()) != null) {
                            // Optional: log progress
                        }
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                });
                frameMonitor.start();

                if (!processFrames.waitFor(5, TimeUnit.MINUTES)) {
                    processFrames.destroyForcibly();
                    throw new IOException("Frame extraction process timed out");
                }

                // Extract audio segment
//                List<String> audioCommand = new ArrayList<>();
//                audioCommand.add(ffmpegPath);
//                audioCommand.add("-ss");
//                audioCommand.add(String.format("%.3f", startTime));
//                audioCommand.add("-t");
//                audioCommand.add(String.format("%.3f", duration));
//                audioCommand.add("-i");
//                audioCommand.add(filePath);
//                audioCommand.add("-vn");
//                audioCommand.add("-acodec");
//                audioCommand.add("pcm_s16le");
//                audioCommand.add("-ar");
//                audioCommand.add("44100");
//                audioCommand.add("-ac");
//                audioCommand.add("2");
//                audioCommand.add(audioFile.getPath());
//
//                ProcessBuilder pbAudio = new ProcessBuilder(audioCommand);
//                pbAudio.redirectErrorStream(true);
//                Process processAudio = pbAudio.start();
//
//                if (!processAudio.waitFor(5, TimeUnit.MINUTES)) {
//                    processAudio.destroyForcibly();
//                    throw new IOException("Audio extraction process timed out");
//                }

                // Load extracted frames
                List<BufferedImage> frames = new ArrayList<>();
                File[] frameFiles = framesDir.listFiles((dir, name) -> name.startsWith("frame_"));
                if (frameFiles != null) {
                    java.util.Arrays.sort(frameFiles, (a, b) -> {
                        int numA = Integer.parseInt(a.getName().replaceAll("\\D+", ""));
                        int numB = Integer.parseInt(b.getName().replaceAll("\\D+", ""));
                        return numA - numB;
                    });

                    for (File frameFile : frameFiles) {
                        BufferedImage frame = ImageIO.read(frameFile);
                        if (frame != null) {
                            frames.add(frame);
                        }
                    }
                }

                // Load extracted audio
//                byte[] audioData = null;
//                AudioFormat audioFormat = null;
//                try {
//                    AudioInputStream audioInputStream = AudioSystem.getAudioInputStream(audioFile);
//                    audioFormat = audioInputStream.getFormat();
//                    audioData = audioInputStream.readAllBytes();
//                    audioInputStream.close();
//                } catch (UnsupportedAudioFileException e) {
//                    // Handle silently - video might not have audio
//                }

                // Create video object
                if (!frames.isEmpty()) {
                    Video video = new Video(
                        frames,
                        null,
                        frameRate,
                        null,
                        frames.get(0).getWidth(),
                        frames.get(0).getHeight(),
                        duration
                    );
                    getAttribute("outputVideo").setValue(video);
                    getAttribute("error").setValue(null);
                } else {
                    setError("No frames were extracted from the video");
                }

            } finally {
                // Cleanup
                FileTrees.cleanTemporary(framesDir);
                audioFile.delete();
            }

        } catch (Exception e) {
            setError("Error extracting video slice: " + e.getMessage());
        }
    }

    private void setError(String errorMessage) {
        getAttribute("outputVideo").setValue(null);
        getAttribute("error").setValue(errorMessage);
    }

    private static File createTempDirectory(String prefix) throws IOException {
        File temp = File.createTempFile(prefix, "");
        if (!temp.delete() || !temp.mkdir()) {
            throw new IOException("Failed to create temp directory");
        }
        return temp;
    }

}