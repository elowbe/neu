# GLB Renderer Documentation

## Overview

The GLB Renderer is a new GPU-accelerated 3D model renderer that supports textured GLB (glTF Binary) files. It extends the existing OBJ renderer with full texture support, modern 3D model capabilities, and enhanced rendering features.

## Key Features

### 🎨 **Texture Support**
- Full texture mapping with bilinear filtering
- Embedded texture support from GLB files
- Data URI texture loading
- Multiple texture per model support
- Texture enable/disable toggle

### ⚡ **GPU Acceleration**
- OpenCL-based rendering for high performance
- Parallel triangle rasterization
- Hardware-accelerated texture sampling
- Optimized depth buffer management

### 🔧 **Advanced Rendering**
- Configurable lighting and shading
- Backface culling support
- Z-fighting prevention with adaptive bias
- Real-time rotation and interaction
- Smooth bilinear texture filtering

### 📁 **File Format Support**
- GLB (glTF Binary) format parsing
- JSON metadata extraction
- Binary data chunk processing
- Fallback support for missing textures

## Classes

### `GlbRendererDisplay`
Main display class that handles GLB file parsing, texture loading, and OpenCL rendering.

**Key Methods:**
```java
// File loading
void loadGlbFile(String filePath)
void loadGlbData(byte[] data)

// Rendering controls
void setShading(boolean enabled)
void setTexturesEnabled(boolean enabled)
void setBackfaceCulling(boolean enabled)
void setRotation(float x, float y, float z)
void setZFightingBias(float bias)

// State queries
boolean isShading()
boolean isTexturesEnabled()
float[] getRotation()
```

### `UiGlbRendererNode`
Node class for graph-based rendering workflows.

**Input Attributes:**
- `glb-file-path` (String) - Path to GLB file
- `glb-data` (byte[]) - Binary GLB data
- `width`, `height` (Number) - Render dimensions
- `rotation-x/y/z` (Number) - Model rotation
- `enable-shading` (Boolean) - Lighting toggle
- `enable-backface-culling` (Boolean) - Culling toggle
- `enable-textures` (Boolean) - Texture toggle
- `z-fighting-bias` (Number) - Depth bias

**Output Attributes:**
- `current-rotation-x/y/z` (Number) - Current rotation state
- `current-glb-path` (String) - Loaded file path
- `triangle-count` (Number) - Model statistics
- `vertex-count` (Number) - Model statistics
- `texture-count` (Number) - Texture count

## Usage Examples

### Basic Usage
```java
// Create renderer
GraphicsPanel panel = uiPanel.getGraphicsPanel();
GlbRendererDisplay renderer = new GlbRendererDisplay(panel, 800, 600);

// Load GLB file
renderer.loadGlbFile("model.glb");

// Configure rendering
renderer.setShading(true);
renderer.setTexturesEnabled(true);
renderer.setBackfaceCulling(true);

// Add to display
panel.addDisplay(renderer);
```

### Node Usage
```java
// Create node in graph
UiGlbRendererNode node = new UiGlbRendererNode(graph);

// Set input values
node.setAttributeValue("glb-file-path", "assets/model.glb");
node.setAttributeValue("width", 1024);
node.setAttributeValue("height", 768);
node.setAttributeValue("enable-shading", true);

// Execute
node.execute();
```

### File Loading Example
```java
// Load from file path
renderer.loadGlbFile("/path/to/model.glb");

// Load from binary data
byte[] glbData = Files.readAllBytes(Paths.get("model.glb"));
renderer.loadGlbData(glbData);

// Use default textured cube (no file needed)
GlbRendererDisplay renderer = new GlbRendererDisplay(panel, 800, 600);
// Default checker-textured cube is automatically loaded
```

## GLB Format Support

### Supported Features
- ✅ Mesh geometry (vertices, faces, indices)
- ✅ Texture coordinates (UV mapping)
- ✅ Embedded textures (PNG, JPEG)
- ✅ Data URI textures
- ✅ Multiple meshes
- ✅ Binary data chunks
- ✅ glTF 2.0 specification

