in vec2 uv; out vec4 color; uniform float yaw;
void main(){
    float a=uv.x*6.+yaw*4.;
    vec3 c=mix(vec3(1.,.80,.59),vec3(.13,.48,.79),smoothstep(.64,1.08,uv.y));
    for(int i=0;i<3;i++){
        float p=a+2.4*float(i);
        float h=.841-.04*float(i)+.04*sin(p)+.025*sin(3.2*p)+.008*sin(9.*p)+.004*sin(24.*p)+.0015*sin(72.*p);
        c=mix(c,vec3(.65,.60,.63)-vec3(.19,.12,.105)*float(i),smoothstep(-.002,.002,h-uv.y));
    }
    color=vec4(c,1.);
}
