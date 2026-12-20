in vec2 uv;
out vec4 fragColor;
uniform sampler2D uImage;
uniform bool uHasImage;
uniform vec4 uMouse;
uniform vec2 uResolution;
uniform float uRadius;
uniform float uStrength;
void main(){
  vec2 m = uMouse.xy / uResolution;
  vec2 d = uv - m;
  float r = length(d * vec2(uResolution.x / uResolution.y, 1.0));
  float k = smoothstep(uRadius, 0.0, r);
  vec2 p = m + d * (1.0 - uStrength * k * k);
  vec3 checker = vec3(0.35 + 0.3 * step(0.0, sin(p.x * 60.0) * sin(p.y * 45.0)));
  fragColor = vec4(uHasImage ? texture(uImage, p).rgb : checker, 1.0);
}
