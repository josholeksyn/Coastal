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
in vec2 uv;
in mat4 instanceMatrix;
in vec3 instanceColor;

uniform mat4 modelMatrix;
uniform mat4 viewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out vec2 vUv;
out float vCrownHeight;

void main() {
  vec4 localWorld = modelMatrix * instanceMatrix * vec4(position, 1.0);
  vWorldPos = localWorld.xyz + uWorldOffset;
  vNormal = mat3(modelMatrix) * mat3(instanceMatrix) * normal;
  vColor = instanceColor;
  vUv = uv;
  vCrownHeight = clamp(position.y / 4.8, 0.0, 1.0);
  gl_Position = projectionMatrix * viewMatrix * localWorld;
}
`;

export const treeCardFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in vec2 vUv;
in float vCrownHeight;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform sampler2D uBranchCardTex;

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

void main() {
  vec3 N = normalize(vNormal);
  if (!gl_FrontFacing) N = -N;
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float dist = length(vWorldPos - uCameraWorldPos);

  vec3 albedo;
  float ao = 1.0;
  float isBark = step(vUv.x, -0.1);

  if (isBark > 0.5) {
    // Weathered dark grey-brown coastal Monterey cypress bark with vertical fissure grain
    float fissure = noise2(vec2((vWorldPos.x + vWorldPos.z) * 5.5, vWorldPos.y * 1.4));
    vec3 barkDark = vec3(0.06, 0.05, 0.045);
    vec3 barkGrey = vec3(0.18, 0.16, 0.14);
    albedo = mix(barkDark, barkGrey, smoothstep(0.22, 0.78, fissure));
    ao = mix(0.22, 0.65, clamp(vCrownHeight, 0.0, 1.0));
  } else {
    vec4 card = texture(uBranchCardTex, vUv);
    if (card.a < 0.34) discard;
    // Linear-space photographic cypress needles with natural coastal evergreen green (no double-darkening!)
    vec3 cardLin = pow(max(card.rgb, vec3(0.0)), vec3(2.2));
    vec3 spTint = mix(vec3(0.85, 1.05, 0.78), vec3(1.12, 1.08, 0.74), clamp(vColor.g * 4.5, 0.0, 1.0));
    albedo = cardLin * spTint * 1.45;
    ao = mix(0.24, 1.0, clamp(vCrownHeight * 0.72 + 0.28, 0.0, 1.0));
  }

  float rawNdotL = max(dot(N, L), 0.0);
  float cloudPatch = noise2(vWorldPos.xz * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
  float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
  float sunVis = 1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.48 * cloudShadowStrength;

  float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);
  vec3 albedoLin = (isBark > 0.5) ? pow(max(albedo, vec3(0.0)), vec3(2.2)) : albedo;
  vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * mix(3.4, 4.2, lowSun);
  vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
  vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));

  float keyCurve = mix(max(0.0, (dot(N, L) + 0.15) / 1.15), pow(rawNdotL, 2.5), lowSun * 0.85);
  vec3 skyAmb = ambLin * vec3(0.76, 0.88, 1.08) * 1.10;
  vec3 groundAmb = vec3(0.06, 0.045, 0.025) * (0.3 + 0.7 * clamp(L.y * 2.5 + 0.2, 0.0, 1.0));
  vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * ao * mix(0.92, 0.58, lowSun);
  vec3 warmKey = sunLin * keyCurve * 0.44 * mix(0.25, 1.0, ao) * sunVis;

  float backLit = pow(max(dot(V, -L), 0.0), 4.0) * (1.0 - isBark) * smoothstep(0.4, 1.0, vCrownHeight);
  vec3 sss = sunLin * vec3(0.24, 0.34, 0.08) * backLit * (0.04 + 0.12 * lowSun);

  vec3 lit = albedoLin * (hemiAmb + warmKey) + sss;

  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun);
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  vec3 x = max(color, vec3(0.0));
  vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
  fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
`;

