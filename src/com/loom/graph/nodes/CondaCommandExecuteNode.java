package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;

import com.jinteractive.main.Env;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class CondaCommandExecuteNode extends BaseMacroNode {
    {
        nodeDescription = "Runs a command or Python script inside an existing Conda environment with optional working directory, arguments, and timeout. Can check activation only; returns stdout, stderr, exit code, execution time, and environment path.";
    }


    private static final int DEFAULT_TIMEOUT_SECONDS = 300; // 5 minutes default timeout

    public CondaCommandExecuteNode(Graph graph) {
        super(graph);

        // Input attributes
        addAttribute(new Attribute(this, String.class, "environmentName", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "command", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "workingDirectory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "condaPath", IOState.INPUT, false)); // Path to conda executable
        addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "activateOnly", IOState.INPUT, false)); // Just activate environment, don't run command
        addAttribute(new Attribute(this, String.class, "pythonScript", IOState.INPUT, false)); // Python script content to execute
        addAttribute(new Attribute(this, String.class, "scriptArgs", IOState.INPUT, false)); // Arguments for Python script

        // Output attributes
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "errorOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "exitCode", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "executionTimeMs", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "environmentPath", IOState.OUTPUT, false));

        // Set default values
        getAttribute("timeoutSeconds").setValue(DEFAULT_TIMEOUT_SECONDS);
        getAttribute("activateOnly").setValue(false);
    }

    @Override
    public void execute() {
        long startTime = System.currentTimeMillis();

        String environmentName = getAttributeValueAs("environmentName", String.class);
        if (environmentName == null || environmentName.trim().isEmpty()) {
            setResult(false, "Environment name is required");
            return;
        }

        String command = getAttributeValueAs("command", String.class);
        String pythonScript = getAttributeValueAs("pythonScript", String.class);
        Boolean activateOnly = getAttributeValueAs("activateOnly", Boolean.class);

        if (command == null || command.trim().isEmpty()) {
            if (pythonScript == null || pythonScript.trim().isEmpty()) {
                if (activateOnly == null || !activateOnly) {
                    setResult(false, "Either command, pythonScript, or activateOnly must be provided");
                    return;
                }
            }
        }

        try {
            String condaExecutable = findCondaExecutable(getAttributeValueAs("condaPath", String.class));

            // Check if environment exists
            if (!checkEnvironmentExists(condaExecutable, environmentName)) {
                setResult(false, "Conda environment '" + environmentName + "' does not exist");
                return;
            }

            // Get environment path
            String envPath = getEnvironmentPath(condaExecutable, environmentName);
            getAttribute("environmentPath").setValue(envPath);

            // Build the command to execute
            List<String> fullCommand = buildCommand(condaExecutable, environmentName, command, pythonScript, activateOnly);

            // Set up working directory
            ProcessBuilder pb = new ProcessBuilder(fullCommand);
            setupEnvironmentVariables(pb);
            com.loom.ModelStorage.configure(pb);
            // Force UTF-8 related environment for subprocess
            Map<String, String> envMap = pb.environment();
            envMap.put("PYTHONUTF8", "1");
            envMap.put("PYTHONIOENCODING", "utf-8:replace");
            if (!System.getProperty("os.name").toLowerCase().contains("win")) {
                // Encourage UTF-8 locale on Unix-like systems
                envMap.putIfAbsent("LANG", "C.UTF-8");
                envMap.putIfAbsent("LC_ALL", "C.UTF-8");
            }
            setupWorkingDirectory(pb);

            // Execute the command
            Process process = pb.start();

            // Handle timeout
            Integer timeoutSeconds = getAttributeValueAs("timeoutSeconds", Integer.class);
            long timeoutMillis = (timeoutSeconds != null && timeoutSeconds > 0) ? timeoutSeconds * 1000L : 0L;
            long startTime1 = System.currentTimeMillis();

            // Read output streams in real-time
            Thread outputThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder outputBuffer = new StringBuilder();

                    while ((line = reader.readLine()) != null) {
                        outputBuffer.append(line).append("\n");
                        // Update output attribute in real-time
                        getAttribute("output").setValue(outputBuffer.toString());
                    }
                } catch (IOException e) {
                    System.err.println("Error reading process output: " + e.getMessage());
                }
            });

            Thread errorThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                    String line;
                    StringBuilder errorBuffer = new StringBuilder();

                    while ((line = reader.readLine()) != null) {
                        errorBuffer.append(line).append("\n");
                        // Update error output attribute in real-time
                        getAttribute("errorOutput").setValue(errorBuffer.toString());
                    }
                } catch (IOException e) {
                    System.err.println("Error reading process error output: " + e.getMessage());
                }
            });

            outputThread.start();
            errorThread.start();

            // Wait for process completion with timeout and graph stop monitoring
            boolean finished = false;
            boolean graphStopped = false;

            while (!finished && !graphStopped) {
                try {
                    if (timeoutMillis > 0) {
                        // With timeout: wait for completion or timeout
                        finished = process.waitFor(Math.min(1000, timeoutMillis - (System.currentTimeMillis() - startTime1)),
                                                 java.util.concurrent.TimeUnit.MILLISECONDS);

                        // Check if we've exceeded the timeout
                        if (System.currentTimeMillis() - startTime1 >= timeoutMillis) {
                            killProcessTree(process);
                            try { outputThread.join(500); errorThread.join(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                            setResult(false, "Command timed out after " + timeoutSeconds + " seconds");
                            return;
                        }
                    } else {
                        // No timeout: wait for completion or graph stop
                        finished = process.waitFor(1000, java.util.concurrent.TimeUnit.MILLISECONDS);
                    }

                    // Check if graph has stopped
                    if (!getGraph().isRunning) {
                        graphStopped = true;
                        killProcessTree(process);
                        try { outputThread.join(500); errorThread.join(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                        setResult(false, "Command execution stopped because graph was stopped");
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    killProcessTree(process);
                    try { outputThread.join(500); errorThread.join(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    setResult(false, "Command execution was interrupted: " + e.getMessage());
                    return;
                }
            }

            int exitCode = process.exitValue();
            long executionTime = System.currentTimeMillis() - startTime1;

            // Wait for output threads to complete and ensure final output is set
            outputThread.join(1000);
            errorThread.join(1000);

            // Set final output attributes (they may have been updated in real-time already)
            getAttribute("exitCode").setValue(exitCode);
            getAttribute("executionTimeMs").setValue(executionTime);

            // Determine success based on exit code and output
            boolean success = (exitCode == 0);
            String message = String.format("Command executed in %d ms. Exit code: %d", executionTime, exitCode);

            if (!success) {
                String errorOutput = getAttributeValueAs("errorOutput", String.class);
                if (errorOutput != null && !errorOutput.trim().isEmpty()) {
                    message += "\nError output: " + errorOutput;
                }
            }

            setResult(success, message);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            long executionTime = System.currentTimeMillis() - startTime;
            getAttribute("executionTimeMs").setValue(executionTime);
            setResult(false, "Command execution was interrupted: " + e.getMessage());
        } catch (Exception e) {
            long executionTime = System.currentTimeMillis() - startTime;
            getAttribute("executionTimeMs").setValue(executionTime);
            setResult(false, "Error executing command in conda environment: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private String findCondaExecutable(String condaPath) {
        if (condaPath != null && !condaPath.trim().isEmpty()) {
            File condaFile = new File(condaPath);
            if (condaFile.exists() && condaFile.canExecute()) {
                return condaPath;
            }
        }

        // Try common conda locations
        String[] possiblePaths = {
            "conda",
            "conda.exe",
            System.getProperty("user.home") + File.separator + "anaconda3" + File.separator + "bin" + File.separator + "conda",
            System.getProperty("user.home") + File.separator + "anaconda3" + File.separator + "Scripts" + File.separator + "conda.exe",
            System.getProperty("user.home") + File.separator + "miniconda3" + File.separator + "bin" + File.separator + "conda",
            System.getProperty("user.home") + File.separator + "miniconda3" + File.separator + "Scripts" + File.separator + "conda.exe",
            "C:\\ProgramData\\Anaconda3\\Scripts\\conda.exe",
            "C:\\ProgramData\\Miniconda3\\Scripts\\conda.exe"
        };

        for (String path : possiblePaths) {
            File condaFile = new File(path);
            if (condaFile.exists() && condaFile.canExecute()) {
                return path;
            }
        }

        return "conda";
    }

    private boolean checkEnvironmentExists(String condaExecutable, String environmentName) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(condaExecutable);
        command.add("env");
        command.add("list");

        ProcessBuilder pb = new ProcessBuilder(command);
        setupEnvironmentVariables(pb);
        pb.redirectErrorStream(true);

        Process process = pb.start();
        StringBuilder output = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
                if (line.contains(environmentName + " ")) {
                    return true;
                }
            }
        }

        process.waitFor();
        return false;
    }

    private String getEnvironmentPath(String condaExecutable, String environmentName) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(condaExecutable);
        command.add("env");
        command.add("list");

        ProcessBuilder pb = new ProcessBuilder(command);
        setupEnvironmentVariables(pb);
        pb.redirectErrorStream(true);

        Process process = pb.start();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains(environmentName + " ")) {
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2) {
                        return parts[parts.length - 1];
                    }
                }
            }
        }

        process.waitFor();
        return null;
    }

    private List<String> buildCommand(String condaExecutable, String environmentName, String command,
                                    String pythonScript, Boolean activateOnly) {
        List<String> fullCommand = new ArrayList<>();

        // Use conda run instead of conda activate to avoid initialization issues
        fullCommand.add(condaExecutable);
        fullCommand.add("run");
        fullCommand.add("-n");
        fullCommand.add(environmentName);

        if (activateOnly != null && activateOnly) {
            // Just show environment info
            fullCommand.add("python");
            fullCommand.add("--version");
        } else if (pythonScript != null && !pythonScript.trim().isEmpty()) {
            // Execute Python script
            fullCommand.add("python");
            fullCommand.add("-c");
            fullCommand.add(pythonScript);
            String scriptArgs = getAttributeValueAs("scriptArgs", String.class);
            if (scriptArgs != null && !scriptArgs.trim().isEmpty()) {
                // Add script arguments - split by spaces for multiple args
                String[] args = scriptArgs.trim().split("\\s+");
                for (String arg : args) {
                    if (!arg.isEmpty()) {
                        fullCommand.add(arg);
                    }
                }
            }
        } else if (command != null && !command.trim().isEmpty()) {
            // Execute custom command - split by spaces to handle commands with arguments
            String[] commandParts = command.trim().split("\\s+");
            for (String part : commandParts) {
                if (!part.isEmpty()) {
                    fullCommand.add(part);
                }
            }
        }

        return fullCommand;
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
            // First try to terminate descendants gracefully
            handle.descendants().forEach(ph -> {
                try { ph.destroy(); } catch (Exception ignored) {}
            });
            try { Thread.sleep(200); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            // Then forcefully kill any remaining descendants
            handle.descendants().forEach(ph -> {
                if (ph.isAlive()) {
                    try { ph.destroyForcibly(); } catch (Exception ignored) {}
                }
            });
            // Finally terminate the root process
            if (handle.isAlive()) {
                handle.destroy();
                try { Thread.sleep(200); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
            if (handle.isAlive()) {
                handle.destroyForcibly();
            }

            // Windows fallback to ensure full tree termination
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
