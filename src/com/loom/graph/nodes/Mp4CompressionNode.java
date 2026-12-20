package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import com.jinteractive.media.FFmpegUtil;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class Mp4CompressionNode extends Node {
    {
        nodeDescription = "Round-trips one image through a single-frame H.264 MP4 at CRF 23 using FFmpeg, then decodes it back to an image to apply video-compression artifacts; returns the image and process log.";
    }

    private static final String FFMPEG_PATH = "ffmpeg";

    public Mp4CompressionNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, BufferedImage.class, "inputImage", IOState.INPUT, true));
        addAttribute(new Attribute(this, BufferedImage.class, "outputImage", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "commandOutput", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        BufferedImage inputImage = getAttributeValueAs("inputImage", BufferedImage.class);
        
        if (inputImage == null) {
            setError("Input image is null", "");
            return;
        }

        try {
            File inputFile = File.createTempFile("input", ".png");
            File videoFile = File.createTempFile("compressed", ".mp4");
            File outputFile = File.createTempFile("output", ".png");

            try {
                ImageIO.write(inputImage, "png", inputFile);

                StringBuilder output = new StringBuilder();

                // Convert to MP4
                ProcessBuilder pbToVideo = new ProcessBuilder(
                    FFmpegUtil.ffmpegPath,
                    "-i", inputFile.getPath(),
                    "-c:v", "libx264",
                    "-preset", "medium",
                    "-crf", "23",
                    "-frames:v", "1",
                    "-y",
                    videoFile.getPath()
                );
                pbToVideo.redirectErrorStream(true);
                Process processToVideo = pbToVideo.start();
                
                // Read output in separate thread
                StreamGobbler videoGobbler = new StreamGobbler(processToVideo.getInputStream(), output);
                videoGobbler.start();
                
                if (!processToVideo.waitFor(30, TimeUnit.SECONDS)) {
                    processToVideo.destroyForcibly();
                    throw new IOException("FFmpeg video conversion timed out\nOutput: " + output.toString());
                }

                // Extract frame from MP4
                ProcessBuilder pbToImage = new ProcessBuilder(
                		FFmpegUtil.ffmpegPath,
                    "-i", videoFile.getPath(),
                    "-frames:v", "1",
                    "-y",
                    outputFile.getPath()
                );
                pbToImage.redirectErrorStream(true);
                Process processToImage = pbToImage.start();
                
                // Read output in separate thread
                StreamGobbler imageGobbler = new StreamGobbler(processToImage.getInputStream(), output);
                imageGobbler.start();

                if (!processToImage.waitFor(30, TimeUnit.SECONDS)) {
                    processToImage.destroyForcibly();
                    throw new IOException("FFmpeg image extraction timed out\nOutput: " + output.toString());
                }

                BufferedImage outputImage = ImageIO.read(outputFile);
                setAttributeValue("outputImage", outputImage);
                setAttributeValue("error", null);
                setAttributeValue("commandOutput", output.toString());

            } finally {
                inputFile.delete();
                videoFile.delete();
                outputFile.delete();
            }

        } catch (IOException | InterruptedException e) {
            setError("Error during compression: " + e.getMessage(), e.toString());
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void setError(String message, String output) {
        setAttributeValue("outputImage", null);
        setAttributeValue("error", message);
        setAttributeValue("commandOutput", output);
    }

    private static class StreamGobbler extends Thread {
        private final InputStream inputStream;
        private final StringBuilder output;

        StreamGobbler(InputStream inputStream, StringBuilder output) {
            this.inputStream = inputStream;
            this.output = output;
        }

        @Override
        public void run() {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    synchronized(output) {
                        output.append(line).append("\n");
                    }
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }
}