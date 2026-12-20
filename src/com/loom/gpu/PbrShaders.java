package com.loom.gpu;

/** GLSL 400 sources for {@link Pbr}. Environments are equirectangular, +Y up, linear HDR. */
final class PbrShaders {
	private PbrShaders() {
	}

	/** Constants, equirectangular mapping and low-discrepancy samples, shared by the fragment shaders. */
	static final String COMMON = """
			const float PI = 3.14159265359;
			vec2 dirToUv(vec3 d) {
			    return vec2(atan(d.z, d.x) * 0.15915494 + 0.5, asin(clamp(d.y, -1.0, 1.0)) * 0.31830989 + 0.5);
			}
			vec3 uvToDir(vec2 uv) {
			    float phi = (uv.x - 0.5) * 2.0 * PI, theta = (uv.y - 0.5) * PI;
			    return vec3(cos(theta) * cos(phi), sin(theta), cos(theta) * sin(phi));
			}
			vec3 rotateY(vec3 d, float a) {
			    float c = cos(a), s = sin(a);
			    return vec3(c * d.x - s * d.z, d.y, s * d.x + c * d.z);
			}
			float radicalInverse(uint bits) {
			    bits = (bits << 16u) | (bits >> 16u);
			    bits = ((bits & 0x55555555u) << 1u) | ((bits & 0xAAAAAAAAu) >> 1u);
			    bits = ((bits & 0x33333333u) << 2u) | ((bits & 0xCCCCCCCCu) >> 2u);
			    bits = ((bits & 0x0F0F0F0Fu) << 4u) | ((bits & 0xF0F0F0F0u) >> 4u);
			    bits = ((bits & 0x00FF00FFu) << 8u) | ((bits & 0xFF00FF00u) >> 8u);
			    return float(bits) * 2.3283064365386963e-10;
			}
			vec2 hammersley(uint i, uint n) {
			    return vec2(float(i) / float(n), radicalInverse(i));
			}
			float ign(vec2 p) {
			    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
			}
			void basis(vec3 n, out vec3 t, out vec3 b) {
			    vec3 up = abs(n.y) < 0.999 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0);
			    t = normalize(cross(up, n));
			    b = cross(n, t);
			}
			""";

	/** Height fog lit by the environment and the sun; appended after COMMON where used. */
	static final String FOG = """
			uniform vec4 fog;      // density per meter, height falloff (1/m), base height, on
			uniform vec4 fogColor; // linear rgb, w = 1 fixed color, 0 from the environment
			uniform vec3 fogSunDir, fogSunColor;
			uniform sampler2D fogIrradiance;
			uniform float fogEnvIntensity, fogEnvRotation;
			// Share of light scattered away between origin and origin + dir * dist (dist < 0: to infinity).
			float fogAmount(vec3 origin, vec3 dir, float dist) {
			    float k = fog.y;
			    float od;
			    if (k < 1e-5) {
			        od = dist < 0.0 ? 1e4 : fog.x * dist;
			    } else {
			        float base = fog.x * exp(clamp(-k * (origin.y - fog.z), -60.0, 60.0));
			        float dy = dir.y * k;
			        if (dist < 0.0) od = dy > 1e-5 ? base / dy : 1e4;
			        else {
			            float x = dy * dist;
			            od = base * dist * (abs(x) > 1e-4 ? (1.0 - exp(-x)) / x : 1.0 - 0.5 * x);
			        }
			    }
			    return 1.0 - exp(-min(od, 1e4));
			}
			vec3 fogTint(vec3 dir) {
			    if (fogColor.w > 0.5) return fogColor.rgb;
			    vec3 c = textureLod(fogIrradiance, dirToUv(rotateY(normalize(vec3(dir.x, 0.35, dir.z)), fogEnvRotation)), 0.0).rgb
			           * fogEnvIntensity;
			    // Sunlight scattered by the fog: an even share plus a forward glow around the sun.
			    float mu = max(dot(dir, fogSunDir), 0.0);
			    return c + fogSunColor * (0.12 * smoothstep(-0.2, 0.2, fogSunDir.y) + 0.5 * pow(mu, 10.0));
			}
			""";

	/** Builds the source panorama: 0 studio, 1 sky, 2 flat color, 3 copy of a texture. */
	static final String ENVIRONMENT = """
			in vec2 uv;
			out vec4 fragColor;
			uniform int mode;
			uniform vec3 sunDir, sunColor, groundColor, color;
			uniform sampler2D picture;
			uniform float decode;

			float softbox(vec3 d, vec3 center, vec2 halfSize) {
			    vec3 c = normalize(center);
			    float f = dot(d, c);
			    if (f <= 0.0) return 0.0;
			    vec3 r, u;
			    basis(c, r, u);
			    vec2 p = abs(vec2(dot(d, r), dot(d, u)) / f);
			    vec2 e = 1.0 - smoothstep(halfSize * 0.8, halfSize, p);
			    return e.x * e.y;
			}

			vec3 studio(vec3 d) {
			    float y = d.y;
			    vec3 wall = mix(vec3(0.20, 0.20, 0.21), vec3(0.48, 0.49, 0.51), smoothstep(-0.05, 0.85, y));
			    vec3 c = mix(vec3(0.06, 0.06, 0.065), wall, smoothstep(-0.35, 0.02, y));
			    c += vec3(5.0, 4.9, 4.7) * softbox(d, vec3(-0.75, 0.75, 0.65), vec2(0.42, 0.30));
			    c += vec3(1.6, 1.7, 1.85) * softbox(d, vec3(0.95, 0.35, 0.40), vec2(0.30, 0.42));
			    c += vec3(3.2, 3.3, 3.4) * softbox(d, vec3(0.15, 0.55, -0.95), vec2(0.55, 0.12));
			    c += vec3(1.8) * softbox(d, vec3(0.0, 1.0, 0.001), vec2(0.35, 0.35));
			    return c;
			}

			vec3 sky(vec3 d) {
			    vec3 s = normalize(sunDir);
			    float day = smoothstep(-0.15, 0.25, s.y);
			    float dusk = (1.0 - smoothstep(0.0, 0.35, s.y)) * smoothstep(-0.25, 0.0, s.y);
			    vec3 zenith = mix(vec3(0.008, 0.012, 0.035), vec3(0.07, 0.20, 0.62), day);
			    vec3 horizon = mix(vec3(0.03, 0.035, 0.06), vec3(0.52, 0.66, 0.90), day);
			    horizon = mix(horizon, vec3(1.00, 0.52, 0.24), dusk * 0.75);
			    float up = max(d.y, 0.0);
			    vec3 c = mix(horizon, zenith, pow(up, 0.35));
			    float mu = max(dot(d, s), 0.0);
			    c += sunColor * (pow(mu, 6.0) * 0.35 + pow(mu, 48.0) * 0.9) * mix(0.3, 1.0, day) * smoothstep(-0.3, 0.0, s.y);
			    vec3 ground = groundColor * (0.12 + 1.3 * max(s.y, 0.0)) * mix(sunColor, vec3(1.0), 0.5);
			    return mix(c, ground, smoothstep(0.0, -0.12, d.y));
			}

			void main() {
			    vec3 d = uvToDir(uv);
			    vec3 c;
			    if (mode == 1) c = sky(d);
			    else if (mode == 2) c = color;
			    else if (mode == 3) {
			        c = texture(picture, uv).rgb;
			        if (decode > 0.5) c = mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
			    } else c = studio(d);
			    fragColor = vec4(max(c, 0.0), 1.0);
			}
			""";

