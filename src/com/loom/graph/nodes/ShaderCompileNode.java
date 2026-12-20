package com.loom.graph.nodes;

import com.loom.gpu.Shader;
import com.loom.GLContextManager;
import com.loom.graph.Attribute;
import com.loom.graph.Graph;
import com.loom.graph.IOState;
import com.loom.graph.Node;

public class ShaderCompileNode extends Node {
    {
        nodeDescription = "Compiles and links GLSL vertex and fragment shader source in the shared OpenGL 4 core context (GLSL 400 by default), caches programs by source pair, and returns the program ID or compiler/linker error. Use it for feed-forward image filters and effects in a processing pipeline or module (image in, image out, run on demand); for real-time or animated graphics (games, 3D, simulations, interactive shader art) use one UiCanvas with render(Gpu gpu) instead of re-running shader nodes in a loop.";
    }

    // Cache programs by exact shader sources to avoid recompilation
    private static final java.util.concurrent.ConcurrentHashMap<ShaderKey, Integer> PROGRAM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private record ShaderKey(String vertexSource, String fragmentSource) {}

    public ShaderCompileNode(Graph graph) {
        super(graph);
        addAttribute(new Attribute(this, String.class, "vertexShaderSource", IOState.INPUT, true));
        addAttribute(new Attribute(this, String.class, "fragmentShaderSource", IOState.INPUT, true));
        addAttribute(new Attribute(this, Integer.class, "program", IOState.OUTPUT, false));
        addAttribute(new Attribute(this, String.class, "error", IOState.OUTPUT, false));
    }

    @Override
    public void execute() {
        String vertexSource = getAttributeValueAs("vertexShaderSource", String.class);
        String fragmentSource = getAttributeValueAs("fragmentShaderSource", String.class);

        if (vertexSource == null || fragmentSource == null) {
            setAttributeValue("error", "Shader source is null");
            setAttributeValue("program", null);
            return;
        }

        try {
            // Try cache first; compile and cache on miss
            ShaderKey key = new ShaderKey(vertexSource, fragmentSource);
            int program = PROGRAM_CACHE.computeIfAbsent(key, k -> compileProgram(vertexSource, fragmentSource));
            setAttributeValue("program", program);
            setAttributeValue("error", null);
        } catch (Exception e) {
            setAttributeValue("error", e.getMessage());
            setAttributeValue("program", null);
        }
    }

    private static int compileProgram(String vertexSource, String fragmentSource) {
        // Ensure we have a valid OpenGL context for this thread
        GLContextManager.ensureContext();

        return Shader.link(vertexSource, fragmentSource);
    }
}
