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
uniform float uIncludeRoad;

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

  // Aperiodic FBM rock variation + vertical fracture lines
  float strata = fbm4(vec2(vWorldPos.y * 0.22 + macroPatch * 2.4, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
  float vertFracture = noise2(vec2((vWorldPos.x + vWorldPos.z) * 0.65, vWorldPos.y * 0.07));
  float rockCrack = abs(noise2(vWorldPos.xz * 0.75) - 0.5) * 2.0;

  float bumpEps = 0.28;
  float bC = clumpField * 0.60 + fineGrain * 0.40 + vertFracture * 0.25;
  float bX = noise2((vWorldPos.xz + vec2(bumpEps, 0.0)) * 0.18) * 0.60 + noise2((vWorldPos.xz + vec2(bumpEps, 0.0)) * 1.9) * 0.40 + noise2(vec2((vWorldPos.x + bumpEps + vWorldPos.z) * 0.65, vWorldPos.y * 0.07)) * 0.25;
  float bZ = noise2((vWorldPos.xz + vec2(0.0, bumpEps)) * 0.18) * 0.60 + noise2((vWorldPos.xz + vec2(0.0, bumpEps)) * 1.9) * 0.40 + noise2(vec2((vWorldPos.x + vWorldPos.z + bumpEps) * 0.65, vWorldPos.y * 0.07)) * 0.25;

  float slope = 1.0 - clamp(baseN.y, 0.0, 1.0);
  float bumpStrength = mix(1.15, 2.65, smoothstep(0.18, 0.45, slope)) * detailFade;
  vec3 N = normalize(baseN + vec3(bC - bX, 0.0, bC - bZ) * bumpStrength);

  // Mottled coastal chaparral palette
  vec3 oliveDeep = mix(vec3(0.11, 0.16, 0.09), vec3(0.16, 0.21, 0.11), fineGrain);
  vec3 sageDusty = mix(vec3(0.24, 0.28, 0.17), vec3(0.29, 0.31, 0.20), fineGrain);
  vec3 brownScrub = mix(vec3(0.26, 0.24, 0.15), vec3(0.20, 0.19, 0.12), fineGrain);
  vec3 dryGrass = mix(vec3(0.46, 0.40, 0.23), vec3(0.36, 0.32, 0.18), fineGrain);

  vec3 rockDark = vec3(0.20, 0.18, 0.16);
  vec3 rockMid = vec3(0.34, 0.30, 0.26);
  vec3 rockBase = mix(rockDark, rockMid, strata);
  rockBase *= mix(0.68, 1.12, smoothstep(0.10, 0.55, rockCrack * 0.6 + vertFracture * 0.4));

  float gullyMask = smoothstep(0.94, 0.62, vAO);
  vec3 chaparral = mix(oliveDeep, sageDusty, smoothstep(0.32, 0.68, clumpField));
  chaparral = mix(chaparral, brownScrub, smoothstep(0.50, 0.78, macroPatch));
  vec3 veg = mix(dryGrass, chaparral, clamp(0.45 + bushMask * 0.45 + gullyMask * 0.45, 0.0, 1.0));
  veg *= 1.0 - bushEdgeShadow * 0.26 * detailFade;

  float highMassif = smoothstep(78.0, 145.0, vWorldPos.y) * 0.45;
  float rockMask = smoothstep(0.26, 0.44, slope + highMassif + (clumpField - 0.5) * 0.12);
  vec3 albedo = mix(veg, rockBase, rockMask);

  if (uIncludeRoad > 0.5) {
    float roadX = sin(vWorldPos.z * 0.0045) * 85.0 + sin(vWorldPos.z * 0.0115 + 1.2) * 32.0 + cos(vWorldPos.z * 0.023 + 0.4) * 10.0;
    float dxRoad = vWorldPos.x - roadX;
    float cutBank = smoothstep(-21.0, -13.0, dxRoad) * (1.0 - smoothstep(-8.5, -5.0, dxRoad));
    vec3 cutScree = mix(vec3(0.48, 0.40, 0.28), vec3(0.36, 0.31, 0.23), fineGrain);
    albedo = mix(albedo, cutScree, cutBank * 0.78);
  }

  vec3 sandSoil = mix(vec3(0.58, 0.48, 0.34), vec3(0.46, 0.37, 0.26), fineGrain);
  vec3 wetRock = vec3(0.19, 0.18, 0.16);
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
