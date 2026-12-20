package com.loom.splat;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Local executable discovery and cancellable, shell-free process execution. */
public final class SplatTools {
    private SplatTools() {}

    public static Path executable(String override, String tool) throws IOException {
        if (override != null && !override.isBlank()) return requireExecutable(Path.of(override));
        String env = System.getenv(tool.equals("colmap") ? "COLMAP_PATH" : "BRUSH_PATH");
        if (env != null && !env.isBlank()) return requireExecutable(Path.of(env));
        List<String> names = tool.equals("colmap") ? List.of("colmap", "COLMAP.exe", "colmap.exe")
                : List.of("brush_app", "brush", "brush-cli", "brush_app.exe", "brush.exe", "brush-cli.exe");
        String home = System.getProperty("user.home");
        LinkedHashSet<Path> dirs = new LinkedHashSet<>();
        for (String dir : System.getenv().getOrDefault("PATH", "").split(File.pathSeparator))
            if (!dir.isBlank()) dirs.add(Path.of(dir));
        for (String dir : List.of("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin", home + "/.cargo/bin",
                home + "/.local/bin", "/Applications/COLMAP.app/Contents/MacOS", "/Applications/Brush.app/Contents/MacOS",
                home + "/Applications/COLMAP.app/Contents/MacOS", home + "/Applications/Brush.app/Contents/MacOS",
                "C:/Program Files/COLMAP/bin", "C:/Program Files/Brush")) dirs.add(Path.of(dir));
        // Downloads and source checkouts can contain untrusted executables.
        return discover(tool, names, dirs, List.of(Path.of(home, "Applications")));
    }

    static Path discover(String tool,List<String> names,Iterable<Path> knownDirectories,List<Path> searchRoots) throws IOException {
        // Resolve installed tools before listing optional application folders.
        for(Path dir:knownDirectories) {Path found=findExecutable(dir,names);if(found!=null)return found;}
        List<String> skipped=new ArrayList<>();
        for(Path root:searchRoots) {
            Path found=findExecutable(root,names);if(found!=null)return found;
            if(!Files.isDirectory(root))continue;
            // Inspect a single level of application bundles.
            try(var entries=Files.list(root)) {
                for(Path dir:entries.filter(Files::isDirectory)
                        .filter(p->p.getFileName().toString().toLowerCase(Locale.ROOT).contains(tool)).sorted().toList()) {
                    for(Path candidate:List.of(dir,dir.resolve("bin"),dir.resolve("target/release"),dir.resolve("Contents/MacOS"))) {
                        found=findExecutable(candidate,names);if(found!=null)return found;
                    }
                }
            } catch(IOException|UncheckedIOException|SecurityException e) {
                skipped.add(root+": "+e.getMessage());
            }
        }
        throw new IOException(tool+" was not found in PATH, Homebrew, Applications or Cargo. Install it or set the executable input."
                +(skipped.isEmpty()?"":" Optional folders could not be searched: "+String.join("; ",skipped)));
    }

    private static Path findExecutable(Path directory,List<String> names) {
        for(String name:names) {
            Path candidate=directory.resolve(name);
            try {if(Files.isRegularFile(candidate)&&Files.isExecutable(candidate))return candidate.toAbsolutePath().normalize();}
            catch(SecurityException inaccessible) { /* Optional candidate; continue searching. */ }
        }
        return null;
    }

    private static Path requireExecutable(Path path) throws IOException {
        if (!Files.isRegularFile(path) || !Files.isExecutable(path)) throw new IOException("Not an executable file: " + path);
        return path.toAbsolutePath().normalize();
    }

    public static Path directory(String value) throws IOException {
        if (value == null || value.isBlank()) throw new IOException("An images/model directory is required");
        Path path = Path.of(value).toAbsolutePath().normalize();
        if (!Files.isDirectory(path)) throw new IOException("Directory does not exist: " + path);
        return path;
    }

    public static Path newRun(String parent, String prefix) throws IOException {
        Path base = parent == null || parent.isBlank() ? Path.of(System.getProperty("java.io.tmpdir"), "loom-splats")
                : Path.of(parent).toAbsolutePath().normalize();
        Files.createDirectories(base);
        return Files.createTempDirectory(base, prefix).toAbsolutePath();
    }

    public static void checkCancelled(BooleanSupplier cancelled) throws InterruptedException {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean()) throw new InterruptedException("Operation cancelled");
    }

    public static String run(List<String> command, Path cwd, Path log, int timeoutSeconds,
            BooleanSupplier cancelled, Map<String,String> environment) throws IOException, InterruptedException {
        checkCancelled(cancelled);
        Files.writeString(log, "\n" + String.join(" ", command) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        long start = Files.size(log);
        ProcessBuilder builder = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        builder.environment().putAll(environment);
        Process process = builder.start();
        process.getOutputStream().close();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        try {
            while (!process.waitFor(150, TimeUnit.MILLISECONDS)) {
                checkCancelled(cancelled);
                if (System.nanoTime() > deadline) throw new IOException("Process timed out after " + timeoutSeconds + " seconds; log: " + log);
            }
            checkCancelled(cancelled);
            String tail = tail(log, start);
            if (process.exitValue() != 0) throw new IOException("Process exited " + process.exitValue() + "; log: " + log + "\n" + tail);
            return tail;
        } finally {
            if (process.isAlive()) {
                try { process.descendants().forEach(ProcessHandle::destroyForcibly); }
                catch (RuntimeException unavailable) { /* Restricted OS process enumeration; still terminate the child. */ }
                finally { process.destroyForcibly(); }
            }
        }
    }

    private static String tail(Path log, long start) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
            file.seek(Math.max(start, file.length() - 65536));
            byte[] bytes = new byte[(int)(file.length() - file.getFilePointer())];
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    public static String option(String help, String modern, String legacy) throws IOException {
        if (help.contains("--" + modern)) return "--" + modern;
        if (help.contains("--" + legacy)) return "--" + legacy;
        throw new IOException("Installed executable supports neither --" + modern + " nor --" + legacy);
    }

    public static long binaryCount(Path path) throws IOException {
        try (DataInputStream input = new DataInputStream(Files.newInputStream(path))) {
            long count = Long.reverseBytes(input.readLong());
            if (count < 0) throw new IOException("Invalid COLMAP element count: " + path);
            return count;
        }
    }
}
