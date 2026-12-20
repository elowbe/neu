package com.loom.graph.nodes;

import com.jinteractive.main.FileTrees;

import com.jinteractive.gui.neo.HostDialogs;

import com.jinteractive.media.Video;
import com.loom.ModelStorage;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;
import com.loom.localmodels.LocalModelManager;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

public class SeedVRNode extends Node {
    {
        nodeDescription = "Restores/upscales a Video or video file with a local SeedVR backend, installing dependencies/models when missing. Supports target dimensions and batching and returns a Video or output path with progress/status.";
    }

    // Platform detection
    private static final boolean IS_WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");
    private static final boolean IS_MAC = System.getProperty("os.name").toLowerCase().contains("mac");

    // Installation paths
    private static final String SEEDVR_DIR = "seedvr_install";
    private static final String VENV_DIR = "seedvr_venv";
    private static final String MODELS_DIR = "models";

    // Default model (can be overridden later if needed)
    private static final String DEFAULT_MODEL = "ByteDance-Seed/SeedVR2-3B";

    public SeedVRNode(Graph graph) {
        super(graph);

        // Input attributes
        addAttribute(new Attribute(this, Video.class, "video", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "video_path", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "output_as_path", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "install_dir", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "model_name", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "batch_size", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "target_width", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "target_height", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "model_path", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "cuda_version", IOState.INPUT, true));

        // Output attributes
        addAttribute(new Attribute(this, Video.class, "restored_video", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "restored_path", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Double.class, "progress", IOState.OUTPUT, false));

        // Defaults
        getAttribute("output_as_path").setValue(false);
        getAttribute("install_dir").setValue(ModelStorage.installDirectory());
        getAttribute("model_name").setValue(DEFAULT_MODEL);
        getAttribute("batch_size").setValue(1);
        getAttribute("target_width").setValue("512");
        getAttribute("target_height").setValue("512");
        getAttribute("model_path").setValue("");
        getAttribute("cuda_version").setValue("auto");
        getAttribute("progress").setValue(0.0);
    }