	/** GGX-prefiltered environment for one roughness (split-sum specular), N = V = R. */
	static final String PREFILTER = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D source;
			uniform float roughness, sourceWidth, baseLod;
			void main() {
			    if (roughness < 0.001) {
			        fragColor = vec4(textureLod(source, uv, baseLod).rgb, 1.0);
			        return;
			    }
			    vec3 N = uvToDir(uv), T, B;
			    basis(N, T, B);
			    float a = roughness * roughness, a2 = a * a;
			    float texelSolidAngle = 4.0 * PI / (sourceWidth * sourceWidth * 0.5);
			    const uint COUNT = 128u;
			    vec3 sum = vec3(0.0);
			    float weight = 0.0;
			    for (uint i = 0u; i < COUNT; i++) {
			        vec2 xi = hammersley(i, COUNT);
			        float phi = 2.0 * PI * xi.x;
			        float cosT = sqrt((1.0 - xi.y) / (1.0 + (a2 - 1.0) * xi.y));
			        float sinT = sqrt(1.0 - cosT * cosT);
			        vec3 H = normalize(T * (cos(phi) * sinT) + B * (sin(phi) * sinT) + N * cosT);
			        vec3 L = normalize(2.0 * dot(N, H) * H - N);
			        float NdotL = dot(N, L);
			        if (NdotL > 0.0) {
			            float NdotH = max(dot(N, H), 0.0);
			            float dd = NdotH * NdotH * (a2 - 1.0) + 1.0;
			            float pdf = a2 / (PI * dd * dd) * 0.25 + 1e-4;
			            float sampleSolidAngle = 1.0 / (float(COUNT) * pdf);
			            float lod = max(0.5 * log2(sampleSolidAngle / texelSolidAngle) + 1.0, baseLod);
			            sum += min(textureLod(source, dirToUv(L), lod).rgb, vec3(256.0)) * NdotL;
			            weight += NdotL;
			        }
			    }
			    fragColor = vec4(sum / max(weight, 1e-4), 1.0);
			}
			""";

	/** Cosine-weighted average radiance per direction (diffuse light = albedo * this). */
	static final String IRRADIANCE = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D source;
			uniform float lod;
			void main() {
			    vec3 N = uvToDir(uv), T, B;
			    basis(N, T, B);
			    const uint COUNT = 512u;
			    vec3 sum = vec3(0.0);
			    for (uint i = 0u; i < COUNT; i++) {
			        vec2 xi = hammersley(i, COUNT);
			        float r = sqrt(xi.y), phi = 2.0 * PI * xi.x;
			        vec3 L = T * (r * cos(phi)) + B * (r * sin(phi)) + N * sqrt(max(0.0, 1.0 - xi.y));
			        sum += min(textureLod(source, dirToUv(L), lod).rgb, vec3(256.0));
			    }
			    fragColor = vec4(sum / float(COUNT), 1.0);
			}
			""";

	/** The environment behind the scene, sharp from the source or blurred from the specular levels. */
	static final String BACKGROUND = """
			in vec2 uv;
			out vec4 fragColor;
			uniform mat4 inverseViewProjection;
			uniform sampler2D source, specular;
			uniform float blur, maxLod, intensity, envRotation;
			uniform vec4 sun;
			uniform vec3 sunColor, cameraPosition;
			void main() {
			    vec2 ndc = uv * 2.0 - 1.0;
			    vec4 a = inverseViewProjection * vec4(ndc, -1.0, 1.0);
			    vec4 b = inverseViewProjection * vec4(ndc, 1.0, 1.0);
			    vec3 d = normalize(b.xyz / b.w - a.xyz / a.w);
			    vec3 e = rotateY(d, envRotation);
			    vec3 c = blur > 0.001 ? textureLod(specular, dirToUv(e), blur * maxLod).rgb
			                          : textureLod(source, dirToUv(e), 0.0).rgb;
			    if (sun.w > 0.5 && blur < 0.5) {
			        float mu = dot(e, normalize(sun.xyz));
			        c += sunColor * 60.0 * smoothstep(0.99996, 0.99999, mu) * smoothstep(-0.02, 0.02, e.y);
			    }
			    c *= intensity;
			    if (fog.w > 0.5) c = mix(c, fogTint(d), fogAmount(cameraPosition, d, -1.0));
			    fragColor = vec4(c, 1.0);
			}
			""";

	private static final String ATTRIBUTES = """
			layout(location = 0) in vec3 position;
			layout(location = 1) in vec3 normal;
			layout(location = 2) in vec2 texCoord;
			layout(location = 3) in vec4 vertexColor;
			""";

	static final String PATCH_VERTEX = ATTRIBUTES + """
			out Vertex { vec3 n; vec2 uv; vec4 color; } v;
			void main() {
			    gl_Position = vec4(position, 1.0);
			    v.n = normal;
			    v.uv = texCoord;
			    v.color = vertexColor;
			}
			""";

	static final String PATCH_CONTROL = """
			layout(vertices = 3) out;
			in Vertex { vec3 n; vec2 uv; vec4 color; } v[];
			out Control { vec3 n; vec2 uv; vec4 color; } cp[];
			uniform float segments;
			void main() {
			    gl_out[gl_InvocationID].gl_Position = gl_in[gl_InvocationID].gl_Position;
			    cp[gl_InvocationID].n = v[gl_InvocationID].n;
			    cp[gl_InvocationID].uv = v[gl_InvocationID].uv;
			    cp[gl_InvocationID].color = v[gl_InvocationID].color;
			    if (gl_InvocationID == 0) {
			        gl_TessLevelInner[0] = segments;
			        gl_TessLevelOuter[0] = segments;
			        gl_TessLevelOuter[1] = segments;
			        gl_TessLevelOuter[2] = segments;
			    }
			}
			""";

