layout(location=0) in vec3 p; layout(location=3) in vec2 xz;
uniform mat4 mvp; out float y;
void main(){
    y=p.y;
    gl_Position=mvp*vec4(vec3(xz.x,.45,xz.y)+p*vec3(.14,.93,.14),1);
}
