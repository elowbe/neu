#version 450
layout(set = 0, binding = 0) uniform sampler2D tex;

layout(push_constant) uniform Push {
    vec2 invHalfViewport;
    int flags; // bit 0: texture already premultiplied
    int pad;
} pc;

layout(location = 0) in vec2 vUV;
layout(location = 1) in vec4 vColor;
layout(location = 0) out vec4 outColor;

void main() {
    vec4 t = texture(tex, vUV);
    if ((pc.flags & 1) == 0) {
        t.rgb *= t.a;
    }
    outColor = t * vColor;
}