export const foliageFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vCrownHeight;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform sampler2D uFoliageTex;
uniform sampler2D uFoliageNormal;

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
  float detailFade = 1.0 - smoothstep(220.0, 980.0, dist);

  // Triplanar dual-scale photographic Monterey cypress & coastal pine canopy texture (crisp even on steep slopes)
  const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
  float farBlend = smoothstep(85.0, 380.0, dist);
  vec3 triW = pow(abs(baseN), vec3(3.0));
  triW /= (triW.x + triW.y + triW.z + 0.0001);
  vec2 uvY = vWorldPos.xz * 0.20;
  vec2 uvX = vWorldPos.zy * 0.20;
  vec2 uvZ = vWorldPos.xy * 0.20;
  vec3 folNear = texture(uFoliageTex, uvY).rgb * triW.y
               + texture(uFoliageTex, uvX).rgb * triW.x
               + texture(uFoliageTex, uvZ).rgb * triW.z;
  vec3 folMacro = texture(uFoliageTex, fRot * vWorldPos.xz * 0.072).rgb * triW.y
                + texture(uFoliageTex, fRot * vWorldPos.zy * 0.072).rgb * triW.x
                + texture(uFoliageTex, fRot * vWorldPos.xy * 0.072).rgb * triW.z;
  vec3 folPhoto = mix(folNear, folMacro, 0.34 + 0.30 * farBlend);

  vec3 fnY = texture(uFoliageNormal, uvY).xyz * 2.0 - 1.0;
  vec3 fnX = texture(uFoliageNormal, uvX).xyz * 2.0 - 1.0;
  vec3 fnZ = texture(uFoliageNormal, uvZ).xyz * 2.0 - 1.0;
  vec3 folPerturb = vec3(fnY.x, 0.0, fnY.y) * triW.y
                  + vec3(0.0, fnX.y, fnX.x) * triW.x
                  + vec3(fnZ.x, fnZ.y, 0.0) * triW.z;

  // Organic domain-warped treetop variation (replaces rigid Voronoi turtle-shell cells with natural photographic needles)
  vec2 warpOff = vec2(noise2(vWorldPos.xz * 0.18 + 3.1), noise2(vWorldPos.xz * 0.18 + 19.7)) - 0.5;
  vec4 crownTop = crownWorley(vWorldPos.xz * 0.22 + warpOff * 1.35);
  float organicClump = noise2(vWorldPos.xz * 0.11 + 5.2) * 0.6 + noise2(fRot * vWorldPos.xz * 0.27 + 11.4) * 0.4;
  float crownDome = clamp(1.0 - crownTop.z * 1.10, 0.0, 1.0);
  vec3 crownN = normalize(vec3(-crownTop.x * 0.65, 0.85, -crownTop.y * 0.65));
  vec3 N = normalize(mix(baseN, crownN, 0.18 * detailFade) + folPerturb * 1.25 * detailFade);

  float needleLum = dot(folPhoto, vec3(0.3, 0.6, 0.1));
  float leafFine = (needleLum - 0.18) * 3.2;
  float combinedDome = organicClump * 0.42 + crownDome * 0.16 + clamp(needleLum * 2.8, 0.0, 1.0) * 0.42;

  // Organic feathery silhouette cutout along canopy shell edges driven by photographic needle gaps
  float edgeCut = vCrownHeight + (combinedDome - 0.45) * 0.34 + leafFine * 0.20;
  if (edgeCut < 0.20) discard;

  float baseShadow = smoothstep(0.10, 0.44, edgeCut);
  float tip = clamp(vCrownHeight * 0.55 + combinedDome * 0.45, 0.0, 1.0) * mix(0.62, 1.0, baseShadow);

  // Linear-space photographic coastal evergreen canopy
  float sp = clamp(organicClump * 0.65 + crownTop.w * 0.35, 0.0, 1.0);
  vec3 folLin = pow(max(folPhoto, vec3(0.0)), vec3(2.2));
  vec3 tintCypress = vec3(0.76, 0.98, 0.70);
  vec3 tintLiveOak = vec3(0.96, 1.00, 0.66);
  vec3 tintSage = vec3(1.02, 1.02, 0.78);
  vec3 speciesTint = mix(tintCypress, tintLiveOak, smoothstep(0.18, 0.62, sp));
  speciesTint = mix(speciesTint, tintSage, smoothstep(0.62, 0.92, sp));

  vec3 albedoLin = folLin * speciesTint * mix(0.72, 1.22, pow(tip, 1.05));
  float leafMid = clamp(needleLum * 2.5, 0.0, 1.0);

  float rawNdotL = max(dot(N, L), 0.0);
  float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);
  float ndotl = mix(max(0.0, (dot(N, L) + 0.12) / 1.12), pow(rawNdotL, 2.5), lowSun * 0.85);
  // Soft drifting cloud-shadow dapples across the forest canopy
  float cloudPatch = noise2(vWorldPos.xz * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
  float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
  float sunVis = 1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.48 * cloudShadowStrength;
  vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * mix(3.5, 4.4, lowSun);
  vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
  vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));

  float gapAO = pow(clamp(combinedDome * 0.45 + vCrownHeight * 0.55, 0.0, 1.0), 1.10);
  float creviceAO = mix(0.42, 0.96, gapAO * mix(0.58, 1.0, baseShadow)) * mix(0.82, 1.12, leafMid);
  vec3 skyAmb = ambLin * vec3(0.76, 0.88, 1.08) * 1.12;
  vec3 groundAmb = vec3(0.06, 0.045, 0.025) * (0.3 + 0.7 * clamp(L.y * 2.5 + 0.2, 0.0, 1.0));
  vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * creviceAO * mix(0.92, 0.58, lowSun);
  vec3 warmKey = sunLin * ndotl * 0.46 * mix(0.22, 1.0, creviceAO) * sunVis;

  float backLit = pow(max(dot(V, -L), 0.0), 4.0) * (0.3 + 0.7 * tip);
  vec3 sss = sunLin * vec3(0.24, 0.34, 0.08) * backLit * lowSun * 0.12;
  vec3 H = normalize(L + V);
  float leafSheen = pow(max(dot(N, H), 0.0), 22.0) * (0.015 + 0.03 * tip) * creviceAO * detailFade;

  vec3 lit = albedoLin * (hemiAmb + warmKey) + sss + sunLin * leafSheen;

  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun);
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  vec3 x = max(color, vec3(0.0));
  vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
  fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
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
uniform sampler2D uRockTex;
uniform sampler2D uRockNormal;

