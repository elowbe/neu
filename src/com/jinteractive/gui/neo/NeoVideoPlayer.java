package com.jinteractive.gui.neo;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import javax.swing.Icon;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber;
import org.bytedeco.javacv.Java2DFrameConverter;

import com.jinteractive.gui.Box;
import com.jinteractive.gui.Display;
import com.jinteractive.gui.ValuableDisplay;
import com.jinteractive.main.ButtonType;
import com.jinteractive.main.Camera;
import com.jinteractive.main.Fonts;
import com.jinteractive.math.Vector2D;
import com.jinteractive.media.Video;

import jiconfont.icons.font_awesome.FontAwesome;
import jiconfont.swing.IconFontSwing;

/**
 * File-backed video player with asynchronous decoding.
 * <p>
 * FFmpeg work is kept off the UI thread and decoded frames are copied into a
 * three-buffer ring. This bounds heap use to a few decoded frames and prevents a
 * slow keyframe seek or decode from blocking the application's draw/tick loop.
 */
public class NeoVideoPlayer extends Display implements ValuableDisplay {
    private static final int DEFAULT_WIDTH = 1;
    private static final int DEFAULT_HEIGHT = 1;
    private static final int CONTROL_HEIGHT = 68;
    private static final int BUTTON_SIZE = 34;
    private static final int FRAME_BUFFER_COUNT = 3;
    private static final long NO_SEEK = Long.MIN_VALUE;

    private static final Color PLAYER_BACKGROUND = NeoTheme.BACKGROUND;
    private static final Color CONTROL_BACKGROUND_TOP = new Color(8, 8, 8, 218);
    private static final Color CONTROL_BACKGROUND_BOTTOM = new Color(0, 0, 0, 244);
    private static final Color CONTROL_HOVER = new Color(18, 18, 18, 235);
    private static final Color CONTROL_ACTIVE = new Color(255, 50, 119, 58);
    private static final Color ACCENT = NeoTheme.ACCENT;
    private static final Color TEXT = NeoTheme.TEXT;
    private static final Color MUTED_TEXT = NeoTheme.MUTED;
    private static final Color BORDER = NeoTheme.BORDER;
    private static final Color TRACK = BORDER;

    private static final Icon PLAY_ICON;
    private static final Icon PAUSE_ICON;
    private static final Icon VOLUME_ICON;
    private static final Icon MUTED_ICON;
    private static final Icon LOOP_ICON;
    private static final Icon LOOP_ACTIVE_ICON;
    private static final Icon CENTER_PLAY_ICON;
    private static final Icon EMPTY_VIDEO_ICON;

    static {
        IconFontSwing.register(FontAwesome.getIconFont());
        PLAY_ICON = IconFontSwing.buildIcon(FontAwesome.PLAY, 17, ACCENT);
        PAUSE_ICON = IconFontSwing.buildIcon(FontAwesome.PAUSE, 17, ACCENT);
        VOLUME_ICON = IconFontSwing.buildIcon(FontAwesome.VOLUME_UP, 17, TEXT);
        MUTED_ICON = IconFontSwing.buildIcon(FontAwesome.VOLUME_OFF, 17, MUTED_TEXT);
        LOOP_ICON = IconFontSwing.buildIcon(FontAwesome.REPEAT, 17, MUTED_TEXT);
        LOOP_ACTIVE_ICON = IconFontSwing.buildIcon(FontAwesome.REPEAT, 17, ACCENT);
        CENTER_PLAY_ICON = IconFontSwing.buildIcon(FontAwesome.PLAY, 27, ACCENT);
        EMPTY_VIDEO_ICON = IconFontSwing.buildIcon(FontAwesome.FILM, 24, MUTED_TEXT);
    }

    private final Object decoderMonitor = new Object();
    private final Object frameLock = new Object();
    private final Object clockLock = new Object();

    private volatile FFmpegFrameGrabber grabber;
    private FFmpegFrameGrabber audioGrabber;
    private Java2DFrameConverter converter;
    private String videoPath;
    private Path ownedTemporaryFile;

    private final BufferedImage[] frameBuffers = new BufferedImage[FRAME_BUFFER_COUNT];
    private final long[] frameBufferNumbers = new long[FRAME_BUFFER_COUNT];
    private final long[] frameBufferTimestampsMicros = new long[FRAME_BUFFER_COUNT];
    private final int[] frameBufferSeekGenerations = new int[FRAME_BUFFER_COUNT];
    private final int[] frameBufferRetainCounts = new int[FRAME_BUFFER_COUNT];
    private volatile BufferedImage currentFrame;
    private int currentFrameBufferIndex = -1;

    private Thread decoderThread;
    private volatile boolean decoderRunning;
    private volatile int decoderSession;
    private volatile long requestedSeekMicros = NO_SEEK;
    private volatile int seekGeneration;
    private volatile boolean decoderReachedEnd;
    private volatile String playbackError;
    private long timestampOriginMicros;

    private SourceDataLine audioLine;
    private Thread audioThread;
    private volatile boolean audioThreadRunning;
    private volatile int audioSession;

    private volatile boolean isPlaying;
    private volatile boolean isLooping;
    private volatile boolean isDisposing;
    private volatile boolean audioEnabled;

    private volatile long currentFrameNumber;
    private long totalFrames;
    private double frameRate = 30.0;
    private double duration;
    private int videoWidth;
    private int videoHeight;
    private int decodeWidth;
    private int decodeHeight;
    private volatile float playbackSpeed = 1.0f;
    private volatile boolean automaticRepaint = true;

    /** Position captured while paused; while playing the monotonic anchor advances it. */
    private double playbackPositionSeconds;
    private long playbackAnchorNanos;

    private Rectangle playPauseButton;
    private Rectangle loopButton;
    private Rectangle muteButton;
    private Rectangle progressBar;
    private boolean isDraggingProgress;
    private boolean videoPressed;
    private boolean maintainStateOnSwap = true;

    private Runnable onReplayCallback;
    private Runnable onPlayCallback;
    private Runnable onStopCallback;

    public NeoVideoPlayer(Camera camera, String videoPath) {
        super(camera.graphicsPanel, camera, new Box(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT + CONTROL_HEIGHT));
        if (videoPath == null || videoPath.isBlank()) {
            resetToEmpty(null, null);
        } else {
            initializeVideo(videoPath);
        }
    }

    public NeoVideoPlayer(Camera camera) {
        this(camera, null);
    }

