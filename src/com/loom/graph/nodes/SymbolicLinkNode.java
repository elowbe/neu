package com.loom.graph.nodes;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.FileWriter;
import java.nio.file.Files;

/**
 * Node that creates a symbolic link to a directory.
 * On Windows, uses: mklink /D [link] [target]
 * On Unix/Linux/macOS, uses: ln -s [target] [link]
 * 
 * This node supports automatic elevation on Windows - if the operation fails due to
 * insufficient privileges and autoElevate is enabled, it will prompt for admin rights.
 * 
 * Note: On Windows, creating symbolic links requires either:
 * - Administrator privileges, OR
 * - Developer Mode enabled in Windows Settings
 */
public class SymbolicLinkNode extends Node {
    {
        nodeDescription = "Creates a directory symbolic link from linkPath to an existing target directory using platform commands. On Windows can request elevation when enabled; returns created path and command status.";
    }


    public SymbolicLinkNode(Graph graph) {
        super(graph);
        
        // Input: Path to the target directory (the directory to link to)
        addAttribute(new Attribute(this, String.class, "targetPath", IOState.INPUT, true));
        
        // Input: Path where the symbolic link will be created
        addAttribute(new Attribute(this, String.class, "linkPath", IOState.INPUT, true));
        
        // Input: Auto-elevate if privileges are insufficient (Windows only)
        addAttribute(new Attribute(this, Boolean.class, "autoElevate", IOState.INPUT, false));
        
        // Output: Path to the created symbolic link
        addAttribute(new Attribute(this, String.class, "createdLink", IOState.OUTPUT, false));
        
        // Output: Status message (success or error details)
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        
        // This operation might require elevated privileges, so run it asynchronously
        async = true;
    }

