// Raw GLSL 300 es compatible highway asphalt & guardrail shaders

export const roadVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;
in vec2 uv;

uniform mat4 modelMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;

void main() {
  vWorldPos = (modelMatrix * vec4(position, 1.0)).xyz + uWorldOffset;
  vNormal = normal;
  vUv = uv;
  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
}
`;

export const roadFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;

uniform vec3 uWorldOffset;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform sampler2D uAsphaltTex;
uniform sampler2D uAsphaltNormal;
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;
uniform float uNightAmount;

out vec4 fragColor;

vec3 rToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
vec3 rTonemap(vec3 hdr) {
  vec3 x = max(hdr, vec3(0.0));
  vec3 m = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
  return pow(clamp(m, 0.0, 1.0), vec3(1.0 / 2.2));
}
vec3 rEvalGGX(vec3 N, vec3 V, vec3 L, vec3 albedoLin, float roughness, float F0) {
  vec3 H = normalize(L + V);
  float NdotL = max(dot(N, L), 0.0);
  if (NdotL <= 0.0) return vec3(0.0);
  float NdotV = max(dot(N, V), 0.001);
  float NdotH = max(dot(N, H), 0.0);
  float HdotV = max(dot(H, V), 0.0);
  float a = roughness * roughness;
  float a2 = a * a;
  float d = NdotH * NdotH * (a2 - 1.0) + 1.0;
  float D = a2 / (3.14159265 * d * d + 1e-5);
  float k = (roughness + 1.0);
  k = (k * k) * 0.125;
  float G = (NdotV / (NdotV * (1.0 - k) + k)) * (NdotL / (NdotL * (1.0 - k) + k));
  float F = F0 + (1.0 - F0) * pow(1.0 - HdotV, 5.0);
  return ((1.0 - F) * albedoLin * 0.31830989 + vec3((D * G * F) / (4.0 * NdotV * NdotL + 1e-4))) * NdotL;
}
float rSampleShadow(vec3 worldPos, vec3 N, vec3 L) {
  if (uShadowStrength <= 0.01) return 1.0;
  vec3 localPos = worldPos - uWorldOffset + N * 0.35;
  vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
  vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
  if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
  float bias = 0.0014 + 0.0024 * (1.0 - max(dot(N, L), 0.0));
  vec2 texel = vec2(1.0 / 1024.0);
  float lit = 0.0;
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5,  0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5,  0.5) * texel).r);
  lit *= 0.25;
  vec2 edge = smoothstep(vec2(0.01), vec2(0.10), proj.xy) * smoothstep(vec2(0.01), vec2(0.10), 1.0 - proj.xy);
  return mix(1.0, lit, edge.x * edge.y * uShadowStrength);
}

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
  float dist = length(vWorldPos - uCameraWorldPos);
  float u = vUv.x; // [-1, 1] across road + shoulder apron
  float absU = abs(u);

  float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
  float beachFactor = smoothstep(0.56, 0.88, beachWave);
  float bridgeWave = sin(vWorldPos.z * 0.0042 + 1.4) * 0.5 + 0.5;
  float bridgeFactor = smoothstep(0.76, 0.90, bridgeWave) * (1.0 - smoothstep(0.10, 0.35, beachFactor));

  // Lightly weathered coastal tarmac: subtle aggregate & gentle wear without heavy blotchiness
  float roadZ = vWorldPos.z;
  float fineGrain = hash(floor(vWorldPos.xz * 7.5)) * 0.042;
  float pebble = noise2(vWorldPos.xz * 3.8) * 0.55 + noise2(vWorldPos.xz * 9.5) * 0.45;
  float macroMottle = noise2(vec2(u * 1.4, roadZ * 0.018));
  float patchNoise = noise2(vec2(u * 2.2, roadZ * 0.032));
  float patchStep = smoothstep(0.46, 0.62, patchNoise) * 0.022 - smoothstep(0.70, 0.84, patchNoise) * 0.016;

  // Subtle, intermittent tar-sealed cracks (only appearing in weathered patches, never continuous snakes)
  float crackMask1 = smoothstep(0.62, 0.84, noise2(vec2(u * 1.4, roadZ * 0.022 + 2.1)));
  float crackMask2 = smoothstep(0.66, 0.86, noise2(vec2(u * 1.6, roadZ * 0.026 + 9.4)));
  float crackWave = sin(roadZ * 0.14 + noise2(vec2(u * 2.0, roadZ * 0.08)) * 4.0) * 0.045;
  float tarCrackLong = smoothstep(0.008, 0.002, abs(u - 0.24 - crackWave)) * 0.032 * crackMask1;
  float crackWave2 = sin(roadZ * 0.19 - noise2(vec2(u * 2.4, roadZ * 0.11)) * 3.5) * 0.05;
  float tarCrackLong2 = smoothstep(0.007, 0.002, abs(u + 0.31 - crackWave2)) * 0.028 * crackMask2;
  float transCrack = smoothstep(0.013, 0.004, abs(fract(roadZ * 0.045 + noise2(vec2(u * 3.5, roadZ * 0.04)) * 0.18) - 0.5)) * smoothstep(0.62, 0.84, macroMottle) * 0.030;

  float tireWear = (exp(-pow((absU - 0.22) * 8.5, 2.0)) + exp(-pow((absU - 0.46) * 8.5, 2.0)));
  float oilStrip = exp(-pow((absU - 0.34) * 9.5, 2.0)) * 0.026;

  // Photographic weathered coastal asphalt texture + subtle tire tracks & oil strip
  vec2 asphaltUv = vWorldPos.xz * 0.15;
  vec3 asphaltPhoto = texture(uAsphaltTex, asphaltUv).rgb;
  vec3 asphalt = asphaltPhoto * 0.62 + patchStep + (macroMottle - 0.5) * 0.012 - tireWear * 0.024 - oilStrip - tarCrackLong - tarCrackLong2 - transCrack;
  // Subtle coastal sand/grit near outer edges
  float dustDrift = smoothstep(0.40, 0.69, absU) * (0.35 + 0.65 * noise2(vec2(u * 4.5, roadZ * 0.11))) * (1.0 - bridgeFactor * 0.75);
  asphalt = mix(asphalt, vec3(0.24, 0.22, 0.18), dustDrift * 0.18);

  // Highway yellow centerline: quantized to 240m chunk-aligned zones (always switching in the gap between dashes)
  // Modes: (1) double solid, (2) single uniform dash, (3) solid + uniform dash on one side (left or right)
  float zoneHash = hash(vec2(floor(roadZ / 240.0), 17.3));
  float dashPhase = fract(vUv.y);
  float dashMask = smoothstep(0.14, 0.155, dashPhase) * (1.0 - smoothstep(0.415, 0.43, dashPhase));
  float leftTrack = smoothstep(0.014, 0.0085, abs(u + 0.026));
  float rightTrack = smoothstep(0.014, 0.0085, abs(u - 0.026));
  float centerTrack = smoothstep(0.014, 0.0085, absU);

  float yellowPattern = 0.0;
  if (zoneHash < 0.44) {
    yellowPattern = max(leftTrack, rightTrack);                      // Double solid
  } else if (zoneHash < 0.68) {
    yellowPattern = centerTrack * dashMask;                          // Single uniform dashed
  } else if (zoneHash < 0.84) {
    yellowPattern = max(leftTrack, rightTrack * dashMask);           // Solid left + dashed right
  } else {
    yellowPattern = max(leftTrack * dashMask, rightTrack);           // Dashed left + solid right
  }
  // Subtle uniform paint grain (never eats chunks out of dashes)
  float paintGrain = 0.78 + 0.14 * noise2(vec2(u * 14.0, roadZ * 0.35));
  float yellowLine = clamp(yellowPattern * paintGrain, 0.0, 0.86);
  vec3 yellowColor = vec3(0.68, 0.50, 0.16);

  // Continuous solid white shoulder lines, subtly weathered & more faded than the yellow centerline
  float edgeGrain = 0.78 + 0.22 * noise2(vec2(u * 14.0, roadZ * 0.30));
  float edgeFade = 0.82 + 0.18 * noise2(vec2(roadZ * 0.012, 9.2));
  float whiteLine = smoothstep(0.019, 0.010, abs(absU - 0.62)) * edgeGrain * edgeFade * 0.54;
  vec3 whiteColor = vec3(0.62, 0.63, 0.64);

  vec3 roadSurf = mix(asphalt, yellowColor, yellowLine);
  roadSurf = mix(roadSurf, whiteColor, whiteLine);

  float edgeNoise = noise2(vec2(u * 5.0, roadZ * 0.22)) * 0.09 + noise2(vec2(u * 12.0, roadZ * 0.75)) * 0.04;
  float gravelMask = smoothstep(0.67, 0.76, absU + edgeNoise - 0.05) * (1.0 - smoothstep(0.15, 0.45, bridgeFactor));
  float bridgeCurb = smoothstep(0.68, 0.74, absU) * smoothstep(0.15, 0.45, bridgeFactor);
  float outerDirtMask = smoothstep(0.84, 0.98, absU + edgeNoise * 0.6);

  vec3 gravelColor = mix(vec3(0.30, 0.28, 0.24), vec3(0.44, 0.39, 0.32), pebble);
  vec3 dirtColor = mix(vec3(0.38, 0.32, 0.23), vec3(0.25, 0.21, 0.16), pebble);
  vec3 shoulder = mix(gravelColor, dirtColor, outerDirtMask);
  vec3 concreteCurb = mix(vec3(0.38, 0.38, 0.36), vec3(0.46, 0.45, 0.42), pebble);

  vec3 albedo = mix(roadSurf, shoulder, gravelMask);
  albedo = mix(albedo, concreteCurb, bridgeCurb);

  // Photographic asphalt normal map & subdued grazing Fresnel sheen
  float detailFade = 1.0 - smoothstep(60.0, 260.0, dist);
  vec3 an = texture(uAsphaltNormal, asphaltUv).xyz * 2.0 - 1.0;
  float aggScale = mix(0.45, 0.22, tireWear) * detailFade;
  vec3 N = normalize(vNormal + vec3(an.x * aggScale, 0.0, an.y * aggScale));

  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float lowSun = smoothstep(0.42, 0.02, max(L.y, 0.0)) * smoothstep(-0.06, 0.05, L.y);
  vec3 albedoLin = rToLinear(albedo);
  vec3 sunLin = rToLinear(uSunColor) * mix(3.6, 4.4, lowSun);
  vec3 ambLin = rToLinear(uAmbientColor);
  vec3 skyHorizLin = rToLinear(uSkyHorizon);
  vec3 fogLin = rToLinear(uFogColor);

  float roughness = mix(mix(0.92, 0.84, tireWear), 0.94, gravelMask);
  float shadow = rSampleShadow(vWorldPos, vNormal, L);
  vec3 rawGGX = rEvalGGX(N, V, L, albedoLin, roughness, 0.014) * sunLin * shadow;
  vec3 directLit = clamp(rawGGX, vec3(0.0), albedoLin * sunLin * 0.55 + vec3(0.18));
  vec3 hemiAmb = mix(vec3(0.06, 0.05, 0.04), ambLin * vec3(0.86, 0.96, 1.15) * 1.10, N.y * 0.5 + 0.5);
  float fresnelStrength = (0.006 + 0.010 * tireWear + 0.018 * lowSun) * (1.0 - uNightAmount * 0.90);
  float asphaltFresnel = pow(1.0 - max(dot(N, V), 0.0), 4.0) * (1.0 - gravelMask) * fresnelStrength;
  vec3 sheenSky = mix(skyHorizLin, sunLin * 0.35, 0.35 * lowSun);

  vec3 lit = albedoLin * hemiAmb + directLit + sheenSky * asphaltFresnel;

  float fogDist = max(0.0, dist - 100.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * 0.25;
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.12, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(rTonemap(color), 1.0);
}
`;