	// Each pass supplies project(). UV transforms and displacement stay identical across passes.
	static final String VERTEX = ATTRIBUTES + """
			uniform vec2 uvScale, uvOffset;
			out vec2 tc;
			void project(vec3 position, vec3 normal, vec4 vertexColor);
			void main() {
			    tc = texCoord * uvScale + uvOffset;
			    project(position, normal, vertexColor);
			}
			""";

	static final String PATCH_EVALUATION = """
			layout(triangles, equal_spacing, ccw) in;
			in Control { vec3 n; vec2 uv; vec4 color; } cp[];
			uniform vec2 uvScale, uvOffset;
			uniform sampler2D heightTexture;
			uniform float heightScale;
			out vec2 tc;
			void project(vec3 position, vec3 normal, vec4 vertexColor);
			void main() {
			    vec3 b = gl_TessCoord;
			    vec3 p = b.x * gl_in[0].gl_Position.xyz + b.y * gl_in[1].gl_Position.xyz + b.z * gl_in[2].gl_Position.xyz;
			    vec3 n = b.x * cp[0].n + b.y * cp[1].n + b.z * cp[2].n;
			    vec4 color = b.x * cp[0].color + b.y * cp[1].color + b.z * cp[2].color;
			    tc = (b.x * cp[0].uv + b.y * cp[1].uv + b.z * cp[2].uv) * uvScale + uvOffset;
			    if (dot(n,n) > 1e-10)
			        p += normalize(n) * (textureLod(heightTexture, tc, 0.0).r * heightScale);
			    project(p, n, color);
			}
			""";

	static final String SURFACE_VERTEX = """
			uniform mat4 model, normalMatrix, viewProjection;
			uniform float useVertexColor;
			out vec3 worldPosition, worldNormal;
			out vec4 vc;
			void project(vec3 position, vec3 normal, vec4 vertexColor) {
			    vec4 w = model * vec4(position, 1.0);
			    worldPosition = w.xyz;
			    worldNormal = mat3(normalMatrix) * normal;
			    vc = useVertexColor > 0.5 ? vertexColor : vec4(1.0);
			    gl_Position = viewProjection * w;
			}
			""";

