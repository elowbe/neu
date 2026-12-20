package com.loom.gui;

import java.awt.image.BufferedImage;

import com.jinteractive.gui.neo.NeoVideoPlayer;
import com.jinteractive.gui.neo.NeoVideoPlayer.DecodedFrame;
import com.jinteractive.main.Camera;
import com.jinteractive.main.GraphicsPanel;
import com.jinteractive.media.Video;

/**
 * Coordinates two offscreen {@link NeoVideoPlayer} instances as one comparison
 * timeline. Rendering advances only when a matching frame is available from
 * both videos, preventing one side from visually leading the other.
 */
public final class SynchronizedVideoPlayback {
    private static final double FRAME_RATE_MATCH_EPSILON = 0.01;
    private static final int MAX_DECODE_DIMENSION = 1280;

    private final NeoVideoPlayer leftPlayer;
    private final NeoVideoPlayer rightPlayer;
    private volatile FramePair displayedFrames = FramePair.EMPTY;
    private DecodedFrame retainedLeftFrame;
    private DecodedFrame retainedRightFrame;
    private boolean playing;
    private double timelineSeconds;
    private long timelineAnchorNanos;
    private boolean destroyed;

    public SynchronizedVideoPlayback(GraphicsPanel panel, Camera camera, Video leftVideo, Video rightVideo,
            int viewportWidth, int viewportHeight) {
        leftPlayer = createPlayer(panel, camera, leftVideo, viewportWidth, viewportHeight);
        rightPlayer = rightVideo != null && rightVideo == leftVideo
                ? leftPlayer
                : createPlayer(panel, camera, rightVideo, viewportWidth, viewportHeight);
        startAt(0);
    }

    private static NeoVideoPlayer createPlayer(GraphicsPanel panel, Camera camera, Video video,
            int viewportWidth, int viewportHeight) {
        if (video == null) {
            return null;
        }

        NeoVideoPlayer player = new NeoVideoPlayer(camera);
        panel.removeDisplay(player);
        player.visible = false;
        player.hoverable = false;
        player.focusable = false;
        player.setAutomaticRepaint(false);
        int decodeViewportWidth = Math.min(Math.max(1, viewportWidth), MAX_DECODE_DIMENSION);
        int decodeViewportHeight = Math.min(Math.max(1, viewportHeight), MAX_DECODE_DIMENSION);
        int[] decodeSize = fitSize(video.getWidth(), video.getHeight(), decodeViewportWidth, decodeViewportHeight);
        player.setDecodeSize(decodeSize[0], decodeSize[1]);
        player.setAudioEnabled(false);
        player.setLooping(false);
        player.setValue(video);
        player.setLooping(false);
        return player;
    }

    private static int[] fitSize(int sourceWidth, int sourceHeight, int maximumWidth, int maximumHeight) {
        int safeSourceWidth = Math.max(1, sourceWidth);
        int safeSourceHeight = Math.max(1, sourceHeight);
        double scale = Math.min(1.0, Math.min((double) Math.max(1, maximumWidth) / safeSourceWidth,
                (double) Math.max(1, maximumHeight) / safeSourceHeight));
        int width = evenDimension(Math.max(1, (int) Math.round(safeSourceWidth * scale)));
        int height = evenDimension(Math.max(1, (int) Math.round(safeSourceHeight * scale)));
        return new int[] { width, height };
    }

    private static int evenDimension(int value) {
        return value > 2 && (value & 1) != 0 ? value - 1 : value;
    }

    public void update(float delta) {
        if (destroyed) {
            return;
        }

        if (playing) {
            double duration = getSharedDuration();
            if (duration > 0 && getTimelineSeconds() >= duration) {
                startAt(0);
            }
        }

        think(leftPlayer, delta);
        if (rightPlayer != leftPlayer) {
            think(rightPlayer, delta);
        }

        if (playing && hasUnexpectedPause()) {
            pauseAt(getTimelineSeconds());
        }
        refreshDisplayedFrames();
    }

    private static void think(NeoVideoPlayer player, float delta) {
        if (isLoaded(player)) {
            player.think(delta);
        }
    }

    private boolean hasUnexpectedPause() {
        return isPaused(leftPlayer) || rightPlayer != leftPlayer && isPaused(rightPlayer);
    }

    private static boolean isPaused(NeoVideoPlayer player) {
        return isLoaded(player) && !player.isPlaying();
    }

    public void togglePlaying() {
        if (playing) {
            pauseAt(getTimelineSeconds());
        } else {
            startAt(timelineSeconds);
        }
    }

