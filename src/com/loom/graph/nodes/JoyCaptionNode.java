package com.loom.graph.nodes;

import com.jinteractive.gui.neo.HostDialogs;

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

public class JoyCaptionNode extends Node {
    {
        nodeDescription = "Generates a caption for an image with a local JoyCaption Python installation and a supplied prompt. Installs the backend when missing and reports caption, installation/inference progress, status, and errors.";
    }

    
    // Platform detection
    private static final boolean IS_WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");
    private static final boolean IS_MAC = System.getProperty("os.name").toLowerCase().contains("mac");
    private static final boolean IS_LINUX = System.getProperty("os.name").toLowerCase().contains("linux");
    
    // Installation paths
    private static final String JOYCAPTION_DIR = "joycaption_install";
    private static final String VENV_DIR = "joycaption_venv";
    private static final String MODELS_DIR = "models";
    
    // Default model
    private static final String DEFAULT_MODEL = "fancyfeast/llama-joycaption-beta-one-hf-llava";
    
    public JoyCaptionNode(Graph graph) {
        super(graph);
        
        // Input attributes
        addAttribute(new Attribute(this, BufferedImage.class, "image", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "prompt", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "install_dir", IOState.INPUT, true));
        
        // Output attributes  
        addAttribute(new Attribute(this, String.class, "caption", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "status", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Double.class, "progress", IOState.OUTPUT, false));
        
        // Set default values
        getAttribute("prompt").setValue("Write a descriptive caption for this image.");
        getAttribute("install_dir").setValue(ModelStorage.installDirectory());
        getAttribute("progress").setValue(0.0);
    }

