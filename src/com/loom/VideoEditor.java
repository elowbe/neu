package com.loom;

import com.jinteractive.media.Video;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import java.io.ByteArrayOutputStream;

public class VideoEditor {
	/**
	 * Adds letterboxing (black bars) to a video to achieve a target width while maintaining
	 * the original video dimensions. Used primarily to convert portrait videos to 16:9.
	 *
	 * @param video Source video
	 * @param targetWidth Desired total width including black bars
	 * @param targetHeight Desired total height
	 * @return A new Video with letterboxing added
	 * @throws IllegalArgumentException if target dimensions are invalid or smaller than source
	 */
	public static Video addLetterbox(Video video, int targetWidth, int targetHeight) {
	    if (targetWidth <= video.getWidth() || targetHeight < video.getHeight()) {
	        throw new IllegalArgumentException(
	            "Target dimensions must be larger than source video dimensions"
	        );
	    }

	    // Calculate the position to center the original video
	    int xOffset = (targetWidth - video.getWidth()) / 2;
	    int yOffset = (targetHeight - video.getHeight()) / 2;

	    List<BufferedImage> letterboxedFrames = new ArrayList<>();
	    for (BufferedImage frame : video.getFrames()) {
	        // Create a new black frame of target size
	        BufferedImage letterboxed = new BufferedImage(
	            targetWidth,
	            targetHeight,
	            BufferedImage.TYPE_INT_RGB
	        );
	        
	        // Draw the original frame centered in the new frame
	        letterboxed.createGraphics()
	                  .drawImage(frame, xOffset, yOffset, null);
	        letterboxedFrames.add(letterboxed);
	    }

	    // Audio remains unchanged since we're just adding black bars
	    return new Video(
	        letterboxedFrames,
	        video.getAudioData(),
	        video.getFrameRate(),
	        video.getAudioFormat(),
	        targetWidth,
	        targetHeight,
	        video.getDuration()
	    );
	}
    /**
     * Stitches multiple videos together sequentially.
     * Videos must have matching width and height.
     * Audio will be concatenated if formats match.
     *
     * @param videos List of videos to combine
     * @return A new Video containing all input videos concatenated
     * @throws IllegalArgumentException if videos have mismatched dimensions
     */
    public static Video stitch(List<Video> videos) {
        if (videos == null || videos.isEmpty()) {
            throw new IllegalArgumentException("Must provide at least one video");
        }

        Video first = videos.get(0);
        int width = first.getWidth();
        int height = first.getHeight();
        float frameRate = first.getFrameRate();
        AudioFormat audioFormat = first.getAudioFormat();

        // Verify all videos have matching dimensions
        for (Video v : videos) {
            if (v.getWidth() != width || v.getHeight() != height) {
                throw new IllegalArgumentException(
                    "All videos must have the same dimensions. Expected: " + 
                    width + "x" + height + ", Found: " + v.getWidth() + "x" + v.getHeight()
                );
            }
        }

        // Combine frames
        List<BufferedImage> combinedFrames = new ArrayList<>();
        for (Video v : videos) {
            combinedFrames.addAll(v.getFrames());
        }

        // Combine audio if formats match
        byte[] combinedAudio = null;
        boolean canCombineAudio = true;
        for (Video v : videos) {
            if (v.getAudioFormat() == null || !v.getAudioFormat().matches(audioFormat)) {
                canCombineAudio = false;
                break;
            }
        }

        if (canCombineAudio && audioFormat != null) {
            ByteArrayOutputStream audioStream = new ByteArrayOutputStream();
            for (Video v : videos) {
                if (v.getAudioData() != null) {
                    audioStream.write(v.getAudioData(), 0, v.getAudioData().length);
                }
            }
            combinedAudio = audioStream.toByteArray();
        }

        double totalDuration = videos.stream()
            .mapToDouble(Video::getDuration)
            .sum();

        return new Video(
            combinedFrames,
            combinedAudio,
            frameRate,
            audioFormat,
            width,
            height,
            totalDuration
        );
    }