    public void seekByFrames(int frameDelta) {
        NeoVideoPlayer reference = isLoaded(leftPlayer) ? leftPlayer : rightPlayer;
        if (!isLoaded(reference) || reference.getFrameRate() <= 0) {
            return;
        }
        seekTo(getTimelineSeconds() + frameDelta / reference.getFrameRate());
    }

    public void seekTo(double timeSeconds) {
        double duration = getSharedDuration();
        double target = Math.max(0, duration > 0 ? Math.min(duration, timeSeconds) : timeSeconds);
        boolean resume = playing;
        pausePlayers();
        setTimeline(target, resume);
        seekPlayers(target);
        if (resume) {
            playPlayers();
        }
    }

    private void startAt(double timeSeconds) {
        double duration = getSharedDuration();
        double target = Math.max(0, duration > 0 ? Math.min(duration, timeSeconds) : timeSeconds);
        if (duration > 0 && target >= duration - 0.001) {
            target = 0;
        }
        pausePlayers();
        seekPlayers(target);
        setTimeline(target, true);
        playPlayers();
        playing = hasLoadedPlayer();
    }

    private void pauseAt(double timeSeconds) {
        pausePlayers();
        double duration = getSharedDuration();
        double target = Math.max(0, duration > 0 ? Math.min(duration, timeSeconds) : timeSeconds);
        setTimeline(target, false);
        seekPlayers(target);
        playing = false;
    }

    private void setTimeline(double seconds, boolean advancing) {
        timelineSeconds = seconds;
        timelineAnchorNanos = System.nanoTime();
        if (!advancing) {
            playing = false;
        }
    }

    private double getTimelineSeconds() {
        if (!playing) {
            return timelineSeconds;
        }
        return timelineSeconds + Math.max(0, System.nanoTime() - timelineAnchorNanos) / 1_000_000_000.0;
    }

    private void playPlayers() {
        play(leftPlayer);
        if (rightPlayer != leftPlayer) {
            play(rightPlayer);
        }
    }

    private static void play(NeoVideoPlayer player) {
        if (isLoaded(player)) {
            player.play();
        }
    }

    private void pausePlayers() {
        pause(leftPlayer);
        if (rightPlayer != leftPlayer) {
            pause(rightPlayer);
        }
    }

    private static void pause(NeoVideoPlayer player) {
        if (isLoaded(player)) {
            player.pause();
        }
    }

    private void seekPlayers(double timeSeconds) {
        seek(leftPlayer, timeSeconds);
        if (rightPlayer != leftPlayer) {
            seek(rightPlayer, timeSeconds);
        }
    }

    private static void seek(NeoVideoPlayer player, double timeSeconds) {
        if (isLoaded(player)) {
            player.seekToTime(timeSeconds);
        }
    }

    private double getSharedDuration() {
        double leftDuration = isLoaded(leftPlayer) ? leftPlayer.getDuration() : 0;
        double rightDuration = isLoaded(rightPlayer) ? rightPlayer.getDuration() : 0;
        if (leftDuration <= 0) {
            return rightDuration;
        }
        if (rightDuration <= 0) {
            return leftDuration;
        }
        return Math.min(leftDuration, rightDuration);
    }

    private boolean hasLoadedPlayer() {
        return isLoaded(leftPlayer) || isLoaded(rightPlayer);
    }

    private static boolean isLoaded(NeoVideoPlayer player) {
        return player != null && player.getVideoPath() != null && player.getDuration() > 0;
    }

    private void refreshDisplayedFrames() {
        if (leftPlayer == null && rightPlayer == null) {
            return;
        }
        if (leftPlayer == null) {
            DecodedFrame right = rightPlayer.getLatestDecodedFrame();
            if (right != null) {
                setDisplayedFrames(null, right);
            }
            return;
        }
        if (rightPlayer == null) {
            DecodedFrame left = leftPlayer.getLatestDecodedFrame();
            if (left != null) {
                setDisplayedFrames(left, null);
            }
            return;
        }
        if (leftPlayer == rightPlayer) {
            DecodedFrame frame = leftPlayer.getLatestDecodedFrame();
            if (frame != null) {
                setDisplayedFrames(frame, frame);
            }
            return;
        }

        DecodedFrame latestLeft = leftPlayer.getLatestDecodedFrame();
        DecodedFrame latestRight = rightPlayer.getLatestDecodedFrame();
        if (latestLeft == null || latestRight == null) {
            return;
        }

        DecodedFrame matchedLeft;
        DecodedFrame matchedRight;
        if (Math.abs(leftPlayer.getFrameRate() - rightPlayer.getFrameRate()) <= FRAME_RATE_MATCH_EPSILON) {
            long commonFrame = Math.min(latestLeft.getFrameNumber(), latestRight.getFrameNumber());
            matchedLeft = leftPlayer.getBufferedFrame(commonFrame);
            matchedRight = rightPlayer.getBufferedFrame(commonFrame);
        } else {
            double commonTime = Math.min(latestLeft.getTimestampSeconds(), latestRight.getTimestampSeconds());
            double tolerance = Math.max(1.0 / Math.max(1.0, leftPlayer.getFrameRate()),
                    1.0 / Math.max(1.0, rightPlayer.getFrameRate())) * 0.55;
            matchedLeft = leftPlayer.getBufferedFrameClosestTo(commonTime, tolerance);
            matchedRight = rightPlayer.getBufferedFrameClosestTo(commonTime, tolerance);
        }

        if (matchedLeft != null && matchedRight != null) {
            setDisplayedFrames(matchedLeft, matchedRight);
        }
    }

