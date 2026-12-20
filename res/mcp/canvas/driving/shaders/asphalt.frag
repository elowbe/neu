uniform float halfWidth;
in vec2 st; out vec4 color;
void main(){
    float x=abs(st.x)*6./halfWidth, w=max(.005,fwidth(x));
    vec3 c=vec3(.19,.21,.26)-.04*exp(-pow(abs(x-2.6),2.));
    float dash=smoothstep(.23,.24,abs(fract(st.y/8.)-.5));
    float stripe=1.-smoothstep(.07-w,.07+w,min(abs(x-5.32),x+dash));
    c=mix(c,vec3(1.,.93,.76),stripe);
    vec3 kerb=mix(vec3(.90,.18,.12),vec3(.97),step(.5,fract(st.y/4.)));
    color=vec4(mix(c,kerb,smoothstep(5.5-w,5.5+w,x)),1.);
}
