// Raw GLSL 300 es compatible photographic coastal terrain shader (ACES filmic + sandstone cliffs)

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

uniform vec3 uWorldOffset;
uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uIncludeRoad;
uniform sampler2D uRockTex;
uniform sampler2D uRockNormal;
uniform sampler2D uGrassTex;
uniform sampler2D uGrassNormal;
uniform sampler2D uFoamTex;
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;
uniform vec4 uBeachStrips[4];
uniform vec4 uHouseFootprints[16];

out vec4 fragColor;

vec3 toLinear(vec3 c) {
  return pow(max(c, vec3(0.0)), vec3(2.2));
}

vec3 acesToneMap(vec3 hdr) {
  vec3 x = max(hdr, vec3(0.0));
  vec3 num = x * (2.51 * x + 0.03);
  vec3 den = x * (2.43 * x + 0.59) + 0.14;
  return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
}

// Simplified Cook-Torrance GGX PBR (D, G, F Fresnel) in linear HDR space
vec3 evalGGX(vec3 N, vec3 V, vec3 L, vec3 albedoLin, float roughness, float F0) {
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
  vec3 spec = vec3((D * G * F) / (4.0 * NdotV * NdotL + 1e-4));
  vec3 kD = (1.0 - F) * albedoLin * 0.31830989;
  return (kD + spec) * NdotL;
}

// 4-tap PCF directional shadow lookup with slope-scaled bias & smooth frustum edge fade
float sampleShadow(vec3 worldPos, vec3 N, vec3 L) {
  if (uShadowStrength <= 0.01) return 1.0;
  vec3 localPos = worldPos - uWorldOffset + N * 0.45;
  vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
  vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
  if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
  float bias = 0.0014 + 0.0028 * (1.0 - max(dot(N, L), 0.0));
  vec2 texel = vec2(1.0 / 1024.0);
  float lit = 0.0;
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5, -0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-0.5,  0.5) * texel).r);
  lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 0.5,  0.5) * texel).r);
  lit *= 0.25;
  // Smooth fade near shadow frustum borders so no hard shadow box ever appears
  vec2 edge = smoothstep(vec2(0.01), vec2(0.10), proj.xy) * smoothstep(vec2(0.01), vec2(0.10), 1.0 - proj.xy);
  float fade = edge.x * edge.y * uShadowStrength;
  return mix(1.0, lit, fade);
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