    private void setDisplayedFrames(DecodedFrame left, DecodedFrame right) {
        BufferedImage leftImage = left == null ? null : left.getImage();
        BufferedImage rightImage = right == null ? null : right.getImage();
        long leftFrameNumber = left == null ? -1 : left.getFrameNumber();
        long rightFrameNumber = right == null ? -1 : right.getFrameNumber();
        double leftTimestamp = left == null ? -1 : left.getTimestampSeconds();
        double rightTimestamp = right == null ? -1 : right.getTimestampSeconds();
        FramePair current = displayedFrames;
        if (current.left == leftImage && current.right == rightImage
                && current.leftFrameNumber == leftFrameNumber && current.rightFrameNumber == rightFrameNumber) {
            return;
        }

        boolean sharedFrame = left != null && right != null && leftPlayer == rightPlayer
                && leftImage == rightImage && leftFrameNumber == rightFrameNumber;
        if (left != null && !leftPlayer.retainDecodedFrame(left)) {
            return;
        }
        if (right != null && !sharedFrame && !rightPlayer.retainDecodedFrame(right)) {
            if (left != null) {
                leftPlayer.releaseDecodedFrame(left);
            }
            return;
        }

        DecodedFrame previousLeft = retainedLeftFrame;
        DecodedFrame previousRight = retainedRightFrame;
        retainedLeftFrame = left;
        retainedRightFrame = sharedFrame ? left : right;
        displayedFrames = new FramePair(leftImage, rightImage, leftFrameNumber, rightFrameNumber,
                leftTimestamp, rightTimestamp);
        releaseRetainedFrames(previousLeft, previousRight);
    }

    public FramePair getFrames() {
        refreshDisplayedFrames();
        return displayedFrames;
    }

    public boolean isPlaying() {
        return playing;
    }

    public void destroy() {
        if (destroyed) {
            return;
        }
        destroyed = true;
        releaseRetainedFrames(retainedLeftFrame, retainedRightFrame);
        retainedLeftFrame = null;
        retainedRightFrame = null;
        destroy(leftPlayer);
        if (rightPlayer != leftPlayer) {
            destroy(rightPlayer);
        }
        displayedFrames = FramePair.EMPTY;
    }

    private void releaseRetainedFrames(DecodedFrame left, DecodedFrame right) {
        if (left != null) {
            leftPlayer.releaseDecodedFrame(left);
        }
        if (right != null && (rightPlayer != leftPlayer || right != left)) {
            rightPlayer.releaseDecodedFrame(right);
        }
    }

    private static void destroy(NeoVideoPlayer player) {
        if (player != null && !player.isDestroyed()) {
            player.destroy();
        }
    }

    public static final class FramePair {
        private static final FramePair EMPTY = new FramePair(null, null, -1, -1, -1, -1);
        private final BufferedImage left;
        private final BufferedImage right;
        private final long leftFrameNumber;
        private final long rightFrameNumber;
        private final double leftTimestampSeconds;
        private final double rightTimestampSeconds;

        private FramePair(BufferedImage left, BufferedImage right, long leftFrameNumber, long rightFrameNumber,
                double leftTimestampSeconds, double rightTimestampSeconds) {
            this.left = left;
            this.right = right;
            this.leftFrameNumber = leftFrameNumber;
            this.rightFrameNumber = rightFrameNumber;
            this.leftTimestampSeconds = leftTimestampSeconds;
            this.rightTimestampSeconds = rightTimestampSeconds;
        }

        public BufferedImage getLeft() {
            return left;
        }

        public BufferedImage getRight() {
            return right;
        }

        public long getLeftFrameNumber() {
            return leftFrameNumber;
        }

        public long getRightFrameNumber() {
            return rightFrameNumber;
        }

        public double getLeftTimestampSeconds() {
            return leftTimestampSeconds;
        }

        public double getRightTimestampSeconds() {
            return rightTimestampSeconds;
        }
    }
}
