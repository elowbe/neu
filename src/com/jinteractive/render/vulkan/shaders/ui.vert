#version 450
// JInteractive Vulkan 2D renderer: every primitive is a textured, colored triangle.
// Positions arrive in framebuffer pixels (device space, y down).
layout(location = 0) in vec2 inPos;
layout(location = 1) in vec2 inUV;
layout(location = 2) in vec4 inColor; // premultiplied

layout(push_constant) uniform Push {
    vec2 invHalfViewport; // 2 / framebuffer size
    int flags;
    int pad;
} pc;

layout(location = 0) out vec2 vUV;
layout(location = 1) out vec4 vColor;

void main() {
    vUV = inUV;
    vColor = inColor;
    gl_Position = vec4(inPos * pc.invHalfViewport - 1.0, 0.0, 1.0);
}
