// Raw GLSL 300 es compatible photographic coastal ocean shader (multi-band surf + ACES filmic)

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
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform vec3 uWaterShallow;
uniform vec3 uWaterDeep;
uniform sampler2D uFoamTex;
uniform sampler2D uWaterNormal;

out vec4 fragColor;

vec3 toLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

vec3 acesToneMap(vec3 hdr) {
  vec3 x = max(hdr, vec3(0.0));
  vec3 num = x * (2.51 * x + 0.03);
  vec3 den = x * (2.43 * x + 0.59) + 0.14;
  return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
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

float coastCenterX(float z) {
  return sin(z * 0.0045) * 85.0 + sin(z * 0.0115 + 1.2) * 32.0 + cos(z * 0.023 + 0.4) * 10.0;
}

void main() {
  vec2 p = vWorldPos.xz;
  float dist = length(vWorldPos - uCameraWorldPos);

  // Three non-harmonic, rotated, hardware-mipmapped wave normal layers (zero axis-aligned striping or moire)
  const mat2 wRot1 = mat2(0.84, -0.54, 0.54, 0.84);
  const mat2 wRot2 = mat2(0.59, 0.81, -0.81, 0.59);
  const mat2 wRot3 = mat2(-0.32, 0.95, -0.95, -0.32);
  float footprint = length(fwidth(p));
  float rip2AA = 1.0 - smoothstep(0.22, 0.85, footprint);
  float midAA = 1.0 - smoothstep(0.75, 2.8, footprint);
  float detailFade = 1.0 - smoothstep(140.0, 900.0, dist);

  // Subtle low-frequency domain warp breaks up any residual periodicity in swells
  float swellWarp = noise2(p * 0.009 + vec2(uTime * 0.02, -uTime * 0.015)) * 2.2;
  vec3 wn0 = texture(uWaterNormal, (wRot2 * p) * 0.0065 + vec2(uTime * 0.007, uTime * 0.004)).xyz * 2.0 - 1.0;
  vec3 wn1 = texture(uWaterNormal, (wRot1 * p) * 0.019 + vec2(-uTime * 0.012, uTime * 0.009)).xyz * 2.0 - 1.0;
  vec3 wn2 = texture(uWaterNormal, (wRot3 * p) * 0.053 - vec2(uTime * 0.019, uTime * 0.015)).xyz * 2.0 - 1.0;

  // Rotate each normal layer's XY slope back into world XZ space so waves reflect isotropically
  vec2 n0 = vec2(wn0.x * 0.59 - wn0.y * 0.81, wn0.x * 0.81 + wn0.y * 0.59);
  vec2 n1 = vec2(wn1.x * 0.84 + wn1.y * 0.54, -wn1.x * 0.54 + wn1.y * 0.84);
  vec2 n2 = vec2(-wn2.x * 0.32 - wn2.y * 0.95, wn2.x * 0.95 - wn2.y * 0.32);

  // Gentle organic swell height (warped so it never forms parallel stripes)
  float sw1 = dot(p, vec2(0.055, 0.032)) + swellWarp + uTime * 1.15;
  float sw2 = dot(p, vec2(-0.028, 0.068)) - swellWarp * 0.8 + uTime * 0.92;
  float hC = (sin(sw1) * 0.24 + sin(sw2) * 0.20 + (wn0.x + wn1.y) * 0.28);
  float crest = clamp(hC * 0.65 + 0.45, 0.0, 1.0);

  float ripC = clamp((wn0.z + wn1.z) * 0.25 + 0.5, 0.0, 1.0);
  float rip2C = wn2.x * 0.5 + 0.5;
  float ripDetail = (rip2C - 0.5) * 0.28 * rip2AA + 0.14;

  // Physically realistic ocean wave slopes (sleek liquid ripples, enough distant slope to break up horizon glare)
  vec2 slope = n0 * 0.28 + n1 * (0.34 * max(midAA, 0.35)) + n2 * (0.32 * rip2AA);
  slope += vec2(cos(sw1) * 0.014 - cos(sw2) * 0.008, cos(sw1) * 0.008 + cos(sw2) * 0.014);
  float bumpScale = mix(0.32, 0.48, detailFade);
  vec3 N = normalize(vec3(-slope.x * bumpScale, 1.0, -slope.y * bumpScale));

  vec3 V = normalize(uCameraWorldPos - vWorldPos);
  vec3 L = normalize(uSunDir);

  float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
  float beachFactor = smoothstep(0.56, 0.88, beachWave);
  float bridgeWave = sin(vWorldPos.z * 0.0042 + 1.4) * 0.5 + 0.5;
  float bridgeFactor = smoothstep(0.76, 0.90, bridgeWave) * (1.0 - smoothstep(0.10, 0.35, beachFactor));
  float approxShoreX = coastCenterX(vWorldPos.z) + mix(46.0, 62.0, beachFactor) - bridgeFactor * 44.0;
  float shoreDist = max(0.0, vWorldPos.x - approxShoreX);
  float shallowT = exp(-shoreDist * 0.012);

  // Richer deep Prussian-navy offshore -> bright turquoise shallow coves, naturally tinted by sun/sky warmth
  float cloudPatch = noise2(p * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
  float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
  float sunVis = 1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.45 * cloudShadowStrength;

  vec3 sunLin = toLinear(uSunColor);
  vec3 ambLin = toLinear(uAmbientColor);
  vec3 skyTopLin = toLinear(uSkyTop);
  vec3 skyHorizLin = toLinear(uSkyHorizon);
  vec3 fogLin = toLinear(uFogColor);
  vec3 waterDeepLin = toLinear(uWaterDeep);
  vec3 waterShallowLin = toLinear(uWaterShallow);

  vec3 sunTint = mix(vec3(1.0), sunLin * 1.08, 0.25);
  vec3 waterBody = mix(waterDeepLin * 0.82, waterShallowLin * 1.06, shallowT) * sunTint;
  float seabedGlow = smoothstep(0.55, 0.95, shallowT) * (0.55 + 0.45 * beachFactor) * sunVis;
  waterBody += waterShallowLin * vec3(0.24, 0.36, 0.26) * seabedGlow * 0.35;
  waterBody += waterShallowLin * max(0.0, hC + ripDetail) * 0.14 * detailFade * sunTint;
  waterBody *= mix(0.68, 1.0, sunVis);

  // Subsurface emerald-turquoise glow through backlit wave crests (linear HDR)
  float sssView = pow(max(dot(V, -L), 0.0), 3.5);
  float sssMask = (0.28 + 0.72 * shallowT) * pow(crest, 2.2) * (0.30 + 0.70 * sssView);
  waterBody += waterShallowLin * sunLin * sssMask * 0.42;

  // Sparse sheltered kelp patches
  const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
  float nA = noise2(p * 0.24 + vec2(uTime * 0.22, uTime * 0.08));
  float nB = noise2((fRot * p) * 0.62 - vec2(uTime * 0.16, uTime * 0.20));
  float kelpMacro = smoothstep(0.68, 0.90, sin(vWorldPos.z * 0.0042 + 1.3) * 0.5 + 0.5);
  float kelpZone = smoothstep(16.0, 28.0, shoreDist) * (1.0 - smoothstep(46.0, 68.0, shoreDist));
  float kelpPatch = smoothstep(0.75, 0.88, nA * 0.65 + ripC * 0.35) * kelpZone * kelpMacro * (1.0 - beachFactor * 0.8);
  waterBody = mix(waterBody, vec3(0.006, 0.016, 0.006), kelpPatch * 0.55);

  // Physically based Schlick Fresnel reflecting linear HDR sky dome gradient
  vec3 reflDir = reflect(-V, N);
  float reflUp = clamp(reflDir.y, 0.0, 1.0);
  vec3 skyRefl = mix(skyHorizLin * 0.92, skyTopLin * 1.05, pow(reflUp, 0.58));
  float fresnel = 0.02 + 0.78 * pow(1.0 - max(dot(N, V), 0.0), 5.0);
  fresnel = clamp(fresnel, 0.02, 0.80);
  vec3 color = mix(waterBody, skyRefl, fresnel);

  // Horizon-safe area-sun ocean reflection: uses reflect(-V, N) so the glitter path never pinches to a point at the horizon
  float lowSun = smoothstep(0.38, 0.02, max(L.y, 0.0)) * smoothstep(-0.08, 0.04, L.y);
  vec3 specSunCol = mix(sunLin, vec3(1.0, 0.48, 0.12), lowSun * 0.68) * 2.4;
  vec3 Nglint = normalize(vec3(N.x * 1.15, N.y, N.z * 1.35));
  vec3 R = reflect(-V, Nglint);
  float rDotL = max(dot(R, L), 0.0);
  float specAA = smoothstep(0.35, 2.2, footprint);
  float facetBreak = mix(0.62 + 0.38 * smoothstep(0.25, 0.78, rip2C), 0.74 + 0.26 * smoothstep(0.28, 0.76, ripC), 1.0 - rip2AA);
  float sunDiscRefl = smoothstep(mix(0.9968, 0.9945, lowSun), 0.9996, rDotL) * (1.35 + 1.15 * lowSun) * (0.75 + 0.25 * facetBreak);
  float corePow = mix(140.0, 58.0, specAA);
  float sunColumn = pow(rDotL, corePow) * (1.25 + 1.55 * lowSun) * facetBreak;
  float sunGlow = pow(rDotL, 26.0) * (0.32 + 0.68 * lowSun) * (0.80 + 0.20 * facetBreak);
  float sunSheen = pow(rDotL, 7.0) * (0.10 + 0.28 * lowSun);
  color += specSunCol * (sunDiscRefl + sunColumn + sunGlow + sunSheen) * sunVis;

  // 3D rolling cove breakers: shadowed dark-teal wave trough + translucent seafoam-turquoise wave face + lacy foaming lip
  float foamTexA = texture(uFoamTex, p * 0.036 + vec2(uTime * 0.024, uTime * 0.008)).r;
  float foamTexB = texture(uFoamTex, (fRot * p) * 0.082 - vec2(uTime * 0.018, uTime * 0.020)).r;
  float lacyWeb = clamp(foamTexA * 0.72 + foamTexB * 0.52, 0.0, 1.0);
  float foamHoles = smoothstep(0.14, 0.68, lacyWeb);
  float surfZone = smoothstep(mix(38.0, 66.0, beachFactor), 0.0, shoreDist);
  float swashSurge = sin(uTime * 1.15 + vWorldPos.z * 0.032 + nA * 4.5) * 0.5 + 0.5;
  float wavePhase = shoreDist * 0.34 + uTime * 1.55 + nA * 3.4;
  float waveSin = sin(wavePhase);
  float waveCos = cos(wavePhase);
  float troughShade = smoothstep(0.05, 0.85, -waveCos) * surfZone * smoothstep(4.0, 18.0, shoreDist);
  color *= (1.0 - troughShade * 0.38);
  float waveFace = smoothstep(0.15, 0.88, waveCos) * surfZone * smoothstep(3.0, 14.0, shoreDist);
  color += waterShallowLin * vec3(0.45, 0.82, 0.74) * waveFace * (0.45 + 0.35 * sunVis);

  float breakerCrests = pow(waveSin * 0.5 + 0.5, 4.4);
  float swashWidth = mix(7.0, 20.0, beachFactor) * (0.65 + 0.55 * swashSurge);
  float swashEdge = smoothstep(swashWidth, 0.0, shoreDist) * (0.40 + 0.60 * smoothstep(0.12, 0.72, lacyWeb));
  float multiSurf = surfZone * smoothstep(0.22, 0.70, breakerCrests * 0.86 + lacyWeb * 0.36) * (0.42 + 0.58 * foamHoles);
  float whitecaps = smoothstep(0.74, 0.92, ripC * 0.62 + ripDetail) * detailFade * 0.24;
  float foamAmt = clamp(max(swashEdge * 0.90, multiSurf * 0.92) + whitecaps, 0.0, 0.94);
  float foamNdotL = max(dot(N, L), 0.0);
  vec3 foamColor = vec3(0.86, 0.91, 0.96) * (ambLin * 1.15 + sunLin * (0.42 + 0.78 * foamNdotL) * 1.05);
  color = mix(color, foamColor, foamAmt);

  float fogDist = max(0.0, dist - 220.0);
  float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.85);
  fogAmt = max(fogAmt, smoothstep(1350.0, 2050.0, dist));
  float sunScatter = pow(max(dot(-V, L), 0.0), 3.0) * (0.22 + 0.45 * lowSun);
  vec3 horizonBase = mix(fogLin, max(fogLin, skyHorizLin), lowSun * 0.80);
  vec3 inscatterFog = horizonBase + sunLin * clamp(sunScatter, 0.0, 0.75) * 0.42;
  color = mix(color, inscatterFog, clamp(fogAmt, 0.0, 1.0));

  fragColor = vec4(acesToneMap(color), 1.0);
}
`;