out vec4 fragColor;

float sHash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float sNoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(sHash(i), sHash(i + vec2(1.0, 0.0)), f.x),
    mix(sHash(i + vec2(0.0, 1.0)), sHash(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}

void main() {
  vec3 baseN = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float dist = length(vWorldPos - uCameraWorldPos);
  float detailFade = 1.0 - smoothstep(100.0, 520.0, dist);

  // Triplanar photographic fractured cliff rock texture & normal map in linear HDR space
  vec3 triW = pow(abs(baseN), vec3(4.0));
  triW /= (triW.x + triW.y + triW.z + 0.0001);
  vec2 rUvX = vWorldPos.zy * 0.11;
  vec2 rUvY = vWorldPos.xz * 0.11;
  vec2 rUvZ = vWorldPos.xy * 0.11;
  vec3 rockPhoto = texture(uRockTex, rUvX).rgb * triW.x
                 + texture(uRockTex, rUvY).rgb * triW.y
                 + texture(uRockTex, rUvZ).rgb * triW.z;
  vec3 rnX = texture(uRockNormal, rUvX).xyz * 2.0 - 1.0;
  vec3 rnY = texture(uRockNormal, rUvY).xyz * 2.0 - 1.0;
  vec3 rnZ = texture(uRockNormal, rUvZ).xyz * 2.0 - 1.0;
  vec3 rPerturb = vec3(0.0, rnX.y, rnX.x) * triW.x + vec3(rnY.x, 0.0, rnY.y) * triW.y + vec3(rnZ.x, rnZ.y, 0.0) * triW.z;
  vec3 N = normalize(baseN + rPerturb * 0.95 * detailFade);
  float fracC = sNoise(vWorldPos.xz * 1.1 + vec2(vWorldPos.y * 0.35));

  float ndotl = max(dot(N, L), 0.0);
  float wet = 1.0 - smoothstep(0.15, 3.4, vWorldPos.y);
  vec3 bandedRock = rockPhoto * mix(vec3(0.68, 0.66, 0.64), vec3(1.06, 0.94, 0.82), vColor.r * 2.4);
  float topCap = smoothstep(0.62, 0.88, N.y) * smoothstep(2.5, 5.5, vWorldPos.y);
  bandedRock = mix(bandedRock, vec3(0.44, 0.42, 0.35), topCap * 0.42);
  vec3 rockAlbedoLin = pow(max(bandedRock * mix(1.0, 0.14, wet), vec3(0.0)), vec3(2.2));

  vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * 3.6;
  vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
  vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));
  vec3 H = normalize(L + V);
  float wetSpec = pow(max(dot(N, H), 0.0), 72.0) * wet * 0.85;
  vec3 hemiAmb = mix(vec3(0.03, 0.075, 0.09), ambLin * vec3(0.84, 0.95, 1.16) * 1.10, N.y * 0.5 + 0.5);
  vec3 lit = rockAlbedoLin * (hemiAmb + sunLin * ndotl * 0.36) + sunLin * wetSpec * 0.30;

  float foamWave = 0.55 + 0.45 * sin(uTime * 2.0 + vWorldPos.x * 0.6 + vWorldPos.z * 0.5 + fracC * 3.2);
  float foamRing = smoothstep(1.15, 0.05, vWorldPos.y) * smoothstep(0.32, 0.82, foamWave);
  vec3 foamLit = vec3(0.86, 0.91, 0.96) * (ambLin * 1.15 + sunLin * (0.14 + 0.24 * ndotl));
  lit = mix(lit, foamLit, foamRing * 0.82);

  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * 0.25;
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.12, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  vec3 x = max(color, vec3(0.0));
  vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
  fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
`;