	static final String SURFACE_FRAGMENT = """
			#define MAX_LIGHTS 16
			in vec3 worldPosition, worldNormal;
			in vec2 tc;
			in vec4 vc;
			out vec4 fragColor;

			uniform vec4 baseColor;
			uniform vec3 emissive;
			uniform float metallic, roughness, normalScale, normalFlipY, occlusionStrength, alphaMode, alphaCutoff;
			uniform sampler2D baseTexture, normalTexture, metallicRoughnessTexture, roughnessTexture, metallicTexture,
			        occlusionTexture, emissiveTexture, heightTexture;
			uniform float hasBase, hasNormal, hasMR, hasRough, hasMetal, hasOcclusion, hasEmissive, hasHeight;
			uniform float heightScale, parallaxShadows;
			uniform float clearcoat, clearcoatRoughness, sheenRoughness, alphaToCoverage;
			uniform vec3 sheenColor;

			uniform vec3 cameraPosition;
			uniform int lightCount, shadowLight, contactLight, debugMode;

			// Screen-space inputs from the depth/normal prepass (opaque surfaces only).
			uniform float screenEffects, useScreenAo, contactLength;
			uniform vec2 screenSize;
			uniform sampler2D aoTexture, gbuffer;
			uniform mat4 viewMatrix, projectionMatrix;
			uniform vec4 lightPosition[MAX_LIGHTS];  // xyz, w = 0 directional, 1 point, 2 spot
			uniform vec4 lightDirection[MAX_LIGHTS]; // toward a sun / along a spot beam, w = range
			uniform vec4 lightColor[MAX_LIGHTS];     // rgb * intensity * PI
			uniform vec2 lightCone[MAX_LIGHTS];      // cos(outer), cos(inner)

			uniform sampler2D envSpecular, envIrradiance;
			uniform float envMaxLod, envIntensity, envRotation;

			uniform sampler2DShadow shadowMap;
			uniform mat4 shadowMatrix;
			uniform float shadowTexelWorld, shadowTexel, shadowBias, shadowSoftness;

			const vec2 POISSON[16] = vec2[](
			    vec2(-0.9465, -0.1484), vec2(-0.7431, 0.5353), vec2(-0.5863, -0.5879), vec2(-0.3746, 0.1110),
			    vec2(-0.2101, 0.8987), vec2(-0.1597, -0.9502), vec2(-0.0617, -0.3289), vec2(0.0911, 0.4361),
			    vec2(0.2185, -0.7027), vec2(0.3024, 0.9409), vec2(0.3683, -0.0917), vec2(0.5372, 0.4930),
			    vec2(0.6006, -0.4995), vec2(0.7861, 0.0819), vec2(0.8519, -0.8433), vec2(0.9381, 0.5426));

			vec3 srgbToLinear(vec3 c) {
			    return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(0.04045, c));
			}

			float shadowAt(vec3 p, vec3 ng, float NdotL) {
			    vec3 q = p + ng * shadowTexelWorld * shadowBias * (1.0 + 2.0 * (1.0 - NdotL));
			    vec4 c = shadowMatrix * vec4(q, 1.0);
			    vec3 s = c.xyz / c.w * 0.5 + 0.5;
			    if (s.z >= 1.0 || s.x <= 0.0 || s.x >= 1.0 || s.y <= 0.0 || s.y >= 1.0) return 1.0;
			    float ref = s.z - 0.0003 * shadowBias;
			    if (shadowSoftness < 0.01) return texture(shadowMap, vec3(s.xy, ref));
			    float angle = 6.2831853 * fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
			    mat2 rot = mat2(cos(angle), sin(angle), -sin(angle), cos(angle));
			    float sum = 0.0;
			    for (int i = 0; i < 16; i++)
			        sum += texture(shadowMap, vec3(s.xy + rot * POISSON[i] * shadowTexel * shadowSoftness * 1.5, ref));
			    return sum / 16.0;
			}

			mat3 cotangentFrame(vec3 n, vec3 p, vec2 uv) {
			    vec3 dp1 = dFdx(p), dp2 = dFdy(p);
			    vec2 duv1 = dFdx(uv), duv2 = dFdy(uv);
			    vec3 dp2perp = cross(dp2, n), dp1perp = cross(n, dp1);
			    vec3 t = dp2perp * duv1.x + dp1perp * duv2.x;
			    vec3 b = dp2perp * duv1.y + dp1perp * duv2.y;
			    float scale = inversesqrt(max(max(dot(t, t), dot(b, b)), 1e-20));
			    return mat3(t * scale, b * scale, n);
			}

			// Parallax occlusion mapping: march the view ray down through the height field (white = raised)
			// in tangent space and return the uv where it first hits. dx/dy are the unshifted uv derivatives.
			vec2 parallax(vec2 uv, vec3 v, vec2 dx, vec2 dy) {
			    float steps = mix(48.0, 12.0, clamp(v.z, 0.0, 1.0));
			    float layer = 1.0 / steps;
			    vec2 delta = v.xy / max(v.z, 0.08) * heightScale * layer;
			    float depth = 0.0;
			    float surface = 1.0 - textureGrad(heightTexture, uv, dx, dy).r;
			    for (int i = 0; i < 64; i++) {
			        if (depth >= surface || float(i) >= steps) break;
			        uv -= delta;
			        depth += layer;
			        surface = 1.0 - textureGrad(heightTexture, uv, dx, dy).r;
			    }
			    vec2 previous = uv + delta;
			    float after = surface - depth;
			    float before = 1.0 - textureGrad(heightTexture, previous, dx, dy).r - depth + layer;
			    float w = after / (after - before + 1e-6);
			    return mix(uv, previous, clamp(w, 0.0, 1.0));
			}

			// Soft self-shadowing of the height field toward a light, 0 shadowed .. 1 lit.
			float parallaxShadow(vec2 uv, vec3 l, vec2 dx, vec2 dy) {
			    if (l.z <= 0.0) return 0.0;
			    float start = textureGrad(heightTexture, uv, dx, dy).r;
			    const float STEPS = 16.0;
			    vec2 delta = l.xy / max(l.z, 0.08) * heightScale * (1.0 - start) / STEPS;
			    float lit = 1.0;
			    for (float i = 1.0; i <= STEPS; i++) {
			        float rayHeight = start + (1.0 - start) * i / STEPS;
			        float h = textureGrad(heightTexture, uv + delta * i, dx, dy).r;
			        lit = min(lit, 1.0 - clamp((h - rayHeight) * 12.0 * (1.0 - i / STEPS), 0.0, 1.0));
			    }
			    return lit;
			}

			// Screen-space contact shadow: march toward the light through the prepass depth to catch the
			// small gaps (feet on the floor, objects resting on others) that the shadow map is too coarse for.
			float contactShadow(vec3 L, vec3 ng) {
			    vec3 p = (viewMatrix * vec4(worldPosition, 1.0)).xyz;
			    float depth0 = -p.z;
			    p += mat3(viewMatrix) * ng * (0.0015 * depth0);
			    vec3 l = mat3(viewMatrix) * L;
			    const float STEPS = 16.0;
			    float stepLength = contactLength / STEPS;
			    float thickness = max(contactLength * 0.6, depth0 * 0.004);
			    float jitter = ign(gl_FragCoord.xy + 17.0);
			    for (float i = 0.0; i < STEPS; i++) {
			        vec3 q = p + l * ((i + jitter) * stepLength);
			        vec4 c = projectionMatrix * vec4(q, 1.0);
			        vec2 s = c.xy / c.w * 0.5 + 0.5;
			        if (s.x <= 0.0 || s.x >= 1.0 || s.y <= 0.0 || s.y >= 1.0) break;
			        float scene = texture(gbuffer, s).w;
			        float delta = -q.z - scene;
			        if (scene > 0.0 && delta > 0.001 * scene + 0.01 * stepLength && delta < thickness) {
			            vec2 edge = min(s, 1.0 - s);
			            return 1.0 - smoothstep(0.0, 0.05, min(edge.x, edge.y)) * (1.0 - (i + jitter) / STEPS * 0.5);
			        }
			    }
			    return 1.0;
			}

			// Charlie sheen distribution and Neubelt visibility (cloth), with a fitted directional albedo.
			float sheenD(float a, float NdotH) {
			    float inv = 1.0 / a;
			    float sin2 = max(1.0 - NdotH * NdotH, 0.0078125);
			    return (2.0 + inv) * pow(sin2, inv * 0.5) / (2.0 * PI);
			}
			float sheenV(float NdotV, float NdotL) {
			    return clamp(1.0 / (4.0 * (NdotL + NdotV - NdotL * NdotV)), 0.0, 1.0);
			}
			float sheenAlbedo(float NdotV, float r) {
			    return mix(0.08, 0.45, pow(1.0 - NdotV, 2.0)) * mix(0.6, 1.0, r);
			}

			// Colored multi-bounce ambient occlusion (Jimenez et al. 2016): bright surfaces lose less light.
			vec3 multiBounce(float ao, vec3 albedo) {
			    vec3 a = 2.0404 * albedo - 0.3324, b = -4.7951 * albedo + 0.6417, c = 2.7552 * albedo + 0.6903;
			    return max(vec3(ao), ((ao * a + b) * ao + c) * ao);
			}

			vec2 envBRDF(float NdotV, float r) {
			    const vec4 c0 = vec4(-1.0, -0.0275, -0.572, 0.022);
			    const vec4 c1 = vec4(1.0, 0.0425, 1.04, -0.04);
			    vec4 r4 = r * c0 + c1;
			    float a004 = min(r4.x * r4.x, exp2(-9.28 * NdotV)) * r4.x + r4.y;
			    return vec2(-1.04, 1.04) * a004 + r4.zw;
			}

			vec4 debugValue(vec3 v) {
			    return vec4(srgbToLinear(clamp(v, 0.0, 1.0)), 1.0);
			}

			void main() {
			    vec2 uvDx = dFdx(tc), uvDy = dFdy(tc);
			    vec3 ng = worldNormal;
			    #ifdef DISPLACED
			    ng = cross(dFdx(worldPosition), dFdy(worldPosition)) * (gl_FrontFacing ? 1.0 : -1.0);
			    #else
			    if (dot(ng, ng) < 1e-10) ng = cross(dFdx(worldPosition), dFdy(worldPosition));
			    #endif
			    ng = normalize(ng);
			    if (!gl_FrontFacing) ng = -ng;
			    mat3 frame = cotangentFrame(ng, worldPosition, tc);
			    vec3 V = normalize(cameraPosition - worldPosition);
			    vec2 uv = tc;
			    mat3 toTangent = transpose(mat3(normalize(frame[0]), normalize(frame[1]), ng));
			    if (hasHeight > 0.5 && heightScale > 0.0) uv = parallax(tc, toTangent * V, uvDx, uvDy);

			    vec4 albedo = baseColor * vc;
			    if (hasBase > 0.5) {
			        vec4 t = textureGrad(baseTexture, uv, uvDx, uvDy);
			        albedo *= vec4(srgbToLinear(t.rgb), t.a);
			    }
			    float coverage = 1.0;
			    if (alphaMode > 0.5 && alphaMode < 1.5) {
			        if (alphaToCoverage > 0.5) {
			            // MSAA: turn the cut-out edge into sample coverage instead of a hard, aliased discard.
			            coverage = clamp((albedo.a - alphaCutoff) / max(fwidth(albedo.a), 1e-4) + 0.5, 0.0, 1.0);
			            if (coverage <= 0.0) discard;
			        } else if (albedo.a < alphaCutoff) discard;
			    }

			    float rough = roughness, metal = metallic;
			    if (hasMR > 0.5) {
			        vec4 mr = textureGrad(metallicRoughnessTexture, uv, uvDx, uvDy);
			        rough *= mr.g;
			        metal *= mr.b;
			    }
			    if (hasRough > 0.5) rough *= textureGrad(roughnessTexture, uv, uvDx, uvDy).r;
			    if (hasMetal > 0.5) metal *= textureGrad(metallicTexture, uv, uvDx, uvDy).r;
			    rough = clamp(rough, 0.045, 1.0);
			    metal = clamp(metal, 0.0, 1.0);
			    float ccRough = clamp(clearcoatRoughness, 0.045, 1.0);

			    vec3 N = ng;
			    if (hasNormal > 0.5) {
			        vec3 tn = textureGrad(normalTexture, uv, uvDx, uvDy).xyz * 2.0 - 1.0;
			        if (normalFlipY > 0.5) tn.y = -tn.y;
			        tn.xy *= normalScale;
			        N = normalize(frame * tn);
			    }

			    // Specular anti-aliasing (Kaplanyan/Tokuyoshi): widen the highlight where the normal changes
			    // faster than a pixel, so bumpy or curved shiny surfaces do not sparkle and crawl.
			    vec3 dndx = dFdx(N), dndy = dFdy(N);
			    float kernel = min(0.5 * (dot(dndx, dndx) + dot(dndy, dndy)), 0.18);
			    rough = sqrt(sqrt(clamp(pow(rough, 4.0) + kernel, 0.0, 1.0)));
			    vec3 dgx = dFdx(ng), dgy = dFdy(ng);
			    ccRough = sqrt(sqrt(clamp(pow(ccRough, 4.0) + min(0.5 * (dot(dgx, dgx) + dot(dgy, dgy)), 0.18), 0.0, 1.0)));

			    float NdotV = max(dot(N, V), 1e-4);
			    vec3 F0 = mix(vec3(0.04), albedo.rgb, metal);
			    vec3 diffuseColor = albedo.rgb * (1.0 - metal);
			    float a = rough * rough, a2 = a * a;
			    float sheenMax = max(sheenColor.r, max(sheenColor.g, sheenColor.b));
			    float sheenAlpha = sheenRoughness * sheenRoughness;
			    float sheenScale = 1.0 - sheenMax * sheenAlbedo(NdotV, sheenRoughness);
			    float ccNdotV = max(dot(ng, V), 1e-4);
			    float ccA2 = pow(ccRough, 4.0);
			    bool screen = screenEffects > 0.5;

			    vec3 direct = vec3(0.0);
			    float shadowSeen = 1.0;
			    for (int i = 0; i < MAX_LIGHTS; i++) {
			        if (i >= lightCount) break;
			        vec4 P = lightPosition[i], D = lightDirection[i];
			        vec3 L;
			        float atten = 1.0;
			        if (P.w < 0.5) {
			            L = normalize(D.xyz);
			        } else {
			            vec3 toLight = P.xyz - worldPosition;
			            float d2 = max(dot(toLight, toLight), 1e-4);
			            L = toLight * inversesqrt(d2);
			            float f = d2 / (D.w * D.w);
			            float window = clamp(1.0 - f * f, 0.0, 1.0);
			            atten = window * window / d2;
			            if (P.w > 1.5) atten *= smoothstep(lightCone[i].x, lightCone[i].y, dot(-L, normalize(D.xyz)));
			        }
			        float NdotL = dot(N, L);
			        if (i == shadowLight) {
			            float s = shadowAt(worldPosition, ng, clamp(dot(ng, L), 0.0, 1.0));
			            atten *= s;
			            shadowSeen = s;
			        }
			        if (NdotL <= 0.0 || atten <= 0.0) continue;
			        if (i == contactLight && screen && contactLength > 0.0) {
			            float c = contactShadow(L, ng);
			            atten *= c;
			            shadowSeen = min(shadowSeen, c);
			        }
			        if (hasHeight > 0.5 && parallaxShadows > 0.5 && P.w < 0.5)
			            atten *= parallaxShadow(uv, toTangent * L, uvDx, uvDy);
			        vec3 H = normalize(V + L);
			        float NdotH = max(dot(N, H), 0.0), VdotH = max(dot(V, H), 0.0);
			        float dd = NdotH * NdotH * (a2 - 1.0) + 1.0;
			        float Dggx = a2 / (PI * dd * dd);
			        float vis = 0.5 / (NdotL * sqrt(NdotV * NdotV * (1.0 - a2) + a2) + NdotV * sqrt(NdotL * NdotL * (1.0 - a2) + a2));
			        vec3 F = F0 + (1.0 - F0) * pow(1.0 - VdotH, 5.0);
			        vec3 lobe = (1.0 - F) * diffuseColor / PI + Dggx * vis * F;
			        if (sheenMax > 0.0)
			            lobe = lobe * sheenScale + sheenColor * sheenD(sheenAlpha, NdotH) * sheenV(NdotV, NdotL);
			        vec3 contribution = lobe * NdotL;
			        if (clearcoat > 0.0) {
			            float cNdotL = clamp(dot(ng, L), 0.0, 1.0), cNdotH = clamp(dot(ng, H), 0.0, 1.0);
			            float cd = cNdotH * cNdotH * (ccA2 - 1.0) + 1.0;
			            float Fc = (0.04 + 0.96 * pow(1.0 - VdotH, 5.0)) * clearcoat;
			            contribution = contribution * (1.0 - Fc)
			                + vec3(ccA2 / (PI * cd * cd) * 0.25 / max(VdotH * VdotH, 1e-4) * Fc * cNdotL);
			        }
			        direct += contribution * lightColor[i].rgb * atten;
			    }

			    float ao = 1.0;
			    if (hasOcclusion > 0.5) ao = 1.0 + occlusionStrength * (textureGrad(occlusionTexture, uv, uvDx, uvDy).r - 1.0);
			    float screenAo = screen && useScreenAo > 0.5 ? texture(aoTexture, gl_FragCoord.xy / screenSize).r : 1.0;
			    ao = min(ao, screenAo);
			    vec2 brdf = envBRDF(NdotV, rough);
			    vec3 specularColor = F0 * brdf.x + brdf.y;
			    vec3 energy = 1.0 + F0 * (1.0 / max(brdf.x + brdf.y, 1e-3) - 1.0);
			    vec3 R = reflect(-V, N);
			    vec3 prefiltered = textureLod(envSpecular, dirToUv(rotateY(R, envRotation)), rough * envMaxLod).rgb;
			    vec3 irradiance = textureLod(envIrradiance, dirToUv(rotateY(N, envRotation)), 0.0).rgb;
			    float specularAo = clamp(pow(NdotV + ao, exp2(-16.0 * a - 1.0)) - 1.0 + ao, 0.0, 1.0);
			    vec3 indirect = diffuseColor * irradiance * (1.0 - specularColor) * multiBounce(ao, diffuseColor)
			                  + prefiltered * specularColor * energy * specularAo;
			    if (sheenMax > 0.0)
			        indirect = indirect * sheenScale + sheenColor * irradiance * sheenAlbedo(NdotV, sheenRoughness) * ao;
			    if (clearcoat > 0.0) {
			        float Fc = (0.04 + 0.96 * pow(1.0 - ccNdotV, 5.0)) * clearcoat;
			        vec3 coat = textureLod(envSpecular, dirToUv(rotateY(reflect(-V, ng), envRotation)), ccRough * envMaxLod).rgb;
			        indirect = indirect * (1.0 - Fc) + coat * Fc * specularAo;
			    }
			    indirect *= envIntensity;

			    vec3 glow = emissive;
			    if (hasEmissive > 0.5) glow *= srgbToLinear(textureGrad(emissiveTexture, uv, uvDx, uvDy).rgb);

			    if (debugMode == 1) fragColor = vec4(albedo.rgb, 1.0);
			    else if (debugMode == 2) fragColor = debugValue(N * 0.5 + 0.5);
			    else if (debugMode == 3) fragColor = debugValue(vec3(metal));
			    else if (debugMode == 4) fragColor = debugValue(vec3(rough));
			    else if (debugMode == 5) fragColor = debugValue(vec3(ao));
			    else if (debugMode == 6) fragColor = debugValue(vec3(shadowSeen));
			    else if (debugMode == 7) fragColor = vec4(direct, 1.0);
			    else if (debugMode == 8) fragColor = vec4(indirect, 1.0);
			    else if (debugMode == 9) fragColor = debugValue(vec3(screenAo));
			    else {
			        vec3 color = direct + indirect + glow;
			        if (fog.w > 0.5) {
			            vec3 ray = worldPosition - cameraPosition;
			            float dist = length(ray);
			            color = mix(color, fogTint(ray / max(dist, 1e-6)), fogAmount(cameraPosition, ray / max(dist, 1e-6), dist));
			        }
			        fragColor = vec4(color, alphaMode > 1.5 ? albedo.a : alphaMode > 0.5 ? coverage : 1.0);
			    }
			}
			""";

