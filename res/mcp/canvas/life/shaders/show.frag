in vec2 uv;
out vec4 fragColor;
uniform sampler2D uState;
void main(){
  vec4 s = texture(uState, uv);
  vec3 trail = vec3(0.1, 0.3, 0.8) * s.g;
  fragColor = vec4(mix(trail, vec3(0.9, 1.0, 0.6), s.r), 1.0);
}