### Limitations
- ❌ Animations (future feature)
- ❌ Multiple materials per mesh
- ❌ Normal maps
- ❌ External texture files
- ❌ Morph targets
- ❌ Skinning/bones

### File Structure
```
GLB File Structure:
├── Header (12 bytes)
│   ├── Magic: "glTF"
│   ├── Version: 2
│   └── Length: Total file size
├── JSON Chunk
│   ├── Length: JSON size
│   ├── Type: "JSON"
│   └── Data: glTF metadata
└── Binary Chunk (optional)
    ├── Length: Binary size
    ├── Type: "BIN\0"
    └── Data: Buffers, textures, etc.
```

## Interactive Controls

### Mouse Controls
- **Drag** - Rotate model in 3D space
- **Hover** - Show hand cursor when interactive

### Keyboard Controls
- **S** - Toggle shading on/off
- **C** - Toggle backface culling
- **T** - Toggle texture rendering
- **R** - Reset rotation to default
- **D** - Print debug information
- **+/-** - Adjust Z-fighting bias
- **1/2** - Switch focus (in comparison examples)
- **I** - Show information dialog
- **H** - Show help dialog

## Performance Considerations

### Optimization Tips
1. **Texture Size**: Keep textures reasonably sized (512x512 or 1024x1024)
2. **Triangle Count**: Complex models may impact performance
3. **Z-Fighting**: Adjust bias if depth fighting occurs
4. **GPU Memory**: Large textures consume GPU memory

### Benchmarks
- **Default Cube**: ~12 triangles, 8 vertices - 60+ FPS
- **Medium Model**: ~1000 triangles - 30-60 FPS
- **Complex Model**: ~10000+ triangles - Variable performance

## Comparison: GLB vs OBJ

| Feature | GLB Renderer | OBJ Renderer |
|---------|--------------|--------------|
| **Textures** | ✅ Full support | ❌ No support |
| **Materials** | ✅ Basic support | ❌ No support |
| **File Size** | ✅ Compact binary | ❌ Large text |
| **Loading Speed** | ✅ Fast binary parsing | ⚠️ Slower text parsing |
| **Industry Standard** | ✅ Modern standard | ⚠️ Legacy format |
| **Tool Support** | ✅ Blender, etc. | ✅ Universal |
| **Vertex Colors** | ❌ Not supported | ✅ Supported |
| **Simplicity** | ⚠️ Complex format | ✅ Simple text |

## Error Handling

### Common Issues
1. **Invalid GLB File**: Check magic number and format
2. **Missing Textures**: Pink placeholder texture shown
3. **Large Files**: May cause memory issues
4. **Corrupted Data**: Fallback to default model

### Debug Information
Use the 'D' key or `printGlbDebugInfo()` method to get:
- Model statistics (vertices, triangles, textures)
- Texture dimensions
- Rendering settings
- Model bounds and scale

## Build

Build with JDK 21 and `mvn clean verify` from the repository root. Maven supplies JOCL.
This renderer requires a working OpenCL runtime. Call `destroy()` on the display when disposing of it
to release its OpenCL resources.

### Creating GLB Files
Use tools like Blender to export GLB files:
1. Create/import your 3D model
2. Add textures and materials
3. Export as glTF 2.0 Binary (.glb)
4. Load in the GLB renderer

## Troubleshooting

### Common Problems
1. **Black Screen**: Check OpenCL support and drivers
2. **No Textures**: Verify GLB file contains embedded textures
3. **Performance Issues**: Reduce model complexity or texture size
4. **File Not Loading**: Check file path and format validity

### Debug Steps
1. Enable debug output with 'D' key
2. Check console for error messages
3. Verify GLB file with external viewer
4. Test with default model first

---

*For more information, see the example files and source code documentation.* 