	static final String DEPTH_VERTEX = """
			uniform mat4 mvp;
			void project(vec3 position, vec3 normal, vec4 vertexColor) {
			    gl_Position = mvp * vec4(position, 1.0);
			}
			""";

	static final String DEPTH_FRAGMENT = """
			in vec2 tc;
			out vec4 fragColor;
			uniform sampler2D baseTexture;
			uniform vec4 baseColor;
			uniform float masked, hasBase, alphaCutoff;
			void main() {
			    if (masked > 0.5) {
			        float alpha = baseColor.a * (hasBase > 0.5 ? texture(baseTexture, tc).a : 1.0);
			        if (alpha < alphaCutoff) discard;
			    }
			    fragColor = vec4(1.0);
			}
			""";

	/** Depth/normal prepass: view-space normal in rgb, positive view depth in a (background = 0). */
	static final String PREPASS_VERTEX = """
			uniform mat4 modelView, normalView, projection;
			out vec3 viewPosition, viewNormal;
			void project(vec3 position, vec3 normal, vec4 vertexColor) {
			    vec4 p = modelView * vec4(position, 1.0);
			    viewPosition = p.xyz;
			    viewNormal = mat3(normalView) * normal;
			    gl_Position = projection * p;
			}
			""";

	static final String PREPASS_FRAGMENT = """
			in vec3 viewPosition, viewNormal;
			in vec2 tc;
			out vec4 fragColor;
			uniform sampler2D baseTexture;
			uniform vec4 baseColor;
			uniform float masked, hasBase, alphaCutoff;
			void main() {
			    if (masked > 0.5) {
			        float alpha = baseColor.a * (hasBase > 0.5 ? texture(baseTexture, tc).a : 1.0);
			        if (alpha < alphaCutoff) discard;
			    }
			    vec3 n = viewNormal;
			    #ifdef DISPLACED
			    n = cross(dFdx(viewPosition), dFdy(viewPosition)) * (gl_FrontFacing ? 1.0 : -1.0);
			    #else
			    if (dot(n, n) < 1e-10) n = cross(dFdx(viewPosition), dFdy(viewPosition));
			    #endif
			    n = normalize(n);
			    if (!gl_FrontFacing) n = -n;
			    fragColor = vec4(n, -viewPosition.z);
			}
			""";

