package com.jinteractive.media;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.AbstractList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * A video value that keeps encoded videos on disk and decodes media only when a
 * caller explicitly asks for frames or PCM audio.
 * <p>
 * {@link #loadFromFile(String)} only probes container metadata. It does not load
 * the encoded file, decoded frames, or audio into the Java heap. The list
 * returned by {@link #getFrames()} for a file-backed video decodes frames lazily;
 * its iterator uses one FFmpeg process, retains at most the current frame, and
 * is {@link AutoCloseable} so callers stopping early can end the decoder.
 * Videos constructed from an existing frame list remain in-memory for backwards
 * compatibility with processing nodes.
 */
public class Video {
    private static final int PROCESS_TIMEOUT_MINUTES = 30;

    private List<BufferedImage> frames;
    private List<BufferedImage> lazyFrames;
    private byte[] audioData;
    private boolean audioLoaded;
    public float frameRate;
    private AudioFormat audioFormat;
    private int width;
    private int height;
    private double duration;
    private int frameCount;
    private boolean hasAudio;

    private SharedSource source;
    private int sourceWidth;
    private int sourceHeight;
    private float sourceFrameRate;
    private int sourceFrameCount;
    private double sourceDuration;
    private boolean sourceHasAudio;
    private double sourceStartSeconds;

    private volatile boolean isDisposed;

    public Video depthVideo;
    // Opaque back-reference to whatever runtime owns this video. Typed as Object so
    // the media classes stay free of runtime-specific dependencies.
    public Object ownerGraph;

    /** Creates an in-memory video from caller-owned decoded frames and PCM audio. */
    public Video(List<BufferedImage> frames, byte[] audioData, float frameRate, AudioFormat audioFormat, int width,
            int height, double duration) {
        this.frames = frames == null ? null : new ArrayList<>(frames);
        this.audioData = audioData;
        this.audioLoaded = true;
        this.frameRate = frameRate;
        this.audioFormat = audioFormat;
        this.width = width;
        this.height = height;
        this.duration = duration;
        this.frameCount = this.frames == null ? 0 : this.frames.size();
        this.hasAudio = audioData != null && audioFormat != null;
    }

    private Video(SharedSource source, Probe probe) {
        this.source = source;
        this.sourceWidth = probe.width;
        this.sourceHeight = probe.height;
        this.sourceFrameRate = probe.frameRate;
        this.sourceFrameCount = probe.frameCount;
        this.sourceDuration = probe.duration;
        this.sourceHasAudio = probe.hasAudio;
        this.width = probe.width;
        this.height = probe.height;
        this.frameRate = probe.frameRate;
        this.frameCount = probe.frameCount;
        this.duration = probe.duration;
        this.hasAudio = probe.hasAudio;
        this.audioFormat = probe.audioFormat;
    }

    @Override
    public String toString() {
        StringBuilder result = new StringBuilder("Video{")
                .append("dimensions=").append(width).append('x').append(height)
                .append(", frameCount=").append(getFrameCount())
                .append(", frameRate=").append(String.format(Locale.ROOT, "%.2f", frameRate))
                .append(", duration=").append(String.format(Locale.ROOT, "%.2f", duration)).append('s');

        if (hasAudio && audioFormat != null) {
            result.append(", audio={sampleRate=").append(audioFormat.getSampleRate())
                    .append(", channels=").append(audioFormat.getChannels())
                    .append(", bits=").append(audioFormat.getSampleSizeInBits())
                    .append(", encoding=").append(audioFormat.getEncoding()).append('}');
        } else {
            result.append(", audio=none");
        }

        if (source != null) {
            result.append(", source='").append(source.path).append('\'')
                    .append(", storage=file-backed")
                    .append(", encodedSize=").append(formatBytes(contentLengthUnchecked()));
        } else {
            result.append(", storage=in-memory")
                    .append(", estimatedMemory=").append(formatBytes(estimatedHeapBytes()));
        }
        return result.append('}').toString();
    }

    /**
     * Returns decoded frames. File-backed videos return a lazy list rather than
     * materializing all frames.
     */
    public synchronized List<BufferedImage> getFrames() {
        if (isDisposed) {
            return null;
        }
        if (frames != null || source == null) {
            return frames;
        }
        if (lazyFrames == null) {
            lazyFrames = new LazyFrameList(this);
        }
        return lazyFrames;
    }

    /**
     * Returns PCM audio. For a file-backed video this is the first operation that
     * decodes the audio track, so callers that only stream or inspect a video pay
     * no audio-memory cost.
     */
    public synchronized byte[] getAudioData() {
        ensureUsable();
        if (!hasAudio) {
            return null;
        }
        if (!audioLoaded && source != null) {
            try {
                audioData = decodeAudio();
                audioLoaded = true;
            } catch (IOException e) {
                throw new IllegalStateException("Failed to decode video audio", e);
            }
        }
        return audioData;
    }

    public float getFrameRate() {
        return frameRate;
    }

    public AudioFormat getAudioFormat() {
        return hasAudio ? audioFormat : null;
    }

    public synchronized void removeAudio() {
        ensureUsable();
        audioData = null;
        audioLoaded = true;
        audioFormat = null;
        hasAudio = false;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public double getDuration() {
        return duration;
    }

    /** Recomputes playback duration without decoding any frames. */
    public void syncDurationFromFrames() {
        duration = frameRate > 0 ? getFrameCount() / (double) frameRate : 0;
    }

    public int getFrameCount() {
        if (isDisposed) {
            return 0;
        }
        return frames != null ? frames.size() : frameCount;
    }

    public boolean isDisposed() {
        return isDisposed;
    }

    /** Returns true when the original encoded bytes can be streamed unchanged. */
    public boolean canStreamOriginal() {
        return !isDisposed && source != null
                && sourceStartSeconds == 0.0
                && frameCount == sourceFrameCount
                && width == sourceWidth
                && height == sourceHeight
                && nearlyEqual(frameRate, sourceFrameRate)
                && hasAudio == sourceHasAudio;
    }

    /** Opens the original encoded video without copying it into memory. */
    public InputStream openStream() throws IOException {
        if (!canStreamOriginal()) {
            throw new IOException("Video has edits and must be saved before it can be streamed");
        }
        return Files.newInputStream(source.path);
    }

    /** Returns the encoded byte length when {@link #canStreamOriginal()} is true. */
    public long getContentLength() throws IOException {
        if (!canStreamOriginal()) {
            return -1;
        }
        return Files.size(source.path);
    }

    /** Returns the MIME type implied by the backing container. */
    public String getMimeType() {
        String path = getSourcePath();
        return path == null ? "video/mp4" : mimeTypeForExtension(getFileExtension(path));
    }

    public synchronized void dispose() {
        if (isDisposed) {
            return;
        }
        if (frames != null) {
            for (BufferedImage frame : frames) {
                if (frame != null) {
                    frame.flush();
                }
            }
            frames.clear();
            frames = null;
        }
        lazyFrames = null;
        audioData = null;
        audioFormat = null;
        SharedSource oldSource = source;
        source = null;
        if (oldSource != null) {
            oldSource.release();
        }
        isDisposed = true;
    }

    public static Video loadFromBase64(String base64String) {
        Objects.requireNonNull(base64String, "base64String");
        Path temp = null;
        try {
            temp = Files.createTempFile("video_", ".mp4");
            Files.write(temp, Base64.getDecoder().decode(base64String));
            temp.toFile().deleteOnExit();
            return loadFromPath(temp, true);
        } catch (IOException | IllegalArgumentException e) {
            if (temp != null) {
                tryDelete(temp);
            }
            throw new RuntimeException("Failed to load base64 video", e);
        }
    }

    public String toBase64() throws IOException {
        ensureUsable();
        ByteArrayOutputStream encoded = new ByteArrayOutputStream();
        try (InputStream input = openEncodedStream(); OutputStream output = Base64.getEncoder().wrap(encoded)) {
            input.transferTo(output);
        }
        return encoded.toString(StandardCharsets.ISO_8859_1);
    }

    /**
     * Loads only video metadata. Frames and audio remain encoded in the source
     * file until explicitly accessed.
     */
    public static Video loadFromFile(String filePath) throws IOException {
        Objects.requireNonNull(filePath, "filePath");
        return loadFromPath(Path.of(filePath).toAbsolutePath().normalize(), false);
    }

    /**
     * Like {@link #loadFromFile(String)}, but the video takes ownership of the
     * file: it is deleted once this video and all of its clones are disposed (or
     * when the JVM exits). For processing nodes that encode results to temp files.
     */
    public static Video loadFromTemporaryFile(String filePath) throws IOException {
        Objects.requireNonNull(filePath, "filePath");
        Path path = Path.of(filePath).toAbsolutePath().normalize();
        path.toFile().deleteOnExit();
        return loadFromPath(path, true);
    }

    private static Video loadFromPath(Path path, boolean temporary) throws IOException {
        if (!Files.exists(path)) {
            throw new IOException("Video file does not exist: " + path);
        }
        if (!Files.isRegularFile(path) || !Files.isReadable(path)) {
            throw new IOException("Cannot read video file: " + path);
        }
        String extension = getFileExtension(path.toString()).toLowerCase(Locale.ROOT);
        if (!isSupportedFormat(extension)) {
            throw new IllegalArgumentException("Unsupported video format: " + extension);
        }
        Probe probe = probe(path);
        return new Video(new SharedSource(path, temporary), probe);
    }

    /**
     * Saves without decoding when possible. An unchanged video with the same
     * container is copied byte-for-byte; edited file-backed videos are processed
     * by FFmpeg; in-memory videos are fed to FFmpeg one frame at a time.
     */
    public void saveToFile(String filePath) throws IOException {
        ensureUsable();
        Path requestedOutput = Path.of(filePath).toAbsolutePath().normalize();
        String extension = getFileExtension(requestedOutput.toString()).toLowerCase(Locale.ROOT);
        if (!isWritableFormat(extension)) {
            throw new IllegalArgumentException("Unsupported output format: " + extension);
        }

        Path parent = requestedOutput.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        boolean replaceSource = source != null && source.path.equals(requestedOutput);
        Path actualOutput = replaceSource
                ? Files.createTempFile(parent, ".video-save-", "." + extension)
                : requestedOutput;
        boolean success = false;
        try {
            if (canStreamOriginal() && sameExtension(source.path, requestedOutput)) {
                if (!source.path.equals(actualOutput)) {
                    Files.copy(source.path, actualOutput, StandardCopyOption.REPLACE_EXISTING);
                }
            } else if (source != null) {
                saveFileBacked(actualOutput, extension);
            } else {
                saveInMemory(actualOutput, extension);
            }
            if (replaceSource) {
                Files.move(actualOutput, requestedOutput, StandardCopyOption.REPLACE_EXISTING);
            }
            success = true;
        } finally {
            if (!success && replaceSource) {
                tryDelete(actualOutput);
            }
        }
    }

    public String getSourcePath() {
        return !isDisposed && source != null ? source.path.toString() : null;
    }

    public synchronized void reload() throws IOException {
        ensureUsable();
        if (source == null) {
            throw new IllegalStateException("Video was not loaded from a file");
        }
        Path path = source.path;
        Probe probe = probe(path);
        frames = null;
        lazyFrames = null;
        audioData = null;
        audioLoaded = false;
        sourceWidth = probe.width;
        sourceHeight = probe.height;
        sourceFrameRate = probe.frameRate;
        sourceFrameCount = probe.frameCount;
        sourceDuration = probe.duration;
        sourceHasAudio = probe.hasAudio;
        sourceStartSeconds = 0;
        width = probe.width;
        height = probe.height;
        frameRate = probe.frameRate;
        frameCount = probe.frameCount;
        duration = probe.duration;
        hasAudio = probe.hasAudio;
        audioFormat = probe.audioFormat;
    }

    /** Trims a file-backed video by metadata only; no frames are decoded. */
    public synchronized void trimVideo(int startFrame, int endFrame) {
        ensureUsable();
        int count = getFrameCount();
        if (startFrame < 0 || endFrame >= count || startFrame > endFrame) {
            throw new IllegalArgumentException("Invalid frame range");
        }
        int newCount = endFrame - startFrame + 1;

        if (source != null && frames == null) {
            sourceStartSeconds += startFrame / (double) sourceFrameRate;
            frameCount = newCount;
            lazyFrames = null;
            audioData = null;
            audioLoaded = !hasAudio;
        } else {
            frames = new ArrayList<>(frames.subList(startFrame, endFrame + 1));
            frameCount = frames.size();
            trimLoadedAudio(startFrame, endFrame);
        }
        duration = frameRate > 0 ? newCount / (double) frameRate : 0;
    }

    /** Resizes lazily for file-backed videos and eagerly for in-memory videos. */
    public synchronized void resize(int newWidth, int newHeight) {
        ensureUsable();
        if (newWidth <= 0 || newHeight <= 0) {
            throw new IllegalArgumentException("Video dimensions must be positive");
        }
        if (source != null && frames == null) {
            width = newWidth;
            height = newHeight;
            lazyFrames = null;
            return;
        }
        for (int i = 0; i < frames.size(); i++) {
            BufferedImage oldFrame = frames.get(i);
            BufferedImage resized = scale(oldFrame, newWidth, newHeight);
            frames.set(i, resized);
            if (oldFrame != null && oldFrame != resized) {
                oldFrame.flush();
            }
        }
        width = newWidth;
        height = newHeight;
    }

    @Override
    public synchronized Video clone() {
        ensureUsable();
        if (source != null && frames == null) {
            source.retain();
            Probe probe = new Probe(sourceWidth, sourceHeight, sourceFrameRate, sourceFrameCount, sourceDuration,
                    sourceHasAudio, sourceHasAudio ? copyAudioFormat(audioFormat) : null);
            Video clone = new Video(source, probe);
            clone.width = width;
            clone.height = height;
            clone.frameRate = frameRate;
            clone.frameCount = frameCount;
            clone.duration = duration;
            clone.hasAudio = hasAudio;
            clone.audioFormat = copyAudioFormat(audioFormat);
            clone.sourceStartSeconds = sourceStartSeconds;
            clone.depthVideo = depthVideo;
            clone.ownerGraph = ownerGraph;
            return clone;
        }

        List<BufferedImage> clonedFrames = null;
        if (frames != null) {
            clonedFrames = new ArrayList<>(frames.size());
            for (BufferedImage frame : frames) {
                BufferedImage copy = new BufferedImage(frame.getWidth(), frame.getHeight(), BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = copy.createGraphics();
                try {
                    graphics.drawImage(frame, 0, 0, null);
                } finally {
                    graphics.dispose();
                }
                clonedFrames.add(copy);
            }
        }
        byte[] clonedAudio = audioData == null ? null : audioData.clone();
        Video clone = new Video(clonedFrames, clonedAudio, frameRate, copyAudioFormat(audioFormat), width, height,
                duration);
        clone.depthVideo = depthVideo;
        clone.ownerGraph = ownerGraph;
        return clone;
    }

    private InputStream openEncodedStream() throws IOException {
        if (canStreamOriginal()) {
            return openStream();
        }
        Path temp = Files.createTempFile("video_encoded_", ".mp4");
        saveToFile(temp.toString());
        return new DeletingInputStream(Files.newInputStream(temp), temp);
    }

    private byte[] decodeAudio() throws IOException {
        String ffmpeg = requireExecutable(FFmpegUtil.getFFmpegPath(), "FFmpeg");
        int sampleRate = audioFormat != null && audioFormat.getSampleRate() > 0
                ? Math.round(audioFormat.getSampleRate()) : 44100;
        int channels = audioFormat != null && audioFormat.getChannels() > 0 ? audioFormat.getChannels() : 2;
        List<String> command = new ArrayList<>();
        command.add(ffmpeg);
        command.add("-v");
        command.add("error");
        if (sourceStartSeconds > 0) {
            command.add("-ss");
            command.add(decimal(sourceStartSeconds));
        }
        command.add("-i");
        command.add(source.path.toString());
        if (frameCount < sourceFrameCount) {
            command.add("-t");
            command.add(decimal(frameCount / (double) sourceFrameRate));
        }
        command.add("-vn");
        command.add("-f");
        command.add("s16le");
        command.add("-acodec");
        command.add("pcm_s16le");
        command.add("-ar");
        command.add(Integer.toString(sampleRate));
        command.add("-ac");
        command.add(Integer.toString(channels));
        command.add("pipe:1");

        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.PIPE).start();
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        Thread reader = Thread.ofPlatform().name("video-audio-decoder").start(() -> {
            try (InputStream input = process.getInputStream()) {
                input.transferTo(pcm);
            } catch (IOException ignored) {
            }
        });
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Thread errorReader = Thread.ofPlatform().name("video-audio-decode-log").start(() -> {
            try (InputStream input = process.getErrorStream()) {
                input.transferTo(errors);
            } catch (IOException ignored) {
            }
        });
        waitFor(process, "audio decode");
        join(reader);
        join(errorReader);
        if (process.exitValue() != 0) {
            throw new IOException("FFmpeg audio decode failed: "
                    + errors.toString(StandardCharsets.UTF_8).trim());
        }
        return pcm.toByteArray();
    }

    private void saveFileBacked(Path output, String extension) throws IOException {
        String ffmpeg = requireExecutable(FFmpegUtil.getFFmpegPath(), "FFmpeg");
        List<String> command = new ArrayList<>();
        command.add(ffmpeg);
        command.add("-v");
        command.add("error");
        command.add("-y");
        if (sourceStartSeconds > 0) {
            command.add("-ss");
            command.add(decimal(sourceStartSeconds));
        }
        command.add("-i");
        command.add(source.path.toString());
        if (frameCount < sourceFrameCount) {
            command.add("-t");
            command.add(decimal(frameCount / (double) sourceFrameRate));
            command.add("-frames:v");
            command.add(Integer.toString(frameCount));
        }
        command.add("-map");
        command.add("0:v:0");
        if (hasAudio) {
            command.add("-map");
            command.add("0:a?");
        } else {
            command.add("-an");
        }

        List<String> filters = new ArrayList<>();
        if (width != sourceWidth || height != sourceHeight) {
            filters.add("scale=" + even(width) + ":" + even(height));
        }
        if (!filters.isEmpty()) {
            command.add("-vf");
            command.add(String.join(",", filters));
        }
        if (!nearlyEqual(frameRate, sourceFrameRate)) {
            command.add("-r");
            command.add(decimal(frameRate));
        }
        addOutputCodec(command, extension, hasAudio);
        command.add(output.toString());
        runProcess(command, "video export");
    }

    private void saveInMemory(Path output, String extension) throws IOException {
        if (frames == null || frames.isEmpty()) {
            throw new IOException("Video has no frames to save");
        }
        String ffmpeg = requireExecutable(FFmpegUtil.getFFmpegPath(), "FFmpeg");
        Path audioFile = null;
        if (hasAudio && audioData != null && audioFormat != null) {
            audioFile = Files.createTempFile("video_audio_", ".wav");
            try (AudioInputStream audio = new AudioInputStream(new ByteArrayInputStream(audioData), audioFormat,
                    audioData.length / Math.max(1, audioFormat.getFrameSize()))) {
                AudioSystem.write(audio, AudioFileFormat.Type.WAVE, audioFile.toFile());
            }
        }

        List<String> command = new ArrayList<>();
        command.add(ffmpeg);
        command.add("-v");
        command.add("error");
        command.add("-y");
        command.add("-f");
        command.add("rawvideo");
        command.add("-pixel_format");
        command.add("bgr24");
        command.add("-video_size");
        command.add(even(width) + "x" + even(height));
        command.add("-framerate");
        command.add(decimal(frameRate));
        command.add("-i");
        command.add("pipe:0");
        if (audioFile != null) {
            command.add("-i");
            command.add(audioFile.toString());
        }
        addOutputCodec(command, extension, audioFile != null);
        command.add(output.toString());

        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        Thread errorReader = Thread.ofPlatform().name("video-export-log").start(() -> {
            try (InputStream input = process.getInputStream()) {
                input.transferTo(errors);
            } catch (IOException ignored) {
            }
        });
        try (OutputStream input = process.getOutputStream()) {
            for (BufferedImage frame : frames) {
                BufferedImage bgr = toBgr(frame, even(width), even(height));
                input.write(((DataBufferByte) bgr.getRaster().getDataBuffer()).getData());
                if (bgr != frame) {
                    bgr.flush();
                }
            }
        } finally {
            if (audioFile != null) {
                audioFile.toFile().deleteOnExit();
            }
        }
        waitFor(process, "video export");
        join(errorReader);
        if (audioFile != null) {
            tryDelete(audioFile);
        }
        if (process.exitValue() != 0) {
            throw new IOException("FFmpeg video export failed: " + errors.toString(StandardCharsets.UTF_8).trim());
        }
    }

    private static void addOutputCodec(List<String> command, String extension, boolean includeAudio) {
        switch (extension) {
        case "webm":
            command.add("-c:v");
            command.add("libvpx-vp9");
            if (includeAudio) {
                command.add("-c:a");
                command.add("libopus");
            }
            break;
        case "gif":
            command.add("-an");
            break;
        case "mp4":
        default:
            command.add("-c:v");
            command.add("libx264");
            command.add("-pix_fmt");
            command.add("yuv420p");
            command.add("-movflags");
            command.add("+faststart");
            if (includeAudio) {
                command.add("-c:a");
                command.add("aac");
            }
            break;
        }
    }

    private static Probe probe(Path path) throws IOException {
        String ffprobe = requireExecutable(FFmpegUtil.getFFprobePath(), "FFprobe");
        List<String> command = List.of(ffprobe, "-v", "error", "-show_entries",
                "stream=codec_type,width,height,avg_frame_rate,r_frame_rate,nb_frames,duration,sample_rate,channels",
                "-show_entries", "format=duration", "-of", "json", path.toString());
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = Thread.ofPlatform().name("video-probe").start(() -> {
            try (InputStream input = process.getInputStream()) {
                input.transferTo(output);
            } catch (IOException ignored) {
            }
        });
        waitFor(process, "video probe");
        join(reader);
        if (process.exitValue() != 0) {
            throw new IOException("FFprobe failed: " + output.toString(StandardCharsets.UTF_8).trim());
        }

        JSONObject root;
        try {
            root = new JSONObject(output.toString(StandardCharsets.UTF_8));
        } catch (RuntimeException e) {
            throw new IOException("FFprobe returned invalid metadata", e);
        }
        JSONArray streams = root.optJSONArray("streams");
        JSONObject videoStream = null;
        JSONObject audioStream = null;
        if (streams != null) {
            for (int i = 0; i < streams.length(); i++) {
                JSONObject stream = streams.optJSONObject(i);
                if (stream == null) {
                    continue;
                }
                if (videoStream == null && "video".equals(stream.optString("codec_type"))) {
                    videoStream = stream;
                } else if (audioStream == null && "audio".equals(stream.optString("codec_type"))) {
                    audioStream = stream;
                }
            }
        }
        if (videoStream == null) {
            throw new IOException("File contains no video stream: " + path);
        }

        int width = videoStream.optInt("width", 0);
        int height = videoStream.optInt("height", 0);
        float fps = parseRate(videoStream.optString("avg_frame_rate",
                videoStream.optString("r_frame_rate", "0/1")));
        if (fps <= 0) {
            fps = parseRate(videoStream.optString("r_frame_rate", "0/1"));
        }
        if (fps <= 0) {
            fps = 30.0f;
        }
        double duration = parseNumber(videoStream.opt("duration"));
        if (duration <= 0) {
            duration = parseNumber(root.optJSONObject("format") == null
                    ? null : root.optJSONObject("format").opt("duration"));
        }
        int frameCount = parseInt(videoStream.opt("nb_frames"));
        if (frameCount <= 0 && duration > 0) {
            frameCount = Math.max(1, (int) Math.min(Integer.MAX_VALUE, Math.round(duration * fps)));
        }
        if (duration <= 0 && frameCount > 0) {
            duration = frameCount / (double) fps;
        }
        if (width <= 0 || height <= 0 || frameCount <= 0 || duration <= 0) {
            throw new IOException("Incomplete video metadata for " + path);
        }

        AudioFormat format = null;
        if (audioStream != null) {
            float sampleRate = (float) parseNumber(audioStream.opt("sample_rate"));
            int channels = audioStream.optInt("channels", 0);
            if (sampleRate <= 0) {
                sampleRate = 44100;
            }
            if (channels <= 0) {
                channels = 2;
            }
            format = new AudioFormat(sampleRate, 16, channels, true, false);
        }
        return new Probe(width, height, fps, frameCount, duration, audioStream != null, format);
    }

    private BufferedImage decodeFrame(int index) {
        if (index < 0 || index >= frameCount) {
            throw new IndexOutOfBoundsException("Frame index: " + index + ", size: " + frameCount);
        }
        try {
            // FFmpeg returns the first frame at or after the seek time. Seeking
            // to the frame's own timestamp can land just past it once rounded
            // (returning the next frame, or nothing for the last one), so seek
            // half a frame early: only this frame lies between there and its end.
            double time = Math.max(0, sourceStartSeconds + (index - 0.5) / sourceFrameRate);
            BufferedImage decoded = FFmpegUtil.getFrameAtTime(source.path.toString(), time);
            if (decoded == null) {
                throw new IOException("FFmpeg returned no image for frame " + index);
            }
            if (decoded.getWidth() != width || decoded.getHeight() != height) {
                BufferedImage scaled = scale(decoded, width, height);
                decoded.flush();
                return scaled;
            }
            return decoded;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to decode frame " + index, e);
        }
    }

    private Iterator<BufferedImage> sequentialFrameIterator() {
        ensureUsable();
        try {
            String ffmpeg = requireExecutable(FFmpegUtil.getFFmpegPath(), "FFmpeg");
            List<String> command = new ArrayList<>();
            command.add(ffmpeg);
            command.add("-v");
            command.add("error");
            if (sourceStartSeconds > 0) {
                command.add("-ss");
                command.add(decimal(sourceStartSeconds));
            }
            // Frames are consumed one at a time; more decoder threads only
            // buffer more decoded frames (about half the memory at 4 threads).
            command.add("-threads");
            command.add("4");
            command.add("-i");
            command.add(source.path.toString());
            command.add("-frames:v");
            command.add(Integer.toString(frameCount));
            command.add("-vf");
            command.add("scale=" + width + ":" + height);
            command.add("-f");
            command.add("rawvideo");
            command.add("-pix_fmt");
            command.add("bgr24");
            command.add("pipe:1");
            Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            return new FrameIterator(process, width, height, frameCount);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to start sequential video decoder", e);
        }
    }

    private void trimLoadedAudio(int startFrame, int endFrame) {
        if (!hasAudio || audioData == null || audioFormat == null) {
            return;
        }
        int bytesPerSecond = (int) (audioFormat.getSampleRate() * audioFormat.getFrameSize());
        int startByte = Math.max(0, (int) (startFrame / frameRate * bytesPerSecond));
        int endByte = Math.min(audioData.length, (int) ((endFrame + 1) / frameRate * bytesPerSecond));
        if (endByte <= startByte) {
            audioData = new byte[0];
        } else {
            byte[] trimmed = new byte[endByte - startByte];
            System.arraycopy(audioData, startByte, trimmed, 0, trimmed.length);
            audioData = trimmed;
        }
    }

    private void ensureUsable() {
        if (isDisposed) {
            throw new IllegalStateException("Video has been disposed");
        }
    }

    private long estimatedHeapBytes() {
        long bytes = audioData == null ? 0 : audioData.length;
        if (frames != null) {
            bytes += (long) width * height * 4 * frames.size();
        }
        return bytes;
    }

    private long contentLengthUnchecked() {
        try {
            return source == null ? 0 : Files.size(source.path);
        } catch (IOException e) {
            return 0;
        }
    }

    private static BufferedImage scale(BufferedImage source, int width, int height) {
        BufferedImage resized = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return resized;
    }

    private static BufferedImage toBgr(BufferedImage source, int width, int height) {
        if (source.getType() == BufferedImage.TYPE_3BYTE_BGR
                && source.getWidth() == width && source.getHeight() == height) {
            return source;
        }
        BufferedImage converted = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D graphics = converted.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return converted;
    }

    private static AudioFormat copyAudioFormat(AudioFormat format) {
        if (format == null) {
            return null;
        }
        return new AudioFormat(format.getEncoding(), format.getSampleRate(), format.getSampleSizeInBits(),
                format.getChannels(), format.getFrameSize(), format.getFrameRate(), format.isBigEndian());
    }

    private static boolean sameExtension(Path first, Path second) {
        return getFileExtension(first.toString()).equalsIgnoreCase(getFileExtension(second.toString()));
    }

    private static int even(int value) {
        return value % 2 == 0 ? value : value + 1;
    }

    private static boolean nearlyEqual(float first, float second) {
        return Math.abs(first - second) < 0.0001f;
    }

    private static String decimal(double number) {
        return String.format(Locale.ROOT, "%.6f", number);
    }

    private static String requireExecutable(String path, String name) throws IOException {
        if (path == null || path.isBlank()) {
            throw new IOException(name + " executable was not found");
        }
        return path;
    }

    private static void runProcess(List<String> command, String operation) throws IOException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        Thread reader = Thread.ofPlatform().name("video-" + operation.replace(' ', '-')).start(() -> {
            try (InputStream input = process.getInputStream()) {
                input.transferTo(output);
            } catch (IOException ignored) {
            }
        });
        waitFor(process, operation);
        join(reader);
        if (process.exitValue() != 0) {
            throw new IOException("FFmpeg " + operation + " failed: "
                    + output.toString(StandardCharsets.UTF_8).trim());
        }
    }

    private static void waitFor(Process process, String operation) throws IOException {
        try {
            if (!process.waitFor(PROCESS_TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException(operation + " timed out after " + PROCESS_TIMEOUT_MINUTES + " minutes");
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException(operation + " was interrupted", e);
        }
    }

    private static void join(Thread thread) throws IOException {
        try {
            thread.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for media I/O", e);
        }
    }

    private static float parseRate(String value) {
        try {
            String[] parts = value.split("/");
            if (parts.length == 2) {
                double denominator = Double.parseDouble(parts[1]);
                return denominator == 0 ? 0 : (float) (Double.parseDouble(parts[0]) / denominator);
            }
            return Float.parseFloat(value);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static double parseNumber(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        try {
            return value == null ? 0 : Double.parseDouble(String.valueOf(value));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static int parseInt(Object value) {
        double parsed = parseNumber(value);
        return parsed <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, parsed);
    }

    private static String getFileExtension(String path) {
        int dot = path.lastIndexOf('.');
        return dot > path.lastIndexOf(File.separatorChar) ? path.substring(dot + 1) : "";
    }

    private static boolean isSupportedFormat(String extension) {
        return List.of("mp4", "avi", "mkv", "mov", "wmv", "flv", "webm", "m4v", "mpg", "mpeg", "3gp",
                "3g2", "mxf", "ts", "mts", "gif", "m4s").contains(extension);
    }

    private static boolean isWritableFormat(String extension) {
        return List.of("mp4", "webm", "gif").contains(extension);
    }

    private static String mimeTypeForExtension(String extension) {
        return switch (extension.toLowerCase(Locale.ROOT)) {
        case "webm" -> "video/webm";
        case "mov" -> "video/quicktime";
        case "avi" -> "video/x-msvideo";
        case "mkv" -> "video/x-matroska";
        case "mpeg", "mpg" -> "video/mpeg";
        case "ts", "mts", "m2ts" -> "video/mp2t";
        case "gif" -> "image/gif";
        default -> "video/mp4";
        };
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
        }
        return String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }

    private static void tryDelete(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static final class LazyFrameList extends AbstractList<BufferedImage> {
        private final Video video;

        private LazyFrameList(Video video) {
            this.video = video;
        }

        @Override
        public BufferedImage get(int index) {
            return video.decodeFrame(index);
        }

        @Override
        public int size() {
            return video.getFrameCount();
        }

        @Override
        public Iterator<BufferedImage> iterator() {
            return video.sequentialFrameIterator();
        }

        @Override
        public Spliterator<BufferedImage> spliterator() {
            return Spliterators.spliterator(iterator(), size(),
                    Spliterator.ORDERED | Spliterator.NONNULL | Spliterator.SIZED);
        }
    }

    /**
     * Streams frames from one FFmpeg process. Callers that stop before the end
     * should {@link #close()} it (it is {@link AutoCloseable}), or the decoder
     * stays blocked on its pipe.
     */
    private static final class FrameIterator implements Iterator<BufferedImage>, AutoCloseable {
        private final Process process;
        private final InputStream input;
        private final int width;
        private final int height;
        private final int frameSize;
        private final int count;
        private int index;
        private BufferedImage next;
        private boolean loaded;
        private boolean closed;

        private FrameIterator(Process process, int width, int height, int count) {
            this.process = process;
            this.input = process.getInputStream();
            this.width = width;
            this.height = height;
            this.frameSize = Math.multiplyExact(Math.multiplyExact(width, height), 3);
            this.count = count;
        }

        @Override
        public boolean hasNext() {
            loadNext();
            return next != null;
        }

        @Override
        public BufferedImage next() {
            loadNext();
            if (next == null) {
                throw new NoSuchElementException();
            }
            BufferedImage result = next;
            next = null;
            loaded = false;
            index++;
            return result;
        }

        private void loadNext() {
            if (loaded || closed) {
                return;
            }
            loaded = true;
            if (index >= count) {
                close();
                return;
            }
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_3BYTE_BGR);
            byte[] data = ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
            int offset = 0;
            try {
                while (offset < data.length) {
                    int read = input.read(data, offset, data.length - offset);
                    if (read < 0) {
                        close();
                        return;
                    }
                    offset += read;
                }
                next = image;
            } catch (IOException e) {
                close();
                throw new IllegalStateException("Failed while decoding video frames", e);
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            try {
                input.close();
            } catch (IOException ignored) {
            }
            if (process.isAlive()) {
                process.destroy();
            }
        }
    }

    private static final class SharedSource {
        private final Path path;
        private final boolean deleteOnRelease;
        private final AtomicInteger references = new AtomicInteger(1);

        private SharedSource(Path path, boolean deleteOnRelease) {
            this.path = path;
            this.deleteOnRelease = deleteOnRelease;
        }

        private void retain() {
            references.incrementAndGet();
        }

        private void release() {
            if (references.decrementAndGet() == 0 && deleteOnRelease) {
                tryDelete(path);
            }
        }
    }

    private static final class Probe {
        private final int width;
        private final int height;
        private final float frameRate;
        private final int frameCount;
        private final double duration;
        private final boolean hasAudio;
        private final AudioFormat audioFormat;

        private Probe(int width, int height, float frameRate, int frameCount, double duration, boolean hasAudio,
                AudioFormat audioFormat) {
            this.width = width;
            this.height = height;
            this.frameRate = frameRate;
            this.frameCount = frameCount;
            this.duration = duration;
            this.hasAudio = hasAudio;
            this.audioFormat = audioFormat;
        }
    }

    private static final class DeletingInputStream extends InputStream {
        private final InputStream delegate;
        private final Path path;

        private DeletingInputStream(InputStream delegate, Path path) {
            this.delegate = delegate;
            this.path = path;
        }

        @Override
        public int read() throws IOException {
            return delegate.read();
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            return delegate.read(bytes, offset, length);
        }

        @Override
        public void close() throws IOException {
            try {
                delegate.close();
            } finally {
                tryDelete(path);
            }
        }
    }
}