    @Override
    public void execute() {
        BufferedImage image = (BufferedImage) getAttribute("image").getValue();
        String prompt = getAttributeValueAs("prompt", String.class);
        String installDir = getAttributeValueAs("install_dir", String.class);
        
        if (image == null) {
            setError("Input image is required");
            return;
        }
        
        if (installDir == null || installDir.trim().isEmpty()) {
            setError("Installation directory is required");
            return;
        }
        
        if (prompt == null || prompt.trim().isEmpty()) {
            prompt = "Write a descriptive caption for this image.";
        }
        
        try {
            updateProgress(0.0);
            setStatus("Checking JoyCaption installation...");
            
            // Check if JoyCaption is installed in the specified directory
            if (!isJoyCaptionInstalled(installDir)) {
                setStatus("JoyCaption not found. Starting installation...");
                updateProgress(0.1);
                if (!installJoyCaption(installDir)) {
                    setError("Failed to install JoyCaption");
                    return;
                }
            }
            
            updateProgress(0.9);
            setStatus("Generating caption...");
            String caption = generateCaption(image, prompt, installDir);
            
            getAttribute("caption").setValue(caption);
            getAttribute("error").setValue(null);
            updateProgress(1.0);
            setStatus("Caption generated successfully");
            
        } catch (Exception e) {
            setError("Error generating caption: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private boolean isJoyCaptionInstalled(String baseDir) {
        try {
            Path installDir = Paths.get(baseDir, JOYCAPTION_DIR);
            Path venvDir = installDir.resolve(VENV_DIR);
            Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
            Path pythonExecutable = IS_WINDOWS ? scriptsDir.resolve("python.exe") : scriptsDir.resolve("python");
            Path scriptPath = installDir.resolve("joycaption_inference.py");
            
            // Check if virtual environment exists
            if (!Files.exists(pythonExecutable)) {
                setStatus("Virtual environment not found");
                return false;
            }
            
            // Check if inference script exists
            if (!Files.exists(scriptPath)) {
                setStatus("Inference script not found");
                return false;
            }
            
            // Check if required packages are installed
            setStatus("Verifying Python dependencies...");
            Process process = new ProcessBuilder(
                pythonExecutable.toString(), "-c", 
                "import torch; import transformers; import PIL; print('OK')"
            ).start();
            
            boolean completed = process.waitFor(30, TimeUnit.SECONDS);
            if (!completed || process.exitValue() != 0) {
                setStatus("Python dependencies verification failed");
                return false;
            }
            
            setStatus("JoyCaption installation verified");
            return true;
            
        } catch (Exception e) {
            setStatus("Installation verification failed: " + e.getMessage());
            return false;
        }
    }
    
    private boolean installJoyCaption(String baseDir) {
        try {
            Path installDir = Paths.get(baseDir, JOYCAPTION_DIR);
            Path venvDir = installDir.resolve(VENV_DIR);
            
            // Create directories
            Files.createDirectories(installDir);
            updateProgress(0.15);
            
            setStatus("Creating Python virtual environment...");
            if (!createVirtualEnvironment(venvDir)) {
                setError("Installation failed during virtual environment creation. " + getAttribute("error").getValue());
                return false;
            }
            updateProgress(0.25);
            
            setStatus("Installing Python dependencies...");
            if (!installDependencies(venvDir)) {
                setError("Installation failed during dependency installation. " + getAttribute("error").getValue());
                return false;
            }
            updateProgress(0.8);
            
            setStatus("Setting up JoyCaption...");
            if (!setupJoyCaption(installDir)) {
                setError("Installation failed during JoyCaption setup. " + getAttribute("error").getValue());
                return false;
            }
            updateProgress(0.85);
            
            setStatus("Installation completed successfully!");
            return true;
            
        } catch (Exception e) {
            setError("Installation failed: " + e.getMessage());
            e.printStackTrace();
            return false;
        }
    }
    
    private void updateProgress(double progress) {
        getAttribute("progress").setValue(progress);
    }
    
    private String getPyTorchInstallUrl() {
        try {
            // First check if NVIDIA GPU is available
            if (hasNvidiaGpu()) {
                setStatus("NVIDIA GPU detected. Determining CUDA version...");
                String cudaVersion = detectCudaVersion();
                
                if (cudaVersion != null) {
                    setStatus("CUDA " + cudaVersion + " detected. Installing GPU PyTorch.");
                    return getCudaPyTorchUrl(cudaVersion);
                } else {
                    // Ask user to choose CUDA version
                    setStatus("Could not auto-detect CUDA version. Asking user...");
                    cudaVersion = askUserForCudaVersion("NVIDIA GPU detected but could not determine CUDA version.");
                    if (cudaVersion != null) {
                        setStatus("Installing PyTorch for CUDA " + cudaVersion);
                        return getCudaPyTorchUrl(cudaVersion);
                    } else {
                        setStatus("User selected CPU version.");
                        return "https://download.pytorch.org/whl/cpu";
                    }
                }
            } else {
                // No GPU detected, but still ask user if they want GPU version
                setStatus("No NVIDIA GPU auto-detected. Asking user for preference...");
                String cudaVersion = askUserForCudaVersion("No NVIDIA GPU detected automatically.");
                if (cudaVersion != null) {
                    setStatus("Installing PyTorch for CUDA " + cudaVersion);
                    return getCudaPyTorchUrl(cudaVersion);
                } else {
                    setStatus("Installing CPU version of PyTorch.");
                    return "https://download.pytorch.org/whl/cpu";
                }
            }
            
        } catch (Exception e) {
            setStatus("Error detecting GPU: " + e.getMessage() + ". Asking user for preference...");
            String cudaVersion = askUserForCudaVersion("GPU detection failed.");
            if (cudaVersion != null) {
                setStatus("Installing PyTorch for CUDA " + cudaVersion);
                return getCudaPyTorchUrl(cudaVersion);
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
                        "GPU Options (much faster for image captioning):\n" +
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
    
    private boolean createVirtualEnvironment(Path venvDir) {
        try {
            String pythonCmd = getPythonCommand();
            List<String> command = new ArrayList<>();
            command.add(pythonCmd);
            command.add("-m");
            command.add("venv");
            command.add(venvDir.toString());
            
            ProcessBuilder pb = new ProcessBuilder(command);
            ModelStorage.configure(pb);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            
            // Read any error output
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                    System.out.println(line);
                }
            }
            
            boolean completed = process.waitFor(300, TimeUnit.SECONDS);
            
            if (!completed) {
                setError("Virtual environment creation timed out after 5 minutes. Please try again.");
                return false;
            }
            
            if (process.exitValue() != 0) {
                setError("Failed to create virtual environment using '" + pythonCmd + "'. Error: " + output.toString().trim() + 
                        ". Please ensure Python 3.8+ is installed and the 'venv' module is available.");
                return false;
            }
            
            return true;
            
        } catch (Exception e) {
            setError("Error creating virtual environment: " + e.getMessage() + 
                    ". Please ensure Python 3.8+ is installed and accessible from the command line.");
            return false;
        }
    }
    
    private boolean installDependencies(Path venvDir) {
        try {
            Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
            Path pipExecutable = IS_WINDOWS ? scriptsDir.resolve("pip.exe") : scriptsDir.resolve("pip");
            
            // Detect GPU and install appropriate PyTorch version
            setStatus("Detecting GPU capabilities...");
            String pytorchUrl = getPyTorchInstallUrl();
            
            setStatus("Installing PyTorch...");
            updateProgress(0.3);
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
            
            // Install transformers and other dependencies
            setStatus("Installing transformers and dependencies...");
            List<String> packages = Arrays.asList(
                "transformers",
                "Pillow",
                "accelerate",
                "bitsandbytes", 
                "sentencepiece",
                "protobuf"
            );
            
            double progressStep = 0.5 / packages.size(); // From 0.3 to 0.8 over packages
            double currentProgress = 0.3;
            
            for (String pkg : packages) {
                setStatus("Installing " + pkg + "...");
                currentProgress += progressStep;
                updateProgress(currentProgress);
                if (!runPipCommand(pipExecutable, Arrays.asList("install", pkg))) {
                    setError("Failed to install Python package: " + pkg + ". Installation cannot continue. Please check your internet connection and ensure you have sufficient disk space.");
                    return false;
                }
            }
            
            return true;
            
        } catch (Exception e) {
            setError("Error installing dependencies: " + e.getMessage() + ". Please ensure Python and pip are properly installed on your system.");
            return false;
        }
    }
    
    private boolean runPipCommand(Path pipExecutable, List<String> args) {
        try {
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
            
        } catch (Exception e) {
            setError("Error running pip command '" + String.join(" ", args) + "': " + e.getMessage());
            return false;
        }
    }
    
    private boolean setupJoyCaption(Path installDir) {
        try {
            // Create a simple Python script for JoyCaption inference
            Path scriptPath = installDir.resolve("joycaption_inference.py");
            String script = createInferenceScript();
            Files.write(scriptPath, script.getBytes());
            
            // Verify the script was created successfully
            if (!Files.exists(scriptPath)) {
                setError("Failed to create inference script at: " + scriptPath.toString() + 
                        ". Please check write permissions for the installation directory.");
                return false;
            }
            
            return true;
            
        } catch (IOException e) {
            setError("Error creating JoyCaption inference script: " + e.getMessage() + 
                    ". Please check write permissions for the installation directory: " + installDir.toString());
            return false;
        } catch (Exception e) {
            setError("Error setting up JoyCaption: " + e.getMessage());
            return false;
        }
    }
    
    private String createInferenceScript() {
        return """
import sys
import json
import torch
from PIL import Image
from transformers import AutoProcessor, LlavaForConditionalGeneration
import warnings
warnings.filterwarnings("ignore")

def main():
    if len(sys.argv) != 4:
        print(json.dumps({"error": "Usage: python joycaption_inference.py <image_path> <prompt> <model_name>"}))
        sys.exit(1)
    
    image_path = sys.argv[1]
    prompt = sys.argv[2]
    model_name = sys.argv[3]
    
    try:
        # Determine device and dtype
        device = "cuda" if torch.cuda.is_available() else "cpu"
        dtype = torch.float16 if device == "cuda" else torch.float32
        
        print(f"Using device: {device}", file=sys.stderr)
        if device == "cuda":
            print(f"GPU: {torch.cuda.get_device_name(0)}", file=sys.stderr)
            print(f"CUDA Version: {torch.version.cuda}", file=sys.stderr)
        
        # Load model and processor
        processor = AutoProcessor.from_pretrained(model_name)
        
        # Configure model loading based on available hardware
        model_kwargs = {
            "torch_dtype": dtype,
            "low_cpu_mem_usage": True
        }
        
        if device == "cuda":
            model_kwargs["device_map"] = "auto"
        
        llava_model = LlavaForConditionalGeneration.from_pretrained(
            model_name, 
            **model_kwargs
        )
        
        if device == "cpu":
            llava_model = llava_model.to(device)
            
        llava_model.eval()
        
        # Load image
        image = Image.open(image_path)
        
        # Build conversation
        convo = [
            {
                "role": "system",
                "content": "You are a helpful image captioner.",
            },
            {
                "role": "user", 
                "content": prompt,
            },
        ]
        
        # Format conversation
        convo_string = processor.apply_chat_template(convo, tokenize=False, add_generation_prompt=True)
        
        # Process inputs
        inputs = processor(text=[convo_string], images=[image], return_tensors="pt")
        
        # Move inputs to device
        if device == "cuda":
            inputs = {k: v.to(device) for k, v in inputs.items()}
            if 'pixel_values' in inputs:
                inputs['pixel_values'] = inputs['pixel_values'].to(dtype)
        
        # Generate caption
        with torch.no_grad():
            generate_ids = llava_model.generate(
                **inputs,
                max_new_tokens=512,
                do_sample=True,
                temperature=0.6,
                top_p=0.9,
                use_cache=True,
                suppress_tokens=None
            )[0]
        
        # Trim prompt and decode
        generate_ids = generate_ids[inputs['input_ids'].shape[1]:]
        caption = processor.tokenizer.decode(generate_ids, skip_special_tokens=True, clean_up_tokenization_spaces=False)
        caption = caption.strip()
        
        # Return result as JSON
        result = {"caption": caption, "success": True, "device": device}
        print(json.dumps(result))
        
    except Exception as e:
        error_result = {"error": str(e), "success": False}
        print(json.dumps(error_result))
        sys.exit(1)

if __name__ == "__main__":
    main()
""";
    }
    
    private String generateCaption(BufferedImage image, String prompt, String baseDir) throws Exception {
        try (LocalModelManager.Lease lease = LocalModelManager.get().acquireWorker(DEFAULT_MODEL, () -> null,
                () -> !getGraph().isRunning)) {
            return runCaption(image, prompt, baseDir);
        }
    }

    private String runCaption(BufferedImage image, String prompt, String baseDir) throws Exception {
        // Save image to temporary file
        Path tempImagePath = Files.createTempFile("joycaption_", ".png");
        ImageIO.write(image, "png", tempImagePath.toFile());
        
        try {
            Path installDir = Paths.get(baseDir, JOYCAPTION_DIR);
            Path venvDir = installDir.resolve(VENV_DIR);
            Path scriptsDir = IS_WINDOWS ? venvDir.resolve("Scripts") : venvDir.resolve("bin");
            Path pythonExecutable = IS_WINDOWS ? scriptsDir.resolve("python.exe") : scriptsDir.resolve("python");
            Path scriptPath = installDir.resolve("joycaption_inference.py");
            
            // Run inference
            List<String> command = Arrays.asList(
                pythonExecutable.toString(),
                scriptPath.toString(),
                tempImagePath.toString(),
                prompt,
                DEFAULT_MODEL
            );
            
            ProcessBuilder pb = new ProcessBuilder(command);
            ModelStorage.configure(pb);
            pb.redirectErrorStream(true);
            
            Process process = pb.start();
            
            // Read output
            StringBuilder output = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    output.append(line).append("\n");
                }
            }
            
            boolean completed = process.waitFor(300, TimeUnit.SECONDS); // 5 minute timeout
            
            if (!completed) {
                process.destroyForcibly();
                throw new RuntimeException("Caption generation timed out");
            }
            
            if (process.exitValue() != 0) {
                throw new RuntimeException("Caption generation failed: " + output.toString());
            }
            
            // Parse JSON response
            String jsonResponse = output.toString().trim();
            //System.out.println("JoyCaption: Response ->" + jsonResponse);
            JSONObject response = new JSONObject(getLastLine(jsonResponse));
            System.out.println("JoyCaption: Response ->" + response.toString(4));
            if (!response.getBoolean("success")) {
                throw new RuntimeException("Caption generation failed: " + response.getString("error"));
            }
            
            return response.getString("caption");
            
        } finally {
            // Clean up temporary file
            try {
                Files.deleteIfExists(tempImagePath);
            } catch (Exception e) {
                // Ignore cleanup errors
            }
        }
    }
    public static String getLastLine(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        
        // Handle different line endings: \n, \r\n, \r
        int lastIndex = Math.max(
            Math.max(text.lastIndexOf('\n'), text.lastIndexOf('\r')),
            text.lastIndexOf("\r\n")
        );
        
        if (lastIndex == -1) {
            return text; // No line breaks found
        }
        
        // Skip past the line ending character(s)
        if (lastIndex < text.length() - 1 && 
            text.charAt(lastIndex) == '\r' && 
            text.charAt(lastIndex + 1) == '\n') {
            return text.substring(lastIndex + 2);
        } else {
            return text.substring(lastIndex + 1);
        }
    }
    private String getPythonCommand() {
        // Try to find Python command
        String[] pythonCommands = {"python3", "python"};
        
        for (String cmd : pythonCommands) {
            try {
                Process process = new ProcessBuilder(cmd, "--version").start();
                if (process.waitFor(5, TimeUnit.SECONDS) && process.exitValue() == 0) {
                    // Verify it's Python 3.8+
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                        String versionLine = reader.readLine();
                        if (versionLine != null && versionLine.contains("Python 3.")) {
                            System.out.println("Found Python: " + versionLine);
                        }
                    }
                    return cmd;
                }
            } catch (Exception e) {
                // Continue trying
            }
        }
        
        // Log warning about Python not being found
        System.err.println("Warning: Could not find Python 3.x installation. Will attempt to use 'python' command.");
        return "python";
    }
    
    private void setError(String message) {
        getAttribute("caption").setValue(null);
        getAttribute("error").setValue(message);
        getAttribute("status").setValue("Error: " + message);
        getAttribute("progress").setValue(0.0);
    }
    
    private void setStatus(String message) {
        getAttribute("status").setValue(message);
        System.out.println("JoyCaption: " + message);
    }
} 