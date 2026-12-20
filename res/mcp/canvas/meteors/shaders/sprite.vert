layout(location = 0) in vec3 position;
layout(location = 2) in vec2 uv;
layout(location = 3) in vec3 body;
layout(location = 4) in vec3 color;
uniform mat4 uProj;
out vec2 vUv;
out vec3 vColor;
void main(){
  vUv = uv;
  vColor = color;
  gl_Position = uProj * vec4(body.xy + position.xy * body.z * 2.0, 0.0, 1.0);
}
