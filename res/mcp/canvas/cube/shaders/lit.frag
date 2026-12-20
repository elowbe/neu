in vec3 vNormal;
out vec4 fragColor;
uniform vec3 uColor;
void main(){
  float light = max(dot(normalize(vNormal), normalize(vec3(0.4, 0.8, 0.6))), 0.0);
  fragColor = vec4(uColor * (0.25 + 0.75 * light), 1.0);
}
