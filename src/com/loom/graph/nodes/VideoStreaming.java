package com.loom.graph.nodes;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.RandomAccess;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

import com.jinteractive.media.FFmpegUtil;
import com.jinteractive.media.Video;

/**
 * Streaming video I/O shared by Loom's frame-processing video nodes: read
 * frames in order without random access ({@link FrameCursor}), and encode
 * frames into a file-backed {@link Video} as they are produced
 * ({@link Encoder}). Neither holds more than a few frames, so heap use does
 * not grow with video length.
 */
final class VideoStreaming {
    private VideoStreaming() {
    }

    /** How an {@link Encoder} stores its output. */
    enum Profile {
        /**
         * H.264 + AAC in MP4 at near-transparent quality: small and playable
         * anywhere, for outputs likely to be saved or shown. Odd sizes, which
         * 4:2:0 cannot store, use 4:4:4 (FFmpeg-based players only).
         */
        DELIVERY("mp4"),
        /**
         * Lossless FFV1 + PCM in MOV: bit-exact frames and audio, for
         * intermediates that later nodes decode and re-encode. Larger on disk.
         */
        LOSSLESS("mov");

        final String extension;

        Profile(String extension) {
            this.extension = extension;
        }
    }

    /** Heap that can still be allocated, after a GC if {@code wanted} does not fit at first. */
    static long freeHeap(long wanted) {
        Runtime runtime = Runtime.getRuntime();
        long free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
        if (free < wanted) {
            System.gc();
            free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
        }
        return free;
    }

    /** Fails cleanly, before allocating, when {@code bytes} of working memory cannot fit in the heap. */
    static void requireHeap(long bytes, String what) {
        long free = freeHeap(bytes);
        if (bytes > free) {
            throw new IllegalStateException(String.format(Locale.ROOT,
                    "%s needs about %d MB of working memory but only %d MB is free", what, bytes >> 20,
                    free >> 20));
        }
    }

    /**
     * Pipes bgr24 frames into FFmpeg on a writer thread and returns the result
     * as a file-backed video that deletes its temp file when disposed. At most
     * {@value #FRAME_BUFFERS} frame buffers exist; {@link #buffer()} blocks
     * until FFmpeg has consumed one.
     */
    static final class Encoder implements AutoCloseable {
        private static final int FRAME_BUFFERS = 3;
        private static final byte[] END = new byte[0];

        private final int width, height;
        private final float fps;
        private final Path output;
        private final Process process;
        private final Thread writer, logReader;
        private final ByteArrayOutputStream log = new ByteArrayOutputStream();
        private final BlockingQueue<byte[]> free = new ArrayBlockingQueue<>(FRAME_BUFFERS);
        private final BlockingQueue<byte[]> filled = new ArrayBlockingQueue<>(FRAME_BUFFERS + 1);
        private volatile IOException writeFailure;
        private Path audioFile;
        private int frames;
        private boolean done;

        /** Working heap an encoder of this size needs, for {@link VideoStreaming#requireHeap}. */
        static long heapBytes(int width, int height) {
            return (long) FRAME_BUFFERS * width * height * 3;
        }

