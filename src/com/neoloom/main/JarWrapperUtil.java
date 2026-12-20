package com.neoloom.main;

import com.jinteractive.main.FileTrees;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;

public final class JarWrapperUtil {

    private JarWrapperUtil() {}

    /**
     * Wraps a .jar into a native executable using jpackage (without icon).
     */
    public static Path wrapJarWithJpackage(File jarFile, File outDir, String appName, String mainClass)
            throws IOException, InterruptedException {
        return wrapJarWithJpackage(jarFile, outDir, appName, mainClass, null, false);
    }

    /**
     * Wraps a .jar into a native executable using jpackage.
     * @param icon Optional BufferedImage to use as the application icon (will be converted to platform-specific format)
     */
    public static Path wrapJarWithJpackage(File jarFile, File outDir, String appName, String mainClass, BufferedImage icon)
            throws IOException, InterruptedException {
        return wrapJarWithJpackage(jarFile, outDir, appName, mainClass, icon, false);
    }

    /**
     * Wraps a .jar into a native executable using jpackage.
     * @param icon Optional icon
     * @param winConsole On Windows, if true, produces a console launcher that shows stdout/stderr
     */
    public static Path wrapJarWithJpackage(File jarFile, File outDir, String appName, String mainClass, BufferedImage icon, boolean winConsole)
            throws IOException, InterruptedException {

        // Sanitize app name to avoid launcher/runtime issues on Windows and invalid filenames
        String safeAppName = sanitizeAppName(appName);

        if (!jarFile.exists()) {
            throw new IOException("Jar not found: " + jarFile.getAbsolutePath());
        }
        if (!outDir.exists()) {
            Files.createDirectories(outDir.toPath());
        }

        Path destination = outDir.toPath().resolve(safeAppName + (isMac() ? ".app" : ""));
        if (Files.exists(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Choose an unused application name or output directory: " + destination);
        }

        String javaHome = System.getProperty("java.home");
        File jpackageBin = new File(javaHome, "bin/jpackage" + (isWindows() ? ".exe" : ""));
        if (!jpackageBin.exists()) {
            throw new IOException("jpackage not found in the current JDK: " + jpackageBin);
        }

        Path workspace = Files.createTempDirectory(outDir.toPath(), ".neu-package-");
        try {
            return createImage(jarFile, outDir, safeAppName, mainClass, icon, winConsole, jpackageBin, workspace);
        } finally {
            FileTrees.cleanTemporary(workspace.toFile());
        }
    }

    private static Path createImage(File jarFile, File outDir, String safeAppName, String mainClass, BufferedImage icon,
            boolean winConsole, File jpackageBin, Path workspace) throws IOException, InterruptedException {
        Path stagingDir = Files.createDirectory(workspace.resolve("input"));
        Path stagedJar = stagingDir.resolve(jarFile.getName());
        Files.copy(jarFile.toPath(), stagedJar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        // Best-effort: extract any embedded dependency jars to staging so jpackage includes them on classpath
        // This helps when the runnable jar relies on nested libs or manifest class-path
        try {
            extractEmbeddedJars(stagedJar, stagingDir);
        } catch (IOException ignored) {
        }

        // Convert icon to platform-specific format if provided
        Path iconPath = null;
        if (icon != null) {
            try {
                iconPath = convertIconForPlatform(icon, workspace, safeAppName);
                if (iconPath != null) {
                    System.out.println("[jpackage] Generated icon saved to: " + iconPath.toAbsolutePath());
                }
            } catch (IOException e) {
                System.err.println("Warning: Failed to convert icon: " + e.getMessage());
                // Continue without icon
            }
        }

        // Build jpackage command
        List<String> command = new ArrayList<>();
        command.add(jpackageBin.getAbsolutePath());
        command.add("--verbose");
        command.add("--name");
        command.add(safeAppName);
        command.add("--input");
        command.add(stagingDir.toString());
        command.add("--main-jar");
        command.add(stagedJar.getFileName().toString());
        
        // Add icon if available
        if (iconPath != null && Files.exists(iconPath)) {
        	System.out.println("Icon: " + iconPath);
            command.add("--icon");
            command.add(iconPath.toAbsolutePath().toString());
        }else {
        	System.out.println("Did not set Icon: " + iconPath);
        }
        
        boolean includeMainClass = false;
        if (mainClass != null && !mainClass.isEmpty()) {
            // Validate the main class exists in the jar. If not, rely on the jar's MANIFEST Main-Class
            if (jarContainsClass(jarFile.toPath(), mainClass)) {
                includeMainClass = true;
            }
        }
        if (includeMainClass) {
            command.add("--main-class");
            command.add(mainClass);
        }
        
        Path jpackageTempDir = workspace.resolve("temp");
        command.add("--temp");
        command.add(jpackageTempDir.toString());
        
        // On Windows, enable console launcher if requested via parameter or env var fallback
        // Default behavior: no console window (GUI app)
        boolean winConsoleEffective = winConsole;
        if (!winConsoleEffective) {
            String winConsoleEnv = System.getenv("NEU_WIN_CONSOLE");
            winConsoleEffective = winConsoleEnv != null && winConsoleEnv.equalsIgnoreCase("true");
        }
        if (isWindows() && winConsoleEffective) {
            command.add("--win-console");
        }
        
        command.add("--type");
        command.add("app-image");  // Use app-image for all platforms to avoid installer requirements
        command.add("--dest");
        command.add(outDir.getAbsolutePath());
        
        // Ensure required modules are present for Swing/AWT, HTTPS/TLS and JDK internal APIs used
        // Include java.se plus jdk.httpserver (com.sun.net.httpserver), jdk.management (com.sun.management),
        // jdk.unsupported for common reflective/legacy uses, and jdk.crypto.ec for ECDSA/TLS support
        command.add("--add-modules");
        command.add("java.se,jdk.httpserver,jdk.management,jdk.unsupported,jdk.crypto.ec");

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        Process p = pb.start();

        // Capture output for error reporting
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
                System.out.println("[jpackage] " + line);
            }
        }
        
        int exit = p.waitFor();
        if (exit != 0) {
            String errorOutput = output.toString();
            
            // Check for common path length issue on Windows
            if (errorOutput.contains("path exceeding") || errorOutput.contains("32000 characters")) {
                throw new IOException(
                    "jpackage failed due to Windows path length limitations.\n\n" +
                    "Workarounds:\n" +
                    "1. Move your project to a shorter path (e.g., C:\\dev\\neu)\n" +
                    "2. The tool used builds/temporary but still encountered issues\n" +
                    "3. Ensure your project path is as short as possible\n\n" +
                    "Full error:\n" + errorOutput
                );
            }
            
            throw new IOException("jpackage failed with exit code " + exit + "\n\nOutput:\n" + errorOutput);
        }

        // app-image creates a folder with the app structure inside
        Path result;
        if (isWindows()) {
            // On Windows, app-image creates a folder named <appName> containing <appName>.exe
            Path appFolder = outDir.toPath().resolve(safeAppName);
            result = appFolder.resolve(safeAppName + ".exe");
        } else if (isMac()) {
            // On macOS, app-image creates <appName>.app bundle
            result = outDir.toPath().resolve(safeAppName + ".app");
        } else {
            // On Linux, app-image creates a folder named <appName> containing bin/<appName>
            Path appFolder = outDir.toPath().resolve(safeAppName);
            result = appFolder.resolve("bin").resolve(safeAppName);
        }

        if (!Files.exists(result)) {
            throw new IOException("jpackage completed but output not found at: " + result.toAbsolutePath() + "\n\nOutput:\n" + output.toString());
        }

		// Post-process: On Windows, don't rely solely on jpackage for icon embedding.
		// If we have a generated .ico, stamp it directly into the .exe.
		if (isWindows() && iconPath != null && Files.exists(iconPath) && result.toString().toLowerCase().endsWith(".exe")) {
			try {
				boolean stamped = trySetWindowsExeIcon(result, iconPath);
				if (stamped) {
					System.out.println("[icon] Successfully stamped Windows EXE icon: " + result.toAbsolutePath());
				} else {
					System.err.println("[icon] Unable to stamp EXE icon automatically. You may set it manually with rcedit or ResourceHacker.");
				}
			} catch (Exception stampErr) {
				System.err.println("[icon] Error stamping EXE icon: " + stampErr.getMessage());
			}
		}

        return result;
    }

