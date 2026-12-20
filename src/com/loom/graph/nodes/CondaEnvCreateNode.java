package com.loom.graph.nodes;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class CondaEnvCreateNode extends BaseMacroNode {
    {
        nodeDescription = "Creates a named Conda environment with the chosen Python version and package list. Reuses an existing environment unless forceRecreate is true, which removes and recreates it; returns environment path and creation log.";
    }


    public CondaEnvCreateNode(Graph graph) {
        super(graph);

        // Input attributes
        addAttribute(new Attribute(this, String.class, "environmentName", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "pythonVersion", IOState.INPUT, false));
        addAttribute(new Attribute(this, JSONArray.class, "packages", IOState.INPUT, false)); // Array of package names
        addAttribute(new Attribute(this, String.class, "condaPath", IOState.INPUT, false)); // Path to conda executable
        addAttribute(new Attribute(this, Boolean.class, "forceRecreate", IOState.INPUT, false)); // Force recreate if exists

        // Output attributes
        addAttribute(new Attribute(this, String.class, "environmentPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "creationLog", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "environmentExists", IOState.OUTPUT, false));

        // Set default values
        getAttribute("pythonVersion").setValue("3.10");
        getAttribute("forceRecreate").setValue(false);
    }

    @Override
    public void execute() {
        String environmentName = getAttributeValueAs("environmentName", String.class);
        if (environmentName == null || environmentName.trim().isEmpty()) {
            setResult(false, "Environment name is required");
            return;
        }

        String pythonVersion = getAttributeValueAs("pythonVersion", String.class);
        JSONArray packages = getAttributeValueAs("packages", JSONArray.class);
        String condaPath = getAttributeValueAs("condaPath", String.class);
        Boolean forceRecreate = getAttributeValueAs("forceRecreate", Boolean.class);

        try {
            // Determine conda executable path
            String condaExecutable = findCondaExecutable(condaPath);

            // Check if environment already exists
            boolean envExists = checkEnvironmentExists(condaExecutable, environmentName);
            getAttribute("environmentExists").setValue(envExists);

            // Build the conda create command
            List<String> command = new ArrayList<>();
            command.add(condaExecutable);
            command.add("create");

            if (forceRecreate != null && forceRecreate && envExists) {
                // Remove existing environment first
                removeExistingEnvironment(condaExecutable, environmentName);
            } else if (envExists) {
                setResult(true, "Environment '" + environmentName + "' already exists");
                setEnvironmentPath(condaExecutable, environmentName);
                return;
            }

            command.add("-n");
            command.add(environmentName);
            command.add("-y"); // Non-interactive

            // Add Python version
            if (pythonVersion != null && !pythonVersion.trim().isEmpty()) {
                command.add("python=" + pythonVersion.trim());
            }

            // Add packages
            if (packages != null && packages.length() > 0) {
                for (int i = 0; i < packages.length(); i++) {
                    String packageName = packages.getString(i);
                    if (packageName != null && !packageName.trim().isEmpty()) {
                        command.add(packageName.trim());
                    }
                }
            }

            // Execute the conda create command
            ProcessBuilder pb = new ProcessBuilder(command);
            setupEnvironmentVariables(pb);

            pb.redirectErrorStream(true);
            Process process = pb.start();

            StringBuilder output = new StringBuilder();
            try (java.io.BufferedReader reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }

            int exitCode = process.waitFor();

            // Store creation log
            getAttribute("creationLog").setValue(output.toString());

            if (exitCode == 0) {
                setEnvironmentPath(condaExecutable, environmentName);
                setResult(true, "Environment '" + environmentName + "' created successfully");
            } else {
                setResult(false, "Failed to create environment. Exit code: " + exitCode + "\n" + output.toString());
            }

        } catch (Exception e) {
            setResult(false, "Error creating conda environment: " + e.getMessage());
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

        // Default to just "conda" and hope it's in PATH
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

        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream()))) {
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

    private void removeExistingEnvironment(String condaExecutable, String environmentName) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(condaExecutable);
        command.add("env");
        command.add("remove");
        command.add("-n");
        command.add(environmentName);
        command.add("-y");

        ProcessBuilder pb = new ProcessBuilder(command);
        setupEnvironmentVariables(pb);
        pb.redirectErrorStream(true);

        Process process = pb.start();
        process.waitFor(); // Wait for completion
    }

    private void setEnvironmentPath(String condaExecutable, String environmentName) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(condaExecutable);
        command.add("env");
        command.add("list");

        ProcessBuilder pb = new ProcessBuilder(command);
        setupEnvironmentVariables(pb);
        pb.redirectErrorStream(true);

        Process process = pb.start();
        StringBuilder output = new StringBuilder();

        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
                if (line.contains(environmentName + " ")) {
                    // Extract path from line like: "myenv                    /path/to/envs/myenv"
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 2) {
                        getAttribute("environmentPath").setValue(parts[parts.length - 1]);
                        break;
                    }
                }
            }
        }

        process.waitFor();
    }

    private void setupEnvironmentVariables(ProcessBuilder pb) {
        Map<String, String> env = pb.environment();
        env.putAll(Env.all());
    }
}