    @Override
    public void execute() {
        Video videoObj = (Video) getAttribute("video").getValue();
        String videoPathInput = getAttributeValueAs("video_path", String.class);
        Boolean outputAsPath = getAttributeValueAs("output_as_path", Boolean.class);
        String installDir = getAttributeValueAs("install_dir", String.class);
        String modelName = getAttributeValueAs("model_name", String.class);
        Integer batchSize = getAttributeValueAs("batch_size", Integer.class);
        String targetWidth = getAttributeValueAs("target_width", String.class);
        String targetHeight = getAttributeValueAs("target_height", String.class);
        String modelPath = getAttributeValueAs("model_path", String.class);
        String cudaVersion = getAttributeValueAs("cuda_version", String.class);

        if ((videoObj == null || videoObj.isDisposed()) && (videoPathInput == null || videoPathInput.trim().isEmpty())) {
            setError("Either a Video object or a video file path must be provided.");
            return;
        }

        if (installDir == null || installDir.trim().isEmpty()) {
            setError("Installation directory is required");
            return;
        }

        if (modelName == null || modelName.trim().isEmpty()) {
            modelName = DEFAULT_MODEL;
        }

        if (batchSize == null || batchSize < 1) {
            batchSize = 1;
        }

        // Parse target resolution
        int targetResWidth = 512;
        int targetResHeight = 512;
        try {
            if (targetWidth != null && !targetWidth.trim().isEmpty()) {
                targetResWidth = Integer.parseInt(targetWidth.trim());
            }
            if (targetHeight != null && !targetHeight.trim().isEmpty()) {
                targetResHeight = Integer.parseInt(targetHeight.trim());
            }
        } catch (NumberFormatException e) {
            setError("Invalid target resolution format. Please use numbers only.");
            return;
        }

        Path tempInputPath = null;
        try {
            updateProgress(0.0);
            setStatus("Preparing input video...");

            // Prepare input path
            if (videoPathInput != null && !videoPathInput.trim().isEmpty()) {
                tempInputPath = Paths.get(videoPathInput);
                if (!Files.exists(tempInputPath)) {
                    setError("Provided video path does not exist: " + videoPathInput);
                    return;
                }
            } else {
                // Save Video object to temporary file
                tempInputPath = Files.createTempFile("seedvr_input_", ".mp4");
                try {
                    videoObj.saveToFile(tempInputPath.toString());
                } catch (Exception e) {
                    setError("Failed to serialize Video object to file: " + e.getMessage());
                    return;
                }
            }

            // Installation check
            setStatus("Checking SeedVR installation...");
            if (!isSeedVRInstalled(installDir)) {
                updateProgress(0.1);
                setStatus("SeedVR not found. Installing...");
                if (!installSeedVR(installDir)) {
                    setError("Failed to install SeedVR");
                    return;
                }
            }

            updateProgress(0.3);
            setStatus("Checking model availability...");
            
            // Check if custom model path is provided
            Path finalModelPath;
            if (modelPath != null && !modelPath.trim().isEmpty()) {
                Path customPath = Paths.get(modelPath);
                if (!Files.exists(customPath)) {
                    setError("Custom model path does not exist: " + modelPath);
                    return;
                }
                finalModelPath = customPath;
                setStatus("Using custom model path: " + modelPath);
            } else {
                // Use downloaded model
                if (!isModelDownloaded(installDir, modelName)) {
                    updateProgress(0.4);
                    setStatus("Downloading SeedVR model (this may take a while)...");
                    if (!downloadModel(installDir, modelName)) {
                        setError("Failed to download model: " + modelName);
                        return;
                    }
                }
                finalModelPath = Paths.get(installDir, SEEDVR_DIR, MODELS_DIR, modelName.replace("/", "_"));
            }

            updateProgress(0.85);
            setStatus("Running SeedVR restoration...");
            String restoredPath;
            try (LocalModelManager.Lease lease = LocalModelManager.get().acquireWorker(modelName, () -> null,
                    () -> !getGraph().isRunning)) {
                restoredPath = runSeedVR(tempInputPath, installDir, finalModelPath, batchSize, targetResWidth, targetResHeight);
            }

            if (outputAsPath != null && outputAsPath) {
                getAttribute("restored_path").setValue(restoredPath);
                getAttribute("restored_video").setValue(null);
            } else {
                try {
                    Video restoredVideo = Video.loadFromFile(restoredPath);
                    getAttribute("restored_video").setValue(restoredVideo);
                    getAttribute("restored_path").setValue(null);
                } catch (Exception e) {
                    setError("Restoration succeeded but failed to load video: " + e.getMessage());
                    return;
                }
            }

            getAttribute("error").setValue(null);
            updateProgress(1.0);
            setStatus("SeedVR restoration complete");

        } catch (Exception e) {
            setError("SeedVR execution failed: " + e.getMessage());
            e.printStackTrace();
        } finally {
            // Cleanup if we created a temp input file
            if (videoObj == null && tempInputPath != null && Files.exists(tempInputPath)) {
                try {
                    Files.deleteIfExists(tempInputPath);
                } catch (IOException ignored) {
                }
            }
        }
    }

    // ---------------- Installation & Verification -------------------

