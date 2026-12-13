// Raw GLSL 300 es compatible canopy shell & instanced foliage shaders with Worley treetop crowns

export const canopyVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;
in float aCrownHeight;

uniform mat4 modelMatrix;
uniform mat4 viewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out float vCrownHeight;

void main() {
  vec4 localWorld = modelMatrix * vec4(position, 1.0);
  vWorldPos = localWorld.xyz + uWorldOffset;
  vNormal = normal;
  vColor = vec3(0.11, 0.14, 0.08);
  vCrownHeight = aCrownHeight;
  gl_Position = projectionMatrix * viewMatrix * localWorld;
}
`;

export const foliageVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;
in mat4 instanceMatrix;
in vec3 instanceColor;

uniform mat4 modelMatrix;
uniform mat4 viewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out float vCrownHeight;

void main() {
  vec4 localWorld = modelMatrix * instanceMatrix * vec4(position, 1.0);
  vWorldPos = localWorld.xyz + uWorldOffset;
  vNormal = mat3(modelMatrix) * mat3(instanceMatrix) * normal;
  vColor = instanceColor;
  vCrownHeight = clamp(position.y / 3.2, 0.0, 1.0);
  gl_Position = projectionMatrix * viewMatrix * localWorld;
}
`;

export const foliageFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vCrownHeight;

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

vec4 crownWorley(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  float minD = 2.0;
  vec2 bestDelta = vec2(0.0);
  float cellId = 0.0;
  for (int y = -1; y <= 1; y++) {
    for (int x = -1; x <= 1; x++) {
      vec2 g = vec2(float(x), float(y));
      vec2 o = vec2(hash(i + g), hash(i + g + 31.7));
      vec2 delta = g + o - f;
      float d = dot(delta, delta);
      if (d < minD) {
        minD = d;
        bestDelta = delta;
        cellId = o.x;
      }
    }
  }
  return vec4(bestDelta, sqrt(minD), cellId);
}

void main() {
  vec3 baseN = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float dist = length(vWorldPos - uCameraWorldPos);
  float detailFade = 1.0 - smoothstep(120.0, 680.0, dist);

  vec4 crown = crownWorley(vWorldPos.xz * 0.28);
  float leafFine = noise2(vWorldPos.xz * 1.9 + vec2(vWorldPos.y * 0.8, -vWorldPos.y * 0.7)) * 2.0 - 1.0;
  vec3 crownNormal = normalize(vec3(-crown.x * 1.35, 0.55, -crown.y * 1.35));
  vec3 finePerturb = vec3(leafFine * 0.35, 0.0, (noise2(vWorldPos.xz * 2.3 + 7.1) * 2.0 - 1.0) * 0.35);
  vec3 N = normalize(mix(baseN, crownNormal, 0.65 * detailFade) + finePerturb * detailFade);

  float crownDome = clamp(1.0 - crown.z * 1.35, 0.0, 1.0);
  float tip = clamp(vCrownHeight * 0.60 + crownDome * 0.45 + leafFine * 0.15, 0.0, 1.0);
  vec3 deepShadow = vColor * vec3(0.48, 0.52, 0.46);
  vec3 midOlive = vColor * mix(vec3(0.96, 0.98, 0.80), vec3(1.14, 1.04, 0.74), crown.w);
  vec3 sunlitTip = mix(midOlive * 1.22, vec3(0.25, 0.25, 0.14), 0.36);
  vec3 albedo = mix(deepShadow, sunlitTip, tip);

  float ndotl = max(0.0, (dot(N, L) + 0.18) / 1.18);
  float creviceAO = mix(0.35, 1.0, crownDome * 0.65 + vCrownHeight * 0.35) * mix(0.80, 1.12, leafFine * 0.5 + 0.5);
  vec3 coolFill = uAmbientColor * vec3(0.84, 0.94, 1.12) * creviceAO;
  vec3 warmKey = uSunColor * ndotl * 1.35 * mix(0.55, 1.0, creviceAO);

  float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * step(0.0, L.y);
  float backLit = pow(max(dot(V, -L), 0.0), 3.0) * (0.4 + 0.6 * tip);
  vec3 sss = uSunColor * vec3(0.65, 0.85, 0.35) * backLit * lowSun * 0.35;

  vec3 lit = albedo * (coolFill + warmKey) + sss;

  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.015);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.58 + 0.52 * heightFactor));
  vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(color, 1.0);
}
`;

export const seaStackFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vCrownHeight;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;

out vec4 fragColor;

void main() {
  vec3 N = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  float ndotl = max(dot(N, L), 0.0);

  float wet = 1.0 - smoothstep(0.2, 2.2, vWorldPos.y);
  vec3 rockAlbedo = vColor * mix(1.0, 0.45, wet);
  vec3 lit = rockAlbedo * (uAmbientColor * 0.85 + uSunColor * ndotl * 1.25);

  float foamWave = 0.55 + 0.45 * sin(uTime * 2.0 + vWorldPos.x * 0.6 + vWorldPos.z * 0.5);
  float foamRing = smoothstep(0.95, 0.05, vWorldPos.y) * smoothstep(0.35, 0.85, foamWave);
  lit = mix(lit, vec3(0.90, 0.95, 0.97), foamRing * 0.78);

  float dist = length(vWorldPos - uCameraWorldPos);
  float fogDist = max(0.0, dist - 100.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
  vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(color, 1.0);
}
`;