    private void initializeVideo(String path) {
        releaseMediaResources();
        synchronized (clockLock) {
            isPlaying = false;
        }
        isDisposing = false;
        videoPath = path;
        playbackError = null;

        File videoFile = path == null ? null : new File(path);
        if (videoFile == null || !videoFile.isFile() || !videoFile.canRead()) {
            resetMetadata();
            playbackError = "Video file is unavailable";
            initializeControlBounds();
            return;
        }

        try {
            converter = new Java2DFrameConverter();
            FFmpegFrameGrabber newGrabber = new FFmpegFrameGrabber(path);
            if (decodeWidth > 0 && decodeHeight > 0) {
                newGrabber.setImageWidth(decodeWidth);
                newGrabber.setImageHeight(decodeHeight);
            }
            newGrabber.start();
            grabber = newGrabber;

            totalFrames = Math.max(0, newGrabber.getLengthInFrames());
            frameRate = newGrabber.getFrameRate();
            if (!Double.isFinite(frameRate) || frameRate <= 0) {
                frameRate = 30.0;
            }
            duration = newGrabber.getLengthInTime() / 1_000_000.0;
            if ((!Double.isFinite(duration) || duration <= 0) && totalFrames > 0) {
                duration = totalFrames / frameRate;
            }
            videoWidth = newGrabber.getImageWidth();
            videoHeight = newGrabber.getImageHeight();
            if (videoWidth <= 0 || videoHeight <= 0) {
                throw new IllegalArgumentException("Invalid video dimensions: " + videoWidth + "x" + videoHeight);
            }

            setClockPosition(0);
            Frame firstFrame = newGrabber.grabImage();
            if (firstFrame != null) {
                timestampOriginMicros = Math.max(0, newGrabber.getTimestamp());
                publishFrame(firstFrame, 0, seekGeneration);
            } else {
                timestampOriginMicros = 0;
            }
            initializeControlBounds();
            startDecoderThread();
        } catch (Exception e) {
            playbackError = conciseMessage(e, "Unable to open video");
            releaseMediaResources();
            resetMetadata();
            initializeControlBounds();
        }
    }

    private void resetToEmpty(String path, String error) {
        releaseMediaResources();
        synchronized (clockLock) {
            isPlaying = false;
        }
        videoPath = path;
        playbackError = error;
        isDisposing = false;
        resetMetadata();
        initializeControlBounds();
    }

    private void resetMetadata() {
        totalFrames = 0;
        frameRate = 30.0;
        duration = 0;
        videoWidth = DEFAULT_WIDTH;
        videoHeight = DEFAULT_HEIGHT;
        currentFrameNumber = 0;
        timestampOriginMicros = 0;
        decoderReachedEnd = false;
        setClockPosition(0);
        synchronized (frameLock) {
            currentFrame = null;
            currentFrameBufferIndex = -1;
            for (int i = 0; i < frameBuffers.length; i++) {
                frameBuffers[i] = null;
                frameBufferNumbers[i] = -1;
                frameBufferTimestampsMicros[i] = -1;
                frameBufferSeekGenerations[i] = -1;
                frameBufferRetainCounts[i] = 0;
            }
        }
    }

