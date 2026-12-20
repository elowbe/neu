in vec2 vUv;
in vec3 vColor;
out vec4 fragColor;
void main(){
  float d = length(vUv - 0.5) * 2.0;
  if (d > 1.0) discard;
  fragColor = vec4(vColor * (1.3 - 0.7 * d), 1.0);
}
