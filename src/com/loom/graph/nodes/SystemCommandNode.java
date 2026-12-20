package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.json.JSONException;
import org.json.JSONObject;

import com.jinteractive.main.Env;
import com.loom.graph.Attribute;
import com.loom.graph.BaseMacroNode;
import com.loom.graph.Graph;
import com.loom.graph.IOState;

public class SystemCommandNode extends BaseMacroNode {
    {
        nodeDescription = "Parses and executes a command as a subprocess with optional working directory, environment variables, stdin text, IO routing, and timeout. Returns stdout/stderr, exit code, elapsed time, and success.";
    }

    
    private static final int DEFAULT_TIMEOUT_SECONDS = 300; // 5 minutes default timeout
    
    public SystemCommandNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, String.class, "command", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "workingDirectory", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "environmentVariables", IOState.INPUT, false)); // JSON string
        addAttribute(new Attribute(this, Integer.class, "timeoutSeconds", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "inheritIO", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "redirectErrorStream", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "inputText", IOState.INPUT, false)); // Text to pipe to command's stdin
        
        // Output attributes
        addAttribute(new Attribute(this, String.class, "output", IOState.OUTPUT, true));
        addAttribute(new Attribute(this, String.class, "errorOutput", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Integer.class, "exitCode", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Long.class, "executionTimeMs", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("timeoutSeconds").setValue(DEFAULT_TIMEOUT_SECONDS);
        getAttribute("inheritIO").setValue(false);
        getAttribute("redirectErrorStream").setValue(false);
    }

    @Override
    public void execute() {
        long startTime = System.currentTimeMillis();
        
        String command = getAttributeValueAs("command", String.class);
        if (command == null || command.trim().isEmpty()) {
            setResult(false, "No command provided");
            return;
        }

        try {
            // Parse command into arguments
            List<String> commandArgs = parseCommand(command.trim());
            ProcessBuilder pb = new ProcessBuilder(commandArgs);
            
            // Set working directory if provided
            String workingDir = getAttributeValueAs("workingDirectory", String.class);
            if (workingDir != null && !workingDir.trim().isEmpty()) {
                File workDir = new File(workingDir.trim());
                if (workDir.exists() && workDir.isDirectory()) {
                    pb.directory(workDir);
                } else {
                    setResult(false, "Working directory does not exist or is not a directory: " + workingDir);
                    return;
                }
            }
            
            // Set up environment variables
            setupEnvironmentVariables(pb);
            
            // Configure IO settings
            Boolean inheritIO = getAttributeValueAs("inheritIO", Boolean.class);
            Boolean redirectErrorStream = getAttributeValueAs("redirectErrorStream", Boolean.class);
            
            if (inheritIO != null && inheritIO) {
                pb.inheritIO();
            }
            
            if (redirectErrorStream != null && redirectErrorStream) {
                pb.redirectErrorStream(true);
            }
            
            // Start the process
            Process process = pb.start();
            
            // Handle input text if provided
            String inputText = getAttributeValueAs("inputText", String.class);
            if (inputText != null && !inputText.isEmpty()) {
                try {
                    process.getOutputStream().write(inputText.getBytes());
                    process.getOutputStream().flush();
                    process.getOutputStream().close();
                } catch (IOException e) {
                    System.err.println("Warning: Failed to write input to process: " + e.getMessage());
                }
            }
            
            // Set up timeout
            Integer timeoutSeconds = getAttributeValueAs("timeoutSeconds", Integer.class);
            int timeout = (timeoutSeconds != null) ? timeoutSeconds : DEFAULT_TIMEOUT_SECONDS;
            
            // Wait for process completion with timeout
            boolean finished = process.waitFor(timeout, TimeUnit.SECONDS);
            
            if (!finished) {
                process.destroyForcibly();
                setResult(false, "Command timed out after " + timeout + " seconds");
                return;
            }
            
            // Read output streams
            String output = readStream(process.getInputStream());
            String errorOutput = "";
            
            if (redirectErrorStream == null || !redirectErrorStream) {
                errorOutput = readStream(process.getErrorStream());
            }
            
            int exitCode = process.exitValue();
            long executionTime = System.currentTimeMillis() - startTime;
            
            // Set output attributes
            getAttribute("output").setValue(output);
            getAttribute("errorOutput").setValue(errorOutput);
            getAttribute("exitCode").setValue(exitCode);
            getAttribute("executionTimeMs").setValue(executionTime);
            
            // Determine success based on exit code
            boolean success = (exitCode == 0);
            String message = String.format("Command executed in %d ms. Exit code: %d", executionTime, exitCode);
            
            if (!success && !errorOutput.isEmpty()) {
                message += "\nError output: " + errorOutput;
            }
            
            setResult(success, message);
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            setResult(false, "Command execution was interrupted: " + e.getMessage());
        } catch (Exception e) {
            long executionTime = System.currentTimeMillis() - startTime;
            getAttribute("executionTimeMs").setValue(executionTime);
            setResult(false, "Error executing command: " + e.getMessage());
        }
    }
    
    /**
     * Parse command string into individual arguments, handling quoted strings properly
     */
    private List<String> parseCommand(String command) {
        List<String> args = new ArrayList<>();
        StringBuilder currentArg = new StringBuilder();
        boolean inQuotes = false;
        boolean inSingleQuotes = false;
        boolean escapeNext = false;
        
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            
            if (escapeNext) {
                currentArg.append(c);
                escapeNext = false;
                continue;
            }
            
            if (c == '\\' && (inQuotes || inSingleQuotes)) {
                escapeNext = true;
                continue;
            }
            
            if (c == '"' && !inSingleQuotes) {
                inQuotes = !inQuotes;
                continue;
            }
            
            if (c == '\'' && !inQuotes) {
                inSingleQuotes = !inSingleQuotes;
                continue;
            }
            
            if (Character.isWhitespace(c) && !inQuotes && !inSingleQuotes) {
                if (currentArg.length() > 0) {
                    args.add(currentArg.toString());
                    currentArg.setLength(0);
                }
                continue;
            }
            
            currentArg.append(c);
        }
        
        if (currentArg.length() > 0) {
            args.add(currentArg.toString());
        }
        
        return args;
    }
    
    /**
     * Set up environment variables from JSON string and system environment
     */
    private void setupEnvironmentVariables(ProcessBuilder pb) {
        Map<String, String> env = pb.environment();
        
        // Start with merged environment (system + env.properties overrides)
        env.putAll(Env.all());
        
        // Add/override with custom environment variables from JSON
        String envVarsJson = getAttributeValueAs("environmentVariables", String.class);
        if (envVarsJson != null && !envVarsJson.trim().isEmpty()) {
            try {
                JSONObject envVars = new JSONObject(envVarsJson.trim());
                
                for (String key : envVars.keySet()) {
                    Object value = envVars.get(key);
                    if (value != null) {
                        env.put(key, value.toString());
                    }
                }
                
            } catch (JSONException e) {
                System.err.println("Warning: Failed to parse environment variables JSON: " + e.getMessage());
                System.err.println("JSON content: " + envVarsJson);
                // Continue execution with system environment only
            }
        }
    }
    
    /**
     * Read all content from an input stream
     */
    private String readStream(java.io.InputStream inputStream) throws IOException {
        StringBuilder output = new StringBuilder();
        
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (output.length() > 0) {
                    output.append("\n");
                }
                output.append(line);
            }
        }
        
        return output.toString();
    }
    
    /**
     * Get the current working directory set for this node
     */
    public String getWorkingDirectory() {
        return getAttributeValueAs("workingDirectory", String.class);
    }
    
    /**
     * Set the working directory for command execution
     */
    public void setWorkingDirectory(String directory) {
        getAttribute("workingDirectory").setValue(directory);
    }
    
    /**
     * Set environment variables from a JSONObject
     */
    public void setEnvironmentVariables(JSONObject envVars) {
        getAttribute("environmentVariables").setValue(envVars.toString());
    }
    
    /**
     * Set environment variables from a JSON string
     */
    public void setEnvironmentVariables(String envVarsJson) {
        getAttribute("environmentVariables").setValue(envVarsJson);
    }
    
    /**
     * Add a single environment variable
     */
    public void addEnvironmentVariable(String key, String value) {
        String currentJson = getAttributeValueAs("environmentVariables", String.class);
        JSONObject envVars;
        
        if (currentJson == null || currentJson.trim().isEmpty()) {
            envVars = new JSONObject();
        } else {
            try {
                envVars = new JSONObject(currentJson);
            } catch (JSONException e) {
                envVars = new JSONObject();
            }
        }
        
        envVars.put(key, value);
        getAttribute("environmentVariables").setValue(envVars.toString());
    }
    
    /**
     * Set the timeout for command execution
     */
    public void setTimeoutSeconds(int timeoutSeconds) {
        getAttribute("timeoutSeconds").setValue(timeoutSeconds);
    }
    
    /**
     * Set whether to inherit IO streams from parent process
     */
    public void setInheritIO(boolean inheritIO) {
        getAttribute("inheritIO").setValue(inheritIO);
    }
    
    /**
     * Set whether to redirect error stream to output stream
     */
    public void setRedirectErrorStream(boolean redirectErrorStream) {
        getAttribute("redirectErrorStream").setValue(redirectErrorStream);
    }
    
    /**
     * Set input text to be piped to the command's stdin
     */
    public void setInputText(String inputText) {
        getAttribute("inputText").setValue(inputText);
    }
}