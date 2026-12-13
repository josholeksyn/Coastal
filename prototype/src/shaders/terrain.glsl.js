// Raw GLSL 300 es compatible photographic coastal terrain shader
// Features: multi-scale rock/soil/scrub micro-detail, sharp clumpy chaparral edges,
// stratified cliff bump normals, vertex concavity AO, and cool sky-tinted shadows.

export const terrainVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;
in float aAO;

uniform mat4 modelMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out float vAO;

void main() {
  vec4 mvPos = modelViewMatrix * vec4(position, 1.0);
  vWorldPos = (modelMatrix * vec4(position, 1.0)).xyz + uWorldOffset;
  vNormal = normal;
  vAO = aAO;
  gl_Position = projectionMatrix * mvPos;
}
`;

export const terrainFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in float vAO;

uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;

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

float fbm4(vec2 p) {
  // Rotate each octave to eliminate axis-aligned grid artifacts
  const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
  float s = 0.0;
  s += noise2(p) * 0.50;
  p = rot * p * 2.07 + 13.1;
  s += noise2(p) * 0.26;
  p = rot * p * 2.09 + 29.4;
  s += noise2(p) * 0.14;
  p = rot * p * 2.03 + 51.7;
  s += noise2(p) * 0.10;
  return s;
}

void main() {
  vec3 baseN = normalize(vNormal);
  float dist = length(vWorldPos - uCameraWorldPos);
  float detailFade = 1.0 - smoothstep(100.0, 520.0, dist);

  // Multi-scale world-space noise (rotated to avoid square grid patterns)
  const mat2 grainRot = mat2(0.866, -0.5, 0.5, 0.866);
  float macroPatch = fbm4(vWorldPos.xz * 0.032);
  float clumpField = fbm4(vWorldPos.xz * 0.15);
  float fineGrain = noise2(grainRot * vWorldPos.xz * 1.9) * 0.6 + noise2(vWorldPos.xz * 4.7 + 7.3) * 0.4;

  // Sharp, organic chaparral bush mask (not soft airbrushed blobs)
  float bushSignal = macroPatch * 0.65 + clumpField * 0.45 + (fineGrain - 0.5) * 0.22;
  float bushMask = smoothstep(0.50, 0.59, bushSignal);
  float bushEdgeShadow = smoothstep(0.45, 0.52, bushSignal) * (1.0 - bushMask);

  // Aperiodic FBM rock variation (no repeating horizontal zebra bands)
  float strata = fbm4(vec2(vWorldPos.y * 0.18 + macroPatch * 2.4, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
  float rockCrack = abs(noise2(vWorldPos.xz * 0.55) - 0.5) * 2.0;

  // Bump normal perturbation (stronger on rock/scrub, faded at distance)
  float bumpEps = 0.28;
  float bC = clumpField * 0.65 + fineGrain * 0.35 + strata * 0.25;
  float bX = fbm4((vWorldPos.xz + vec2(bumpEps, 0.0)) * 0.15) * 0.65 + noise2((vWorldPos.xz + vec2(bumpEps, 0.0)) * 2.4) * 0.35 + strata * 0.25;
  float bZ = fbm4((vWorldPos.xz + vec2(0.0, bumpEps)) * 0.15) * 0.65 + noise2((vWorldPos.xz + vec2(0.0, bumpEps)) * 2.4) * 0.35 + strata * 0.25;

  float slope = 1.0 - clamp(baseN.y, 0.0, 1.0);
  float bumpStrength = mix(0.95, 1.65, smoothstep(0.15, 0.45, slope)) * detailFade;
  vec3 N = normalize(baseN + vec3(bC - bX, 0.0, bC - bZ) * bumpStrength);

  // Natural desaturated coastal palette (sandstone/limestone, dry grass, olive chaparral)
  vec3 sandSoil = mix(vec3(0.60, 0.51, 0.37), vec3(0.48, 0.40, 0.28), fineGrain);
  vec3 dryGrass = mix(vec3(0.45, 0.41, 0.24), vec3(0.35, 0.34, 0.19), fineGrain);
  vec3 scrubLight = mix(vec3(0.18, 0.26, 0.13), vec3(0.26, 0.32, 0.16), fineGrain);
  vec3 scrubDark = vec3(0.09, 0.14, 0.08);
  vec3 rockBase = mix(vec3(0.36, 0.30, 0.23), vec3(0.54, 0.43, 0.31), strata);
  rockBase *= mix(0.76, 1.08, smoothstep(0.05, 0.35, rockCrack));

  // Combine dry coastal soil/grass with clumpy 3D-looking scrub bushes
  vec3 ground = mix(sandSoil, dryGrass, smoothstep(0.35, 0.62, macroPatch));
  vec3 bushColor = mix(scrubDark, scrubLight, clamp(clumpField * 1.15, 0.0, 1.0));
  vec3 veg = mix(ground, bushColor, bushMask);
  // Subtle contact shadow under bush edges
  veg *= 1.0 - bushEdgeShadow * 0.28 * detailFade;

  // Steep slopes expose stratified rock & eroded scree
  float rockMask = smoothstep(0.20, 0.42, slope + (clumpField - 0.5) * 0.12);
  vec3 albedo = mix(veg, rockBase, rockMask);

  // Sandy beach / wet dark rock near sea level
  vec3 wetRock = vec3(0.22, 0.20, 0.17);
  vec3 beach = mix(wetRock, sandSoil * 1.12, smoothstep(0.0, 2.2, vWorldPos.y));
  albedo = mix(beach, albedo, smoothstep(1.8, 5.5, vWorldPos.y));

  // Physically grounded lighting: warm sun key + cool sky fill + ridge rim
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float ndotl = max(dot(N, L), 0.0);
  float hemi = 0.45 + 0.55 * N.y;
  float microAO = mix(0.76, 1.0, vAO) * mix(0.82, 1.0, clumpField);

  vec3 coolFill = uAmbientColor * vec3(0.86, 0.94, 1.12) * hemi * microAO;
  vec3 warmKey = uSunColor * ndotl * 1.32 * mix(0.62, 1.0, vAO);

  float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * step(0.0, L.y);
  float rim = pow(1.0 - max(dot(N, V), 0.0), 3.5) * max(dot(N, L) * 0.5 + 0.5, 0.0);
  vec3 rimGlow = uSunColor * rim * lowSun * 0.28 * smoothstep(10.0, 55.0, vWorldPos.y);

  vec3 lit = albedo * (coolFill + warmKey) + rimGlow;

  // Gradual aerial perspective
  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.015);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.58 + 0.52 * heightFactor));
  vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(color, 1.0);
}
`;