        /**
         * Starts encoding {@code width x height} frames at {@code fps}, with the
         * first audio stream of {@code audioSource} when it has one.
         */
        Encoder(int width, int height, float fps, Video audioSource, Profile profile) throws IOException {
            if (width <= 0 || height <= 0 || (long) width * height * 3 > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("Unsupported frame size " + width + "x" + height);
            }
            if (!(fps > 0)) {
                throw new IllegalArgumentException("Videos must have a positive frame rate");
            }
            String ffmpeg = FFmpegUtil.getFFmpegPath();
            if (ffmpeg == null || ffmpeg.isEmpty()) {
                throw new IOException("FFmpeg is not available");
            }
            this.width = width;
            this.height = height;
            this.fps = fps;
            this.output = Files.createTempFile("loom_video_", "." + profile.extension);
            boolean started = false;
            try {
                String audioInput = null;
                if (audioSource != null && audioSource.getAudioFormat() != null) {
                    if (audioSource.canStreamOriginal() && audioSource.getSourcePath() != null) {
                        // Untouched file-backed source: FFmpeg reads its audio directly.
                        audioInput = audioSource.getSourcePath();
                    } else {
                        audioFile = writeWav(audioSource);
                        audioInput = audioFile == null ? null : audioFile.toString();
                    }
                }
                process = new ProcessBuilder(command(ffmpeg, profile, audioInput)).redirectErrorStream(true).start();
                logReader = Thread.ofPlatform().daemon().name("video-encoder-log").start(() -> {
                    try (InputStream in = process.getInputStream()) {
                        in.transferTo(log);
                    } catch (IOException ignored) {
                    }
                });
                for (int i = 0; i < FRAME_BUFFERS; i++) {
                    free.add(new byte[width * height * 3]);
                }
                writer = Thread.ofPlatform().daemon().name("video-encoder-writer").start(this::pump);
                started = true;
            } finally {
                if (!started) {
                    deleteTemporaries();
                    Files.deleteIfExists(output);
                }
            }
        }

