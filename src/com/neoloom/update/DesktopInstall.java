package com.neoloom.update;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.Locale;
import java.util.function.LongConsumer;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.loom.NeuDistribution;
import com.neoloom.update.GitHubReleases.Asset;
import com.neoloom.update.GitHubReleases.Build;

/** A portable jpackage image. Neither a checkout nor a bare JAR is an install target. */
record DesktopInstall(Path root, String platform, String launcher, String jar) {
    static DesktopInstall current() {
        String executable = System.getProperty("jpackage.app-path", "");
        if (executable.isEmpty()) return null;
        try {
            Path source = Path.of(DesktopInstall.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            return identify(Path.of(executable).toRealPath(), source.toRealPath(), NeuDistribution.NAME,
                    System.getProperty("os.name"), System.getProperty("os.arch"));
        } catch (Exception e) {
            return null;
        }
    }

    static DesktopInstall identify(Path executable, Path source, String name, String os, String arch) {
        String cpu = switch (arch.toLowerCase(Locale.ROOT)) {
            case "aarch64", "arm64" -> "arm64";
            case "x86_64", "amd64" -> "x64";
            default -> "";
        };
        if (cpu.isEmpty()) return null;
        String platform, launcher, jar;
        if (os.startsWith("Mac")) {
            platform = "macos";
            launcher = "Contents/MacOS/" + name;
            jar = "Contents/app/neu.jar";
            name += ".app";
        } else if (os.startsWith("Windows") && cpu.equals("x64")) {
            platform = "windows";
            launcher = name + ".exe";
            jar = "app/neu.jar";
        } else if (os.equals("Linux") && cpu.equals("x64")) {
            platform = "linux";
            launcher = "bin/" + name;
            jar = "lib/app/neu.jar";
        } else return null;
        Path root = executable;
        for (String ignored : launcher.split("/")) {
            if (root == null) return null;
            root = root.getParent();
        }
        if (root == null || root.getParent() == null || !root.getFileName().toString().equals(name)
                || !root.resolve(launcher).equals(executable) || !root.resolve(jar).equals(source)) return null;
        return new DesktopInstall(root, platform + "-" + cpu, launcher, jar);
    }

    Path stage(Asset asset, LongConsumer progress) throws IOException, InterruptedException {
        Path stage = Files.createTempDirectory(root.getParent(), ".neu-update-");
        try {
            Path zip = stage.resolve("download.zip");
            GitHubReleases.download(asset, zip, progress);
            Path image = stage.resolve(root.getFileName());
            try (InputStream input = Files.newInputStream(zip)) {
                extract(input, image);
            }
            Files.delete(zip);
            validate(image, asset.build());
            checkInstallFolder(image);
            return stage;
        } catch (IOException | InterruptedException | RuntimeException failure) {
            discard(stage);
            throw failure;
        }
    }

    // A ZIP may have been merged into an existing project named Neu.
    // Never remove unrelated top-level files when swapping the whole image.
    void checkInstallFolder(Path image) throws IOException {
        try (var entries = Files.newDirectoryStream(root)) {
            for (Path entry : entries) {
                Path name = entry.getFileName();
                if (platform.startsWith("macos") && name.toString().equals(".DS_Store")) continue;
                Path replacement = image.resolve(name);
                if (Files.isSymbolicLink(entry) || !Files.exists(replacement)
                        || Files.isDirectory(entry) != Files.isDirectory(replacement))
                    throw new IOException("The app folder contains an extra item (" + name
                            + "). Move your files out of the app folder before updating.");
            }
        }
    }

    static void extract(InputStream input, Path image) throws IOException {
        String prefix = image.getFileName() + "/";
        int entries = 0;
        long remaining = 2L * 1024 * 1024 * 1024;
        byte[] buffer = new byte[65536];
        Files.createDirectory(image);
        try (ZipInputStream zip = new ZipInputStream(input)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                String name = entry.getName();
                if (++entries > 30000 || !name.startsWith(prefix) || name.contains("\\") || name.contains(":")
                        || name.contains("//") || name.contains("/./") || name.contains("/../")
                        || name.endsWith("/.") || name.endsWith("/.."))
                    throw new IOException("Unexpected path in the update archive.");
                Path output = image.resolve(name.substring(prefix.length())).normalize();
                if (!output.startsWith(image)) throw new IOException("Update path leaves the application folder.");
                if (entry.isDirectory()) {
                    if (zip.read() != -1) throw new IOException("Unexpected data in a directory entry.");
                    Files.createDirectories(output);
                    continue;
                }
                Files.createDirectories(output.getParent());
                try (OutputStream file = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW)) {
                    for (int n; (n = zip.read(buffer)) != -1;) {
                        remaining -= n;
                        if (remaining < 0) throw new IOException("Update archive is too large.");
                        file.write(buffer, 0, n);
                    }
                }
            }
        }
    }

    void validate(Path image, Build expected) throws IOException, InterruptedException {
        Path executable = image.resolve(launcher);
        if (!Files.isRegularFile(executable)) throw new IOException("Missing desktop launcher.");
        try (JarFile archive = new JarFile(image.resolve(jar).toFile())) {
            var entry = archive.getJarEntry("version.properties");
            if (entry == null) throw new IOException("Missing release metadata.");
            try (InputStream metadata = archive.getInputStream(entry)) {
                if (!expected.equals(Build.read(metadata))) throw new IOException("Unexpected release metadata.");
            }
        }
        if (!platform.startsWith("windows")) {
            boolean mac = platform.startsWith("macos");
            Path runtime = image.resolve(mac ? "Contents/runtime/Contents/Home" : "lib/runtime");
            Path helper = runtime.resolve("lib/jspawnhelper");
            if (!executable.toFile().setExecutable(true, false) || !helper.toFile().setExecutable(true, false))
                throw new IOException("Cannot set executable permissions on the new version.");
            if (mac && new ProcessBuilder("/usr/bin/codesign", "--verify", "--deep", "--strict", image.toString())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start().waitFor() != 0)
                throw new IOException("The downloaded Mac bundle failed verification.");
        }
    }

    static void discard(Path stage) {
        try (var files = Files.walk(stage)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // A locked file can leave an incomplete download, never an installed image.
        }
    }

    // Run outside the image so Windows can release all DLL and JAR handles.
    // All paths are passed as data, never interpolated into a shell command.
    void handOff(Path stage) throws IOException {
        ProcessBuilder process;
        if (platform.startsWith("windows")) {
            Path powershell = Path.of(System.getenv("SystemRoot"), "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
            process = new ProcessBuilder(powershell.toString(), "-NoProfile", "-NonInteractive", "-Command", WINDOWS);
        } else {
            process = new ProcessBuilder("/bin/sh", "-c", UNIX);
        }
        var env = process.environment();
        env.put("NEU_PID", Long.toString(ProcessHandle.current().pid()));
        env.put("NEU_TARGET", root.toString());
        env.put("NEU_STAGED", stage.resolve(root.getFileName()).toString());
        env.put("NEU_LAUNCHER", root.resolve(launcher).toString());
        env.put("NEU_STAGE", stage.toString());
        process.directory(root.getParent().toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
    }

    static final String UNIX = """
            set -eu
            n=0
            while kill -0 "$NEU_PID" 2>/dev/null; do
              n=$((n+1)); [ "$n" -lt 120 ] || exit 1
              /bin/sleep 1
            done
            previous="$NEU_STAGE/previous"
            /bin/mv "$NEU_TARGET" "$previous" || exit 1
            if /bin/mv "$NEU_STAGED" "$NEU_TARGET"; then
              "$NEU_LAUNCHER" </dev/null >/dev/null 2>&1 &
              child=$!
              /bin/sleep 5
              if kill -0 "$child" 2>/dev/null; then
                /bin/rm -rf "$previous"
                /bin/rmdir "$NEU_STAGE"
                exit 0
              fi
              /bin/mv "$NEU_TARGET" "$NEU_STAGED"
            fi
            /bin/mv "$previous" "$NEU_TARGET"
            exec "$NEU_LAUNCHER"
            """;

    static final String WINDOWS = """
            $ErrorActionPreference = 'Stop'
            $old = Get-Process -Id $env:NEU_PID -ErrorAction SilentlyContinue
            if ($old -and !$old.WaitForExit(120000)) { exit 1 }
            $previous = Join-Path $env:NEU_STAGE 'previous'
            [IO.Directory]::Move($env:NEU_TARGET, $previous)
            try {
              [IO.Directory]::Move($env:NEU_STAGED, $env:NEU_TARGET)
              $app = Start-Process -FilePath $env:NEU_LAUNCHER -PassThru
              if ($app.WaitForExit(5000)) { throw 'Launcher exited early' }
            } catch {
              if (Test-Path -LiteralPath $env:NEU_TARGET) {
                [IO.Directory]::Move($env:NEU_TARGET, $env:NEU_STAGED)
              }
              [IO.Directory]::Move($previous, $env:NEU_TARGET)
              Start-Process -FilePath $env:NEU_LAUNCHER
              exit 1
            }
            Remove-Item -LiteralPath $previous -Recurse -Force
            [IO.Directory]::Delete($env:NEU_STAGE)
            """;
}