	/** Reconstructs a view-space position from the prepass (perspective or orthographic). */
	private static final String VIEW_POSITION = """
			uniform sampler2D gbuffer;
			uniform vec4 projInfo; // P00, P11, then P20, P21 (perspective) or P30, P31 (orthographic)
			uniform float ortho;
			vec3 viewPositionAt(vec2 p, float depth) {
			    vec2 ndc = p * 2.0 - 1.0;
			    vec2 xy = ortho > 0.5 ? (ndc - projInfo.zw) / projInfo.xy : depth * (ndc + projInfo.zw) / projInfo.xy;
			    return vec3(xy, -depth);
			}
			""";

	/**
	 * Screen-space ambient occlusion in the style of Scalable Ambient Obscurance:
	 * a spiral of samples within a world-space radius, scored by how far each rises
	 * above the surface's tangent plane. Output r = visibility, g = depth (for the blur).
	 */
	static final String SAO = COMMON + VIEW_POSITION + """
			in vec2 uv;
			out vec4 fragColor;
			uniform vec2 texel;
			uniform float radius, intensity, projScale;
			void main() {
			    vec4 g = texture(gbuffer, uv);
			    if (g.w <= 0.0) { fragColor = vec4(1.0, 0.0, 0.0, 1.0); return; }
			    vec3 P = viewPositionAt(uv, g.w), n = normalize(g.xyz);
			    float screenRadius = min(radius * projScale / (ortho > 0.5 ? 1.0 : g.w), 160.0);
			    if (screenRadius < 1.0) { fragColor = vec4(1.0, g.w, 0.0, 1.0); return; }
			    float r2 = radius * radius, bias = 0.02 * radius + 0.002 * g.w;
			    float spin = ign(gl_FragCoord.xy) * 2.0 * PI;
			    const int COUNT = 16;
			    float sum = 0.0;
			    for (int i = 0; i < COUNT; i++) {
			        float f = (float(i) + 0.5) / float(COUNT);
			        float angle = f * 7.0 * 2.0 * PI + spin;
			        vec2 q = uv + vec2(cos(angle), sin(angle)) * (f * screenRadius) * texel;
			        float qd = texture(gbuffer, q).w;
			        if (qd <= 0.0) continue;
			        vec3 v = viewPositionAt(q, qd) - P;
			        float vv = dot(v, v);
			        float falloff = max(1.0 - vv / r2, 0.0);
			        sum += falloff * max(dot(v, n) - bias, 0.0) * inversesqrt(vv + 1e-6 * r2);
			    }
			    float visibility = max(0.0, 1.0 - sum * intensity * 3.0 / float(COUNT));
			    fragColor = vec4(visibility, g.w, 0.0, 1.0);
			}
			""";

