layout(location = 0) in vec3 position;
layout(location = 1) in vec3 normal;
uniform mat4 uMvp;
uniform mat4 uModel;
out vec3 vNormal;
void main(){
  vNormal = mat3(uModel) * normal;
  gl_Position = uMvp * vec4(position, 1.0);
}