	/**
	 * Attempts to set the icon of a Windows .exe after jpackage using external tools.
	 * Preference order: rcedit (x64) -> rcedit -> ResourceHacker. Returns true if successful.
	 */
	private static boolean trySetWindowsExeIcon(Path exePath, Path icoPath) throws IOException, InterruptedException {
		// 1) Try rcedit-x64.exe
		String rcedit = findExecutableOnPath("rcedit-x64.exe");
		if (rcedit == null) {
			rcedit = findExecutableOnPath("rcedit.exe");
		}
		if (rcedit != null) {
			List<String> cmd = new ArrayList<>();
			cmd.add(rcedit);
			cmd.add(exePath.toString());
			cmd.add("--set-icon");
			cmd.add(icoPath.toString());
			int code = runProcess(cmd, exePath.getParent());
			if (code == 0) return true;
			System.err.println("[icon] rcedit failed with code " + code + ". Trying ResourceHacker...");
		}

		// 2) Try ResourceHacker
		String reshack = findExecutableOnPath("ResourceHacker.exe");
		if (reshack == null) {
			reshack = findExecutableOnPath("ResourceHacker");
		}
		if (reshack != null) {
			// Add/overwrite icon group and icon entries from the .ico
			// ICONGROUP,MAINICON and ICON resources are updated from the .ico container
			List<String> cmd = new ArrayList<>();
			cmd.add(reshack);
			cmd.add("-open");
			cmd.add(exePath.toString());
			cmd.add("-save");
			cmd.add(exePath.toString());
			cmd.add("-action");
			cmd.add("addoverwrite");
			cmd.add("-res");
			cmd.add(icoPath.toString());
			cmd.add("-mask");
			cmd.add("ICONGROUP,MAINICON,");
			int code1 = runProcess(cmd, exePath.getParent());
			if (code1 == 0) return true;
			System.err.println("[icon] ResourceHacker addoverwrite (ICONGROUP) failed with code " + code1 + ".");
			// Some versions may require also updating ICON entries
			List<String> cmd2 = new ArrayList<>();
			cmd2.add(reshack);
			cmd2.add("-open");
			cmd2.add(exePath.toString());
			cmd2.add("-save");
			cmd2.add(exePath.toString());
			cmd2.add("-action");
			cmd2.add("addoverwrite");
			cmd2.add("-res");
			cmd2.add(icoPath.toString());
			cmd2.add("-mask");
			cmd2.add("ICON,,");
			int code2 = runProcess(cmd2, exePath.getParent());
			if (code2 == 0) return true;
			System.err.println("[icon] ResourceHacker addoverwrite (ICON) failed with code " + code2 + ".");
		}

		return false;
	}