	/** Depth-aware separable blur of the occlusion (r = visibility, g = depth). */
	static final String AO_BLUR = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D src;
			uniform vec2 step;
			void main() {
			    vec2 center = texture(src, uv).rg;
			    float sum = center.r, weight = 1.0;
			    float tolerance = 0.03 * center.g + 0.02;
			    for (int i = -4; i <= 4; i++) {
			        if (i == 0) continue;
			        vec2 s = texture(src, uv + step * float(i)).rg;
			        float w = exp(-float(i * i) / 12.0) * max(0.0, 1.0 - abs(s.g - center.g) / tolerance);
			        sum += s.r * w;
			        weight += w;
			    }
			    fragColor = vec4(sum / weight, center.g, 0.0, 1.0);
			}
			""";

	/**
	 * MSAA resolve weighted by 1 / (1 + brightness) (Karis), so very bright
	 * pixels next to dark ones still blend into a smooth edge after tone mapping.
	 */
	static final String RESOLVE = """
			out vec4 fragColor;
			uniform sampler2DMS msaaColor;
			uniform int samples;
			uniform float exposure;
			void main() {
			    ivec2 p = ivec2(gl_FragCoord.xy);
			    vec3 sum = vec3(0.0);
			    float weight = 0.0, alpha = 0.0;
			    for (int i = 0; i < samples; i++) {
			        vec4 c = texelFetch(msaaColor, p, i);
			        float w = 1.0 / (1.0 + max(c.r, max(c.g, c.b)) * exposure);
			        sum += c.rgb * w;
			        weight += w;
			        alpha += c.a;
			    }
			    fragColor = vec4(sum / max(weight, 1e-6), alpha / float(samples));
			}
			""";

	/**
	 * Depth of field: a 64-tap golden-angle disc gather (after Gustafsson's single-pass
	 * bokeh), where a sample counts when its own blur circle reaches this pixel and
	 * in-focus surfaces are not smeared by the background behind them.
	 */
	static final String DOF = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D scene, gbuffer;
			uniform vec2 texel;
			uniform float focus, aperturePixels, maxBlur;
			float blurSize(float depth) {
			    return min(aperturePixels * abs(1.0 - focus / (depth <= 0.0 ? 1e5 : depth)), maxBlur);
			}
			void main() {
			    vec4 center = texture(scene, uv);
			    float centerDepth = texture(gbuffer, uv).w;
			    if (centerDepth <= 0.0) centerDepth = 1e5;
			    float centerSize = blurSize(centerDepth);
			    vec3 color = center.rgb;
			    float total = 1.0;
			    const int COUNT = 64;
			    const float GOLDEN = 2.39996323;
			    for (int i = 0; i < COUNT; i++) {
			        float radius = maxBlur * sqrt((float(i) + 0.5) / float(COUNT));
			        float angle = float(i) * GOLDEN;
			        vec2 q = uv + vec2(cos(angle), sin(angle)) * radius * texel;
			        vec3 sampleColor = texture(scene, q).rgb;
			        float sampleDepth = texture(gbuffer, q).w;
			        if (sampleDepth <= 0.0) sampleDepth = 1e5;
			        float sampleSize = blurSize(sampleDepth);
			        if (sampleDepth > centerDepth) sampleSize = min(sampleSize, centerSize * 2.0);
			        float m = smoothstep(radius - 1.0, radius + 1.0, sampleSize);
			        color += mix(color / total, sampleColor, m);
			        total += 1.0;
			    }
			    fragColor = vec4(color / total, center.a);
			}
			""";