float fbm4(vec2 p) {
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
  float detailFade = 1.0 - smoothstep(180.0, 920.0, dist);

  const mat2 grainRot = mat2(0.866, -0.5, 0.5, 0.866);
  float macroPatch = fbm4(vWorldPos.xz * 0.030);
  float clumpField = fbm4(vWorldPos.xz * 0.15);
  float midDetail = fbm4(grainRot * vWorldPos.xz * 0.48);
  float fineGrain = noise2(grainRot * vWorldPos.xz * 2.1) * 0.6 + noise2(vWorldPos.xz * 5.2 + 7.3) * 0.4;

  float bushSignal = macroPatch * 0.56 + clumpField * 0.42 + midDetail * 0.20 + (fineGrain - 0.5) * 0.24;
  float bushMask = smoothstep(0.52, 0.62, bushSignal);
  float bushEdgeShadow = smoothstep(0.46, 0.54, bushSignal) * (1.0 - bushMask);

  // High-contrast geological strata + photographic triplanar PBR rock & dual-scale coastal grass textures
  float strata = fbm4(vec2(vWorldPos.y * 0.30 + macroPatch * 2.6, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
  float slope = 1.0 - clamp(baseN.y, 0.0, 1.0);
  float farBlend = smoothstep(80.0, 420.0, dist);

  // Triplanar rock texture (dual-scale anti-tiling so large Big Sur cliff faces never look repetitive)
  vec3 triW = pow(abs(baseN), vec3(4.0));
  triW /= (triW.x + triW.y + triW.z + 0.0001);
  vec2 rockUvX = vWorldPos.zy * 0.052;
  vec2 rockUvZ = vWorldPos.xy * 0.052;
  vec2 rockUvY = vWorldPos.xz * 0.052;
  vec3 rockNear = texture(uRockTex, rockUvX).rgb * triW.x
                + texture(uRockTex, rockUvY).rgb * triW.y
                + texture(uRockTex, rockUvZ).rgb * triW.z;
  vec3 rockMacro = texture(uRockTex, grainRot * vWorldPos.zy * 0.017).rgb * triW.x
                 + texture(uRockTex, grainRot * vWorldPos.xz * 0.017).rgb * triW.y
                 + texture(uRockTex, grainRot * vWorldPos.xy * 0.017).rgb * triW.z;
  vec3 rockPhoto = mix(rockNear, rockMacro, 0.34 + 0.30 * farBlend);

  // Triplanar rock normal map
  vec3 rnX = texture(uRockNormal, rockUvX).xyz * 2.0 - 1.0;
  vec3 rnZ = texture(uRockNormal, rockUvZ).xyz * 2.0 - 1.0;
  vec3 rnY = texture(uRockNormal, rockUvY).xyz * 2.0 - 1.0;
  vec3 rockWorldPerturb = vec3(0.0, rnX.y, rnX.x) * triW.x
                        + vec3(rnY.x, 0.0, rnY.y) * triW.y
                        + vec3(rnZ.x, rnZ.y, 0.0) * triW.z;

  // Dual-scale photographic coastal bunchgrass/chaparral texture + normal map
  vec2 grassUvNear = vWorldPos.xz * 0.068;
  vec2 grassUvMacro = grainRot * vWorldPos.xz * 0.022;
  vec3 grassPhoto = mix(texture(uGrassTex, grassUvNear).rgb, texture(uGrassTex, grassUvMacro).rgb, 0.35 + 0.30 * farBlend);
  vec3 gnNear = texture(uGrassNormal, grassUvNear).xyz * 2.0 - 1.0;
  vec3 gnMacro = texture(uGrassNormal, grassUvMacro).xyz * 2.0 - 1.0;
  vec3 grassWorldPerturb = vec3(gnNear.x * 0.7 + gnMacro.x * 0.3, 0.0, gnNear.y * 0.7 + gnMacro.y * 0.3);

  float strataY = noise2(vec2((vWorldPos.y + 0.34) * 0.30 + macroPatch * 2.6, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
  float strataC = noise2(vec2(vWorldPos.y * 0.30 + macroPatch * 2.6, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));

  // Rich coastal vegetation: photographic bunchgrass/sage modulated by macro Big Sur olive gullies & golden ridges
  vec3 oliveDeep = vec3(0.14, 0.21, 0.11);
  vec3 sageDusty = vec3(0.28, 0.32, 0.19);
  vec3 dryGrassTint = vec3(0.54, 0.46, 0.27);
  float gullyMask = smoothstep(0.94, 0.60, vAO);
  vec3 macroVegTint = mix(dryGrassTint, mix(oliveDeep, sageDusty, smoothstep(0.28, 0.72, clumpField)), clamp(0.45 + bushMask * 0.45 + gullyMask * 0.45, 0.0, 1.0));
  vec3 veg = grassPhoto * macroVegTint * 1.45;
  veg *= 1.0 - bushEdgeShadow * 0.28 * detailFade;

  // Exposed photographic fractured greywacke/sandstone cliffs + warm ochre/tan exposed bluffs
  vec3 strataTint = mix(vec3(0.58, 0.56, 0.54), vec3(1.26, 1.04, 0.78), smoothstep(0.24, 0.78, strata));
  float ochreOutcrop = smoothstep(0.56, 0.78, strata * 0.62 + macroPatch * 0.38);
  vec3 rockBase = rockPhoto * strataTint * 0.78;
  vec3 ochreBluff = rockPhoto * vec3(1.22, 0.90, 0.56) * 0.82;
  rockBase = mix(rockBase, ochreBluff, ochreOutcrop * 0.52);

  float roadX = sin(vWorldPos.z * 0.0045) * 85.0 + sin(vWorldPos.z * 0.0115 + 1.2) * 32.0 + cos(vWorldPos.z * 0.023 + 0.4) * 10.0;
  float dxRoad = vWorldPos.x - roadX;
  float seawardMask = smoothstep(4.0, 13.0, dxRoad);
  float highMassif = smoothstep(75.0, 140.0, vWorldPos.y) * 0.42;
  float inlandRock = smoothstep(0.24, 0.40, slope + highMassif + (clumpField - 0.5) * 0.14);
  float seaCliffRock = smoothstep(0.11, 0.22, slope + (clumpField - 0.5) * 0.05);
  float rawRockMask = mix(inlandRock, seaCliffRock, seawardMask);

  // Height-weighted splat blending (chaparral & grass settle sharply into rock crevices)
  float rockH = dot(rockPhoto, vec3(0.35, 0.45, 0.20));
  float grassH = dot(grassPhoto, vec3(0.30, 0.55, 0.15));
  float hA = grassH + (1.0 - rawRockMask);
  float hB = rockH + rawRockMask;
  float hMax = max(hA, hB) - 0.22;
  float wA = max(hA - hMax, 0.0);
  float wB = max(hB - hMax, 0.0);
  float rockMask = wB / (wA + wB + 0.0001);

  float strataBump = (strataC - strataY) * smoothstep(0.16, 0.46, slope) * 1.8 * detailFade;
  vec3 normalPerturb = mix(grassWorldPerturb * 0.52, rockWorldPerturb * 0.92, rockMask) * detailFade;
  vec3 N = normalize(baseN + normalPerturb + vec3(0.0, strataBump, 0.0));

  vec3 seaRock = mix(rockBase, rockPhoto * vec3(0.86, 0.74, 0.58), 0.32);
  vec3 finalRock = mix(rockBase, seaRock, seawardMask);
  vec3 albedo = mix(veg, finalRock, rockMask);

  if (uIncludeRoad > 0.5) {
    float cutBank = smoothstep(-22.0, -13.0, dxRoad) * (1.0 - smoothstep(-8.5, -5.0, dxRoad));
    vec3 cutScree = mix(rockPhoto * vec3(1.18, 0.88, 0.56), rockPhoto * vec3(0.74, 0.58, 0.42), fineGrain);
    albedo = mix(albedo, cutScree, cutBank * 0.80);
  }

  // Wave-splash wet-rock zone (0m..3.5m on cliffs only) + sun-bleached California beach sand with seamless foamy swash
  vec3 sandBeach = mix(vec3(0.76, 0.69, 0.56), vec3(0.64, 0.57, 0.44), fineGrain);
  float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
  float beachFactor = smoothstep(0.50, 0.86, beachWave);
  float beachNoise = (clumpField - 0.5) * 2.2 + (midDetail - 0.5) * 1.1;
  // Extend flatBeach cleanly below sea level (y = -1.5..0m) so dark wetRock never bleeds into the waterline
  float flatBeach = (1.0 - smoothstep(0.08, 0.22, slope)) * smoothstep(-1.5, -0.2, vWorldPos.y) * (1.0 - smoothstep(2.4, 8.2, vWorldPos.y + beachNoise));

  float wetZone = (1.0 - smoothstep(0.4, 3.6, vWorldPos.y)) * smoothstep(-1.0, 0.2, vWorldPos.y) * (1.0 - flatBeach);
  vec3 wetRock = finalRock * 0.30;
  albedo = mix(albedo, wetRock, wetZone * mix(0.40, 0.92, seawardMask));

  // Dynamic wave wash surging smoothly up flat sandy beaches (seamless transition from ocean at y = 0)
  float swashNoise = noise2(vec2(vWorldPos.z * 0.045, vWorldPos.x * 0.035 + uTime * 0.22));
  float swashPhase = sin(uTime * 1.15 + vWorldPos.z * 0.032 + swashNoise * 4.5) * 0.5 + 0.5;
  float swashReach = mix(0.85, 2.45, beachFactor) * (0.48 + 0.52 * swashPhase);
  float wetSandZone = flatBeach * (1.0 - smoothstep(0.25, mix(1.5, 3.2, beachFactor), vWorldPos.y + (swashNoise - 0.5) * 0.55));
  float waterEdgeBlend = flatBeach * (1.0 - smoothstep(0.0, 0.55, vWorldPos.y));
  float swashWater = flatBeach * (1.0 - smoothstep(swashReach - 0.55, swashReach + 0.15, vWorldPos.y));
  float swashFoamEdge = flatBeach * smoothstep(swashReach - 0.65, swashReach - 0.10, vWorldPos.y) * (1.0 - smoothstep(swashReach - 0.10, swashReach + 0.22, vWorldPos.y));
  float foamTexA = texture(uFoamTex, vWorldPos.xz * 0.055 - vec2(uTime * 0.032, 0.0)).r;
  float foamTexB = texture(uFoamTex, grainRot * vWorldPos.xz * 0.11 + vec2(0.0, uTime * 0.018)).r;
  float foamTex = clamp(foamTexA * 0.68 + foamTexB * 0.48, 0.0, 1.0);
  swashFoamEdge *= smoothstep(0.14, 0.65, foamTex);

  vec3 beachSandFinal = mix(sandBeach, sandBeach * 0.66, wetSandZone * 0.88);
  beachSandFinal = mix(beachSandFinal, vec3(0.30, 0.58, 0.60), max(swashWater * 0.55, waterEdgeBlend * 0.80));
  albedo = mix(albedo, beachSandFinal, flatBeach * 0.96);

  // Continuous 6-10m packed gravel frontage apron connecting highway shoulder to beach-house communities
  if (uIncludeRoad > 0.5 && vWorldPos.y > 0.9) {
    float stripMask = 0.0;
    for (int bi = 0; bi < 4; bi++) {
      float activeB = step(0.5, uBeachStrips[bi].w);
      float inZ = smoothstep(uBeachStrips[bi].x - 2.0, uBeachStrips[bi].x + 4.0, vWorldPos.z) *
                  (1.0 - smoothstep(uBeachStrips[bi].y - 4.0, uBeachStrips[bi].y + 2.0, vWorldPos.z));
      stripMask = max(stripMask, activeB * inZ);
    }
    if (stripMask > 0.01) {
      float pulloutX = smoothstep(5.4, 7.0, dxRoad) * (1.0 - smoothstep(14.5, 17.5, dxRoad));
      float pulloutNoise = 0.65 + 0.35 * clumpField;
      vec3 gravelPullout = mix(vec3(0.46, 0.41, 0.33), vec3(0.34, 0.30, 0.24), fineGrain);
      albedo = mix(albedo, gravelPullout, stripMask * pulloutX * pulloutNoise * 0.82);
    }
  }

  // Soft contact shadow AO beneath house footprints
  float houseAO = 0.0;
  for (int hi = 0; hi < 16; hi++) {
    vec4 fp = uHouseFootprints[hi];
    if (fp.z > 0.1) {
      vec2 d = abs(vWorldPos.xz - fp.xy) / fp.zw;
      float boxDist = max(d.x, d.y);
      houseAO = max(houseAO, 1.0 - smoothstep(0.65, 1.25, boxDist));
    }
  }
  albedo *= mix(1.0, 0.68, houseAO);

  // Linear-space PBR lighting: Cook-Torrance GGX + Hemisphere Sky/Ground-Bounce Ambient + 4-tap PCF Directional Shadows
  vec3 L = normalize(uSunDir);
  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  float ndotl = max(dot(N, L), 0.0);
  float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);
  float microAO = mix(0.42, 1.0, vAO) * mix(0.74, 1.0, clumpField);

  vec3 albedoLin = toLinear(albedo);
  vec3 sunLin = toLinear(uSunColor) * mix(3.8, 4.6, lowSun);
  vec3 ambLin = toLinear(uAmbientColor);
  vec3 skyHorizLin = toLinear(uSkyHorizon);
  vec3 fogLin = toLinear(uFogColor);

  // Per-material physical roughness & F0 (wet cliffs/sand glossy ~0.16, dry rock ~0.82, chaparral ~0.90)
  float dryRough = mix(0.90, 0.82, rockMask);
  float wetness = clamp(wetZone * mix(0.45, 1.0, seawardMask) + wetSandZone * 0.85 + swashWater, 0.0, 1.0);
  float roughness = mix(dryRough, 0.15, wetness);
  float F0 = mix(0.035, 0.055, wetness);

  // Cloud-shadow dapples + 1024x1024 directional terrain/bridge/tree PCF shadow
  float cloudPatch = noise2(vWorldPos.xz * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
  float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
  float sunVis = (1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.48 * cloudShadowStrength) * sampleShadow(vWorldPos, baseN, L);
  float ledgeShadow = mix(1.0, clamp(0.72 + 0.38 * (strataC - strataY + 0.5), 0.64, 1.10), rockMask * detailFade);

  // Cook-Torrance GGX direct sun contribution
  vec3 directLit = evalGGX(N, V, L, albedoLin, roughness, F0) * sunLin * sunVis * ledgeShadow * mix(0.55, 1.0, vAO);

  // Physically grounded hemisphere ambient (cool sky blue above, warm coastal ochre or turquoise ocean bounce below)
  vec3 skyAmbient = ambLin * vec3(0.86, 0.96, 1.18) * 1.15;
  float sunBounce = 0.15 + 0.85 * clamp(L.y * 2.5 + 0.15, 0.0, 1.0);
  vec3 ochreGround = vec3(0.11, 0.075, 0.042) * sunBounce;
  vec3 oceanGround = vec3(0.03, 0.095, 0.11) * sunBounce;
  vec3 groundBounce = mix(ochreGround, oceanGround, seawardMask * (1.0 - smoothstep(4.0, 48.0, vWorldPos.y)));
  float backlitShade = mix(1.0, mix(0.38, 1.0, smoothstep(-0.35, 0.35, dot(baseN, L))), lowSun);
  vec3 hemiAmb = mix(groundBounce, skyAmbient, N.y * 0.5 + 0.5) * microAO * mix(1.0, 0.58, lowSun) * backlitShade;

  // Grazing Fresnel sky reflection on mirror-wet cliff bases & wet beach swash
  float fresnelWet = pow(1.0 - max(dot(N, V), 0.0), 4.8) * wetness * 0.22;
  // Subtle warm golden-grass rim highlights on sun-facing ridges
  float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0) * pow(ndotl, 1.8) * (1.0 - rockMask * 0.5);
  vec3 rimGlow = sunLin * rim * lowSun * 0.08 * smoothstep(8.0, 55.0, vWorldPos.y) * sunVis;

  vec3 lit = albedoLin * hemiAmb + directLit + skyHorizLin * fresnelWet + rimGlow;

  // Physically lit lacy whitewater swash foam in linear HDR space
  vec3 swashFoamCol = vec3(0.86, 0.91, 0.96) * (hemiAmb * 1.15 + sunLin * (0.14 + 0.24 * ndotl) * sunVis);
  float swashFoamAmt = clamp(max(swashFoamEdge * 0.90, waterEdgeBlend * (0.55 + 0.38 * foamTex)) + swashWater * 0.35, 0.0, 0.92);
  lit = mix(lit, swashFoamCol, swashFoamAmt);

  // Low-lying coastal marine-layer fog in linear HDR space
  float fogDist = max(0.0, dist - 100.0);
  float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
  float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun);
  vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
  vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(acesToneMap(color), 1.0);
}
`;
