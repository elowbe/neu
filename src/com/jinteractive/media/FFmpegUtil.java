package com.jinteractive.media;

import com.jinteractive.main.FileTrees;

import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;

import com.jinteractive.main.Env;

public class FFmpegUtil {
	public static String ffmpegPath = null;
	public static String ffprobePath = null;

	private static final List<String> FFMPEG_SEARCH_PATHS = Arrays.asList("ffmpeg", // Default PATH
			"/usr/bin/ffmpeg", "/usr/local/bin/ffmpeg", "/opt/homebrew/bin/ffmpeg", // Homebrew on Apple Silicon
			"/opt/local/bin/ffmpeg", // MacPorts
			"C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe", "C:\\Program Files (x86)\\ffmpeg\\bin\\ffmpeg.exe",
            Env.get("ProgramFiles") + "\\ffmpeg\\bin\\ffmpeg.exe",
            Env.get("ProgramFiles(x86)") + "\\ffmpeg\\bin\\ffmpeg.exe",
			System.getProperty("user.home") + "\\scoop\\apps\\ffmpeg\\current\\ffmpeg.exe" // Scoop
	);
	private static final List<String> FFPROBE_SEARCH_PATHS = Arrays.asList("ffprobe", // Default PATH
			"/usr/bin/ffprobe", "/usr/local/bin/ffprobe", "/opt/homebrew/bin/ffprobe", // Homebrew on Apple Silicon
			"/opt/local/bin/ffprobe", // MacPorts
			"C:\\Program Files\\ffmpeg\\bin\\ffprobe.exe", "C:\\Program Files (x86)\\ffmpeg\\bin\\ffprobe.exe",
            Env.get("ProgramFiles") + "\\ffmpeg\\bin\\ffprobe.exe",
            Env.get("ProgramFiles(x86)") + "\\ffmpeg\\bin\\ffprobe.exe",
			System.getProperty("user.home") + "\\scoop\\apps\\ffmpeg\\current\\ffprobe.exe" // Scoop
	);
	static {
		//System.out.println(Arrays.toString(System.getenv("Path").split(";")));
		initializePaths();
		//System.out.println("ffmpeg: " + ffmpegPath);
	}
	public static BufferedImage getFrameAtTime(String videoPath, double timeInSeconds) throws IOException {
	    // Validate FFmpeg is available
	    if (ffmpegPath == null) {
	        initializeFFmpegPath();
	    }
	    
	    // Create a temporary file for the frame
	    File tempFrameFile = File.createTempFile("frame", ".png");
	    
	    try {
	        // Build FFmpeg command
	        List<String> command = new ArrayList<>();
	        command.add(ffmpegPath);
	        command.add("-ss");
	        command.add(String.format(Locale.ROOT, "%.6f", timeInSeconds)); // Seek to specific time
	        command.add("-i");
	        command.add(videoPath);
	        command.add("-frames:v");
	        command.add("1"); // Extract only one frame
	        command.add("-f");
	        command.add("image2");
	        command.add("-vcodec");
	        command.add("png");
	        command.add("-y"); // Overwrite output file
	        command.add(tempFrameFile.getAbsolutePath());
	        
	        // Execute FFmpeg command
	        ProcessBuilder pb = new ProcessBuilder(command);
	        pb.redirectErrorStream(true);
	        Process process = pb.start();
	        
	        // Read process output (for debugging if needed)
	        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
	            String line;
	            while ((line = reader.readLine()) != null) {
	                // Optional: log the output
	                // System.out.println(line);
	            }
	        }
	        
	        // Wait for the process to complete
	        if (!process.waitFor(30, TimeUnit.SECONDS)) {
	            process.destroyForcibly();
	            throw new IOException("FFmpeg process timed out");
	        }
	        
	        if (process.exitValue() != 0) {
	            throw new IOException("FFmpeg process failed with exit code: " + process.exitValue());
	        }
	        
	        // Read the image file and return BufferedImage
	        if (!tempFrameFile.exists() || tempFrameFile.length() == 0) {
	            throw new IOException("Failed to extract frame from video");
	        }
	        
	        return ImageIO.read(tempFrameFile);
	        
	    } catch (InterruptedException e) {
	        Thread.currentThread().interrupt();
	        throw new IOException("FFmpeg process interrupted", e);
	    } finally {
	        // Clean up temporary file
	        tempFrameFile.delete();
	    }
	}

	// Alternative method to get the first frame
	public static BufferedImage getFirstFrame(String videoPath) throws IOException {
	    return getFrameAtTime(videoPath, 0.0);
	}

	
	public static void copyAudioBetweenVideos(String sourceVideoPath, String targetVideoPath, String outputPath)
			throws IOException {
		// Validate FFmpeg is available
		if (ffmpegPath == null) {
			initializeFFmpegPath();
		}

		// Get duration of both videos using ffprobe
		double sourceDuration = getVideoDuration(sourceVideoPath);
		double targetDuration = getVideoDuration(targetVideoPath);

		// Calculate the shorter duration to use for audio trimming
		double finalDuration = Math.min(sourceDuration, targetDuration);

		// Build FFmpeg command to copy and trim audio
		List<String> command = new ArrayList<>();
		command.add(ffmpegPath);
		command.add("-i"); // Target video input
		command.add(targetVideoPath);
		command.add("-i"); // Source audio input
		command.add(sourceVideoPath);
		command.add("-map");
		command.add("0:v"); // Use video from first input (target)
		command.add("-map");
		command.add("1:a"); // Use audio from second input (source)
		command.add("-t"); // Limit duration
		command.add(String.format("%.3f", finalDuration));
		command.add("-c:v");
		command.add("copy"); // Copy video codec without re-encoding
		command.add("-y"); // Overwrite output file if it exists
		command.add(outputPath);

		// Execute FFmpeg command
		ProcessBuilder pb = new ProcessBuilder(command);
		pb.redirectErrorStream(true);
		Process process = pb.start();

		// Read and log output
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
			String line;
			while ((line = reader.readLine()) != null) {
				System.out.println(line);
			}
		}

		// Wait for the process to complete with timeout
		try {
			if (!process.waitFor(10, TimeUnit.MINUTES)) {
				process.destroyForcibly();
				throw new IOException("FFmpeg process timed out while copying audio");
			}
		} catch (InterruptedException | IOException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}

		if (process.exitValue() != 0) {
			throw new IOException("FFmpeg process failed with exit code: " + process.exitValue());
		}
	}

	private static void initializePaths() {
		initializeFFmpegPath();
		initializeFFprobePath();
	}

	public static double getVideoDuration(String videoPath) throws IOException {
		if (ffprobePath == null) {
			initializeFFprobePath();
		}

		// First try: Get duration directly from video stream
		ProcessBuilder pb = new ProcessBuilder(ffprobePath, "-v", "error", "-select_streams", "v:0", "-show_entries",
				"stream=duration", "-of", "default=noprint_wrappers=1", videoPath);

		Process process = pb.start();
		double duration = 0.0;

		try {
			if (!process.waitFor(30, TimeUnit.SECONDS)) {
				process.destroyForcibly();
				throw new IOException("FFprobe process timed out");
			}

			BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
			String line;
			while ((line = reader.readLine()) != null) {
				String[] parts = line.split("=");
				if (parts.length == 2 && parts[0].trim().equals("duration")) {
					try {
						duration = Double.parseDouble(parts[1]);
						break;
					} catch (NumberFormatException e) {
						// Continue to next fallback
					}
				}
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("FFprobe process interrupted", e);
		}

		// Second try: Get duration from format if stream duration failed
		if (duration == 0.0) {
			pb = new ProcessBuilder(ffprobePath, "-v", "error", "-show_entries", "format=duration", "-of",
					"default=noprint_wrappers=1", videoPath);

			process = pb.start();

			try {
				if (!process.waitFor(30, TimeUnit.SECONDS)) {
					process.destroyForcibly();
					throw new IOException("FFprobe process timed out");
				}

				BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
				String line;
				while ((line = reader.readLine()) != null) {
					String[] parts = line.split("=");
					if (parts.length == 2 && parts[0].trim().equals("duration")) {
						try {
							duration = Double.parseDouble(parts[1]);
							break;
						} catch (NumberFormatException e) {
							// Continue to next fallback
						}
					}
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IOException("FFprobe process interrupted", e);
			}
		}

		// Third try: Calculate duration from frame count and frame rate
		if (duration == 0.0) {
			pb = new ProcessBuilder(ffprobePath, "-v", "error", "-select_streams", "v:0", "-count_packets",
					"-show_entries", "stream=r_frame_rate,nb_read_packets", "-of", "default=noprint_wrappers=1",
					videoPath);

			process = pb.start();

			try {
				if (!process.waitFor(30, TimeUnit.SECONDS)) {
					process.destroyForcibly();
					throw new IOException("FFprobe process timed out");
				}

				BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
				String line;
				Float frameRate = null;
				Integer frameCount = null;

				while ((line = reader.readLine()) != null) {
					String[] parts = line.split("=");
					if (parts.length != 2)
						continue;

					try {
						switch (parts[0].trim()) {
						case "r_frame_rate":
							String[] fractionParts = parts[1].split("/");
							if (fractionParts.length == 2) {
								frameRate = Float.parseFloat(fractionParts[0]) / Float.parseFloat(fractionParts[1]);
							}
							break;
						case "nb_read_packets":
							frameCount = Integer.parseInt(parts[1]);
							break;
						}
					} catch (NumberFormatException e) {
						// Skip invalid numbers
					}
				}

				if (frameRate != null && frameCount != null && frameRate > 0) {
					duration = frameCount / (double) frameRate;
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				throw new IOException("FFprobe process interrupted", e);
			}
		}

		if (duration == 0.0) {
			throw new IOException("Could not determine video duration");
		}

		return duration;
	}

	private static void initializeFFmpegPath() {
		// Try to find in PATH
        String systemPath = com.jinteractive.main.Env.get("PATH");
		if (systemPath != null) {
			String[] pathDirs = systemPath.split(File.pathSeparator);
			for (String dir : pathDirs) {
				String potentialPath = Paths.get(dir, isWindows() ? "ffmpeg.exe" : "ffmpeg").toString();
				if (isValidFFmpegPath(potentialPath)) {
					ffmpegPath = potentialPath;
					return;
				}
			}
		}

		// Try each path in the search list
		for (String path : FFMPEG_SEARCH_PATHS) {
			if (isValidFFmpegPath(path)) {
				ffmpegPath = path;
				return;
			}
		}

		// First try getting from system property
		ffmpegPath = System.getProperty("ffmpeg.path");
		if (isValidFFmpegPath(ffmpegPath)) {
			return;
		}

		// Then try environment variable
        ffmpegPath = com.jinteractive.main.Env.get("FFMPEG_PATH");
		if (isValidFFmpegPath(ffmpegPath)) {
			return;
		}

		throw new RuntimeException("FFmpeg not found. Please install FFmpeg or set the correct path.");
	}

	private static void initializeFFprobePath() {
		// Try to find in PATH
        String systemPath = com.jinteractive.main.Env.get("PATH");
		if (systemPath != null) {
			String[] pathDirs = systemPath.split(File.pathSeparator);
			for (String dir : pathDirs) {
				String potentialPath = Paths.get(dir, isWindows() ? "ffprobe.exe" : "ffprobe").toString();
				if (isValidFFprobePath(potentialPath)) {
					ffprobePath = potentialPath;
					return;
				}
			}
		}
		// Try each path in the search list
		for (String path : FFPROBE_SEARCH_PATHS) {
			if (isValidFFprobePath(path)) {
				ffprobePath = path;
				return;
			}
		}
		// First try getting from system property
		ffprobePath = System.getProperty("ffprobe.path");
		if (isValidFFprobePath(ffprobePath)) {
			return;
		}

		// Then try environment variable
        ffprobePath = com.jinteractive.main.Env.get("FFPROBE_PATH");
		if (isValidFFprobePath(ffprobePath)) {
			return;
		}

		// If ffprobe not found, try to deduce from ffmpeg path
		if (ffmpegPath != null) {
			String potentialPath = ffmpegPath.replace("ffmpeg", "ffprobe");
			if (isValidFFprobePath(potentialPath)) {
				ffprobePath = potentialPath;
				return;
			}
		}

		throw new RuntimeException("FFprobe not found. Please install FFmpeg or set the correct path.");
	}

	private static boolean isValidFFmpegPath(String path) {
		if (path == null || path.isEmpty()) {
			return false;
		}

		try {
			ProcessBuilder pb = new ProcessBuilder(path, "-version");
			pb.redirectErrorStream(true);
			Process process = pb.start();
			boolean completed = process.waitFor(5, TimeUnit.SECONDS);

			if (!completed) {
				process.destroyForcibly();
				return false;
			}

			return process.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}

	private static boolean isValidFFprobePath(String path) {
		if (path == null || path.isEmpty()) {
			return false;
		}

		try {
			ProcessBuilder pb = new ProcessBuilder(path, "-version");
			pb.redirectErrorStream(true);
			Process process = pb.start();
			boolean completed = process.waitFor(5, TimeUnit.SECONDS);

			if (!completed) {
				process.destroyForcibly();
				return false;
			}

			return process.exitValue() == 0;
		} catch (Exception e) {
			return false;
		}
	}

	private static boolean isWindows() {
		return System.getProperty("os.name").toLowerCase().contains("win");
	}

	public static String getFFmpegPath() {
		if (ffmpegPath == null) {
			initializeFFmpegPath();
		}
		return ffmpegPath;
	}

	public static String getFFprobePath() {
		if (ffprobePath == null) {
			initializeFFprobePath();
		}
		return ffprobePath;
	}

	public static void setFFmpegPath(String path) {
		if (!isValidFFmpegPath(path)) {
			throw new IllegalArgumentException("Invalid FFmpeg path: " + path);
		}
		ffmpegPath = path;
	}

	public static void setFFprobePath(String path) {
		if (!isValidFFprobePath(path)) {
			throw new IllegalArgumentException("Invalid FFprobe path: " + path);
		}
		ffprobePath = path;
	}

	public static Video loadVideo(String filepath) throws IOException {
	    System.out.println("FFMPEG LOAD: " + filepath);
	    List<BufferedImage> frames = new ArrayList<>();
	    byte[] audioData = null;
	    float frameRate;
	    AudioFormat audioFormat = null;
	    int width = 0, height = 0;
	    double duration;

	    // Create temporary directories for frames and audio
	    File framesDir = createTempDirectory("frames");
	    File audioFile = File.createTempFile("audio", ".wav");

	    try {
	        // Extract video info
	        ProcessBuilder pbInfo = new ProcessBuilder(ffmpegPath, "-i", filepath);
	        pbInfo.redirectErrorStream(true);
	        Process processInfo = pbInfo.start();

	        // Add timeout for video info
	        if (!processInfo.waitFor(30, TimeUnit.SECONDS)) {
	            processInfo.destroyForcibly();
	            throw new IOException("FFmpeg video info process timed out");
	        }

	        String videoInfo = readProcessOutput(processInfo.getInputStream());
	        
	        // Parse video info
	        frameRate = parseFrameRate(videoInfo);
	        duration = parseDuration(videoInfo);
	        
	        // Check if video has audio streams
	        boolean hasAudio = videoInfo.contains("Audio:");
	        System.out.println("Video has audio streams: " + hasAudio);

	        // Extract frames
	        ProcessBuilder pbFrames = new ProcessBuilder(
	            ffmpegPath, 
	            "-i", filepath, 
	            "-vf", "fps=" + frameRate,
	            framesDir.getPath() + "/frame_%d.png"
	        );
	        pbFrames.redirectErrorStream(true);
	        Process processFrames = pbFrames.start();

	        // Monitor frame extraction progress
	        Thread frameOutputThread = new Thread(() -> {
	            try (BufferedReader reader = new BufferedReader(
	                    new InputStreamReader(processFrames.getInputStream()))) {
	                String line;
	                while ((line = reader.readLine()) != null) {
	                    // Optional logging
	                    // System.out.println("Frames progress: " + line);
	                }
	            } catch (IOException e) {
	                e.printStackTrace();
	            }
	        });
	        frameOutputThread.start();

	        // Wait for frame extraction with timeout
	        if (!processFrames.waitFor(5, TimeUnit.MINUTES)) {
	            processFrames.destroyForcibly();
	            throw new IOException("Frame extraction process timed out");
	        }

	        // Verify frames were created
	        File[] frameFiles = framesDir.listFiles((dir, name) -> name.startsWith("frame_"));
	        if (frameFiles == null || frameFiles.length == 0) {
	            throw new IOException("No frames were extracted from the video");
	        }

	        System.out.println("Extracted " + frameFiles.length + " frames");

	        // Extract audio if the video has audio streams
	        if (hasAudio) {
	            try {
	                ProcessBuilder pbAudio = new ProcessBuilder(
	                    ffmpegPath,
	                    "-i", filepath,
	                    "-vn",                // No video
	                    "-acodec", "pcm_s16le", // PCM 16-bit little-endian format
	                    "-ar", "44100",       // Sample rate
	                    "-ac", "2",           // Stereo
	                    "-y",                 // Overwrite output
	                    audioFile.getPath()
	                );
	                pbAudio.redirectErrorStream(true);
	                Process processAudio = pbAudio.start();
	                
	                // Monitor audio extraction progress
	                Thread audioOutputThread = new Thread(() -> {
	                    try (BufferedReader reader = new BufferedReader(
	                            new InputStreamReader(processAudio.getInputStream()))) {
	                        String line;
	                        while ((line = reader.readLine()) != null) {
	                            // Optional logging
	                            // System.out.println("Audio progress: " + line);
	                        }
	                    } catch (IOException e) {
	                        e.printStackTrace();
	                    }
	                });
	                audioOutputThread.start();
	                
	                // Wait for audio extraction with timeout
	                boolean completed = processAudio.waitFor(3, TimeUnit.MINUTES);
	                if (!completed) {
	                    processAudio.destroyForcibly();
	                    System.err.println("Warning: Audio extraction timed out, continuing without audio");
	                } else if (processAudio.exitValue() != 0) {
	                    System.err.println("Warning: Audio extraction failed with exit code " + 
	                                      processAudio.exitValue() + ", continuing without audio");
	                } else {
	                    System.out.println("Audio extracted successfully");
	                    
	                    // Verify the audio file exists and has content
	                    if (audioFile.exists() && audioFile.length() > 0) {
	                        try {
	                            AudioInputStream audioInputStream = AudioSystem.getAudioInputStream(audioFile);
	                            audioFormat = audioInputStream.getFormat();
	                            
	                            // Read audio data with buffer for large files
	                            ByteArrayOutputStream baos = new ByteArrayOutputStream();
	                            byte[] buffer = new byte[4096];
	                            int bytesRead;
	                            while ((bytesRead = audioInputStream.read(buffer)) != -1) {
	                                baos.write(buffer, 0, bytesRead);
	                            }
	                            audioData = baos.toByteArray();
	                            audioInputStream.close();
	                            
	                            System.out.println("Audio loaded: " + 
	                                              (audioData.length / 1024) + " KB, " + 
	                                              audioFormat.getFrameRate() + " Hz, " + 
	                                              audioFormat.getChannels() + " channels");
	                        } catch (UnsupportedAudioFileException e) {
	                            System.err.println("Warning: Unsupported audio format: " + e.getMessage());
	                        }
	                    } else {
	                        System.err.println("Warning: Audio file was not created properly");
	                    }
	                }
	            } catch (Exception e) {
	                System.err.println("Warning: Failed to extract audio: " + e.getMessage());
	                // Continue without audio rather than failing the entire process
	            }
	        }

	        // Load and sort frames
	        if (frameFiles != null && frameFiles.length > 0) {
	            Arrays.sort(frameFiles, Comparator.comparing(f -> {
	                try {
	                    return Integer.parseInt(f.getName().replaceAll("\\D+", ""));
	                } catch (NumberFormatException e) {
	                    return 0;
	                }
	            }));

	            for (File frameFile : frameFiles) {
	                try {
	                    BufferedImage frame = ImageIO.read(frameFile);
	                    if (frame == null) {
	                        System.err.println("Warning: Failed to read frame: " + frameFile.getName());
	                        continue;
	                    }
	                    if (width == 0) {
	                        width = frame.getWidth();
	                        height = frame.getHeight();
	                    }
	                    frames.add(frame);
	                } catch (Exception e) {
	                    System.err.println("Warning: Error reading frame " + frameFile.getName() + ": " + e.getMessage());
	                }
	            }
	        }

	        // Create and return the video object
	        Video video = new Video(frames, audioData, frameRate, audioFormat, width, height, duration);
	        System.out.println("Video loaded successfully: " + frames.size() + " frames, " + 
	                          (audioData != null ? (audioData.length / 1024) + " KB audio" : "no audio"));
	        return video;

	    } catch (InterruptedException e) {
	        Thread.currentThread().interrupt();
	        throw new IOException("FFmpeg process interrupted", e);
	    } finally {
	        // Cleanup temp files
	        FileTrees.cleanTemporary(framesDir);
	        audioFile.delete();
	    }
	}
	
	private static File createTempDirectory(String prefix) throws IOException {
		File temp = File.createTempFile(prefix, "");
		if (!temp.delete()) {
			throw new IOException("Could not delete temp file");
		}
		if (!temp.mkdir()) {
			throw new IOException("Could not create temp directory");
		}
		return temp;
	}


	private static String readProcessOutput(InputStream inputStream) throws IOException {
		StringBuilder output = new StringBuilder();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
			String line;
			while ((line = reader.readLine()) != null) {
				output.append(line).append("\n");
			}
		}
		return output.toString();
	}

	private static float parseFrameRate(String videoInfo) {
		// Default to 30fps if parsing fails
		float defaultFps = 30.0f;

		if (videoInfo == null || videoInfo.isEmpty()) {
			return defaultFps;
		}

		try {
			// Common patterns in FFmpeg output
			// Pattern 1: "23.98 fps" or "30 fps"
			if (videoInfo.contains(" fps")) {
				String[] lines = videoInfo.split("\n");
				for (String line : lines) {
					if (line.contains(" fps")) {
						// Find the fps value before " fps"
						int fpsIndex = line.indexOf(" fps");
						// Look backwards for the start of the number
						int startIndex = fpsIndex;
						while (startIndex > 0 && (Character.isDigit(line.charAt(startIndex - 1))
								|| line.charAt(startIndex - 1) == '.' || line.charAt(startIndex - 1) == ' ')) {
							startIndex--;
						}
						String fpsStr = line.substring(startIndex, fpsIndex).trim();
						if (!fpsStr.isEmpty()) {
							return Float.parseFloat(fpsStr);
						}
					}
				}
			}

			// Pattern 2: "fps=23.98" or "fps=30"
			if (videoInfo.contains("fps=")) {
				String[] lines = videoInfo.split("\n");
				for (String line : lines) {
					if (line.contains("fps=")) {
						String[] parts = line.split("fps=");
						if (parts.length > 1) {
							String fpsStr = parts[1].split("[^0-9.]")[0].trim();
							if (!fpsStr.isEmpty()) {
								return Float.parseFloat(fpsStr);
							}
						}
					}
				}
			}

			// Pattern 3: Look for "tbr" (this often contains the frame rate)
			if (videoInfo.contains(" tbr")) {
				String[] lines = videoInfo.split("\n");
				for (String line : lines) {
					if (line.contains(" tbr")) {
						int tbrIndex = line.indexOf(" tbr");
						int startIndex = tbrIndex;
						while (startIndex > 0 && (Character.isDigit(line.charAt(startIndex - 1))
								|| line.charAt(startIndex - 1) == '.' || line.charAt(startIndex - 1) == ' ')) {
							startIndex--;
						}
						String fpsStr = line.substring(startIndex, tbrIndex).trim();
						if (!fpsStr.isEmpty()) {
							return Float.parseFloat(fpsStr);
						}
					}
				}
			}
		} catch (Exception e) {
			System.err.println("Error parsing frame rate: " + e.getMessage());
			e.printStackTrace();
		}

		// If all parsing attempts fail, return default
		return defaultFps;
	}

	private static double parseDuration(String videoInfo) {
		// Default to 0 if parsing fails
		try {
			// Parse duration from ffmpeg output
			// This is a simplified version - you might want to make it more robust
			if (videoInfo.contains("Duration:")) {
				String[] parts = videoInfo.split("Duration: ")[1].split(",")[0].split(":");
				return Double.parseDouble(parts[0]) * 3600 + Double.parseDouble(parts[1]) * 60
						+ Double.parseDouble(parts[2]);
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
		return 0.0;
	}
}