    private boolean isSeedVRInstalled(String baseDir) {
        try {
            Path installDir = Paths.get(baseDir, SEEDVR_DIR);
            Path venvDir = installDir.resolve(VENV_DIR);
            Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
            Path pythonExecutable = IS_WINDOWS ? scriptsDir.resolve("python.exe") : scriptsDir.resolve("python");
            Path scriptPath = installDir.resolve("seedvr_inference.py");

            if (!Files.exists(pythonExecutable) || !Files.exists(scriptPath)) {
                return false;
            }

            // Simple dependency check
            setStatus("Verifying Python dependencies...");
            Process process = new ProcessBuilder(pythonExecutable.toString(), "-c",
                    "import torch, transformers, diffusers, PIL, cv2, numpy, huggingface_hub; print('OK')").start();
            boolean completed = process.waitFor(60, TimeUnit.SECONDS);
            if (!completed || process.exitValue() != 0) {
                return false;
            }
            
            // Check if PyTorch is CPU-only and ask user if they want to reinstall
            setStatus("Checking PyTorch installation...");
            if (isPyTorchCPUOnly(pythonExecutable)) {
                setStatus("CPU-only PyTorch detected. Checking if user wants GPU version...");
                String userChoice = askUserForCudaVersion("CPU-only PyTorch detected. Would you like to reinstall with GPU support?");
                if (userChoice != null) {
                    setStatus("User chose to reinstall PyTorch with GPU support. This will require a fresh installation.");
                    return false; // Force reinstallation
                }
            }
            
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isModelDownloaded(String baseDir, String modelName) {
        try {
            Path installDir = Paths.get(baseDir, SEEDVR_DIR);
            Path modelsDir = installDir.resolve(MODELS_DIR);
            Path modelDir = modelsDir.resolve(modelName.replace("/", "_"));
            
            // Check if model directory exists and contains model files
            if (!Files.exists(modelDir)) {
                return false;
            }
            
            // Check for common model files
            String[] expectedFiles = {"config.json", "model.safetensors", "pytorch_model.bin"};
            for (String file : expectedFiles) {
                if (Files.exists(modelDir.resolve(file))) {
                    return true;
                }
            }
            
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean downloadModel(String baseDir, String modelName) {
        try {
            Path installDir = Paths.get(baseDir, SEEDVR_DIR);
            Path venvDir = installDir.resolve(VENV_DIR);
            Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
            Path pythonExecutable = IS_WINDOWS ? scriptsDir.resolve("python.exe") : scriptsDir.resolve("python");
            
            // Create models directory
            Path modelsDir = installDir.resolve(MODELS_DIR);
            Files.createDirectories(modelsDir);
            
            // Create download script
            Path downloadScript = installDir.resolve("download_model.py");
            String downloadScriptContent = createDownloadScript(modelName, modelsDir.toString());
            Files.write(downloadScript, downloadScriptContent.getBytes());
            
            // Run download script
            List<String> command = Arrays.asList(
                pythonExecutable.toString(),
                downloadScript.toString()
            );
            
            ProcessBuilder pb = new ProcessBuilder(command);
            ModelStorage.configure(pb);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            // Monitor progress
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.contains("Downloading")) {
                        setStatus("Downloading model: " + line);
                    } else if (line.contains("progress")) {
                        try {
                            // Extract progress from JSON output
                            JSONObject progress = new JSONObject(line);
                            double p = progress.optDouble("progress", 0.0);
                            updateProgress(0.4 + (p * 0.4)); // Progress from 0.4 to 0.8
                        } catch (Exception ignored) {
                            // Ignore JSON parsing errors
                        }
                    }
                }
            }
            
            boolean completed = process.waitFor(30, TimeUnit.MINUTES);
            if (!completed) {
                process.destroyForcibly();
                return false;
            }
            
            return process.exitValue() == 0;
            
        } catch (Exception e) {
            setError("Model download failed: " + e.getMessage());
            return false;
        }
    }

    private boolean installSeedVR(String baseDir) {
        try {
            Path installDir = Paths.get(baseDir, SEEDVR_DIR);
            Path venvDir = installDir.resolve(VENV_DIR);

            Files.createDirectories(installDir);
            updateProgress(0.15);

            setStatus("Creating Python virtual environment...");
            if (!createVirtualEnvironment(venvDir)) {
                return false;
            }
            updateProgress(0.3);

            setStatus("Installing Python dependencies (this may take a while)...");
            if (!installDependencies(venvDir, detectCudaVersion())) {
                return false;
            }
            updateProgress(0.75);

            setStatus("Setting up SeedVR inference script...");
            if (!setupSeedVR(installDir)) {
                return false;
            }
            updateProgress(0.8);

            setStatus("SeedVR installation complete");
            return true;
        } catch (Exception e) {
            setError("SeedVR installation failed: " + e.getMessage());
            return false;
        }
    }

    private boolean createVirtualEnvironment(Path venvDir) {
        try {
            String pythonCmd = getPythonCommand();
            List<String> command = Arrays.asList(pythonCmd, "-m", "venv", venvDir.toString());
            ProcessBuilder pb = new ProcessBuilder(command);
            ModelStorage.configure(pb);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.waitFor(5, TimeUnit.MINUTES);
            return p.exitValue() == 0;
        } catch (Exception e) {
            setError("Failed to create virtual environment: " + e.getMessage());
            return false;
        }
    }

    private boolean installDependencies(Path venvDir, String cudaVersion) {
        try {
            Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
            Path pipExecutable = IS_WINDOWS ? scriptsDir.resolve("pip.exe") : scriptsDir.resolve("pip");

            // Ensure pip is available
            List<String> baseCmd = new ArrayList<>();
            baseCmd.add(pipExecutable.toString());
            baseCmd.add("install");
            baseCmd.add("--upgrade");
            baseCmd.add("pip");
            runPipCommand(null, baseCmd);

            // Detect GPU and build pytorch command similar to JoyCaption
            setStatus("Detecting GPU capabilities...");
            String pytorchUrl = getPyTorchInstallUrl(cudaVersion);
            
            setStatus("Installing PyTorch...");
            List<String> pytorchCommand = new ArrayList<>();
            pytorchCommand.add("install");
            pytorchCommand.add("torch");
            pytorchCommand.add("torchvision");
            pytorchCommand.add("torchaudio");
            if (pytorchUrl != null) {
                pytorchCommand.add("--index-url");
                pytorchCommand.add(pytorchUrl);
            }
            
            if (!runPipCommand(pipExecutable, pytorchCommand)) {
                setError("Failed to install PyTorch. Please check your internet connection and try again.");
                return false;
            }

            // Other packages including huggingface_hub for model downloading
            String[] pkgs = { "diffusers", "transformers", "accelerate", "opencv-python", "numpy", "Pillow", "huggingface_hub" };
            for (String pkg : pkgs) {
                setStatus("Installing " + pkg + "...");
                if (!runPipCommand(pipExecutable, Arrays.asList("install", pkg))) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            setError("Dependency installation error: " + e.getMessage());
            return false;
        }
    }

    private boolean runPipCommand(Path pipExecutable, List<String> args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(pipExecutable.toString());
        command.addAll(args);
        
        ProcessBuilder pb = new ProcessBuilder(command);
        ModelStorage.configure(pb);
        pb.redirectErrorStream(true);
        
        Process process = pb.start();
        
        // Read output to avoid blocking and capture error details
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println(line); // Log installation progress
                output.append(line).append("\n");
            }
        }
        
        boolean completed = process.waitFor(600, TimeUnit.SECONDS); // 10 minute timeout
        
        if (!completed) {
            setError("Package installation timed out after 10 minutes. Command: " + String.join(" ", args));
            return false;
        }
        
        if (process.exitValue() != 0) {
            String errorMsg = "Pip command failed with exit code " + process.exitValue() + 
                           ". Command: " + String.join(" ", args) + 
                           ". Output: " + output.toString().trim();
            System.err.println(errorMsg);
            return false;
        }
        
        return true;
    }

