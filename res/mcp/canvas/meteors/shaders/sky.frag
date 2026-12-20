in vec2 uv;
out vec4 fragColor;
uniform float uTime;
float hash(vec2 p){ return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
void main(){
  vec2 cell = floor((gl_FragCoord.xy + vec2(0.0, uTime * 60.0)) / 3.0);
  float star = step(0.996, hash(cell));
  fragColor = vec4(mix(vec3(0.01, 0.02, 0.06), vec3(0.06, 0.02, 0.1), uv.y) + star, 1.0);
}
