package com.loom.graph.nodes;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

/**
 * A node that converts GLB (GL Transmission Format Binary) files to FBX (Filmbox) format.
 * 
 * This node uses Blender's command-line interface to perform the conversion, as FBX is a
 * complex proprietary format. Blender must be installed and accessible via the system PATH
 * or specified via the blenderPath input.
 * 
 * Supported Blender versions: 2.80+
 * 
 * Mixamo Compatibility: This node exports FBX files with "embed media" enabled by default,
 * which is required for Mixamo uploads. Set embedTextures=true (default) to ensure textures
 * are included in the FBX file.
 */
public class GlbToFbxNode extends Node {
    {
        nodeDescription = "Runs Blender in the background to convert a GLB file to FBX, with texture embedding, modifiers, animation export, axis, scale, and timeout options. Returns the exported file/path, process log, and success flag.";
    }


    public GlbToFbxNode(Graph graph) {
        super(graph);
        category = "3d";

        // Input attributes
        addAttribute(new Attribute(this, String.class, "glbFilePath", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "outputPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "blenderPath", IOState.INPUT, false));
        addAttribute(new Attribute(this, Long.class, "timeoutSeconds", IOState.INPUT, false));
        
        // FBX export options
        addAttribute(new Attribute(this, Boolean.class, "embedTextures", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "applyModifiers", IOState.INPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "exportAnimations", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "axisForward", IOState.INPUT, false));
        addAttribute(new Attribute(this, String.class, "axisUp", IOState.INPUT, false));
        addAttribute(new Attribute(this, Double.class, "globalScale", IOState.INPUT, false));

        // Output attributes
        addAttribute(new Attribute(this, File.class, "fbxFile", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "fbxPath", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "log", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, Boolean.class, "success", IOState.OUTPUT, false));

        // Set defaults
        setAttribute("timeoutSeconds", 300L); // 5 minutes default
        setAttribute("embedTextures", true);
        setAttribute("applyModifiers", true);
        setAttribute("exportAnimations", true);
        setAttribute("axisForward", "-Z");
        setAttribute("axisUp", "Y");
        setAttribute("globalScale", 1.0);
    }

    @Override
    public void execute() {
        try {
            // Get input values
            String glbFilePath = getAttributeValueAs("glbFilePath", String.class);
            String outputPath = getAttributeValueAs("outputPath", String.class);
            String blenderPath = getAttributeValueAs("blenderPath", String.class);
            Long timeoutSeconds = getAttributeValueAs("timeoutSeconds", Long.class);
            
            Boolean embedTextures = getAttributeValueAs("embedTextures", Boolean.class);
            Boolean applyModifiers = getAttributeValueAs("applyModifiers", Boolean.class);
            Boolean exportAnimations = getAttributeValueAs("exportAnimations", Boolean.class);
            String axisForward = getAttributeValueAs("axisForward", String.class);
            String axisUp = getAttributeValueAs("axisUp", String.class);
            Double globalScale = getAttributeValueAs("globalScale", Double.class);

            // Validate required input
            if (glbFilePath == null || glbFilePath.trim().isEmpty()) {
                setAttribute("error", "GLB file path is required");
                setAttribute("success", false);
                return;
            }

            File glbFile = new File(glbFilePath);
            if (!glbFile.exists()) {
                setAttribute("error", "GLB file not found: " + glbFilePath);
                setAttribute("success", false);
                return;
            }

            // Set defaults
            if (timeoutSeconds == null || timeoutSeconds <= 0) timeoutSeconds = 300L;
            if (embedTextures == null) embedTextures = true;
            if (applyModifiers == null) applyModifiers = true;
            if (exportAnimations == null) exportAnimations = true;
            if (axisForward == null || axisForward.isEmpty()) axisForward = "-Z";
            if (axisUp == null || axisUp.isEmpty()) axisUp = "Y";
            if (globalScale == null || globalScale <= 0) globalScale = 1.0;

            // Determine output path
            if (outputPath == null || outputPath.trim().isEmpty()) {
                outputPath = glbFilePath.replaceAll("(?i)\\.glb$", ".fbx");
                if (outputPath.equals(glbFilePath)) {
                    outputPath = glbFilePath + ".fbx";
                }
            } else if (!outputPath.toLowerCase().endsWith(".fbx")) {
                outputPath = outputPath + ".fbx";
            }

            File outputFile = new File(outputPath);
            outputFile.getParentFile().mkdirs();

            // Find Blender executable
            String blenderExecutable = findBlenderExecutable(blenderPath);
            if (blenderExecutable == null) {
                setAttribute("error", "Blender not found. Please install Blender or specify the blenderPath.");
                setAttribute("success", false);
                return;
            }

            // Create the Python conversion script
            String pythonScript = createConversionScript(
                glbFile.getAbsolutePath(),
                outputFile.getAbsolutePath(),
                embedTextures,
                applyModifiers,
                exportAnimations,
                axisForward,
                axisUp,
                globalScale
            );

            // Create temporary script file
            File scriptFile = File.createTempFile("glb_to_fbx_", ".py");
            scriptFile.deleteOnExit();
            try (PrintWriter writer = new PrintWriter(new FileOutputStream(scriptFile), false, StandardCharsets.UTF_8)) {
                writer.print(pythonScript);
            }

            // Execute Blender
            String result = executeBlender(blenderExecutable, scriptFile.getAbsolutePath(), timeoutSeconds);

            // Check if output file was created
            if (outputFile.exists() && outputFile.length() > 0) {
                setAttribute("fbxFile", outputFile);
                setAttribute("fbxPath", outputFile.getAbsolutePath());
                setAttribute("success", true);
                setAttribute("log", result);
            } else {
                setAttribute("error", "Conversion failed. Blender output:\n" + result);
                setAttribute("success", false);
                setAttribute("log", result);
            }

            // Cleanup
            scriptFile.delete();

        } catch (Exception e) {
            setAttribute("error", "Conversion failed: " + e.getMessage());
            setAttribute("success", false);
            e.printStackTrace();
        }
    }

    /**
     * Finds the Blender executable on the system.
     */
    private String findBlenderExecutable(String customPath) {
        // Check custom path first
        if (customPath != null && !customPath.trim().isEmpty()) {
            File customFile = new File(customPath);
            if (customFile.exists() && customFile.canExecute()) {
                return customPath;
            }
            // Maybe it's a directory containing blender
            File blenderInDir = new File(customPath, isWindows() ? "blender.exe" : "blender");
            if (blenderInDir.exists() && blenderInDir.canExecute()) {
                return blenderInDir.getAbsolutePath();
            }
        }

        // Check common installation paths
        List<String> searchPaths = new ArrayList<>();
        
        if (isWindows()) {
            searchPaths.add("blender.exe"); // In PATH
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 4.2\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 4.1\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 4.0\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 3.6\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 3.5\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 3.4\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 3.3\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 3.0\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 2.93\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 2.92\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 2.91\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 2.90\\blender.exe");
            searchPaths.add("C:\\Program Files\\Blender Foundation\\Blender 2.83\\blender.exe");
            searchPaths.add("C:\\Program Files (x86)\\Blender Foundation\\Blender\\blender.exe");
        } else if (isMac()) {
            searchPaths.add("blender"); // In PATH
            searchPaths.add("/Applications/Blender.app/Contents/MacOS/Blender");
            searchPaths.add("/Applications/Blender/Blender.app/Contents/MacOS/Blender");
        } else {
            // Linux
            searchPaths.add("blender"); // In PATH
            searchPaths.add("/usr/bin/blender");
            searchPaths.add("/usr/local/bin/blender");
            searchPaths.add("/snap/bin/blender");
            searchPaths.add(System.getProperty("user.home") + "/blender/blender");
        }

        // Try each path
        for (String path : searchPaths) {
            if (path.equals("blender") || path.equals("blender.exe")) {
                // Check if blender is in PATH
                if (isCommandAvailable(path)) {
                    return path;
                }
            } else {
                File file = new File(path);
                if (file.exists() && file.canExecute()) {
                    return path;
                }
            }
        }

        return null;
    }

    /**
     * Checks if a command is available in the system PATH.
     */
    private boolean isCommandAvailable(String command) {
        try {
            ProcessBuilder pb;
            if (isWindows()) {
                pb = new ProcessBuilder("where", command);
            } else {
                pb = new ProcessBuilder("which", command);
            }
            pb.redirectErrorStream(true);
            Process process = pb.start();
            int exitCode = process.waitFor();
            return exitCode == 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Creates the Python script for Blender to execute the conversion.
     */
    private String createConversionScript(String inputPath, String outputPath, 
            boolean embedTextures, boolean applyModifiers, boolean exportAnimations,
            String axisForward, String axisUp, double globalScale) {
        
        // Escape paths for Python
        inputPath = inputPath.replace("\\", "\\\\");
        outputPath = outputPath.replace("\\", "\\\\");
        
        StringBuilder script = new StringBuilder();
        script.append("import bpy\n");
        script.append("import sys\n");
        script.append("import os\n\n");
        
        script.append("# Clear existing objects\n");
        script.append("bpy.ops.object.select_all(action='SELECT')\n");
        script.append("bpy.ops.object.delete(use_global=False)\n\n");
        
        script.append("# Also clear orphan data\n");
        script.append("for block in bpy.data.meshes:\n");
        script.append("    if block.users == 0:\n");
        script.append("        bpy.data.meshes.remove(block)\n");
        script.append("for block in bpy.data.materials:\n");
        script.append("    if block.users == 0:\n");
        script.append("        bpy.data.materials.remove(block)\n");
        script.append("for block in bpy.data.images:\n");
        script.append("    if block.users == 0:\n");
        script.append("        bpy.data.images.remove(block)\n\n");
        
        script.append("# Import GLB file\n");
        script.append("try:\n");
        script.append("    bpy.ops.import_scene.gltf(filepath=\"").append(inputPath).append("\")\n");
        script.append("    print(\"GLB imported successfully\")\n");
        script.append("except Exception as e:\n");
        script.append("    print(f\"Error importing GLB: {e}\")\n");
        script.append("    sys.exit(1)\n\n");
        
        script.append("# Process all images/textures to ensure they're available for FBX export\n");
        script.append("print(f\"Found {len(bpy.data.images)} images\")\n");
        script.append("output_path = r\"").append(outputPath).append("\"\n");
        script.append("output_dir = os.path.dirname(output_path)\n");
        script.append("if not output_dir:\n");
        script.append("    output_dir = os.getcwd()\n");
        script.append("texture_dir = os.path.join(output_dir, \"textures\")\n");
        script.append("os.makedirs(texture_dir, exist_ok=True)\n\n");
        
        script.append("# Save all textures to disk so FBX exporter can access them\n");
        script.append("for img in bpy.data.images:\n");
        script.append("    if img.name not in ('Render Result', 'Viewer Node') and img.size[0] > 0 and img.size[1] > 0:\n");
        script.append("        try:\n");
        script.append("            # First, unpack if packed\n");
        script.append("            if img.packed_file:\n");
        script.append("                img.unpack(method='USE_ORIGINAL')\n");
        script.append("                print(f\"Unpacked image: {img.name}\")\n");
        script.append("            \n");
        script.append("            # Check if image has a valid file path\n");
        script.append("            abs_path = bpy.path.abspath(img.filepath) if img.filepath else None\n");
        script.append("            if abs_path and os.path.exists(abs_path):\n");
        script.append("                # Image already has a valid file path, make it absolute\n");
        script.append("                img.filepath = abs_path\n");
        script.append("                print(f\"Image {img.name} has filepath: {abs_path}\")\n");
        script.append("            else:\n");
        script.append("                # Save image from memory to disk\n");
        script.append("                # Clean filename (remove invalid characters)\n");
        script.append("                safe_name = \"\".join(c for c in img.name if c.isalnum() or c in (' ', '-', '_', '.')).rstrip()\n");
        script.append("                if not safe_name:\n");
        script.append("                    safe_name = \"texture\"\n");
        script.append("                texture_path = os.path.join(texture_dir, safe_name + \".png\")\n");
        script.append("                # Save the image\n");
        script.append("                img.save_render(texture_path)\n");
        script.append("                img.filepath = texture_path\n");
        script.append("                print(f\"Saved image to disk: {texture_path}\")\n");
        script.append("            \n");
        script.append("            # Ensure filepath is absolute\n");
        script.append("            if img.filepath and not os.path.isabs(img.filepath):\n");
        script.append("                img.filepath = bpy.path.abspath(img.filepath)\n");
        script.append("        except Exception as e:\n");
        script.append("            print(f\"Warning: Could not process image {img.name}: {e}\")\n\n");
        
        script.append("# Verify all materials have proper texture references\n");
        script.append("print(f\"Found {len(bpy.data.materials)} materials\")\n");
        script.append("for mat in bpy.data.materials:\n");
        script.append("    if mat.use_nodes:\n");
        script.append("        for node in mat.node_tree.nodes:\n");
        script.append("            if node.type == 'TEX_IMAGE' and node.image:\n");
        script.append("                img = node.image\n");
        script.append("                print(f\"Material {mat.name} has texture: {img.name}\")\n");
        script.append("                # Ensure texture has absolute file path\n");
        script.append("                if img.filepath:\n");
        script.append("                    abs_path = bpy.path.abspath(img.filepath)\n");
        script.append("                    if os.path.exists(abs_path):\n");
        script.append("                        img.filepath = abs_path\n");
        script.append("                        print(f\"  Texture path verified: {abs_path}\")\n");
        script.append("                    else:\n");
        script.append("                        print(f\"  Warning: Texture file not found: {abs_path}\")\n");
        script.append("                else:\n");
        script.append("                    print(f\"  Warning: Texture {img.name} has no filepath\")\n\n");
        
        script.append("# Select all imported objects\n");
        script.append("bpy.ops.object.select_all(action='SELECT')\n\n");
        
        script.append("# Export to FBX\n");
        script.append("try:\n");
        script.append("    bpy.ops.export_scene.fbx(\n");
        script.append("        filepath=\"").append(outputPath).append("\",\n");
        script.append("        use_selection=False,\n");
        script.append("        use_visible=False,\n");
        script.append("        use_active_collection=False,\n");
        script.append("        global_scale=").append(globalScale).append(",\n");
        script.append("        apply_unit_scale=True,\n");
        script.append("        apply_scale_options='FBX_SCALE_NONE',\n");
        script.append("        axis_forward='").append(axisForward).append("',\n");
        script.append("        axis_up='").append(axisUp).append("',\n");
        script.append("        object_types={'ARMATURE', 'CAMERA', 'EMPTY', 'LIGHT', 'MESH', 'OTHER'},\n");
        script.append("        use_mesh_modifiers=").append(applyModifiers ? "True" : "False").append(",\n");
        script.append("        use_mesh_modifiers_render=").append(applyModifiers ? "True" : "False").append(",\n");
        script.append("        mesh_smooth_type='OFF',\n");
        script.append("        use_subsurf=False,\n");
        script.append("        use_mesh_edges=False,\n");
        script.append("        use_tspace=True,\n");  // Enable tangent space for proper normal maps
        script.append("        use_triangles=False,\n");
        script.append("        use_custom_props=False,\n");
        script.append("        add_leaf_bones=True,\n");
        script.append("        primary_bone_axis='Y',\n");
        script.append("        secondary_bone_axis='X',\n");
        script.append("        use_armature_deform_only=False,\n");
        script.append("        armature_nodetype='NULL',\n");
        script.append("        bake_anim=").append(exportAnimations ? "True" : "False").append(",\n");
        script.append("        bake_anim_use_all_bones=").append(exportAnimations ? "True" : "False").append(",\n");
        script.append("        bake_anim_use_nla_strips=").append(exportAnimations ? "True" : "False").append(",\n");
        script.append("        bake_anim_use_all_actions=").append(exportAnimations ? "True" : "False").append(",\n");
        script.append("        bake_anim_force_startend_keying=True,\n");
        script.append("        bake_anim_step=1.0,\n");
        script.append("        bake_anim_simplify_factor=1.0,\n");
        script.append("        path_mode='AUTO',\n");  // AUTO mode works best with embed_textures
        script.append("        embed_textures=").append(embedTextures ? "True" : "False").append(",\n");
        script.append("        batch_mode='OFF',\n");
        script.append("        use_batch_own_dir=True\n");
        script.append("    )\n");
        script.append("    print(\"FBX exported successfully\")\n");
        script.append("except Exception as e:\n");
        script.append("    print(f\"Error exporting FBX: {e}\")\n");
        script.append("    sys.exit(1)\n\n");
        
        script.append("print(\"Conversion complete\")\n");
        script.append("print(f\"Output file: ").append(outputPath).append("\")\n");
        
        return script.toString();
    }

    /**
     * Executes Blender with the conversion script.
     */
    private String executeBlender(String blenderPath, String scriptPath, long timeoutSeconds) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(blenderPath);
        command.add("--background");
        command.add("--python");
        command.add(scriptPath);

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        
        Process process = pb.start();
        
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }

        boolean completed = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
        if (!completed) {
            process.destroyForcibly();
            output.append("\nProcess timed out after ").append(timeoutSeconds).append(" seconds");
        }

        return output.toString();
    }

    private boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    private boolean isMac() {
        return System.getProperty("os.name").toLowerCase().contains("mac");
    }
}

