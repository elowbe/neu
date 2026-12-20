in float y; out vec4 color;
void main(){
    color=vec4(abs(y-.24)<.11 ? vec3(.08,.07,.12) : vec3(.98,.93,.87),1);
}