        private List<String> command(String ffmpeg, Profile profile, String audioInput) {
            List<String> command = new ArrayList<>(List.of(ffmpeg, "-v", "error", "-y", "-f", "rawvideo",
                    "-pixel_format", "bgr24", "-video_size", width + "x" + height, "-framerate",
                    String.format(Locale.ROOT, "%.6f", fps), "-i", "pipe:0"));
            if (audioInput != null) {
                command.addAll(List.of("-i", audioInput, "-map", "0:v:0", "-map", "1:a:0"));
            }
            if (profile == Profile.LOSSLESS) {
                // Large frames encode and decode faster in more slices; tiny
                // frames cannot be split that finely.
                String slices = width >= 64 && height >= 64 ? "16" : "4";
                command.addAll(List.of("-c:v", "ffv1", "-level", "3", "-slices", slices, "-threads", "8"));
                if (audioInput != null) {
                    command.addAll(List.of("-c:a", "pcm_s16le"));
                }
            } else {
                // Near-transparent quality. Sliced threads and a short lookahead
                // keep x264 from buffering dozens of frames (about 60% less
                // encoder memory at the same size and quality).
                command.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "16", "-x264-params",
                        "sliced-threads=1:rc-lookahead=5", "-pix_fmt",
                        ((width | height) & 1) == 0 ? "yuv420p" : "yuv444p", "-movflags", "+faststart"));
                if (audioInput != null) {
                    command.addAll(List.of("-c:a", "aac"));
                }
            }
            command.add(output.toString());
            return command;
        }

        private void pump() {
            try (OutputStream stdin = process.getOutputStream()) {
                for (byte[] frame = filled.take(); frame != END; frame = filled.take()) {
                    stdin.write(frame);
                    free.put(frame);
                }
            } catch (IOException e) {
                writeFailure = e;
                free.clear();
                free.add(END); // unblock the producer
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        /** A free {@code width * height * 3} bgr24 buffer to fill and {@link #write}. */
        byte[] buffer() throws IOException, InterruptedException {
            byte[] buffer = free.take();
            if (buffer == END) {
                free.add(END);
                throw failure();
            }
            return buffer;
        }

        /** Queues a buffer from {@link #buffer()} as the next frame. */
        void write(byte[] frame) throws InterruptedException {
            filled.put(frame);
            frames++;
        }

        /** Converts packed 0xRRGGBB pixels to bgr24 and queues them as the next frame. */
        void writeRgb(int[] rgb) throws IOException, InterruptedException {
            byte[] frame = buffer();
            IntStream.range(0, height).parallel().forEach(y -> {
                for (int i = y * width, end = i + width, b = i * 3; i < end; i++, b += 3) {
                    int c = rgb[i];
                    frame[b] = (byte) c;
                    frame[b + 1] = (byte) (c >> 8);
                    frame[b + 2] = (byte) (c >> 16);
                }
            });
            write(frame);
        }

        /** Finishes encoding and returns the output, which owns (and deletes) its temp file. */
        Video finish() throws IOException, InterruptedException {
            if (frames == 0) {
                throw new IOException("No frames were encoded");
            }
            stop(false);
            Video video = Video.loadFromTemporaryFile(output.toString());
            done = true;
            // The frame count and rate are exact; container durations can round.
            video.syncDurationFromFrames();
            return video;
        }

        private void stop(boolean abort) throws IOException, InterruptedException {
            filled.offer(END);
            if (abort) {
                process.destroy();
            }
            writer.join();
            if (!process.waitFor(30, TimeUnit.MINUTES)) {
                process.destroyForcibly();
                throw new IOException("FFmpeg timed out encoding the video");
            }
            logReader.join();
            deleteTemporaries();
            if (!abort && (writeFailure != null || process.exitValue() != 0)) {
                throw failure();
            }
        }

        private IOException failure() {
            String detail = log.toString(StandardCharsets.UTF_8).trim();
            return new IOException("FFmpeg encoding failed: "
                    + (detail.isEmpty() && writeFailure != null ? writeFailure.getMessage() : detail));
        }

        private void deleteTemporaries() throws IOException {
            if (audioFile != null) {
                Files.deleteIfExists(audioFile);
                audioFile = null;
            }
        }

        /** Aborts an unfinished encode and deletes its output; a no-op after {@link #finish()}. */
        @Override
        public void close() throws IOException {
            if (done) {
                return;
            }
            done = true;
            try {
                if (process.isAlive() || writer.isAlive()) {
                    stop(true);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            } finally {
                deleteTemporaries();
                Files.deleteIfExists(output);
            }
        }

        /** Writes an edited or in-memory video's PCM audio to a temp WAV for FFmpeg. */
        private static Path writeWav(Video video) throws IOException {
            byte[] audio = video.getAudioData();
            AudioFormat format = video.getAudioFormat();
            if (audio == null || format == null) {
                return null;
            }
            Path wav = Files.createTempFile("loom_video_audio_", ".wav");
            try (AudioInputStream stream = new AudioInputStream(new ByteArrayInputStream(audio), format,
                    audio.length / Math.max(1, format.getFrameSize()))) {
                AudioSystem.write(stream, AudioFileFormat.Type.WAVE, wav.toFile());
            } catch (IOException | RuntimeException e) {
                Files.deleteIfExists(wav);
                throw e;
            }
            return wav;
        }
    }

    /**
     * Walks a video's frames in a forward, looping order without holding more
     * than the current frame. In-memory frame lists are indexed directly;
     * file-backed ones are streamed by one decoder, restarted when the order
     * loops back. Random access on a file-backed video seeks a new FFmpeg per
     * frame, which is slow and can miss the final frames, so callers should use
     * this instead. If a stream ends early, its last frame repeats.
     */
    static final class FrameCursor implements AutoCloseable {
        private final List<BufferedImage> frames;
        private final boolean randomAccess;
        private Iterator<BufferedImage> iterator;
        private int position = -1;
        private BufferedImage current;

        FrameCursor(Video video) {
            List<BufferedImage> frames = video.getFrames();
            if (frames == null) {
                throw new IllegalArgumentException("Video has been disposed");
            }
            this.frames = frames;
            this.randomAccess = frames instanceof RandomAccess;
        }

        /** The frame at {@code index}, or null when it is the frame returned last. */
        BufferedImage advanceTo(int index) {
            if (index == position) {
                return null;
            }
            if (randomAccess) {
                position = index;
                current = frames.get(index);
                return current;
            }
            if (iterator == null || index < position) {
                close();
                iterator = frames.iterator();
                position = -1;
            }
            BufferedImage previous = current;
            while (position < index && iterator.hasNext()) {
                current = iterator.next();
                position++;
            }
            if (current == null) {
                throw new IllegalStateException("Video has no decodable frames");
            }
            position = index;
            return current == previous ? null : current;
        }

        /** The frame at {@code index}, repeating the previous one when unchanged. */
        BufferedImage frameAt(int index) {
            BufferedImage next = advanceTo(index);
            return next == null ? current : next;
        }

        @Override
        public void close() {
            if (iterator instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception ignored) {
                }
            }
            iterator = null;
        }
    }
}
