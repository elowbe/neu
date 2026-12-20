in vec2 uv;
out vec4 fragColor;
uniform sampler2D uState;
uniform vec4 uMouse;
uniform vec2 uResolution;
uniform vec2 uScreen;
void main(){
  vec2 px = 1.0 / uResolution;
  float n = 0.0;
  for (int y = -1; y <= 1; y++)
    for (int x = -1; x <= 1; x++)
      if (x != 0 || y != 0) n += step(0.5, texture(uState, fract(uv + vec2(x, y) * px)).r);
  vec4 me = texture(uState, uv);
  float alive = (n == 3.0 || (me.r > 0.5 && n == 2.0)) ? 1.0 : 0.0;
  vec2 mouse = uMouse.xy / uScreen;
  if (uMouse.z > 0.5 && distance(uv * uResolution, mouse * uResolution) < 3.0) alive = 1.0;
  float trail = max(alive, me.g * 0.95);
  fragColor = vec4(alive, trail, 0.0, 1.0);
}
