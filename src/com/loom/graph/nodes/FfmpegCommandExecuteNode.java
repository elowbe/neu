package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.jinteractive.main.Env;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class FfmpegCommandExecuteNode extends BaseMacroNode {
    {
        nodeDescription = "Executes supplied FFmpeg argument text with an optional executable path, working directory, and timeout. Publishes stdout/stderr, exit code, execution time, and the resolved executable path.";
    }


    private static final int DEFAULT_TIMEOUT_SECONDS = 600; // 10 minutes default timeout

    public FfmpegCommandExecuteNode(Graph graph) {
        super(graph);

        // Inputs
        addAttribute(new Attribute(this, String.class, "args", IOState.INPUT, true)); // e.g. -i input.mp4 ... output.mp4
        addAttribute(new Attribute(this, String.class, "workingDirectory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "ffmpegPath", IOState.INPUT, false)); // optional path to ffmpeg
        addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, false));

        // Outputs
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "errorOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "exitCode", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "executionTimeMs", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "resolvedFfmpegPath", IOState.OUTPUT, false));

        // Defaults
        getAttribute("timeoutSeconds").setValue(DEFAULT_TIMEOUT_SECONDS);
    }

    @Override
    public void execute() {
        long startTime = System.currentTimeMillis();

        String args = getAttributeValueAs("args", String.class);
        if (args == null || args.trim().isEmpty()) {
            setResult(false, "FFmpeg arguments are required (example: -i input.mp4 -vf scale=1280:720 output.mp4)");
            return;
        }

        try {
            String ffmpegExecutable = findFfmpegExecutable(getAttributeValueAs("ffmpegPath", String.class));
            getAttribute("resolvedFfmpegPath").setValue(ffmpegExecutable);

            List<String> command = buildCommand(ffmpegExecutable, args);

            ProcessBuilder pb = new ProcessBuilder(command);
            setupEnvironmentVariables(pb);
            setupWorkingDirectory(pb);

            Process process = pb.start();

            Integer timeoutSeconds = getAttributeValueAs("timeoutSeconds", Integer.class);
            long timeoutMillis = (timeoutSeconds != null && timeoutSeconds > 0) ? timeoutSeconds * 1000L : 0L;
            long started = System.currentTimeMillis();

            // capture stdout
            Thread outputThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder outBuf = new StringBuilder();
                    while ((line = reader.readLine()) != null) {
                        outBuf.append(line).append("\n");
                        getAttribute("output").setValue(outBuf.toString());
                    }
                } catch (IOException ignored) {}
            });

            // capture stderr (FFmpeg often writes progress here)
            Thread errorThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder errBuf = new StringBuilder();
                    while ((line = reader.readLine()) != null) {
                        errBuf.append(line).append("\n");
                        getAttribute("errorOutput").setValue(errBuf.toString());
                    }
                } catch (IOException ignored) {}
            });

            outputThread.start();
            errorThread.start();

            boolean finished = false;
            boolean graphStopped = false;

            while (!finished && !graphStopped) {
                try {
                    if (timeoutMillis > 0) {
                        finished = process.waitFor(Math.min(1000, timeoutMillis - (System.currentTimeMillis() - started)),
                                java.util.concurrent.TimeUnit.MILLISECONDS);
                        if (System.currentTimeMillis() - started >= timeoutMillis) {
                            killProcessTree(process);
                            try { outputThread.join(500); errorThread.join(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                            setResult(false, "FFmpeg timed out after " + timeoutSeconds + " seconds");
                            return;
                        }
                    } else {
                        finished = process.waitFor(1000, java.util.concurrent.TimeUnit.MILLISECONDS);
                    }

                    if (!getGraph().isRunning) {
                        graphStopped = true;
                        killProcessTree(process);
                        try { outputThread.join(500); errorThread.join(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                        setResult(false, "FFmpeg execution stopped because graph was stopped");
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    killProcessTree(process);
                    try { outputThread.join(500); errorThread.join(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    setResult(false, "FFmpeg execution was interrupted: " + e.getMessage());
                    return;
                }
            }

            int exitCode = process.exitValue();
            long execTime = System.currentTimeMillis() - started;

            outputThread.join(1000);
            errorThread.join(1000);

            getAttribute("exitCode").setValue(exitCode);
            getAttribute("executionTimeMs").setValue(execTime);

            boolean success = (exitCode == 0);
            String message = String.format("FFmpeg executed in %d ms. Exit code: %d", execTime, exitCode);

            if (!success) {
                String err = getAttributeValueAs("errorOutput", String.class);
                if (err != null && !err.trim().isEmpty()) {
                    message += "\nError output: " + err;
                }
            }

            setResult(success, message);

        } catch (Exception e) {
            long execTime = System.currentTimeMillis() - startTime;
            getAttribute("executionTimeMs").setValue(execTime);
            setResult(false, "Error executing ffmpeg: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private String findFfmpegExecutable(String providedPath) {
        if (providedPath != null && !providedPath.trim().isEmpty()) {
            File ff = new File(providedPath);
            if (ff.exists() && ff.canExecute()) return providedPath;
        }

        // Check env var hint
        String envPath = System.getenv("FFMPEG_PATH");
        if (envPath != null && !envPath.trim().isEmpty()) {
            File ff = new File(envPath);
            if (ff.exists() && ff.canExecute()) return envPath;
        }

        // Fallback to common names available on PATH
        String[] candidates = new String[] { "ffmpeg", "ffmpeg.exe" };
        for (String c : candidates) {
            File ff = new File(c);
            if (ff.exists() && ff.canExecute()) return c;
        }
        return "ffmpeg"; // rely on PATH
    }

    private List<String> buildCommand(String ffmpegExecutable, String args) {
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegExecutable);

        // Strip a leading "ffmpeg" if present to avoid duplication
        String trimmed = args.trim();
        if (trimmed.toLowerCase().startsWith("ffmpeg ")) {
            trimmed = trimmed.substring(7).trim();
        }

        // Simple split by whitespace (expect caller to quote paths appropriately if needed)
        String[] parts = trimmed.split("\\s+");
        for (String p : parts) {
            if (!p.isEmpty()) cmd.add(p);
        }
        return cmd;
    }

    private void setupWorkingDirectory(ProcessBuilder pb) {
        String workingDirectory = getAttributeValueAs("workingDirectory", String.class);
        if (workingDirectory != null && !workingDirectory.trim().isEmpty()) {
            File workDir = new File(workingDirectory.trim());
            if (workDir.exists() && workDir.isDirectory()) {
                pb.directory(workDir);
            }
        }
    }

    private void setupEnvironmentVariables(ProcessBuilder pb) {
        Map<String, String> env = pb.environment();
        env.putAll(Env.all());
    }

    private void killProcessTree(Process process) {
        try {
            ProcessHandle handle = process.toHandle();
            handle.descendants().forEach(ph -> { try { ph.destroy(); } catch (Exception ignored) {} });
            try { Thread.sleep(200); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            handle.descendants().forEach(ph -> { if (ph.isAlive()) { try { ph.destroyForcibly(); } catch (Exception ignored) {} } });
            if (handle.isAlive()) {
                handle.destroy();
                try { Thread.sleep(200); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            if (handle.isAlive()) {
                handle.destroyForcibly();
            }
            if (System.getProperty("os.name").toLowerCase().contains("win")) {
                try {
                    new ProcessBuilder("cmd.exe", "/c", "taskkill /PID " + process.pid() + " /T /F").start().waitFor();
                } catch (Exception ignored) {}
            }
        } catch (Exception e) {
            try { process.destroyForcibly(); } catch (Exception ignored) {}
        }
    }
}