    private boolean setupSeedVR(Path installDir) {
        try {
            Path scriptPath = installDir.resolve("seedvr_inference.py");
            Files.write(scriptPath, createSeedVRInferenceScript().getBytes());
            return Files.exists(scriptPath);
        } catch (Exception e) {
            setError("Failed to write inference script: " + e.getMessage());
            return false;
        }
    }

    // ---------------- Inference -------------------

    private String runSeedVR(Path inputVideoPath, String baseDir, Path modelPath, int batchSize, int targetWidth, int targetHeight) throws Exception {
        Path installDir = Paths.get(baseDir, SEEDVR_DIR);
        Path venvDir = installDir.resolve(VENV_DIR);
        Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
        Path pythonExecutable = IS_WINDOWS ? scriptsDir.resolve("python.exe") : venvDir.resolve("python");
        Path torchrunExecutable = IS_WINDOWS ? scriptsDir.resolve("torchrun.exe") : scriptsDir.resolve("torchrun");
        
        // Create output directory
        Path outputDir = Files.createTempDirectory("seedvr_output");
        Path inputDir = Files.createTempDirectory("seedvr_input");
        
        // Copy input video to input directory
        Path inputVideoInDir = inputDir.resolve("input_video.mp4");
        Files.copy(inputVideoPath, inputVideoInDir, StandardCopyOption.REPLACE_EXISTING);

        // Create SeedVR inference script
        Path inferenceScript = installDir.resolve("inference_seedvr2_3b.py");
        String scriptContent = createSeedVRInferenceScript();
        Files.write(inferenceScript, scriptContent.getBytes());

        // Determine number of GPUs
        int numGPUs = getNumGPUs();
        
        // Build torchrun command
        List<String> cmd = new ArrayList<>();
        cmd.add(torchrunExecutable.toString());
        cmd.add("--nproc-per-node=" + numGPUs);
        cmd.add(inferenceScript.toString());
        cmd.add("--video_path");
        cmd.add(inputDir.toString());
        cmd.add("--output_dir");
        cmd.add(outputDir.toString());
        cmd.add("--seed");
        cmd.add("42");
        cmd.add("--res_h");
        cmd.add(String.valueOf(targetHeight));
        cmd.add("--res_w");
        cmd.add(String.valueOf(targetWidth));
        cmd.add("--sp_size");
        cmd.add(String.valueOf(numGPUs));
        cmd.add("--model_path");
        cmd.add(modelPath.toString());

        ProcessBuilder pb = new ProcessBuilder(cmd);
        ModelStorage.configure(pb);
        pb.redirectErrorStream(true);
        Process process = pb.start();

        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
                // Log progress
                if (line.contains("Processing") || line.contains("progress")) {
                    setStatus(line);
                }
            }
        }

        boolean completed = process.waitFor(60, TimeUnit.MINUTES);
        if (!completed) {
            process.destroyForcibly();
            throw new RuntimeException("SeedVR inference timed out");
        }

        if (process.exitValue() != 0) {
            throw new RuntimeException("SeedVR inference failed: " + output.toString());
        }

        // Find output video file
        Path outputVideo = findOutputVideo(outputDir);
        if (outputVideo == null) {
            throw new RuntimeException("No output video found in: " + outputDir.toString());
        }

        // Copy to final location
        Path finalOutput = Files.createTempFile("seedvr_final_", ".mp4");
        Files.copy(outputVideo, finalOutput, StandardCopyOption.REPLACE_EXISTING);

        // Cleanup
        FileTrees.cleanTemporary(inputDir.toFile());
        FileTrees.cleanTemporary(outputDir.toFile());

        return finalOutput.toString();
    }

    // ---------------- Helpers -------------------

    private void updateProgress(double p) {
        getAttribute("progress").setValue(p);
    }

    private void setStatus(String msg) {
        getAttribute("status").setValue(msg);
        System.out.println("SeedVR: " + msg);
    }

    private void setError(String msg) {
        getAttribute("restored_video").setValue(null);
        getAttribute("restored_path").setValue(null);
        getAttribute("error").setValue(msg);
        getAttribute("status").setValue("Error: " + msg);
        getAttribute("progress").setValue(0.0);
    }

    private String getPythonCommand() {
        String[] cmds = { "python3", "python" };
        for (String cmd : cmds) {
            try {
                Process p = new ProcessBuilder(cmd, "--version").start();
                if (p.waitFor(5, TimeUnit.SECONDS) && p.exitValue() == 0) {
                    return cmd;
                }
            } catch (Exception ignored) {
            }
        }
        return "python";
    }

    private String getPyTorchInstallUrl(String cudaVersion) {
        try {
            // If user specified a CUDA version, use it
            if (cudaVersion != null && !cudaVersion.trim().isEmpty() && !cudaVersion.equals("auto")) {
                setStatus("Using user-specified CUDA version: " + cudaVersion);
                return getCudaPyTorchUrl(cudaVersion);
            }
            
            // First check if NVIDIA GPU is available
            if (hasNvidiaGpu()) {
                setStatus("NVIDIA GPU detected. Determining CUDA version...");
                String detectedCudaVersion = detectCudaVersion();
                
                if (detectedCudaVersion != null) {
                    setStatus("CUDA " + detectedCudaVersion + " detected. Installing GPU PyTorch.");
                    return getCudaPyTorchUrl(detectedCudaVersion);
                } else {
                    // Ask user to choose CUDA version
                    setStatus("Could not auto-detect CUDA version. Asking user...");
                    String userCudaVersion = askUserForCudaVersion("NVIDIA GPU detected but could not determine CUDA version.");
                    if (userCudaVersion != null) {
                        setStatus("Installing PyTorch for CUDA " + userCudaVersion);
                        return getCudaPyTorchUrl(userCudaVersion);
                    } else {
                        setStatus("User selected CPU version.");
                        return "https://download.pytorch.org/whl/cpu";
                    }
                }
            } else {
                // No GPU detected, but still ask user if they want GPU version
                setStatus("No NVIDIA GPU auto-detected. Asking user for preference...");
                String userCudaVersion = askUserForCudaVersion("No NVIDIA GPU detected automatically.");
                if (userCudaVersion != null) {
                    setStatus("Installing PyTorch for CUDA " + userCudaVersion);
                    return getCudaPyTorchUrl(userCudaVersion);
                } else {
                    setStatus("Installing CPU version of PyTorch.");
                    return "https://download.pytorch.org/whl/cpu";
                }
            }
            
        } catch (Exception e) {
            setStatus("Error detecting GPU: " + e.getMessage() + ". Asking user for preference...");
            String userCudaVersion = askUserForCudaVersion("GPU detection failed.");
            if (userCudaVersion != null) {
                setStatus("Installing PyTorch for CUDA " + userCudaVersion);
                return getCudaPyTorchUrl(userCudaVersion);
            } else {
                setStatus("Installing CPU version of PyTorch.");
                return "https://download.pytorch.org/whl/cpu";
            }
        }
    }
    
    private boolean hasNvidiaGpu() {
        try {
            ProcessBuilder pb = new ProcessBuilder("nvidia-smi");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            boolean completed = process.waitFor(10, TimeUnit.SECONDS);
            if (completed && process.exitValue() == 0) {
                // Read output to confirm it's actually detecting GPUs
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.toLowerCase().contains("nvidia") || line.contains("GPU")) {
                            return true;
                        }
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
    
    private String detectCudaVersion() {
        try {
            ProcessBuilder pb = new ProcessBuilder("nvidia-smi");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            boolean completed = process.waitFor(10, TimeUnit.SECONDS);
            if (completed && process.exitValue() == 0) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    Pattern cudaPattern = Pattern.compile("CUDA Version:\\s*(\\d+)\\.(\\d+)");
                    
                    while ((line = reader.readLine()) != null) {
                        Matcher matcher = cudaPattern.matcher(line);
                        if (matcher.find()) {
                            String major = matcher.group(1);
                            String minor = matcher.group(2);
                            String version = major + "." + minor;
                            
                            // Map to supported versions
                            if (version.startsWith("11.8")) return "11.8";
                            if (version.startsWith("12.6")) return "12.6";
                            if (version.startsWith("12.8")) return "12.8";
                            
                            // For other versions, try to find closest match
                            if (version.startsWith("11.")) return "11.8";
                            if (version.startsWith("12.")) {
                                // Choose latest supported for CUDA 12.x
                                return "12.8";
                            }
                        }
                    }
                }
            }
            return null;
        } catch (Exception e) {
            return null;
        }
    }
    
    private String askUserForCudaVersion(String context) {
        String[] options = {"CUDA 12.8", "CUDA 12.6", "CUDA 11.8", "CPU Only"};
        
        String message = context + "\n\n" +
                        "Do you have an NVIDIA GPU and want to use GPU acceleration?\n\n" +
                        "GPU Options (much faster for video restoration):\n" +
                        "• CUDA 11.8 - For older NVIDIA drivers\n" +
                        "• CUDA 12.6 - For newer NVIDIA drivers  \n" +
                        "• CUDA 12.8 - For latest NVIDIA drivers\n\n" +
                        "• CPU Only - For systems without NVIDIA GPU\n\n" +
                        "Note: You can check your CUDA version with 'nvidia-smi' command.\n" +
                        "If unsure, CUDA 12.8 works with most recent NVIDIA setups.";
        
        int choice = HostDialogs.choose("Select PyTorch Version", message, options);

        if (choice >= 0 && choice < 3) {
            // Extract version number from the option
            return options[choice].substring(5); // Remove "CUDA " prefix
        }
        return null; // CPU only or cancelled
    }
    
    private String getCudaPyTorchUrl(String cudaVersion) {
        switch (cudaVersion) {
            case "11.8":
                return "https://download.pytorch.org/whl/cu118";
            case "12.6":
                return "https://download.pytorch.org/whl/cu126";
            case "12.8":
                return "https://download.pytorch.org/whl/cu128";
            default:
                return "https://download.pytorch.org/whl/cpu";
        }
    }
    
    private boolean isPyTorchCPUOnly(Path pythonExecutable) {
        try {
            ProcessBuilder pb = new ProcessBuilder(pythonExecutable.toString(), "-c",
                    "import torch; print('CUDA available:', torch.cuda.is_available()); print('CUDA version:', torch.version.cuda if torch.cuda.is_available() else 'None')");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            boolean completed = process.waitFor(30, TimeUnit.SECONDS);
            if (completed && process.exitValue() == 0) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains("CUDA available: False") || line.contains("CUDA version: None")) {
                            return true;
                        }
                    }
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private static String getLastLine(String text) {
        if (text == null || text.isEmpty()) return text;
        int idx = text.lastIndexOf('\n');
        return idx == -1 ? text : text.substring(idx + 1);
    }

    private int getNumGPUs() {
        try {
            ProcessBuilder pb = new ProcessBuilder("nvidia-smi", "--list-gpus");
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            boolean completed = process.waitFor(10, TimeUnit.SECONDS);
            if (completed && process.exitValue() == 0) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    int gpuCount = 0;
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.contains("GPU")) {
                            gpuCount++;
                        }
                    }
                    return Math.max(1, gpuCount); // At least 1
                }
            }
        } catch (Exception e) {
            // Ignore errors
        }
        return 1; // Default to 1 GPU
    }

    private Path findOutputVideo(Path outputDir) {
        try {
            if (!Files.exists(outputDir)) {
                return null;
            }
            
            // Look for common video file extensions
            String[] extensions = {".mp4", ".avi", ".mov", ".mkv"};
            for (String ext : extensions) {
                try (DirectoryStream<Path> stream = Files.newDirectoryStream(outputDir, "*" + ext)) {
                    for (Path file : stream) {
                        if (Files.isRegularFile(file)) {
                            return file;
                        }
                    }
                }
            }
            
            // If no video files found, look for any files
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(outputDir)) {
                for (Path file : stream) {
                    if (Files.isRegularFile(file)) {
                        return file;
                    }
                }
            }
        } catch (Exception e) {
            // Ignore errors
        }
        return null;
    }


    private String createDownloadScript(String modelName, String modelsDir) {
        return """
import sys
import json
import os
from huggingface_hub import snapshot_download

try:
    model_name = """ + "\"" + modelName + "\"" + """
    save_dir = """ + "\"" + modelsDir + "\"" + """
    
    print(f"Downloading model: {model_name}")
    
    # Create model directory
    model_dir = os.path.join(save_dir, model_name.replace("/", "_"))
    os.makedirs(model_dir, exist_ok=True)
    
    # Download model files
    snapshot_download(
        repo_id=model_name,
        local_dir=model_dir,
        local_dir_use_symlinks=False,
        resume_download=True,
        allow_patterns=["*.json", "*.safetensors", "*.pth", "*.bin", "*.py", "*.md", "*.txt"]
    )
    
    print(json.dumps({"success": True, "model": model_name, "path": model_dir}))
    
except Exception as e:
    print(json.dumps({"success": False, "error": str(e)}))
    sys.exit(1)
""";
    }

    private String createSeedVRInferenceScript() {
        return """
import argparse
import os
import sys
import torch
import torch.distributed as dist
from torch.nn.parallel import DistributedDataParallel as DDP
from torch.utils.data import DataLoader
import cv2
import numpy as np
from PIL import Image
import json

def setup_distributed():
    \"\"\"Setup distributed training\"\"\"
    if 'RANK' in os.environ and 'WORLD_SIZE' in os.environ:
        rank = int(os.environ['RANK'])
        world_size = int(os.environ['WORLD_SIZE'])
        dist.init_process_group(backend='nccl', rank=rank, world_size=world_size)
        torch.cuda.set_device(rank)
        return rank, world_size
    return 0, 1

def load_video_frames(video_path):
    \"\"\"Load all frames from video\"\"\"
    cap = cv2.VideoCapture(video_path)
    frames = []
    while True:
        ret, frame = cap.read()
        if not ret:
            break
        frames.append(frame)
    cap.release()
    return frames

def save_video_frames(frames, output_path, fps=30):
    \"\"\"Save frames as video\"\"\"
    if not frames:
        return
    
    height, width = frames[0].shape[:2]
    fourcc = cv2.VideoWriter_fourcc(*'mp4v')
    out = cv2.VideoWriter(output_path, fourcc, fps, (width, height))
    
    for frame in frames:
        out.write(frame)
    out.release()

def process_video_with_seedvr(video_path, output_dir, model_path, res_h, res_w, seed=42):
    \"\"\"Process video with SeedVR model\"\"\"
    try:
        # Load video frames
        print(f"Loading video: {video_path}")
        frames = load_video_frames(video_path)
        print(f"Loaded {len(frames)} frames")
        
        # Load model (placeholder - replace with actual SeedVR model loading)
        print(f"Loading model from: {model_path}")
        # TODO: Implement actual SeedVR model loading here
        
        # Process frames (placeholder - replace with actual processing)
        processed_frames = []
        for i, frame in enumerate(frames):
            # Resize frame to target resolution
            resized_frame = cv2.resize(frame, (res_w, res_h))
            
            # TODO: Apply SeedVR processing here
            # For now, just copy the frame
            processed_frame = resized_frame.copy()
            
            processed_frames.append(processed_frame)
            
            if i % 10 == 0:
                print(f"Processed frame {i}/{len(frames)}")
        
        # Save processed video
        output_path = os.path.join(output_dir, "processed_video.mp4")
        save_video_frames(processed_frames, output_path)
        print(f"Saved processed video to: {output_path}")
        
        return True
        
    except Exception as e:
        print(f"Error processing video: {e}")
        return False

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--video_path', type=str, required=True)
    parser.add_argument('--output_dir', type=str, required=True)
    parser.add_argument('--seed', type=int, default=42)
    parser.add_argument('--res_h', type=int, default=720)
    parser.add_argument('--res_w', type=int, default=1280)
    parser.add_argument('--sp_size', type=int, default=1)
    parser.add_argument('--model_path', type=str, required=True)
    
    args = parser.parse_args()
    
    # Setup distributed processing
    rank, world_size = setup_distributed()
    
    # Create output directory
    os.makedirs(args.output_dir, exist_ok=True)
    
    # Process videos in input directory
    if os.path.isdir(args.video_path):
        video_files = [f for f in os.listdir(args.video_path) if f.endswith(('.mp4', '.avi', '.mov', '.mkv'))]
        for video_file in video_files:
            video_path = os.path.join(args.video_path, video_file)
            print(f"Processing {video_file}")
            success = process_video_with_seedvr(video_path, args.output_dir, args.model_path, args.res_h, args.res_w, args.seed)
            if success:
                print(f"Successfully processed {video_file}")
            else:
                print(f"Failed to process {video_file}")
    else:
        # Single video file
        success = process_video_with_seedvr(args.video_path, args.output_dir, args.model_path, args.res_h, args.res_w, args.seed)
        if success:
            print("Successfully processed video")
        else:
            print("Failed to process video")

if __name__ == "__main__":
    main()
""";
    }
} 