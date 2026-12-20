package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Node that changes the icon of an existing native application image produced by jpackage.
 *
 * Supported targets:
 * - Windows: <AppFolder>/<AppName>.exe (updates embedded icon via rcedit/ResourceHacker). Also places updated ICO.
 * - macOS:   <AppName>.app (writes iconset/.icns and updates Info.plist CFBundleIconFile if needed)
 * - Linux:   <AppFolder>/bin/<AppName> (writes PNG and updates the .desktop file Icon entry)
 *
 * Icon input accepts one of:
 * - BufferedImage
 * - java.awt.Image (will be converted)
 * - String path to an image file (png/jpg/ico/icns)
 */
@Deprecated

public class ChangeAppIconNode extends Node {
    {
        nodeDescription = "Legacy action that changes an existing packaged application's icon on Windows, macOS, or Linux. Loads the supplied icon, updates platform-specific resources, and returns the modified application path and status.";
    }


    public ChangeAppIconNode(Graph graph) {
        super(graph);

        addAttribute(new Attribute(this, String.class, "appPath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "appName", IOState.INPUT, false));
        addAttribute(new Attribute(this, Object.class, "icon", IOState.INPUT, true));
		// Optional: explicit path to ResourceHacker.exe when not on PATH
		addAttribute(new Attribute(this, String.class, "resourceHackerPath", IOState.INPUT, false));

        addAttribute(new Attribute(this, String.class, "resultPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));

        async = true;
    }

    @Override
    public void execute() {
        try {
            String appPathStr = str(getAttribute("appPath").getValue());
            if (appPathStr.isEmpty()) {
                fail("App path is required");
                return;
            }
            File target = new File(appPathStr.replace("\"", "").replace("'", "").trim());
            if (!target.exists()) {
                fail("Target not found: " + target.getAbsolutePath());
                return;
            }

            String appName = str(getAttribute("appName").getValue());
            if (appName.isEmpty()) {
                appName = inferAppName(target);
            }

            BufferedImage icon = loadIconBuffered(getAttribute("icon").getValue());
            if (icon == null) {
                fail("Icon could not be loaded");
                return;
            }

            String os = System.getProperty("os.name").toLowerCase();
            if (os.contains("win")) {
                handleWindows(target.toPath(), appName, icon);
            } else if (os.contains("mac")) {
                handleMac(target.toPath(), appName, icon);
            } else {
                handleLinux(target.toPath(), appName, icon);
            }

        } catch (Exception e) {
            getAttribute("status").setValue("❌ " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            getAttribute("resultPath").setValue("");
            e.printStackTrace();
        }
    }

    private void handleWindows(Path target, String appName, BufferedImage icon) throws Exception {
        // target is typically <out>/<AppName>.exe or <out>/<AppName>/<AppName>.exe
        Path exe = resolveWindowsExe(target, appName);
        if (exe == null || !Files.exists(exe)) {
            throw new IOException("Windows executable not found. Expected '" + appName + ".exe' in app folder.");
        }
        getAttribute("status").setValue("Updating Windows EXE icon...");

        // Write temporary ICO next to exe for tooling
        Path icoPath = exe.getParent().resolve(appName + "_icon.ico");
        writeIco(icon, icoPath);

        // Try rcedit/ResourceHacker
		String rhPath = str(getAttribute("resourceHackerPath").getValue());
		int result = runStampedIconTools(exe, icoPath, rhPath);
        if (result != 0) {
            throw new IOException("Failed to stamp icon into EXE (exit code " + result + ")");
        }

        getAttribute("resultPath").setValue(exe.toAbsolutePath().toString());
        getAttribute("status").setValue("✓ Windows icon updated: " + exe.getFileName());
    }

    private void handleMac(Path target, String appName, BufferedImage icon) throws Exception {
        // target is the .app bundle or a path inside it
        Path appBundle = target.toString().toLowerCase().endsWith(".app") ? target : target.resolveSibling(appName + ".app");
        if (!Files.exists(appBundle)) {
            throw new IOException(".app bundle not found: " + appBundle);
        }
        Path contents = appBundle.resolve("Contents");
        Path resources = contents.resolve("Resources");
        Files.createDirectories(resources);

        getAttribute("status").setValue("Updating macOS app icon (.icns)...");

        // Create temporary iconset and .icns
        Path iconset = Files.createTempDirectory("iconset_");
        writePng(icon, iconset.resolve("icon_16x16.png"), 16);
        writePng(icon, iconset.resolve("icon_32x32.png"), 32);
        writePng(icon, iconset.resolve("icon_64x64.png"), 64);
        writePng(icon, iconset.resolve("icon_128x128.png"), 128);
        writePng(icon, iconset.resolve("icon_256x256.png"), 256);
        writePng(icon, iconset.resolve("icon_512x512.png"), 512);

        // Prefer iconutil if available to build .icns, otherwise place 512 png which jpackage-based launchers can use
        Path icns = resources.resolve(appName + ".icns");
        boolean icnsDone = tryIconUtil(iconset, icns);
        if (!icnsDone) {
            // Fallback: write 512 png as app icon resource
            Path png512 = resources.resolve(appName + "_icon.png");
            writePng(icon, png512, 512);
        }
        // Update Info.plist CFBundleIconFile if present
        Path plist = contents.resolve("Info.plist");
        if (Files.exists(plist)) {
            String xml = Files.readString(plist, StandardCharsets.UTF_8);
            String desired = icnsDone ? appName + ".icns" : appName + "_icon.png";
            String updated = setPlistIcon(xml, desired);
            if (!xml.equals(updated)) {
                Files.writeString(plist, updated, StandardCharsets.UTF_8);
            }
        }
        // Cleanup temp
        safeDelete(iconset);

        getAttribute("resultPath").setValue(appBundle.toAbsolutePath().toString());
        getAttribute("status").setValue("✓ macOS icon updated: " + appBundle.getFileName());
    }

    private void handleLinux(Path target, String appName, BufferedImage icon) throws Exception {
        // Expect app folder with Resources and a .desktop file nearby
        Path appFolder = Files.isDirectory(target) ? target : target.getParent();
        if (appFolder == null || !Files.exists(appFolder)) {
            throw new IOException("Linux app folder not found");
        }

        getAttribute("status").setValue("Updating Linux app-image icon (.png)...");

        Path resources = appFolder.resolve("lib"); // jpackage places resources e.g., lib/app/*; but for icons use app root
        if (!Files.exists(resources)) resources = appFolder;

        Path png = appFolder.resolve(appName + "_icon.png");
        writePng(icon, png, 256);

        // Update .desktop file Icon entry if present
        Path desktop = findDesktopFile(appFolder, appName);
        if (desktop != null && Files.exists(desktop)) {
            List<String> lines = Files.readAllLines(desktop, StandardCharsets.UTF_8);
            boolean found = false;
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line.trim().toLowerCase().startsWith("icon=")) {
                    lines.set(i, "Icon=" + png.toAbsolutePath());
                    found = true;
                    break;
                }
            }
            if (!found) {
                lines.add("Icon=" + png.toAbsolutePath());
            }
            Files.write(desktop, lines, StandardCharsets.UTF_8);
        }

        getAttribute("resultPath").setValue(png.toAbsolutePath().toString());
        getAttribute("status").setValue("✓ Linux icon updated: " + png.getFileName());
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    private static String inferAppName(File target) {
        String name = target.getName();
        if (name.toLowerCase().endsWith(".exe")) {
            return name.substring(0, name.length() - 4);
        }
        if (name.toLowerCase().endsWith(".app")) {
            return name.substring(0, name.length() - 4);
        }
        return name;
    }

    private static BufferedImage loadIconBuffered(Object iconVal) throws IOException {
        if (iconVal == null) return null;
        if (iconVal instanceof BufferedImage) return (BufferedImage) iconVal;
        if (iconVal instanceof Image) return convertToBufferedImage((Image) iconVal);
        if (iconVal instanceof String) {
            String p = ((String) iconVal).replace("\"", "").replace("'", "").trim();
            if (p.isEmpty()) return null;
            File f = new File(p);
            if (!f.exists()) return null;
            return ImageIO.read(f);
        }
        return null;
    }

    private static BufferedImage convertToBufferedImage(Image image) {
        if (image instanceof BufferedImage) return (BufferedImage) image;
        int w = image.getWidth(null);
        int h = image.getHeight(null);
        if (w <= 0) w = 256;
        if (h <= 0) h = 256;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = out.createGraphics();
        g2d.drawImage(image, 0, 0, null);
        g2d.dispose();
        return out;
    }

    private static void writeIco(BufferedImage img, Path icoPath) throws IOException {
        // Minimal ICO writer: reuse Windows-friendly sizes and PNG for 256
        int[] sizes = new int[]{16,32,48,256};
        List<BufferedImage> imgs = new ArrayList<>();
        for (int s : sizes) imgs.add(resize(img, s, s));
        Files.createDirectories(icoPath.getParent());
        try (java.io.OutputStream os = Files.newOutputStream(icoPath)) {
            writeIcoToStream(imgs, os);
        }
    }

    private static void writeIcoToStream(List<BufferedImage> images, java.io.OutputStream os) throws IOException {
        writeShort(os, 0);
        writeShort(os, 1);
        writeShort(os, images.size());
        List<byte[]> blobs = new ArrayList<>();
        List<Boolean> png = new ArrayList<>();
        for (BufferedImage bi : images) {
            if (bi.getWidth() >= 256 || bi.getHeight() >= 256) {
                blobs.add(encodePng(bi));
                png.add(Boolean.TRUE);
            } else {
                blobs.add(encodeBmp(bi));
                png.add(Boolean.FALSE);
            }
        }
        int offset = 6 + (16 * images.size());
        for (int i = 0; i < images.size(); i++) {
            BufferedImage img = images.get(i);
            byte[] data = blobs.get(i);
            int w = img.getWidth();
            int h = img.getHeight();
            os.write(w >= 256 ? 0 : w);
            os.write(h >= 256 ? 0 : h);
            os.write(0);
            os.write(0);
            writeShort(os, 1);
            writeShort(os, 32);
            writeInt(os, data.length);
            writeInt(os, offset);
            offset += data.length;
        }
        for (byte[] b : blobs) os.write(b);
    }

    private static byte[] encodeBmp(BufferedImage src) throws IOException {
        int w = src.getWidth();
        int h = src.getHeight();
        BufferedImage img;
        if (src.getType() == BufferedImage.TYPE_INT_ARGB) {
            img = src;
        } else {
            img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.dispose();
        }
        int xorStride = w * 4;
        int andStride = ((w + 31) / 32) * 4;
        int xorSize = xorStride * h;
        int andSize = andStride * h;
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        writeInt(baos, 40);
        writeInt(baos, w);
        writeInt(baos, h * 2);
        writeShort(baos, 1);
        writeShort(baos, 32);
        writeInt(baos, 0);
        writeInt(baos, xorSize + andSize);
        writeInt(baos, 0);
        writeInt(baos, 0);
        writeInt(baos, 0);
        writeInt(baos, 0);
        for (int y = h - 1; y >= 0; y--) {
            for (int x = 0; x < w; x++) {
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
        for (int y = h - 1; y >= 0; y--) {
            int bitPos = 7, cur = 0, written = 0;
            for (int x = 0; x < w; x++) {
                int a = (img.getRGB(x, y) >>> 24) & 0xFF;
                boolean transparent = a < 128;
                if (transparent) cur |= (1 << bitPos);
                bitPos--;
                if (bitPos < 0) { baos.write(cur); written++; bitPos = 7; cur = 0; }
            }
            if (bitPos != 7) { baos.write(cur); written++; }
            while (written < andStride) { baos.write(0); written++; }
        }
        return baos.toByteArray();
    }

    private static byte[] encodePng(BufferedImage src) throws IOException {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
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

    private static BufferedImage resize(BufferedImage src, int w, int h) {
        if (src.getWidth() == w && src.getHeight() == h) return src;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
        Image scaled = src.getScaledInstance(w, h, Image.SCALE_SMOOTH);
        g.drawImage(scaled, 0, 0, null);
        g.dispose();
        return out;
    }

    private static void writePng(BufferedImage img, Path file, int size) throws IOException {
        Files.createDirectories(file.getParent());
        BufferedImage scaled = resize(img, size, size);
        ImageIO.write(scaled, "png", file.toFile());
    }

    private static Path resolveWindowsExe(Path target, String appName) {
        if (Files.isRegularFile(target) && target.getFileName().toString().toLowerCase().endsWith(".exe")) {
            return target;
        }
        Path candidate1 = target.resolve(appName + ".exe");
        if (Files.exists(candidate1)) return candidate1;
        Path candidate2 = target.resolve(appName).resolve(appName + ".exe");
        if (Files.exists(candidate2)) return candidate2;
        return null;
    }

	private static int runStampedIconTools(Path exe, Path ico, String resourceHackerPathInput) throws IOException, InterruptedException {
		// Resolve rcedit
		String rcedit = null;
		Path exeDir = exe.getParent();
		if (exeDir != null) {
			Path localRcedit = exeDir.resolve("rcedit-x64.exe");
			if (!Files.exists(localRcedit)) localRcedit = exeDir.resolve("rcedit.exe");
			if (Files.exists(localRcedit)) rcedit = localRcedit.toString();
		}
		if (rcedit == null) {
			String envRcedit = System.getenv("NEU_RCEDIT");
			if (envRcedit != null && !envRcedit.trim().isEmpty() && Files.exists(Path.of(envRcedit))) {
				rcedit = envRcedit.trim();
			}
		}
		if (rcedit == null) {
			rcedit = findOnPath("rcedit-x64.exe");
			if (rcedit == null) rcedit = findOnPath("rcedit.exe");
		}
		if (rcedit != null) {
			List<String> cmd = new ArrayList<>();
			cmd.add(rcedit);
			cmd.add(exe.toString());
			cmd.add("--set-icon");
			cmd.add(ico.toString());
			int code = runProc(cmd, exe.getParent());
			if (code == 0) return 0;
			System.err.println("[icon] rcedit failed with code " + code + ", falling back to ResourceHacker...");
		}

		// Resolve ResourceHacker
		String reshack = null;
		if (resourceHackerPathInput != null && !resourceHackerPathInput.trim().isEmpty()) {
			Path p = Path.of(resourceHackerPathInput.trim());
			if (Files.exists(p)) reshack = p.toString();
		}
		if (reshack == null && exeDir != null) {
			Path localReshack = exeDir.resolve("ResourceHacker.exe");
			if (Files.exists(localReshack)) reshack = localReshack.toString();
		}
		if (reshack == null) {
			String envReshack = System.getenv("NEU_RESOURCE_HACKER");
			if (envReshack != null && !envReshack.trim().isEmpty() && Files.exists(Path.of(envReshack))) {
				reshack = envReshack.trim();
			}
		}
		if (reshack == null) {
			reshack = findOnPath("ResourceHacker.exe");
			if (reshack == null) reshack = findOnPath("ResourceHacker");
		}
		if (reshack != null) {
			List<String> cmd = new ArrayList<>();
			cmd.add(reshack);
			cmd.add("-open");
			cmd.add(exe.toString());
			cmd.add("-save");
			cmd.add(exe.toString());
			cmd.add("-action");
			cmd.add("addoverwrite");
			cmd.add("-res");
			cmd.add(ico.toString());
			cmd.add("-mask");
			cmd.add("ICONGROUP,MAINICON,");
			int code = runProc(cmd, exe.getParent());
			if (code == 0) return 0;
			System.err.println("[icon] ResourceHacker addoverwrite (ICONGROUP) failed with code " + code + ". Trying ICON...");

			// Second pass: update ICON entries as well
			List<String> cmd2 = new ArrayList<>();
			cmd2.add(reshack);
			cmd2.add("-open");
			cmd2.add(exe.toString());
			cmd2.add("-save");
			cmd2.add(exe.toString());
			cmd2.add("-action");
			cmd2.add("addoverwrite");
			cmd2.add("-res");
			cmd2.add(ico.toString());
			cmd2.add("-mask");
			cmd2.add("ICON,,");
			int code2 = runProc(cmd2, exe.getParent());
			if (code2 == 0) return 0;
			System.err.println("[icon] ResourceHacker addoverwrite (ICON) failed with code " + code2);
		}

		return 1;
	}

    private static String findOnPath(String name) {
        String path = System.getenv("PATH");
        if (path == null || path.isEmpty()) return null;
        String[] parts = path.split(File.pathSeparator);
        for (String p : parts) {
            File f = new File(p, name);
            if (f.exists() && f.isFile()) return f.getAbsolutePath();
        }
        return null;
    }

    private static int runProc(List<String> cmd, Path workDir) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (workDir != null) pb.directory(workDir.toFile());
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                System.out.println("[icon] " + line);
            }
        }
        return proc.waitFor();
    }

    private static boolean tryIconUtil(Path iconsetDir, Path icnsOut) {
        try {
            // Build a temp folder ending with .iconset and copy files
            Path tmp = Files.createTempDirectory("app.iconset");
            Files.list(iconsetDir).forEach(p -> {
                try { Files.copy(p, tmp.resolve(p.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) {}
            });
            List<String> cmd = new ArrayList<>();
            cmd.add("iconutil");
            cmd.add("-c");
            cmd.add("icns");
            cmd.add("-o");
            cmd.add(icnsOut.toString());
            cmd.add(tmp.toString());
            int code = runProc(cmd, icnsOut.getParent());
            safeDelete(tmp);
            return code == 0 && Files.exists(icnsOut);
        } catch (Exception e) {
            return false;
        }
    }

    private static String setPlistIcon(String xml, String fileName) {
        if (xml == null || xml.isEmpty()) return xml;
        String key = "<key>CFBundleIconFile</key>";
        String valueLine = "<string>" + fileName + "</string>";
        if (xml.contains(key)) {
			// replace following <string>...</string>
			return xml.replaceAll("(?s)<key>CFBundleIconFile</key>\\s*<string>.*?</string>", key + "\n    " + valueLine);
        }
        // insert before </dict>
        int idx = xml.indexOf("</dict>");
        if (idx >= 0) {
            String insert = "    " + key + "\n    " + valueLine + "\n";
            return xml.substring(0, idx) + insert + xml.substring(idx);
        }
        return xml;
    }

	private static Path findDesktopFile(Path appFolder, String appName) {
		try {
			// 1) Exact match: <appName>.desktop at app root
			Path exact = appFolder.resolve(appName + ".desktop");
			if (Files.exists(exact)) return exact;

			// 2) Any .desktop containing appName in filename
			try (java.util.stream.Stream<Path> stream = Files.list(appFolder)) {
				Path match = stream
					.filter(p -> Files.isRegularFile(p))
					.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".desktop"))
					.filter(p -> p.getFileName().toString().toLowerCase().contains(appName.toLowerCase()))
					.findFirst().orElse(null);
				if (match != null) return match;
			}

			// 3) First .desktop in app root
			try (java.util.stream.Stream<Path> stream = Files.list(appFolder)) {
				Path any = stream
					.filter(p -> Files.isRegularFile(p))
					.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".desktop"))
					.findFirst().orElse(null);
				if (any != null) return any;
			}
		} catch (IOException ignored) {}
		return null;
	}

	private void fail(String message) {
		getAttribute("status").setValue("❌ " + message);
		getAttribute("resultPath").setValue("");
	}

    private static void writeShort(java.io.OutputStream os, int v) throws IOException {
        os.write(v & 0xFF);
        os.write((v >> 8) & 0xFF);
    }
    private static void writeInt(java.io.OutputStream os, int v) throws IOException {
        os.write(v & 0xFF);
        os.write((v >> 8) & 0xFF);
        os.write((v >> 16) & 0xFF);
        os.write((v >> 24) & 0xFF);
    }

    private static void safeDelete(Path dir) {
        try {
            if (dir == null || !Files.exists(dir)) return;
            java.util.Comparator<Path> rev = java.util.Comparator.reverseOrder();
            Files.walk(dir).sorted(rev).forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        } catch (IOException ignored) {}
    }
}