    private static String conciseMessage(Throwable error, String fallback) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? fallback : message;
    }

    private void startDecoderThread() {
        decoderRunning = true;
        int session = ++decoderSession;
        decoderThread = new Thread(() -> decodeLoop(session), "neo-video-decoder");
        decoderThread.setDaemon(true);
        decoderThread.start();
    }

    private void decodeLoop(int session) {
        Frame heldFrame = null;
        long heldFrameMicros = 0;
        int heldGeneration = -1;

        while (decoderRunning && session == decoderSession) {
            try {
                SeekRequest seek = takeRequestedSeek();
                if (seek != null) {
                    heldFrame = null;
                    performSeek(seek.targetMicros, seek.generation, session);
                    continue;
                }

                if (!isPlaying) {
                    waitForDecoder(40);
                    continue;
                }

                FFmpegFrameGrabber activeGrabber = grabber;
                if (activeGrabber == null) {
                    break;
                }

                if (heldFrame == null) {
                    heldGeneration = seekGeneration;
                    heldFrame = activeGrabber.grabImage();
                    if (session != decoderSession) {
                        break;
                    }
                    if (heldFrame == null) {
                        decoderReachedEnd = true;
                        requestRepaint();
                        waitForDecoder(25);
                        continue;
                    }
                    heldFrameMicros = normalizedTimestamp(activeGrabber.getTimestamp());
                }

                if (heldGeneration != seekGeneration) {
                    heldFrame = null;
                    continue;
                }

                double targetSeconds = getPlaybackClockSeconds();
                double frameSeconds = heldFrameMicros / 1_000_000.0;
                double secondsUntilFrame = frameSeconds - targetSeconds;
                if (secondsUntilFrame > 0.004) {
                    long waitMillis = Math.max(1,
                            Math.min(25, (long) (secondsUntilFrame * 1_000 / Math.max(0.1f, playbackSpeed))));
                    waitForDecoder(waitMillis);
                    continue;
                }

                double lateFrameThreshold = Math.max(0.075, 2.0 / Math.max(1.0, frameRate));
                if (targetSeconds - frameSeconds <= lateFrameThreshold) {
                    publishFrame(heldFrame, heldFrameMicros, heldGeneration);
                }
                // Late frames are dropped here without ever touching the UI thread. The
                // grabber remains sequential, avoiding repeated keyframe seeks.
                heldFrame = null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable error) {
                if (decoderRunning && session == decoderSession && !isDisposing) {
                    playbackError = conciseMessage(error, "Video decoding failed");
                }
                waitForDecoderQuietly(20);
            }
        }
    }

    private SeekRequest takeRequestedSeek() {
        synchronized (decoderMonitor) {
            long seek = requestedSeekMicros;
            requestedSeekMicros = NO_SEEK;
            return seek == NO_SEEK ? null : new SeekRequest(seek, seekGeneration);
        }
    }

    private static final class SeekRequest {
        private final long targetMicros;
        private final int generation;

        private SeekRequest(long targetMicros, int generation) {
            this.targetMicros = targetMicros;
            this.generation = generation;
        }
    }

    private void performSeek(long targetMicros, int generation, int session) throws Exception {
        FFmpegFrameGrabber activeGrabber = grabber;
        if (activeGrabber == null || !decoderRunning) {
            return;
        }

        activeGrabber.setTimestamp(timestampOriginMicros + targetMicros);
        double frameToleranceSeconds = 1.0 / Math.max(1.0, frameRate);
        Frame candidate;
        do {
            candidate = activeGrabber.grabImage();
            if (candidate == null || generation != seekGeneration || session != decoderSession) {
                return;
            }
            long candidateMicros = normalizedTimestamp(activeGrabber.getTimestamp());
            if (candidateMicros / 1_000_000.0 + frameToleranceSeconds >= targetMicros / 1_000_000.0) {
                publishFrame(candidate, candidateMicros, generation);
                decoderReachedEnd = false;
                return;
            }
        } while (decoderRunning);
    }

    private long normalizedTimestamp(long mediaTimestampMicros) {
        return Math.max(0, mediaTimestampMicros - timestampOriginMicros);
    }

    private void publishFrame(Frame frame, long normalizedMicros, int generation) {
        if (frame == null || converter == null || isDisposing || frame.image == null || frame.image.length == 0) {
            return;
        }

        BufferedImage converted;
        try {
            converted = converter.convert(frame);
        } catch (Throwable error) {
            return;
        }
        if (converted == null || converted.getWidth() <= 0 || converted.getHeight() <= 0) {
            return;
        }

        int nextIndex;
        BufferedImage target;
        synchronized (frameLock) {
            nextIndex = -1;
            for (int offset = 1; offset <= FRAME_BUFFER_COUNT; offset++) {
                int candidate = (currentFrameBufferIndex + offset) % FRAME_BUFFER_COUNT;
                if (frameBufferRetainCounts[candidate] == 0) {
                    nextIndex = candidate;
                    break;
                }
            }
            if (nextIndex < 0) {
                return;
            }
            target = frameBuffers[nextIndex];
            if (target == null || target.getWidth() != converted.getWidth() || target.getHeight() != converted.getHeight()) {
                target = new BufferedImage(converted.getWidth(), converted.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
                frameBuffers[nextIndex] = target;
            }
            // Do not let synchronized consumers select this slot while its pixels are
            // being overwritten outside the lock.
            frameBufferNumbers[nextIndex] = -1;
            frameBufferTimestampsMicros[nextIndex] = -1;
            frameBufferSeekGenerations[nextIndex] = -1;
        }
        Graphics2D copyGraphics = target.createGraphics();
        try {
            copyGraphics.drawImage(converted, 0, 0, null);
        } finally {
            copyGraphics.dispose();
        }
        long publishedFrameNumber = totalFrames > 0
                ? Math.min(totalFrames - 1, Math.max(0, Math.round(normalizedMicros / 1_000_000.0 * frameRate)))
                : Math.max(0, Math.round(normalizedMicros / 1_000_000.0 * frameRate));
        synchronized (frameLock) {
            if (isDisposing) {
                return;
            }
            frameBufferNumbers[nextIndex] = publishedFrameNumber;
            frameBufferTimestampsMicros[nextIndex] = normalizedMicros;
            frameBufferSeekGenerations[nextIndex] = generation;
            currentFrameBufferIndex = nextIndex;
            currentFrame = target;
            currentFrameNumber = publishedFrameNumber;
        }
        requestRepaint();
    }

    private void requestRepaint() {
        if (automaticRepaint) {
            graphicsPanel.repaint();
        }
    }

    private void requestSeek(double targetSeconds) {
        long targetMicros = (long) (Math.max(0, targetSeconds) * 1_000_000.0);
        synchronized (decoderMonitor) {
            requestedSeekMicros = targetMicros;
            seekGeneration++;
            decoderReachedEnd = false;
            decoderMonitor.notifyAll();
        }
    }

    private void wakeDecoder() {
        synchronized (decoderMonitor) {
            decoderMonitor.notifyAll();
        }
    }

    private void waitForDecoder(long millis) throws InterruptedException {
        synchronized (decoderMonitor) {
            if (decoderRunning) {
                decoderMonitor.wait(millis);
            }
        }
    }

    private void waitForDecoderQuietly(long millis) {
        try {
            waitForDecoder(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void initializeAudio() {
        stopAudioPlayback();
        closeAudioResources();
        if (videoPath == null || !audioEnabled || isDisposing) {
            return;
        }

        try {
            audioGrabber = new FFmpegFrameGrabber(videoPath);
            audioGrabber.setSampleMode(FrameGrabber.SampleMode.SHORT);
            audioGrabber.start();

            int channels = Math.max(0, audioGrabber.getAudioChannels());
            double sampleRate = audioGrabber.getSampleRate();
            if (channels <= 0 || !Double.isFinite(sampleRate) || sampleRate <= 0) {
                closeAudioGrabberOnly();
                return;
            }

            AudioFormat format = new AudioFormat((float) sampleRate, 16, channels, true, false);
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            audioLine = (SourceDataLine) AudioSystem.getLine(info);
            audioLine.open(format, Math.max(4096, (int) (sampleRate * channels * 2 / 20)));
            if (isPlaying) {
                audioLine.start();
            }
            startAudioThread();
        } catch (Exception ignored) {
            closeAudioResources();
        }
    }

    private void startAudioThread() {
        if (audioGrabber == null || audioLine == null || audioThreadRunning) {
            return;
        }
        audioThreadRunning = true;
        int session = ++audioSession;
        FFmpegFrameGrabber activeAudioGrabber = audioGrabber;
        SourceDataLine activeAudioLine = audioLine;
        audioThread = new Thread(() -> audioLoop(session, activeAudioGrabber, activeAudioLine), "neo-video-audio");
        audioThread.setDaemon(true);
        audioThread.start();
    }

    private void audioLoop(int session, FFmpegFrameGrabber activeAudioGrabber, SourceDataLine activeAudioLine) {
        int observedSeekGeneration = -1;
        while (audioThreadRunning && session == audioSession) {
            try {
                if (!isPlaying || isDisposing || Math.abs(playbackSpeed - 1.0f) > 0.001f) {
                    Thread.sleep(10);
                    continue;
                }

                long targetMicros = timestampOriginMicros + (long) (getPlaybackClockSeconds() * 1_000_000.0);
                long audioMicros = activeAudioGrabber.getTimestamp();
                if (observedSeekGeneration != seekGeneration || Math.abs(targetMicros - audioMicros) > 250_000) {
                    activeAudioGrabber.setTimestamp(targetMicros);
                    observedSeekGeneration = seekGeneration;
                    activeAudioLine.flush();
                }

                Frame audioFrame = activeAudioGrabber.grabSamples();
                if (audioFrame == null) {
                    Thread.sleep(10);
                    continue;
                }
                byte[] pcm = convertAudioFrame(audioFrame, Math.max(1, activeAudioGrabber.getAudioChannels()));
                if (pcm.length > 0 && audioThreadRunning && session == audioSession && isPlaying) {
                    activeAudioLine.write(pcm, 0, pcm.length);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable error) {
                if (!audioThreadRunning || isDisposing) {
                    break;
                }
            }
        }
    }

    private static byte[] convertAudioFrame(Frame audioFrame, int channels) {
        if (audioFrame.samples == null || audioFrame.samples.length == 0) {
            return new byte[0];
        }
        if (audioFrame.samples[0] instanceof ShortBuffer) {
            ShortBuffer[] buffers = new ShortBuffer[audioFrame.samples.length];
            for (int i = 0; i < buffers.length; i++) {
                buffers[i] = ((ShortBuffer) audioFrame.samples[i]).slice();
            }
            return interleaveShortBuffers(buffers, channels);
        }
        if (audioFrame.samples[0] instanceof FloatBuffer) {
            FloatBuffer[] buffers = new FloatBuffer[audioFrame.samples.length];
            for (int i = 0; i < buffers.length; i++) {
                buffers[i] = ((FloatBuffer) audioFrame.samples[i]).slice();
            }
            return interleaveFloatBuffers(buffers, channels);
        }
        return new byte[0];
    }

    private static byte[] interleaveShortBuffers(ShortBuffer[] buffers, int channels) {
        if (buffers.length == 1 || channels == 1) {
            ShortBuffer source = buffers[0];
            byte[] result = new byte[source.remaining() * 2];
            for (int index = 0; source.hasRemaining(); index += 2) {
                short sample = source.get();
                result[index] = (byte) sample;
                result[index + 1] = (byte) (sample >>> 8);
            }
            return result;
        }
        int samplesPerChannel = buffers[0].remaining();
        int outputChannels = Math.min(channels, buffers.length);
        byte[] result = new byte[samplesPerChannel * outputChannels * 2];
        int index = 0;
        for (int sampleIndex = 0; sampleIndex < samplesPerChannel; sampleIndex++) {
            for (int channel = 0; channel < outputChannels; channel++) {
                short sample = buffers[channel].get();
                result[index++] = (byte) sample;
                result[index++] = (byte) (sample >>> 8);
            }
        }
        return result;
    }

    private static byte[] interleaveFloatBuffers(FloatBuffer[] buffers, int channels) {
        if (buffers.length == 1 || channels == 1) {
            FloatBuffer source = buffers[0];
            byte[] result = new byte[source.remaining() * 2];
            for (int index = 0; source.hasRemaining(); index += 2) {
                short sample = floatToPcm(source.get());
                result[index] = (byte) sample;
                result[index + 1] = (byte) (sample >>> 8);
            }
            return result;
        }
        int samplesPerChannel = buffers[0].remaining();
        int outputChannels = Math.min(channels, buffers.length);
        byte[] result = new byte[samplesPerChannel * outputChannels * 2];
        int index = 0;
        for (int sampleIndex = 0; sampleIndex < samplesPerChannel; sampleIndex++) {
            for (int channel = 0; channel < outputChannels; channel++) {
                short sample = floatToPcm(buffers[channel].get());
                result[index++] = (byte) sample;
                result[index++] = (byte) (sample >>> 8);
            }
        }
        return result;
    }

    private static short floatToPcm(float sample) {
        return (short) Math.round(Math.max(-1f, Math.min(1f, sample)) * 32767f);
    }

    private void pauseAudioLine() {
        if (audioLine != null) {
            try {
                audioLine.stop();
                audioLine.flush();
            } catch (Exception ignored) {
                // The mixer may have disappeared while the display was closing.
            }
        }
    }

    private void stopAudioPlayback() {
        audioThreadRunning = false;
        audioSession++;
        pauseAudioLine();
        Thread activeAudioThread = audioThread;
        if (activeAudioThread != null && activeAudioThread != Thread.currentThread()) {
            activeAudioThread.interrupt();
            try {
                activeAudioThread.join(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        audioThread = null;
    }

    private void closeAudioGrabberOnly() {
        if (audioGrabber != null) {
            try {
                audioGrabber.stop();
                audioGrabber.release();
            } catch (Exception ignored) {
                // Resource is already closed or failed to initialize.
            }
            audioGrabber = null;
        }
    }

    private void closeAudioResources() {
        if (audioLine != null) {
            try {
                audioLine.close();
            } catch (Exception ignored) {
                // Resource is already closed.
            }
            audioLine = null;
        }
        closeAudioGrabberOnly();
    }

    private void initializeControlBounds() {
        int width = Math.max(1, (int) bounds.size.x);
        int height = Math.max(1, (int) bounds.size.y);
        int panelY = Math.max(0, height - CONTROL_HEIGHT);
        progressBar = new Rectangle(16, panelY + 11, Math.max(1, width - 32), 8);
        int buttonY = panelY + 26;
        playPauseButton = new Rectangle(14, buttonY, BUTTON_SIZE, BUTTON_SIZE);
        muteButton = new Rectangle(55, buttonY, BUTTON_SIZE, BUTTON_SIZE);
        loopButton = new Rectangle(96, buttonY, BUTTON_SIZE, BUTTON_SIZE);
    }

    /** World mouse converted to this display's local coordinate system. */
    private Vector2D getLocalMouse() {
        Vector2D world = getCamera().getWorldMouse();
        return new Vector2D(world.x - bounds.position.x, world.y - bounds.position.y);
    }

    public void setVideoPath(String newPath) {
        if (newPath == null || newPath.isBlank()) {
            Path previousTemporaryFile = takeOwnedTemporaryFile();
            resetToEmpty(null, null);
            deleteTemporaryFile(previousTemporaryFile);
            return;
        }
        if (newPath.equals(videoPath) && grabber != null) {
            return;
        }

        boolean wasPlaying = isPlaying;
        double progress = maintainStateOnSwap ? getPosition() : 0;
        Path previousTemporaryFile = takeOwnedTemporaryFile();
        initializeVideo(newPath);
        deleteTemporaryFile(previousTemporaryFile);
        if (grabber != null) {
            seekTo(progress);
            if (wasPlaying) {
                play();
            }
        }
    }

    public String getVideoPath() {
        return videoPath;
    }

    public BufferedImage getFrameAt(long frameNumber) {
        if (videoPath == null || frameNumber < 0 || (totalFrames > 0 && frameNumber >= totalFrames)) {
            return null;
        }
        try (Java2DFrameConverter temporaryConverter = new Java2DFrameConverter()) {
            FFmpegFrameGrabber temporaryGrabber = new FFmpegFrameGrabber(videoPath);
            try {
                temporaryGrabber.start();
                temporaryGrabber.setFrameNumber((int) frameNumber);
                Frame frame = temporaryGrabber.grabImage();
                return frame == null ? null : detachedCopy(temporaryConverter.convert(frame));
            } finally {
                try {
                    temporaryGrabber.stop();
                    temporaryGrabber.release();
                } catch (Exception ignored) {
                    // Preserve the extraction result if closing fails.
                }
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static BufferedImage detachedCopy(BufferedImage source) {
        if (source == null) {
            return null;
        }
        BufferedImage result = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D graphics = result.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return result;
    }

    public BufferedImage getFrameAtTime(double timeInSeconds) {
        if (timeInSeconds < 0 || (duration > 0 && timeInSeconds > duration)) {
            return null;
        }
        return getFrameAt(Math.round(timeInSeconds * frameRate));
    }

    public BufferedImage getCurrentFrame() {
        return currentFrame;
    }

    /**
     * Metadata for one frame retained in the player's small decoded-frame ring.
     * The image is read-only and remains owned by the player.
     */
    public static final class DecodedFrame {
        private final NeoVideoPlayer owner;
        private final BufferedImage image;
        private final long frameNumber;
        private final double timestampSeconds;
        private final int bufferIndex;
        private final int seekGeneration;

        private DecodedFrame(NeoVideoPlayer owner, BufferedImage image, long frameNumber, double timestampSeconds,
                int bufferIndex, int seekGeneration) {
            this.owner = owner;
            this.image = image;
            this.frameNumber = frameNumber;
            this.timestampSeconds = timestampSeconds;
            this.bufferIndex = bufferIndex;
            this.seekGeneration = seekGeneration;
        }

        public BufferedImage getImage() {
            return image;
        }

        public long getFrameNumber() {
            return frameNumber;
        }

        public double getTimestampSeconds() {
            return timestampSeconds;
        }
    }

    /** Returns the newest frame decoded for the current seek generation. */
    public DecodedFrame getLatestDecodedFrame() {
        synchronized (frameLock) {
            if (currentFrameBufferIndex < 0
                    || frameBufferSeekGenerations[currentFrameBufferIndex] != seekGeneration) {
                return null;
            }
            return decodedFrameAt(currentFrameBufferIndex);
        }
    }

    /** Returns a retained frame with exactly the requested timeline frame number. */
    public DecodedFrame getBufferedFrame(long frameNumber) {
        synchronized (frameLock) {
            int generation = seekGeneration;
            for (int index = 0; index < frameBuffers.length; index++) {
                if (frameBuffers[index] != null
                        && frameBufferSeekGenerations[index] == generation
                        && frameBufferNumbers[index] == frameNumber) {
                    return decodedFrameAt(index);
                }
            }
            return null;
        }
    }

    /** Returns the retained frame nearest a timestamp when it is within tolerance. */
    public DecodedFrame getBufferedFrameClosestTo(double timestampSeconds, double toleranceSeconds) {
        if (!Double.isFinite(timestampSeconds) || !Double.isFinite(toleranceSeconds) || toleranceSeconds < 0) {
            return null;
        }
        synchronized (frameLock) {
            int generation = seekGeneration;
            int bestIndex = -1;
            double bestDifference = Double.POSITIVE_INFINITY;
            for (int index = 0; index < frameBuffers.length; index++) {
                if (frameBuffers[index] == null || frameBufferSeekGenerations[index] != generation) {
                    continue;
                }
                double difference = Math.abs(frameBufferTimestampsMicros[index] / 1_000_000.0 - timestampSeconds);
                if (difference <= toleranceSeconds && difference < bestDifference) {
                    bestDifference = difference;
                    bestIndex = index;
                }
            }
            return bestIndex < 0 ? null : decodedFrameAt(bestIndex);
        }
    }

    private DecodedFrame decodedFrameAt(int index) {
        return new DecodedFrame(this, frameBuffers[index], frameBufferNumbers[index],
                frameBufferTimestampsMicros[index] / 1_000_000.0, index, frameBufferSeekGenerations[index]);
    }

    /**
     * Prevents a retained decoded frame from being overwritten in the ring until
     * {@link #releaseDecodedFrame(DecodedFrame)} is called.
     */
    public boolean retainDecodedFrame(DecodedFrame frame) {
        if (frame == null || frame.owner != this) {
            return false;
        }
        synchronized (frameLock) {
            int index = frame.bufferIndex;
            if (index < 0 || index >= frameBuffers.length
                    || frameBuffers[index] != frame.image
                    || frameBufferNumbers[index] != frame.frameNumber
                    || frameBufferSeekGenerations[index] != frame.seekGeneration) {
                return false;
            }
            frameBufferRetainCounts[index]++;
            return true;
        }
    }

    /** Releases a frame previously retained with {@link #retainDecodedFrame(DecodedFrame)}. */
    public void releaseDecodedFrame(DecodedFrame frame) {
        if (frame == null || frame.owner != this) {
            return;
        }
        synchronized (frameLock) {
            int index = frame.bufferIndex;
            if (index >= 0 && index < frameBufferRetainCounts.length && frameBufferRetainCounts[index] > 0) {
                frameBufferRetainCounts[index]--;
            }
        }
    }

    /**
     * Requests an exact decoded output size. Configure this before assigning a
     * video; it lets small previews avoid decoding and copying full-resolution
     * frames.
     */
    public void setDecodeSize(int width, int height) {
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Decode dimensions must be positive");
        }
        if (grabber != null) {
            throw new IllegalStateException("Decode dimensions must be configured before loading a video");
        }
        decodeWidth = width;
        decodeHeight = height;
    }

    /** Enables or disables repaint requests emitted by this player. */
    public void setAutomaticRepaint(boolean automaticRepaint) {
        this.automaticRepaint = automaticRepaint;
    }

    public boolean getAutomaticRepaint() {
        return automaticRepaint;
    }

    public void setMaintainStateOnSwap(boolean maintain) {
        maintainStateOnSwap = maintain;
    }

    public boolean getMaintainStateOnSwap() {
        return maintainStateOnSwap;
    }

    public void setWidth(float width) {
        bounds.size.x = Math.max(1, width);
        initializeControlBounds();
    }

    public void setHeight(float height) {
        bounds.size.y = Math.max(1, height);
        initializeControlBounds();
    }

    public void play() {
        if (grabber == null || isDisposing) {
            return;
        }

        boolean notifyPlay = false;
        boolean restartFromBeginning = false;
        synchronized (clockLock) {
            if (!isPlaying) {
                if (duration > 0 && playbackPositionSeconds >= duration - 0.001) {
                    playbackPositionSeconds = 0;
                    currentFrameNumber = 0;
                    restartFromBeginning = true;
                }
                playbackAnchorNanos = System.nanoTime();
                isPlaying = true;
                notifyPlay = true;
            }
        }

        if (restartFromBeginning) {
            requestSeek(0);
        }
        if (audioEnabled) {
            if (audioLine == null || audioGrabber == null) {
                initializeAudio();
            } else {
                audioLine.start();
                if (!audioThreadRunning) {
                    startAudioThread();
                }
            }
        }
        wakeDecoder();
        if (notifyPlay && onPlayCallback != null) {
            onPlayCallback.run();
        }
    }

    public void pause() {
        pause(true);
    }

    private void pause(boolean notifyStop) {
        boolean wasPlaying;
        synchronized (clockLock) {
            wasPlaying = isPlaying;
            if (wasPlaying) {
                playbackPositionSeconds = boundedPlaybackTime(playbackTimeLocked(System.nanoTime()));
                isPlaying = false;
            }
        }
        if (!wasPlaying) {
            return;
        }
        pauseAudioLine();
        wakeDecoder();
        if (notifyStop && onStopCallback != null) {
            onStopCallback.run();
        }
    }

    public void stop() {
        pause();
        seekToTime(0);
    }

    public void setLooping(boolean loop) {
        isLooping = loop;
    }

    /** Enable or disable audio playback. Audio is disabled by default. */
    public void setAudioEnabled(boolean enabled) {
        if (audioEnabled == enabled) {
            return;
        }
        audioEnabled = enabled;
        if (!enabled) {
            stopAudioPlayback();
            closeAudioResources();
        } else if (isPlaying && videoPath != null) {
            initializeAudio();
        }
        requestRepaint();
    }

    public boolean isAudioEnabled() {
        return audioEnabled;
    }

    public void setPlaybackSpeed(float speed) {
        if (!Float.isFinite(speed) || speed <= 0) {
            throw new IllegalArgumentException("Playback speed must be greater than zero");
        }
        synchronized (clockLock) {
            playbackPositionSeconds = boundedPlaybackTime(playbackTimeLocked(System.nanoTime()));
            playbackSpeed = speed;
            playbackAnchorNanos = System.nanoTime();
        }
        if (audioLine != null) {
            if (Math.abs(speed - 1.0f) > 0.001f) {
                pauseAudioLine();
            } else if (isPlaying) {
                audioLine.start();
            }
        }
        wakeDecoder();
    }

    public void seekTo(double progress) {
        if (grabber == null) {
            return;
        }
        double clampedProgress = Math.max(0, Math.min(1, progress));
        seekToTime(duration > 0 ? clampedProgress * duration : 0);
    }

    public double getPosition() {
        return duration > 0 ? Math.max(0, Math.min(1, getPlaybackClockSeconds() / duration)) : 0;
    }

    public void seekToTime(double timeInSeconds) {
        if (grabber == null) {
            return;
        }
        double target = duration > 0
                ? Math.max(0, Math.min(duration, timeInSeconds))
                : Math.max(0, timeInSeconds);
        setClockPosition(target);
        currentFrameNumber = totalFrames > 0
                ? Math.min(totalFrames - 1, Math.max(0, Math.round(target * frameRate)))
                : Math.max(0, Math.round(target * frameRate));
        requestSeek(target);
        if (audioLine != null) {
            audioLine.flush();
        }
        requestRepaint();
    }

    private void setClockPosition(double seconds) {
        synchronized (clockLock) {
            playbackPositionSeconds = boundedPlaybackTime(seconds);
            playbackAnchorNanos = System.nanoTime();
        }
    }

    private double getPlaybackClockSeconds() {
        synchronized (clockLock) {
            return boundedPlaybackTime(playbackTimeLocked(System.nanoTime()));
        }
    }

    private double playbackTimeLocked(long nowNanos) {
        if (!isPlaying) {
            return playbackPositionSeconds;
        }
        return playbackPositionSeconds
                + Math.max(0, nowNanos - playbackAnchorNanos) / 1_000_000_000.0 * playbackSpeed;
    }

    private double boundedPlaybackTime(double seconds) {
        if (!Double.isFinite(seconds)) {
            return 0;
        }
        return duration > 0 ? Math.max(0, Math.min(duration, seconds)) : Math.max(0, seconds);
    }

    @Override
    public void draw(Graphics2D graphics) {
        movable = false;
        int width = Math.max(1, (int) bounds.size.x);
        int height = Math.max(1, (int) bounds.size.y);

        RenderingHints oldRenderingHints = graphics.getRenderingHints();
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

        graphics.setColor(PLAYER_BACKGROUND);
        graphics.fillRoundRect(0, 0, width, height, 14, 14);

        BufferedImage frame = currentFrame;
        if (frame != null && !isDisposing) {
            drawVideoWithAspectRatio(graphics, frame, width, height);
        }

        if (frame == null) {
            drawEmptyState(graphics, width, height);
        }
        if (grabber != null) {
            drawControls(graphics, width, height);
            if (!isPlaying && frame != null) {
                drawCenterPlayButton(graphics, width, height);
            }
        }

        Stroke previousStroke = graphics.getStroke();
        graphics.setStroke(new BasicStroke(1.25f));
        graphics.setColor(BORDER);
        graphics.drawRoundRect(0, 0, width - 1, height - 1, 14, 14);
        graphics.setStroke(previousStroke);

        graphics.setRenderingHints(oldRenderingHints);
    }

    private void drawVideoWithAspectRatio(Graphics2D graphics, BufferedImage frame, int width, int height) {
        double videoAspect = (double) frame.getWidth() / frame.getHeight();
        double displayAspect = (double) width / height;
        int drawWidth;
        int drawHeight;
        if (videoAspect > displayAspect) {
            drawWidth = width;
            drawHeight = Math.max(1, (int) Math.round(width / videoAspect));
        } else {
            drawHeight = height;
            drawWidth = Math.max(1, (int) Math.round(height * videoAspect));
        }
        int drawX = (width - drawWidth) / 2;
        int drawY = (height - drawHeight) / 2;
        graphics.drawImage(frame, drawX, drawY, drawWidth, drawHeight, null);
    }

    private void drawEmptyState(Graphics2D graphics, int width, int height) {
        int centerY = Math.max(35, (height - CONTROL_HEIGHT) / 2);
        graphics.setColor(CONTROL_HOVER);
        graphics.fillRoundRect(width / 2 - 28, centerY - 34, 56, 44, 12, 12);
        paintCenteredIcon(graphics, EMPTY_VIDEO_ICON, width / 2 - 28, centerY - 34, 56, 44);

        String message = playbackError != null ? playbackError
                : videoPath == null ? "Drop in a video to start" : "Preparing video…";
        graphics.setFont(Fonts.FONT_SMALL.deriveFont(13f));
        int maximumTextWidth = Math.max(80, width - 32);
        while (graphics.getFontMetrics().stringWidth(message) > maximumTextWidth && message.length() > 4) {
            message = message.substring(0, message.length() - 4) + "…";
        }
        int textWidth = graphics.getFontMetrics().stringWidth(message);
        graphics.drawString(message, Math.max(8, (width - textWidth) / 2), centerY + 35);
    }

    private void drawControls(Graphics2D graphics, int width, int height) {
        int panelY = Math.max(0, height - CONTROL_HEIGHT);
        graphics.setPaint(new GradientPaint(0, panelY, CONTROL_BACKGROUND_TOP, 0, height, CONTROL_BACKGROUND_BOTTOM));
        graphics.fillRoundRect(0, panelY - 5, width, CONTROL_HEIGHT + 5, 14, 14);

        Vector2D mouse = getLocalMouse();
        double progress = getPosition();
        graphics.setColor(TRACK);
        graphics.fillRoundRect(progressBar.x, progressBar.y, progressBar.width, progressBar.height, 8, 8);
        int progressWidth = (int) Math.round(progressBar.width * progress);
        if (progressWidth > 0) {
            graphics.setColor(ACCENT);
            graphics.fillRoundRect(progressBar.x, progressBar.y, progressWidth, progressBar.height, 8, 8);
        }
        int knobX = progressBar.x + progressWidth;
        graphics.setColor(TEXT);
        graphics.fillOval(knobX - 5, progressBar.y - 1, 10, 10);

        drawButtonBackground(graphics, playPauseButton, playPauseButton.contains(mouse.x, mouse.y), true);
        drawButtonBackground(graphics, muteButton, muteButton.contains(mouse.x, mouse.y), audioEnabled);
        drawButtonBackground(graphics, loopButton, loopButton.contains(mouse.x, mouse.y), isLooping);
        drawPlayPauseIcon(graphics);
        drawSpeakerIcon(graphics);
        drawLoopIcon(graphics);

        String time = formatTime(getPlaybackClockSeconds()) + "  /  " + formatTime(duration);
        graphics.setFont(Fonts.FONT_SMALL_BOLD.deriveFont(width < 300 ? 10f : 12f));
        graphics.setColor(TEXT);
        int timeWidth = graphics.getFontMetrics().stringWidth(time);
        graphics.drawString(time, Math.max(138, width - timeWidth - 16), panelY + 49);
    }

    private static void drawButtonBackground(Graphics2D graphics, Rectangle button, boolean hovered, boolean active) {
        if (hovered || active) {
            graphics.setColor(active ? CONTROL_ACTIVE : CONTROL_HOVER);
            graphics.fillRoundRect(button.x, button.y, button.width, button.height, 10, 10);
        }
    }

    private void drawPlayPauseIcon(Graphics2D graphics) {
        paintCenteredIcon(graphics, isPlaying ? PAUSE_ICON : PLAY_ICON, playPauseButton);
    }

    private void drawSpeakerIcon(Graphics2D graphics) {
        paintCenteredIcon(graphics, audioEnabled ? VOLUME_ICON : MUTED_ICON, muteButton);
    }

    private void drawLoopIcon(Graphics2D graphics) {
        paintCenteredIcon(graphics, isLooping ? LOOP_ACTIVE_ICON : LOOP_ICON, loopButton);
    }

    private void drawCenterPlayButton(Graphics2D graphics, int width, int height) {
        int centerY = Math.max(28, (height - CONTROL_HEIGHT) / 2);
        graphics.setColor(new Color(8, 8, 8, 210));
        graphics.fillOval(width / 2 - 28, centerY - 28, 56, 56);
        paintCenteredIcon(graphics, CENTER_PLAY_ICON, width / 2 - 28, centerY - 28, 56, 56);
    }

    private void paintCenteredIcon(Graphics2D graphics, Icon icon, Rectangle bounds) {
        paintCenteredIcon(graphics, icon, bounds.x, bounds.y, bounds.width, bounds.height);
    }

    private void paintCenteredIcon(Graphics2D graphics, Icon icon, int x, int y, int width, int height) {
        int iconX = x + (width - icon.getIconWidth()) / 2;
        int iconY = y + (height - icon.getIconHeight()) / 2;
        icon.paintIcon(graphicsPanel, graphics, iconX, iconY);
    }

    private static String formatTime(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) {
            seconds = 0;
        }
        int totalSeconds = (int) seconds;
        int hours = totalSeconds / 3600;
        int minutes = totalSeconds % 3600 / 60;
        int remainder = totalSeconds % 60;
        return hours > 0
                ? String.format("%d:%02d:%02d", hours, minutes, remainder)
                : String.format("%02d:%02d", minutes, remainder);
    }

    @Override
    public void think(Float delta) {
        movable = false;
        if (grabber == null || isDisposing) {
            return;
        }

        if (isDraggingProgress) {
            seekFromMouse(getLocalMouse());
        }

        double position = getPlaybackClockSeconds();
        if (isPlaying && (decoderReachedEnd || duration > 0 && position >= duration - 0.001)) {
            decoderReachedEnd = false;
            if (isLooping) {
                double overflow = duration > 0 ? Math.max(0, position - duration) : 0;
                seekToTime(overflow);
                if (onReplayCallback != null) {
                    onReplayCallback.run();
                }
            } else {
                setClockPosition(duration);
                currentFrameNumber = totalFrames > 0 ? totalFrames - 1 : currentFrameNumber;
                pause(true);
            }
        }

        if (visible && hoverable) {
            Vector2D local = getLocalMouse();
            if (playPauseButton.contains(local.x, local.y)
                    || loopButton.contains(local.x, local.y)
                    || muteButton.contains(local.x, local.y)
                    || progressBar.contains(local.x, local.y)
                    || local.y < Math.max(0, bounds.size.y - CONTROL_HEIGHT)) {
                graphicsPanel.setCustomCursor(graphicsPanel.getHand());
            }
        }
    }

    private void seekFromMouse(Vector2D local) {
        if (progressBar.width <= 0) {
            return;
        }
        double progress = (local.x - progressBar.x) / progressBar.getWidth();
        seekTo(Math.max(0, Math.min(1, progress)));
    }

    @Override
    public void onMouseDown(Vector2D mouse, ButtonType button) {
        if (grabber == null || button != ButtonType.LEFT) {
            return;
        }
        Vector2D local = getLocalMouse();
        if (progressBar.contains(local.x, local.y)) {
            isDraggingProgress = true;
            seekFromMouse(local);
        } else {
            videoPressed = local.y < Math.max(0, bounds.size.y - CONTROL_HEIGHT);
        }
    }

    @Override
    public void onMouseUp(Vector2D mouse, ButtonType button) {
        if (grabber == null || button != ButtonType.LEFT) {
            return;
        }

        Vector2D local = getLocalMouse();
        boolean finishedDragging = isDraggingProgress;
        isDraggingProgress = false;
        if (finishedDragging) {
            seekFromMouse(local);
            videoPressed = false;
            return;
        }

        if (playPauseButton.contains(local.x, local.y)) {
            togglePlayback();
        } else if (loopButton.contains(local.x, local.y)) {
            setLooping(!isLooping);
            requestRepaint();
        } else if (muteButton.contains(local.x, local.y)) {
            setAudioEnabled(!audioEnabled);
        } else if (videoPressed && local.y < Math.max(0, bounds.size.y - CONTROL_HEIGHT)) {
            togglePlayback();
        }
        videoPressed = false;
    }

    private void togglePlayback() {
        if (isPlaying) {
            pause();
        } else {
            play();
        }
        requestRepaint();
    }

    @Override
    public void onScroll(Vector2D mouse, int amount) {
        // Scrolling is intentionally left to the parent canvas.
    }

    @Override
    public void onFocus() {
    }

    @Override
    public void destroy() {
        isDisposing = true;
        dispose();
        clearOwnedTemporaryFile();
        super.destroy();
    }

    public void dispose() {
        synchronized (clockLock) {
            if (isPlaying) {
                playbackPositionSeconds = boundedPlaybackTime(playbackTimeLocked(System.nanoTime()));
            }
            isPlaying = false;
        }
        releaseMediaResources();
        synchronized (frameLock) {
            currentFrame = null;
            currentFrameBufferIndex = -1;
            for (int i = 0; i < frameBuffers.length; i++) {
                frameBuffers[i] = null;
                frameBufferNumbers[i] = -1;
                frameBufferTimestampsMicros[i] = -1;
                frameBufferSeekGenerations[i] = -1;
                frameBufferRetainCounts[i] = 0;
            }
        }
    }

    private void releaseMediaResources() {
        decoderRunning = false;
        decoderSession++;
        synchronized (decoderMonitor) {
            requestedSeekMicros = NO_SEEK;
            decoderMonitor.notifyAll();
        }
        Thread activeDecoder = decoderThread;
        if (activeDecoder != null && activeDecoder != Thread.currentThread()) {
            activeDecoder.interrupt();
            try {
                activeDecoder.join(800);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        decoderThread = null;

        stopAudioPlayback();
        closeAudioResources();

        FFmpegFrameGrabber activeGrabber = grabber;
        grabber = null;
        if (activeGrabber != null) {
            try {
                activeGrabber.stop();
                activeGrabber.release();
            } catch (Exception ignored) {
                // Resource is already closed or failed to initialize.
            }
        }
        if (converter != null) {
            try {
                converter.close();
            } catch (Exception ignored) {
                // Resource is already closed.
            }
            converter = null;
        }
    }

    private void clearOwnedTemporaryFile() {
        deleteTemporaryFile(takeOwnedTemporaryFile());
    }

    private Path takeOwnedTemporaryFile() {
        Path temporaryFile = ownedTemporaryFile;
        ownedTemporaryFile = null;
        return temporaryFile;
    }

    private static void deleteTemporaryFile(Path temporaryFile) {
        if (temporaryFile != null) {
            try {
                Files.deleteIfExists(temporaryFile);
            } catch (Exception ignored) {
                temporaryFile.toFile().deleteOnExit();
            }
        }
    }

    public boolean isPlaying() {
        return isPlaying;
    }

    public boolean isLooping() {
        return isLooping;
    }

    public float getPlaybackSpeed() {
        return playbackSpeed;
    }

    public long getCurrentFrameNumber() {
        return currentFrameNumber;
    }

    public long getTotalFrames() {
        return totalFrames;
    }

    public double getFrameRate() {
        return frameRate;
    }

    public double getDuration() {
        return duration;
    }

    public double getCurrentTime() {
        return getPlaybackClockSeconds();
    }

    public int getVideoWidth() {
        return videoWidth;
    }

    public int getVideoHeight() {
        return videoHeight;
    }

    public float getProgress() {
        return (float) getPosition();
    }

    @Override
    public Object getValue() {
        return videoPath;
    }

    @Override
    public void setValue(Object value) {
        if (value instanceof String path) {
            setVideoPath(path);
        } else if (value instanceof Video video) {
            try {
                String sourcePath = video.getSourcePath();
                if (video.canStreamOriginal() && sourcePath != null && new File(sourcePath).isFile()) {
                    setVideoPath(sourcePath);
                } else {
                    Path previousTemporaryFile = takeOwnedTemporaryFile();
                    Path temporaryFile = Files.createTempFile("neo_video_", ".mp4");
                    try {
                        video.saveToFile(temporaryFile.toString());
                        initializeVideo(temporaryFile.toString());
                        ownedTemporaryFile = temporaryFile;
                        deleteTemporaryFile(previousTemporaryFile);
                    } catch (Exception e) {
                        Files.deleteIfExists(temporaryFile);
                        deleteTemporaryFile(previousTemporaryFile);
                        throw e;
                    }
                }
            } catch (Exception e) {
                resetToEmpty(null, conciseMessage(e, "Unable to prepare video"));
            }
        } else if (value == null) {
            setVideoPath(null);
        }
        if (grabber != null) {
            setLooping(true);
            play();
        }
    }

    public void setOnReplayCallback(Runnable callback) {
        onReplayCallback = callback;
    }

    public void setOnPlayCallback(Runnable callback) {
        onPlayCallback = callback;
    }

    public void setOnStopCallback(Runnable callback) {
        onStopCallback = callback;
    }
}
