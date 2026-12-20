#version 400 core
in vec2 gaussian;
in vec4 color;
out vec4 fragment;
void main() {
    float radius=dot(gaussian,gaussian);
    if(radius>9.0) discard;
    float alpha=min(0.99,color.a*exp(-0.5*radius));
    if(alpha<1.0/255.0) discard;
    fragment=vec4(color.rgb,alpha);
}