export const guardrailVertexShader = /* glsl */ `
precision highp float;

in vec3 position;
in vec3 normal;

uniform mat4 modelMatrix;
uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;

void main() {
  vWorldPos = (modelMatrix * vec4(position, 1.0)).xyz + uWorldOffset;
  vNormal = normal;
  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
}
`;

export const guardrailFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;

uniform vec3 uWorldOffset;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform sampler2D uAsphaltTex;
uniform sampler2D uAsphaltNormal;
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;
uniform float uNightAmount;

out vec4 fragColor;

vec3 rToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
vec3 rTonemap(vec3 hdr) {
  vec3 x = max(hdr, vec3(0.0));
  vec3 m = (x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14);
  return pow(clamp(m, 0.0, 1.0), vec3(1.0 / 2.2));
}
vec3 rEvalGGX(vec3 N, vec3 V, vec3 L, vec3 albedoLin, float roughness, float F0) {
  vec3 H = normalize(L + V);
  float NdotL = max(dot(N, L), 0.0);
  if (NdotL <= 0.0) return vec3(0.0);
  float NdotV = max(dot(N, V), 0.001);
  float NdotH = max(dot(N, H), 0.0);
  float HdotV = max(dot(H, V), 0.0);
  float a = roughness * roughness;
  float a2 = a * a;
  float d = NdotH * NdotH * (a2 - 1.0) + 1.0;
  float D = a2 / (3.14159265 * d * d + 1e-5);
  float k = (roughness + 1.0);
  k = (k * k) * 0.125;
  float G = (NdotV / (NdotV * (1.0 - k) + k)) * (NdotL / (NdotL * (1.0 - k) + k));
  float F = F0 + (1.0 - F0) * pow(1.0 - HdotV, 5.0);
  return ((1.0 - F) * albedoLin * 0.31830989 + vec3((D * G * F) / (4.0 * NdotV * NdotL + 1e-4))) * NdotL;
}
float rSampleShadow(vec3 worldPos, vec3 N, vec3 L) {
  if (uShadowStrength <= 0.01) return 1.0;
  vec3 localPos = worldPos - uWorldOffset + N * 0.35;
  vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
  vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
  if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
  float bias = 0.0014 + 0.0024 * (1.0 - max(dot(N, L), 0.0));
  vec2 texel = vec2(1.0 / 1024.0);
  float lit = 0.0;
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5,  0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5,  0.5) * texel).r);
  lit *= 0.25;
  vec2 edge = smoothstep(vec2(0.01), vec2(0.10), proj.xy) * smoothstep(vec2(0.01), vec2(0.10), 1.0 - proj.xy);
  return mix(1.0, lit, edge.x * edge.y * uShadowStrength);
}