    /**
     * Cuts a portion of a video, returning a new video with the specified frame range.
     *
     * @param video Source video
     * @param startFrame Starting frame (inclusive)
     * @param endFrame Ending frame (inclusive)
     * @return A new Video containing only the specified frame range
     * @throws IllegalArgumentException if frame range is invalid
     */
    public static Video cut(Video video, int startFrame, int endFrame) {
    	endFrame  = Math.min( video.getFrameCount()-1, endFrame);
        if (startFrame < 0 || endFrame >= video.getFrameCount() || startFrame > endFrame) {
            throw new IllegalArgumentException("Invalid frame range");
        }

        // Extract frames for the new video
        List<BufferedImage> frames = new ArrayList<>(
            video.getFrames().subList(startFrame, endFrame + 1)
        );

        // Calculate new duration
        double newDuration = (endFrame - startFrame + 1) / video.getFrameRate();

        // Extract corresponding audio portion if available
        byte[] newAudio = null;
        if (video.getAudioData() != null && video.getAudioFormat() != null) {
            AudioFormat format = video.getAudioFormat();
            int bytesPerSecond = (int) (format.getSampleRate() * format.getFrameSize());
            int startByte = (int) (startFrame / video.getFrameRate() * bytesPerSecond);
            int endByte = (int) (endFrame / video.getFrameRate() * bytesPerSecond);
            
            newAudio = new byte[endByte - startByte];
            System.arraycopy(video.getAudioData(), startByte, newAudio, 0, newAudio.length);
        }

        return new Video(
            frames,
            newAudio,
            video.getFrameRate(),
            video.getAudioFormat(),
            video.getWidth(),
            video.getHeight(),
            newDuration
        );
    }

    /**
     * Creates a new video with modified dimensions while maintaining aspect ratio.
     *
     * @param video Source video
     * @param targetWidth Desired width
     * @return A new Video resized to the target width while maintaining aspect ratio
     * @throws IllegalArgumentException if target width is invalid
     */
    public static Video resize(Video video, int targetWidth) {
        if (targetWidth <= 0) {
            throw new IllegalArgumentException("Target width must be positive");
        }

        double aspectRatio = (double) video.getWidth() / video.getHeight();
        int targetHeight = (int) (targetWidth / aspectRatio);

        List<BufferedImage> resizedFrames = new ArrayList<>();
        for (BufferedImage frame : video.getFrames()) {
            BufferedImage resized = new BufferedImage(
                targetWidth, 
                targetHeight, 
                BufferedImage.TYPE_INT_RGB
            );
            resized.createGraphics()
                   .drawImage(frame, 0, 0, targetWidth, targetHeight, null);
            resizedFrames.add(resized);
        }

        return new Video(
            resizedFrames,
            video.getAudioData(),
            video.getFrameRate(),
            video.getAudioFormat(),
            targetWidth,
            targetHeight,
            video.getDuration()
        );
    }

    /**
     * Reverses the video, playing it backwards.
     *
     * @param video Source video
     * @return A new Video with frames in reverse order
     */
    public static Video reverse(Video video) {
        List<BufferedImage> reversedFrames = new ArrayList<>(video.getFrames());
        for (int i = 0; i < reversedFrames.size() / 2; i++) {
            BufferedImage temp = reversedFrames.get(i);
            int oppositeIdx = reversedFrames.size() - 1 - i;
            reversedFrames.set(i, reversedFrames.get(oppositeIdx));
            reversedFrames.set(oppositeIdx, temp);
        }

        // Note: Audio is not included in reversed video as it would require
        // complex audio processing to reverse the audio stream properly
        return new Video(
            reversedFrames,
            null,
            video.getFrameRate(),
            video.getAudioFormat(),
            video.getWidth(),
            video.getHeight(),
            video.getDuration()
        );
    }

    /**
     * Creates a looped version of the video, repeating it the specified number of times.
     *
     * @param video Source video
     * @param loops Number of times to loop the video (must be positive)
     * @return A new Video containing the original video repeated
     * @throws IllegalArgumentException if loops is less than 1
     */
    public static Video loop(Video video, int loops) {
        if (loops < 1) {
            throw new IllegalArgumentException("Number of loops must be positive");
        }

        List<BufferedImage> loopedFrames = new ArrayList<>();
        for (int i = 0; i < loops; i++) {
            loopedFrames.addAll(video.getFrames());
        }

        byte[] loopedAudio = null;
        if (video.getAudioData() != null) {
            loopedAudio = new byte[video.getAudioData().length * loops];
            for (int i = 0; i < loops; i++) {
                System.arraycopy(
                    video.getAudioData(), 
                    0, 
                    loopedAudio, 
                    i * video.getAudioData().length, 
                    video.getAudioData().length
                );
            }
        }

        return new Video(
            loopedFrames,
            loopedAudio,
            video.getFrameRate(),
            video.getAudioFormat(),
            video.getWidth(),
            video.getHeight(),
            video.getDuration() * loops
        );
    }
}