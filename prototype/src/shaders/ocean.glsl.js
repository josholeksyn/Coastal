// Raw GLSL 300 es compatible coastal ocean shader
// Features: shallow turquoise-to-navy absorption, organic multi-scale wave normals,
// capped Fresnel, sun specular sparkles, and animated shoreline surf.

export const oceanVertexShader = /* glsl */ `
precision highp float;

in vec3 position;

uniform mat4 modelMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;

void main() {
  vWorldPos = (modelMatrix * vec4(position, 1.0)).xyz + uWorldOffset;
  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
}
`;

export const oceanFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform vec3 uWaterShallow;
uniform vec3 uWaterDeep;

out vec4 fragColor;

float hash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float noise2(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(hash(i), hash(i + vec2(1.0, 0.0)), f.x),
    mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}

// Multi-directional animated water height for normal finite-difference
float waveHeight(vec2 p, float t) {
  float h = 0.0;
  // Swells coming from offshore (+X toward -X)
  h += sin(dot(p, vec2(0.11, 0.05)) + t * 1.4) * 0.35;
  h += sin(dot(p, vec2(0.06, -0.13)) + t * 1.1) * 0.28;
  // Organic choppy FBM ripples
  h += (noise2(p * 0.22 + vec2(t * 0.35, -t * 0.22)) - 0.5) * 0.55;
  h += (noise2(p * 0.58 + vec2(-t * 0.45, t * 0.38)) - 0.5) * 0.28;
  h += (noise2(p * 1.45 + vec2(t * 0.70, t * 0.55)) - 0.5) * 0.14;
  return h;
}

// Matches road_spline.js evalCoastSpline(z).x for cheap shoreline distance
float coastCenterX(float z) {
  return sin(z * 0.0045) * 85.0 + sin(z * 0.0115 + 1.2) * 32.0 + cos(z * 0.023 + 0.4) * 10.0;
}

float cellFoam(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  float md = 1.5;
  for (int y = -1; y <= 1; y++) {
    for (int x = -1; x <= 1; x++) {
      vec2 g = vec2(float(x), float(y));
      vec2 o = vec2(hash(i + g), hash(i + g + 17.3));
      float d = length(g + o - f);
      md = min(md, d);
    }
  }
  return smoothstep(0.28, 0.78, md);
}

void main() {
  vec2 p = vWorldPos.xz;
  float dist = length(vWorldPos - uCameraWorldPos);

  float detailFade = 1.0 - smoothstep(120.0, 750.0, dist);
  float eps = 0.45;
  float hC = waveHeight(p, uTime);
  float hX = waveHeight(p + vec2(eps, 0.0), uTime);
  float hZ = waveHeight(p + vec2(0.0, eps), uTime);

  float bumpScale = mix(0.08, 0.28, detailFade);
  vec3 N = normalize(vec3((hC - hX) * bumpScale, eps, (hC - hZ) * bumpScale));

  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  vec3 L = normalize(uSunDir);

  float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
  float beachFactor = smoothstep(0.56, 0.88, beachWave);
  float approxShoreX = coastCenterX(vWorldPos.z) + mix(46.0, 62.0, beachFactor);
  float shoreDist = max(0.0, vWorldPos.x - approxShoreX);
  float shallowT = exp(-shoreDist * 0.014);

  vec3 waterBody = mix(uWaterDeep, uWaterShallow, shallowT);
  waterBody += uWaterShallow * max(0.0, hC) * 0.12 * detailFade;

  const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
  float nA = noise2(p * 0.26 + vec2(uTime * 0.24, uTime * 0.09));
  float nB = noise2((fRot * p) * 0.68 - vec2(uTime * 0.18, uTime * 0.22));
  float kelpMacro = smoothstep(0.66, 0.88, sin(vWorldPos.z * 0.0042 + 1.3) * 0.5 + 0.5);
  float kelpZone = smoothstep(14.0, 26.0, shoreDist) * (1.0 - smoothstep(46.0, 68.0, shoreDist));
  float kelpPatch = smoothstep(0.74, 0.88, nA * 0.65 + nB * 0.35) * kelpZone * kelpMacro * (1.0 - beachFactor * 0.8);
  waterBody = mix(waterBody, vec3(0.06, 0.12, 0.06), kelpPatch * 0.50);

  float fresnel = pow(1.0 - max(dot(N, V), 0.0), 4.5);
  fresnel = clamp(0.03 + 0.40 * fresnel, 0.03, 0.43);
  vec3 color = mix(waterBody, uSkyHorizon * 0.92, fresnel);

  // Multi-octave normal-perturbed specular glitter path (sun & moon)
  vec3 R = reflect(-L, N);
  float rDotV = max(dot(R, V), 0.0);
  float specBroad = pow(rDotV, 36.0) * 0.35;
  float specGlint = pow(rDotV, 260.0) * 2.4;
  float sparkle = pow(rDotV, 700.0) * 4.5 * detailFade;
  color += uSunColor * (specBroad + specGlint + sparkle);

  // Lacy cellular shoreline surf & receding foam trails
  const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
  float lacy = cellFoam((fRot * p) * 0.42 + vec2(uTime * 0.18, -uTime * 0.12));
  float fbmStreak = noise2(p * 0.26 + vec2(uTime * 0.24, uTime * 0.09));
  float surfWave = sin(shoreDist * 0.48 - uTime * 2.1 + fbmStreak * 4.0) * 0.5 + 0.5;
  float foamDepth = smoothstep(13.0, 0.0, shoreDist);
  float shoreFoam = foamDepth * smoothstep(0.38, 0.82, surfWave * 0.50 + lacy * 0.45 + fbmStreak * 0.25);
  float whitecaps = smoothstep(0.80, 0.95, hC * 0.5 + 0.5) * lacy * detailFade * 0.32;
  color = mix(color, vec3(0.92, 0.96, 0.98), clamp(shoreFoam * 0.78 + whitecaps, 0.0, 0.85));

  // Keep foreground water vibrant; apply atmospheric haze further out
  float fogDist = max(0.0, dist - 220.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.85);
  color = mix(color, uFogColor, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(color, 1.0);
}
`;