float gHash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float gNoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(gHash(i), gHash(i + vec2(1.0, 0.0)), f.x),
    mix(gHash(i + vec2(0.0, 1.0)), gHash(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}

void main() {
  vec3 baseN = normalize(vNormal);
  // Corrugated W-beam horizontal rib normal modulation + salt-air weathering
  float rib = sin(vWorldPos.y * 28.0);
  vec3 N = normalize(baseN + vec3(0.0, rib * 0.24, 0.0));
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);

  float patina = gNoise(vec2(vWorldPos.z * 0.65, vWorldPos.y * 4.5));
  float rustSpot = smoothstep(0.72, 0.90, gNoise(vec2(vWorldPos.z * 1.4, vWorldPos.y * 6.0)));
  vec3 steel = mix(vec3(0.48, 0.51, 0.54), vec3(0.64, 0.66, 0.68), patina);
  vec3 albedo = mix(steel, vec3(0.38, 0.24, 0.16), rustSpot * 0.55);

  vec3 albedoLin = pow(max(albedo, vec3(0.0)), vec3(2.2));
  vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * 3.5;
  vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
  vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));
  vec3 skyHorizLin = pow(max(uSkyHorizon, vec3(0.0)), vec3(2.2));
  float ndotl = max(dot(N, L), 0.0);
  vec3 H = normalize(L + V);
  float spec = pow(max(dot(N, H), 0.0), 42.0) * (0.48 - rustSpot * 0.30);
  float fresnel = pow(1.0 - max(dot(N, V), 0.0), 4.0) * 0.18;

  vec3 lit = albedoLin * (ambLin * 1.05 + sunLin * ndotl * 0.34) + sunLin * spec * 0.25 + skyHorizLin * fresnel;

  float dist = length(vWorldPos - uCameraWorldPos);
  float fogDist = max(0.0, dist - 100.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
  vec3 color = mix(lit, fogLin, clamp(fogAmt, 0.0, 1.0));

  vec3 x = max(color, vec3(0.0));
  vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
  fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
`;

export const bridgeFragmentShader = /* glsl */ `
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;

uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform sampler2D uAsphaltTex;
uniform sampler2D uAsphaltNormal;

out vec4 fragColor;

float bHash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float bNoise(vec2 p) {
  vec2 i = floor(p);
  vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  return mix(
    mix(bHash(i), bHash(i + vec2(1.0, 0.0)), f.x),
    mix(bHash(i + vec2(0.0, 1.0)), bHash(i + vec2(1.0, 1.0)), f.x),
    f.y
  );
}

void main() {
  vec3 baseN = normalize(vNormal);
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float dist = length(vWorldPos - uCameraWorldPos);
  float detailFade = 1.0 - smoothstep(100.0, 480.0, dist);

  // Aged coastal board-formed concrete: pour seams, aggregate roughness, vertical rain-runoff streaks
  float horiz = vWorldPos.x + vWorldPos.z;
  float macroStain = bNoise(vec2(horiz * 0.24, vWorldPos.y * 0.14));
  float streaks = bNoise(vec2(horiz * 1.65, vWorldPos.y * 0.08));
  float fineGrain = bNoise(vec2(horiz * 4.8, vWorldPos.y * 4.8));
  float pourSeam = smoothstep(0.92, 1.0, abs(sin(vWorldPos.y * 1.9)));

  float eps = 0.15;
  float gC = bNoise(vec2(horiz * 3.2, vWorldPos.y * 3.2));
  float gH = bNoise(vec2((horiz + eps) * 3.2, vWorldPos.y * 3.2));
  float gY = bNoise(vec2(horiz * 3.2, (vWorldPos.y + eps) * 3.2));
  vec3 N = normalize(baseN + vec3((gC - gH) * 0.45, (gC - gY) * 0.45 + pourSeam * 0.18, (gC - gH) * 0.45) * detailFade);

  vec3 concreteLight = vec3(0.52, 0.50, 0.46);
  vec3 concreteDark = vec3(0.30, 0.29, 0.27);
  vec3 albedo = mix(concreteDark, concreteLight, 0.35 + 0.50 * macroStain + (fineGrain - 0.5) * 0.18);
  albedo *= 1.0 - pourSeam * 0.18;
  // Dark rainwater runoff streaks running down concrete piers
  albedo *= mix(0.76, 1.04, smoothstep(0.28, 0.76, streaks));

  // Wet sea-spray / dark algae collar near surf waterline (0..3.6m)
  float wetBase = 1.0 - smoothstep(0.3, 3.8, vWorldPos.y);
  vec3 algaeTint = vec3(0.14, 0.17, 0.13);
  albedo = mix(albedo, algaeTint, wetBase * 0.62);

  // Underside soffit & under-deck contact AO darkening in linear HDR space
  float soffitAO = mix(0.45, 1.0, smoothstep(-0.6, 0.3, baseN.y));
  vec3 albedoLin = pow(max(albedo, vec3(0.0)), vec3(2.2));
  vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * 3.6;
  vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
  vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));
  float ndotl = max(dot(N, L), 0.0);
  vec3 H = normalize(L + V);
  float wetSpec = pow(max(dot(N, H), 0.0), 48.0) * wetBase * 0.45;

  vec3 hemiAmb = mix(vec3(0.05, 0.06, 0.065), ambLin * vec3(0.86, 0.96, 1.14) * 1.12, N.y * 0.5 + 0.5) * soffitAO;
  vec3 lit = albedoLin * (hemiAmb + sunLin * ndotl * 0.34 * soffitAO) + sunLin * wetSpec * 0.25;

  float fogDist = max(0.0, dist - 100.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * 0.25;
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.12, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  vec3 x = max(color, vec3(0.0));
  vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
  fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
`;