	/**
	 * Finds an executable by scanning PATH entries.
	 */
	private static String findExecutableOnPath(String name) {
		String path = System.getenv("PATH");
		if (path == null || path.isEmpty()) return null;
		String[] parts = path.split(java.io.File.pathSeparator);
		for (String p : parts) {
			java.io.File f = new java.io.File(p, name);
			if (f.exists() && f.isFile()) return f.getAbsolutePath();
		}
		return null;
	}

	/**
	 * Runs a process and forwards stdout/stderr to System.out. Returns exit code.
	 */
	private static int runProcess(List<String> command, Path workDir) throws IOException, InterruptedException {
		ProcessBuilder pb = new ProcessBuilder(command);
		if (workDir != null) pb.directory(workDir.toFile());
		pb.redirectErrorStream(true);
		Process proc = pb.start();
		try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
			String line;
			while ((line = reader.readLine()) != null) {
				System.out.println("[icon] " + line);
			}
		}
		return proc.waitFor();
	}

    /**
     * Minimal check to see if a dotted class exists as a .class in the jar.
     */
    private static boolean jarContainsClass(Path jarPath, String dottedClassName) {
        String classEntry = dottedClassName.replace('.', '/') + ".class";
        try (java.io.InputStream fis = java.nio.file.Files.newInputStream(jarPath);
             ZipInputStream zis = new ZipInputStream(fis)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory() && classEntry.equals(entry.getName())) {
                    return true;
                }
            }
        } catch (IOException ignored) {
        }
        return false;
    }

    /**
     * Extract any nested .jar files inside a jar into the target directory.
     */
    private static void extractEmbeddedJars(Path sourceJar, Path targetDir) throws IOException {
        try (java.io.InputStream fis = java.nio.file.Files.newInputStream(sourceJar);
             ZipInputStream zis = new ZipInputStream(fis)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().toLowerCase().endsWith(".jar")) {
                    Path out = targetDir.resolve(java.nio.file.Paths.get(entry.getName()).getFileName().toString());
                    try (java.io.OutputStream os = java.nio.file.Files.newOutputStream(out)) {
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = zis.read(buf)) != -1) {
                            os.write(buf, 0, r);
                        }
                    }
                }
            }
        }
    }

    /**
     * Produce a filesystem and jpackage-friendly app name.
     */
    public static String sanitizeAppName(String input) {
        if (input == null || input.isEmpty()) return "app";
        // Replace any character not [A-Za-z0-9._-] with '-'
        String s = input.replaceAll("[^A-Za-z0-9._-]", "-");
        // Collapse consecutive '-'
        s = s.replaceAll("-+", "-");
        // Trim leading/trailing dashes and dots
        s = s.replaceAll("^[.-]+", "").replaceAll("[.-]+$", "");
        if (s.isEmpty()) s = "app";
        return s;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    private static boolean isMac() {
        return System.getProperty("os.name").toLowerCase().contains("mac");
    }

    /**
     * Converts a BufferedImage icon to the platform-specific format and saves it to a temp file.
     * - Windows: .ico (multi-resolution ICO file)
     * - macOS: .icns (via .png with specific sizes)
     * - Linux: .png (256x256)
     */
    private static Path convertIconForPlatform(BufferedImage icon, Path tempDir, String appName) throws IOException {
        if (icon == null) {
            return null;
        }

        if (isWindows()) {
            // Windows requires a real .ico file
            Path iconFile = tempDir.resolve(appName + "_icon.ico");
            writeIcoFile(icon, iconFile);
            return iconFile;
        } else if (isMac()) {
            // jpackage requires an ICNS container on macOS.
            Path iconFile = tempDir.resolve(appName + "_icon.icns");
            NativeBuildService.writeIcns(icon, iconFile);
            return iconFile;
        } else {
            // Linux uses .png
            Path iconFile = tempDir.resolve(appName + "_icon.png");
            BufferedImage scaledIcon = resizeImage(icon, 256, 256);
            ImageIO.write(scaledIcon, "png", iconFile.toFile());
            return iconFile;
        }
    }

    /**
     * Resizes a BufferedImage to the specified dimensions with high quality.
     */
    private static BufferedImage resizeImage(BufferedImage originalImage, int targetWidth, int targetHeight) {
        // If already the right size, return as-is
        if (originalImage.getWidth() == targetWidth && originalImage.getHeight() == targetHeight) {
            return originalImage;
        }

        // Create a new BufferedImage with the target dimensions
        BufferedImage resizedImage = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = resizedImage.createGraphics();
        
        // Use high-quality rendering hints
        g2d.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, 
                            java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g2d.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, 
                            java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g2d.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, 
                            java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        
        // Scale and draw the image
        Image scaledImage = originalImage.getScaledInstance(targetWidth, targetHeight, Image.SCALE_SMOOTH);
        g2d.drawImage(scaledImage, 0, 0, null);
        g2d.dispose();
        
        return resizedImage;
    }

    /**
     * Writes a BufferedImage as a Windows ICO file with multiple resolutions.
     * Creates an ICO file with 16x16, 32x32, 48x48, and 256x256 versions.
     * Uses BMP/DIB encoding for maximum compatibility with jpackage on Windows.
     */
    private static void writeIcoFile(BufferedImage icon, Path outputPath) throws IOException {
        int[] sizes = {16, 32, 48, 256};
        List<BufferedImage> images = new ArrayList<>();
        for (int size : sizes) {
            images.add(resizeImage(icon, size, size));
        }
        try (OutputStream os = Files.newOutputStream(outputPath)) {
            writeIcoToStream(images, os);
        }
    }
    
    /**
     * Writes ICO file format to an OutputStream.
     * ICO format: https://en.wikipedia.org/wiki/ICO_(file_format)
     * This variant encodes each image as a BMP/DIB (BITMAPINFOHEADER + XOR + AND mask).
     */
    private static void writeIcoToStream(List<BufferedImage> images, OutputStream os) throws IOException {
        // ICO header
        writeShort(os, 0);            // reserved
        writeShort(os, 1);            // type = 1 (ICO)
        writeShort(os, images.size()); // count

        // Prepare image data blobs (BMP for small sizes, PNG for 256x256)
        List<byte[]> imageBlobs = new ArrayList<>();
        List<Boolean> isPng = new ArrayList<>();
        for (BufferedImage img : images) {
            if (img.getWidth() >= 256 || img.getHeight() >= 256) {
                imageBlobs.add(encodeIcoImagePng(img));
                isPng.add(Boolean.TRUE);
            } else {
                imageBlobs.add(encodeIcoImageBmp(img));
                isPng.add(Boolean.FALSE);
            }
        }

        // Directory entries
        int offset = 6 + (16 * images.size());
        for (int i = 0; i < images.size(); i++) {
            BufferedImage img = images.get(i);
            byte[] data = imageBlobs.get(i);
            int w = img.getWidth();
            int h = img.getHeight();

            os.write(w >= 256 ? 0 : w);    // width (0 => 256)
            os.write(h >= 256 ? 0 : h);    // height (0 => 256)
            os.write(0);                   // color count (0 = no palette)
            os.write(0);                   // reserved
            // For PNG entries, Windows ignores planes/bpp; keep 32 for compatibility
            writeShort(os, 1);             // color planes
            writeShort(os, 32);            // bits per pixel
            writeInt(os, data.length);     // size of data
            writeInt(os, offset);          // offset of data
            offset += data.length;
        }

        // Image data blocks
        for (byte[] data : imageBlobs) {
            os.write(data);
        }
    }

    /**
     * Encodes a BufferedImage as a BMP/DIB suitable for ICO entries:
     * BITMAPINFOHEADER + XOR bitmap (BGRA, bottom-up) + 1bpp AND mask (bottom-up).
     */
    private static byte[] encodeIcoImageBmp(BufferedImage src) throws IOException {
        int width = src.getWidth();
        int height = src.getHeight();

        // Ensure ARGB format
        BufferedImage img;
        if (src.getType() == BufferedImage.TYPE_INT_ARGB) {
            img = src;
        } else {
            img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
        }

        int xorStride = width * 4; // 32bpp, already 4-byte aligned
        int andStrideBytes = ((width + 31) / 32) * 4; // 1bpp rows, padded to 32 bits
        int xorSize = xorStride * height;
        int andSize = andStrideBytes * height;

        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        // BITMAPINFOHEADER (40 bytes)
        writeInt(baos, 40);                 // biSize
        writeInt(baos, width);              // biWidth
        writeInt(baos, height * 2);         // biHeight (XOR+AND)
        writeShort(baos, 1);                // biPlanes
        writeShort(baos, 32);               // biBitCount
        writeInt(baos, 0);                  // biCompression (BI_RGB)
        writeInt(baos, xorSize + andSize);  // biSizeImage
        writeInt(baos, 0);                  // biXPelsPerMeter
        writeInt(baos, 0);                  // biYPelsPerMeter
        writeInt(baos, 0);                  // biClrUsed
        writeInt(baos, 0);                  // biClrImportant

        // XOR bitmap (bottom-up, BGRA)
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) {
                int argb = img.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = (argb) & 0xFF;
                baos.write(b);
                baos.write(g);
                baos.write(r);
                baos.write(a);
            }
        }

        // AND mask (1bpp, bottom-up). 1 = transparent, 0 = opaque.
        for (int y = height - 1; y >= 0; y--) {
            int bitPos = 7;
            int currentByte = 0;
            int writtenInRow = 0;
            for (int x = 0; x < width; x++) {
                int a = (img.getRGB(x, y) >>> 24) & 0xFF;
                boolean transparent = a < 128;
                if (transparent) {
                    currentByte |= (1 << bitPos);
                }
                bitPos--;
                if (bitPos < 0) {
                    baos.write(currentByte);
                    writtenInRow++;
                    bitPos = 7;
                    currentByte = 0;
                }
            }
            if (bitPos != 7) {
                baos.write(currentByte);
                writtenInRow++;
            }
            // pad row to 32-bit boundary
            while (writtenInRow < andStrideBytes) {
                baos.write(0);
                writtenInRow++;
            }
        }

        return baos.toByteArray();
    }
    
    /**
     * Encodes a BufferedImage as a PNG byte array for embedding in ICO (used for 256x256).
     */
    private static byte[] encodeIcoImagePng(BufferedImage src) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        // Ensure ARGB format for alpha preservation
        BufferedImage img;
        if (src.getType() == BufferedImage.TYPE_INT_ARGB) {
            img = src;
        } else {
            img = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
        }
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }
    
    /**
     * Writes a 16-bit little-endian integer.
     */
    private static void writeShort(OutputStream os, int value) throws IOException {
        os.write(value & 0xFF);
        os.write((value >> 8) & 0xFF);
    }
    
    /**
     * Writes a 32-bit little-endian integer.
     */
    private static void writeInt(OutputStream os, int value) throws IOException {
        os.write(value & 0xFF);
        os.write((value >> 8) & 0xFF);
        os.write((value >> 16) & 0xFF);
        os.write((value >> 24) & 0xFF);
    }
}