    @Override
    public void execute() {
        try {
            // Get input parameters
            String targetPathStr = getAttribute("targetPath").getValue().toString();
            targetPathStr = targetPathStr.replace("\"", "").replace("'", "").trim();
            
            String linkPathStr = getAttribute("linkPath").getValue().toString();
            linkPathStr = linkPathStr.replace("\"", "").replace("'", "").trim();
            
            // Validate target path exists
            File targetDir = new File(targetPathStr);
            if (!targetDir.exists()) {
                String error = "❌ Target directory not found: " + targetDir.getAbsolutePath();
                getAttribute("status").setValue(error);
                getAttribute("createdLink").setValue("");
                return;
            }
            
            if (!targetDir.isDirectory()) {
                String error = "❌ Target path is not a directory: " + targetDir.getAbsolutePath();
                getAttribute("status").setValue(error);
                getAttribute("createdLink").setValue("");
                return;
            }
            
            // Check if link path already exists
            File linkFile = new File(linkPathStr);
            if (linkFile.exists()) {
                String error = "❌ Link path already exists: " + linkFile.getAbsolutePath() + "\n" +
                              "Please delete it first or choose a different link path.";
                getAttribute("status").setValue(error);
                getAttribute("createdLink").setValue("");
                return;
            }
            
            // Detect platform and build appropriate command
            String os = System.getProperty("os.name").toLowerCase();
            ProcessBuilder processBuilder;
            
            if (os.contains("win")) {
                // Windows: mklink /D [link] [target]
                processBuilder = new ProcessBuilder(
                    "cmd.exe", "/c", "mklink", "/D",
                    linkFile.getAbsolutePath(),
                    targetDir.getAbsolutePath()
                );
            } else {
                // Unix/Linux/macOS: ln -s [target] [link]
                processBuilder = new ProcessBuilder(
                    "ln", "-s",
                    targetDir.getAbsolutePath(),
                    linkFile.getAbsolutePath()
                );
            }
            
            // Update status
            getAttribute("status").setValue("Creating symbolic link...");
            
            // Execute the command
            processBuilder.redirectErrorStream(true);
            Process process = processBuilder.start();
            
            // Read output
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }
            
            // Wait for completion
            int exitCode = process.waitFor();
            
            if (exitCode == 0) {
                // Success
                getAttribute("createdLink").setValue(linkFile.getAbsolutePath());
                
                String successMessage = String.format(
                    "✓ Symbolic link created successfully!\n\n" +
                    "Link: %s\n" +
                    "Target: %s\n\n" +
                    "Platform: %s",
                    linkFile.getAbsolutePath(),
                    targetDir.getAbsolutePath(),
                    os.contains("win") ? "Windows (mklink /D)" :
                    os.contains("mac") ? "macOS (ln -s)" :
                    "Linux (ln -s)"
                );
                
                getAttribute("status").setValue(successMessage);
                
            } else {
                // Failed
                String errorOutput = output.toString().trim();
                
                // Check if it's a privilege error on Windows
                boolean isPrivilegeError = os.contains("win") && 
                    (errorOutput.contains("privilege") || 
                     errorOutput.contains("required privilege") ||
                     errorOutput.contains("Administrator"));
                
                if (isPrivilegeError) {
                    // Check if auto-elevation is enabled
                    boolean autoElevate = false;
                    Object autoElevateValue = getAttribute("autoElevate").getValue();
                    if (autoElevateValue instanceof Boolean) {
                        autoElevate = (Boolean) autoElevateValue;
                    }
                    
                    if (autoElevate && os.contains("win")) {
                        // Try to elevate and retry
                        getAttribute("status").setValue("Insufficient privileges. Requesting elevation...");
                        
                        boolean elevated = createSymlinkElevated(
                            linkFile.getAbsolutePath(),
                            targetDir.getAbsolutePath()
                        );
                        
                        if (elevated) {
                            // Success after elevation
                            getAttribute("createdLink").setValue(linkFile.getAbsolutePath());
                            
                            String successMessage = String.format(
                                "✓ Symbolic link created successfully (with elevation)!\n\n" +
                                "Link: %s\n" +
                                "Target: %s\n\n" +
                                "Platform: Windows (mklink /D)",
                                linkFile.getAbsolutePath(),
                                targetDir.getAbsolutePath()
                            );
                            
                            getAttribute("status").setValue(successMessage);
                            return;
                        } else {
                            // Elevation failed or was cancelled
                            String errorMessage = "❌ Failed to create symbolic link with elevation.\n\n" +
                                                  "The UAC prompt may have been cancelled, or another error occurred.\n\n" +
                                                  "Alternatives:\n" +
                                                  "1. Run the application as Administrator, OR\n" +
                                                  "2. Enable Developer Mode in Windows Settings:\n" +
                                                  "   Settings → Update & Security → For developers → Developer Mode";
                            getAttribute("status").setValue(errorMessage);
                            getAttribute("createdLink").setValue("");
                            return;
                        }
                    } else {
                        // Auto-elevate not enabled
                        String errorMessage = "❌ Insufficient privileges to create symbolic link.\n\n" +
                                              "Options:\n" +
                                              "1. Enable 'autoElevate' input to automatically request elevation, OR\n" +
                                              "2. Run the application as Administrator, OR\n" +
                                              "3. Enable Developer Mode in Windows Settings:\n" +
                                              "   Settings → Update & Security → For developers → Developer Mode\n\n" +
                                              "Command output:\n" + errorOutput;
                        getAttribute("status").setValue(errorMessage);
                        getAttribute("createdLink").setValue("");
                        return;
                    }
                } else {
                    String errorMessage = "❌ Failed to create symbolic link.\n\n" +
                                          "Exit code: " + exitCode + "\n" +
                                          "Command output:\n" + errorOutput;
                    getAttribute("status").setValue(errorMessage);
                    getAttribute("createdLink").setValue("");
                }
            }
            
        } catch (Exception e) {
            // Handle unexpected errors
            String errorMessage = e.getMessage();
            if (errorMessage == null || errorMessage.isEmpty()) {
                errorMessage = e.getClass().getSimpleName();
            }
            
            String helpfulError = "❌ Error creating symbolic link: " + errorMessage + "\n\n" +
                                 "Stack trace:\n" + getStackTrace(e);
            
            getAttribute("status").setValue(helpfulError);
            getAttribute("createdLink").setValue("");
            
            // Print full stack trace for debugging
            e.printStackTrace();
        }
    }
    
    /**
     * Creates a symbolic link with elevated privileges on Windows.
     * This launches a UAC prompt and executes mklink with admin rights.
     * 
     * @param linkPath The path where the symbolic link will be created
     * @param targetPath The target directory to link to
     * @return true if successful, false if cancelled or failed
     */
    private boolean createSymlinkElevated(String linkPath, String targetPath) {
        try {
            // Create a temporary VBScript file that will request elevation
            // We use VBScript because it's the most reliable way to trigger UAC
            File tempScript = File.createTempFile("mklink_elevated_", ".vbs");
            tempScript.deleteOnExit();
            
            // VBScript that runs cmd with mklink using ShellExecute with "runas"
            // The script will show a UAC prompt
            String vbsContent = 
                "Set UAC = CreateObject(\"Shell.Application\")\n" +
                "UAC.ShellExecute \"cmd.exe\", \"/c mklink /D \"\"\" & WScript.Arguments(0) & \"\"\" \"\"\" & WScript.Arguments(1) & \"\"\"\", \"\", \"runas\", 0\n" +
                "WScript.Sleep 2000\n";  // Wait a bit for the command to complete
            
            // Write the VBScript
            try (FileWriter writer = new FileWriter(tempScript)) {
                writer.write(vbsContent);
            }
            
            // Execute the VBScript with our parameters
            ProcessBuilder pb = new ProcessBuilder(
                "wscript.exe",
                "//NoLogo",
                tempScript.getAbsolutePath(),
                linkPath,
                targetPath
            );
            
            Process process = pb.start();
            
            // Wait for the VBScript to complete (it includes a 2 second sleep)
            int exitCode = process.waitFor();
            
            // Give it an extra moment to ensure the elevated process completes
            Thread.sleep(1000);
            
            // Check if the symlink was actually created
            File linkFile = new File(linkPath);
            boolean success = linkFile.exists();
            
            // Clean up the temp script
            try {
                tempScript.delete();
            } catch (Exception ignored) {
                // File will be deleted on exit anyway
            }
            
            return success;
            
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
    
    /**
     * Get a formatted stack trace as a string
     */
    private String getStackTrace(Exception e) {
        StringBuilder sb = new StringBuilder();
        for (StackTraceElement element : e.getStackTrace()) {
            sb.append("  at ").append(element.toString()).append("\n");
        }
        return sb.toString();
    }
}

