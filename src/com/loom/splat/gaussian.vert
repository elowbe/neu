#version 400 core
uniform samplerBuffer splats;
uniform isamplerBuffer order;
uniform mat3 rotation;
uniform vec2 viewport;
uniform vec3 translation;
uniform vec2 focal;
uniform vec2 principal;
out vec2 gaussian;
out vec4 color;
float value(int base, int k) { vec4 v=texelFetch(splats,base+k/4); return v[k%4]; }
vec3 coefficient(int base, int k) { int i=12+3*k; return vec3(value(base,i),value(base,i+1),value(base,i+2)); }
void main() {
    int base=texelFetch(order,gl_InstanceID).r*15;
    vec4 center=texelFetch(splats,base);
    vec4 a=texelFetch(splats,base+1);
    vec4 b=texelFetch(splats,base+2);
    vec3 p=rotation*center.xyz+translation;
    float depth=-p.z;
    if(depth<0.0001) { gl_Position=vec4(2,2,2,1); gaussian=vec2(0); color=vec4(0); return; }
    mat3 covariance=mat3(a.x,a.w,b.x, a.w,a.y,b.y, b.x,b.y,a.z);
    covariance=rotation*covariance*transpose(rotation);
    // Bound the perspective Jacobian outside the frustum, as in the trainer.
    // Otherwise offscreen background splats near the camera become screen-wide streaks.
    vec2 slope=clamp(p.xy/depth,(-0.65*viewport-principal)/focal,(0.65*viewport-principal)/focal);
    vec3 jx=vec3(focal.x/depth,0,focal.x*slope.x/depth);
    vec3 jy=vec3(0,focal.y/depth,focal.y*slope.y/depth);
    float xx=dot(jx,covariance*jx)+0.3;
    float yy=dot(jy,covariance*jy)+0.3;
    float xy=dot(jx,covariance*jy);
    float mid=0.5*(xx+yy), delta=length(vec2(0.5*(xx-yy),xy));
    float l1=max(mid+delta,0.3), l2=max(mid-delta,0.3);
    vec2 axis=abs(xy)>0.00001 ? normalize(vec2(xy,l1-xx)) : (xx>=yy?vec2(1,0):vec2(0,1));
    vec2 corners[4]=vec2[4](vec2(-1,-1),vec2(1,-1),vec2(-1,1),vec2(1,1));
    gaussian=corners[gl_VertexID]*3.0;
    vec2 offset=gaussian.x*sqrt(l1)*axis+gaussian.y*sqrt(l2)*vec2(-axis.y,axis.x);
    vec2 projected=p.xy*focal/depth+principal;
    gl_Position=vec4(2.0*(projected+offset)/viewport,0,1);
    // Real spherical harmonics in the standard 3DGS PLY channel-major convention.
    vec3 dir=normalize(center.xyz+transpose(rotation)*translation);
    float x=dir.x,y=dir.y,z=dir.z;
    vec3 rgb=0.5+0.2820947918*coefficient(base,0);
    rgb+=0.4886025119*(-y*coefficient(base,1)+z*coefficient(base,2)-x*coefficient(base,3));
    rgb+=1.0925484306*x*y*coefficient(base,4)-1.0925484306*y*z*coefficient(base,5);
    rgb+=0.3153915653*(2*z*z-x*x-y*y)*coefficient(base,6)-1.0925484306*x*z*coefficient(base,7);
    rgb+=0.5462742153*(x*x-y*y)*coefficient(base,8);
    rgb+=-0.5900435899*y*(3*x*x-y*y)*coefficient(base,9)+2.8906114426*x*y*z*coefficient(base,10);
    rgb+=-0.4570457995*y*(4*z*z-x*x-y*y)*coefficient(base,11)+0.3731763326*z*(2*z*z-3*x*x-3*y*y)*coefficient(base,12);
    rgb+=-0.4570457995*x*(4*z*z-x*x-y*y)*coefficient(base,13)+1.4453057213*z*(x*x-y*y)*coefficient(base,14);
    rgb+=-0.5900435899*x*(x*x-3*y*y)*coefficient(base,15);
    color=vec4(max(rgb,vec3(0)),center.w);
}