	/** FXAA (after Lottes' FXAA 3.11 console pass) over the tone-mapped image, then dithering. */
	static final String FXAA = """
			float ign(vec2 p) {
			    return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715))));
			}
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D src;
			uniform vec2 texel;
			float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
			void main() {
			    vec4 m = texture(src, uv);
			    float lM = luma(m.rgb);
			    float lNW = luma(texture(src, uv + vec2(-1.0, -1.0) * texel).rgb);
			    float lNE = luma(texture(src, uv + vec2(1.0, -1.0) * texel).rgb);
			    float lSW = luma(texture(src, uv + vec2(-1.0, 1.0) * texel).rgb);
			    float lSE = luma(texture(src, uv + vec2(1.0, 1.0) * texel).rgb);
			    float lMin = min(lM, min(min(lNW, lNE), min(lSW, lSE)));
			    float lMax = max(lM, max(max(lNW, lNE), max(lSW, lSE)));
			    vec3 c = m.rgb;
			    if (lMax - lMin > max(0.0312, lMax * 0.125)) {
			        vec2 dir = vec2(-((lNW + lNE) - (lSW + lSE)), (lNW + lSW) - (lNE + lSE));
			        float reduce = max((lNW + lNE + lSW + lSE) * 0.03125, 1.0 / 128.0);
			        float rcpMin = 1.0 / (min(abs(dir.x), abs(dir.y)) + reduce);
			        dir = clamp(dir * rcpMin, -8.0, 8.0) * texel;
			        vec3 a = 0.5 * (texture(src, uv + dir * (1.0 / 3.0 - 0.5)).rgb + texture(src, uv + dir * (2.0 / 3.0 - 0.5)).rgb);
			        vec3 b = a * 0.5 + 0.25 * (texture(src, uv - dir * 0.5).rgb + texture(src, uv + dir * 0.5).rgb);
			        float lB = luma(b);
			        c = lB < lMin || lB > lMax ? a : b;
			    }
			    c += (ign(gl_FragCoord.xy) - 0.5) / 255.0;
			    fragColor = vec4(c, m.a);
			}
			""";

	/** 13-tap downsample (Jimenez 2014), clamped against fireflies. */
	static final String BLOOM_DOWN = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D src;
			uniform vec2 srcTexel;
			vec3 at(float x, float y) { return texture(src, uv + srcTexel * vec2(x, y)).rgb; }
			void main() {
			    vec3 e = at(0.0, 0.0);
			    vec3 corners = at(-2.0, 2.0) + at(2.0, 2.0) + at(-2.0, -2.0) + at(2.0, -2.0);
			    vec3 edges = at(0.0, 2.0) + at(-2.0, 0.0) + at(2.0, 0.0) + at(0.0, -2.0);
			    vec3 inner = at(-1.0, 1.0) + at(1.0, 1.0) + at(-1.0, -1.0) + at(1.0, -1.0);
			    vec3 c = e * 0.125 + corners * 0.03125 + edges * 0.0625 + inner * 0.125;
			    fragColor = vec4(clamp(c, 0.0, 64.0), 1.0);
			}
			""";

	/** 3x3 tent upsample, added onto the next larger level. */
	static final String BLOOM_UP = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D src;
			uniform vec2 srcTexel;
			vec3 at(float x, float y) { return texture(src, uv + srcTexel * vec2(x, y)).rgb; }
			void main() {
			    vec3 c = at(0.0, 0.0) * 4.0
			           + (at(0.0, 1.0) + at(-1.0, 0.0) + at(1.0, 0.0) + at(0.0, -1.0)) * 2.0
			           + at(-1.0, 1.0) + at(1.0, 1.0) + at(-1.0, -1.0) + at(1.0, -1.0);
			    fragColor = vec4(c / 16.0, 1.0);
			}
			""";

	/** Bloom mix, exposure, tone mapping, sRGB encoding and dithering. */
	static final String TONE = """
			in vec2 uv;
			out vec4 fragColor;
			uniform sampler2D scene, bloomTexture;
			uniform float exposure, bloomStrength, bloomScale, toneMode, debugView, transparent, dither;
			uniform float saturation, contrast, vignette, aspect;
			uniform vec3 whiteBalance;
			vec3 aces(vec3 c) {
			    const mat3 inputMatrix = mat3(vec3(0.59719, 0.07600, 0.02840), vec3(0.35458, 0.90834, 0.13383),
			                                  vec3(0.04823, 0.01566, 0.83777));
			    const mat3 outputMatrix = mat3(vec3(1.60475, -0.10208, -0.00327), vec3(-0.53108, 1.10813, -0.07276),
			                                   vec3(-0.07367, -0.00605, 1.07602));
			    c = inputMatrix * (c / 0.6);
			    vec3 a = c * (c + 0.0245786) - 0.000090537;
			    vec3 b = c * (0.983729 * c + 0.4329510) + 0.238081;
			    return clamp(outputMatrix * (a / b), 0.0, 1.0);
			}
			vec3 neutral(vec3 c) {
			    const float start = 0.76, desaturation = 0.15;
			    float x = min(c.r, min(c.g, c.b));
			    c -= x < 0.08 ? x - 6.25 * x * x : 0.04;
			    float peak = max(c.r, max(c.g, c.b));
			    if (peak < start) return c;
			    float d = 1.0 - start;
			    float newPeak = 1.0 - d * d / (peak + d - start);
			    c *= newPeak / peak;
			    float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
			    return mix(c, vec3(newPeak), g);
			}
			vec3 encode(vec3 c) {
			    c = clamp(c, 0.0, 1.0);
			    return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
			}
			void main() {
			    vec4 h = texture(scene, uv);
			    vec3 c = max(h.rgb, 0.0);
			    if (debugView < 0.5) {
			        if (bloomStrength > 0.0) c = mix(c, texture(bloomTexture, uv).rgb * bloomScale, bloomStrength);
			        c *= exposure * whiteBalance;
			        if (vignette > 0.0) {
			            vec2 q = (uv - 0.5) * vec2(aspect, 1.0) / sqrt(aspect * aspect + 1.0) * 2.0;
			            float r2 = dot(q, q);
			            c *= mix(1.0, 1.0 / ((1.0 + 0.6 * r2) * (1.0 + 0.6 * r2)), vignette);
			        }
			        if (contrast != 1.0) c = 0.18 * pow(c / 0.18 + 1e-6, vec3(contrast));
			        if (saturation != 1.0) c = max(mix(vec3(dot(c, vec3(0.2126, 0.7152, 0.0722))), c, saturation), 0.0);
			        if (toneMode < 0.5) c = aces(c);
			        else if (toneMode < 1.5) c = neutral(c);
			        else if (toneMode < 2.5) c = c / (1.0 + c);
			    }
			    c = encode(c);
			    float noise = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
			    c += (noise - 0.5) / 255.0 * dither;
			    fragColor = vec4(c, transparent > 0.5 ? h.a : 1.0);
			}
			""";
}
