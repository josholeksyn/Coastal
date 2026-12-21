// Raw GLSL 300 es compatible sky dome shader with multi-layer clouds, stars, and moon

export const skyVertexShader = /* glsl */ `
precision highp float;

in vec3 position;

uniform mat4 modelViewMatrix;
uniform mat4 projectionMatrix;

out vec3 vDir;

void main() {
  vDir = normalize(position);
  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
}
`;

export const skyFragmentShader = /* glsl */ `
precision highp float;

in vec3 vDir;

uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uMoonDir;
uniform float uNightAmount;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uSunColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;

out vec4 fragColor;

float hash(vec2 p) {
  return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float hash3(vec3 p) {
  return fract(sin(dot(p, vec3(12.9898, 78.233, 37.719))) * 43758.5453);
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

float cloudFbm(vec2 p) {
  const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
  float s = 0.0;
  s += noise2(p) * 0.46;
  p = rot * p * 2.08 + 7.3;
  s += noise2(p) * 0.24;
  p = rot * p * 2.11 + 19.1;
  s += noise2(p) * 0.14;
  p = rot * p * 2.05 + 37.7;
  s += noise2(p) * 0.09;
  p = rot * p * 2.09 + 61.3;
  s += noise2(p) * 0.045;
  p = rot * p * 2.04 + 89.1;
  s += noise2(p) * 0.025;
  return s;
}

vec3 sToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

void main() {
  vec3 dir = normalize(vDir);
  float up = clamp(dir.y, 0.0, 1.0);

  vec3 skyHorizLin = sToLinear(uSkyHorizon);
  vec3 skyTopLin = sToLinear(uSkyTop);
  vec3 sunColLin = sToLinear(uSunColor);
  vec3 fogColLin = sToLinear(uFogColor);

  float lowSun = smoothstep(0.42, 0.02, max(uSunDir.y, 0.0));
  // Smooth transition from warm golden-amber horizon into deep muted slate-blue zenith
  float skyCurve = pow(up, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
  skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
  vec3 sky = mix(skyHorizLin, skyTopLin, skyCurve);
  float clearFactor = (1.0 - clamp(uFogDensity * 120.0, 0.0, 0.78)) * (1.0 - smoothstep(0.55, 0.92, uCloudCover));

  if (uNightAmount > 0.02 && dir.y > 0.04) {
    // Crisp circular pinpoint stars (jittered inside 3D cells with radial falloff + subtle color temp & twinkle)
    vec3 starPos = dir * 185.0;
    vec3 starCell = floor(starPos);
    vec3 starFrac = fract(starPos) - 0.5;
    float s = hash3(starCell);
    if (s > 0.986) {
      vec3 jitter = vec3(
        hash3(starCell + 13.7) - 0.5,
        hash3(starCell + 29.3) - 0.5,
        hash3(starCell + 47.1) - 0.5
      ) * 0.55;
      float d = length(starFrac - jitter);
      float mag = smoothstep(0.986, 0.9995, s);
      float radius = mix(0.11, 0.22, mag);
      float pinpoint = smoothstep(radius, radius * 0.12, d);
      float twinkle = 0.78 + 0.22 * sin(uTime * (1.8 + mag * 3.5) + s * 120.0);
      vec3 starTint = mix(vec3(1.0, 0.90, 0.76), vec3(0.76, 0.88, 1.0), hash3(starCell + 71.9));
      float elevVis = smoothstep(0.04, 0.26, dir.y);
      sky += starTint * pinpoint * (0.35 + 1.15 * mag) * twinkle * elevVis * uNightAmount * clearFactor;
    }
  }

  float sunCos = max(dot(dir, normalize(uSunDir)), 0.0);
  float dayVis = (1.0 - uNightAmount) * clearFactor;
  // Warm golden-amber Mie aureole hugging the horizon around the sun + crisp white-gold sun core
  vec3 goldMie = mix(sunColLin, vec3(1.0, 0.40, 0.09), lowSun * 0.72);
  float mieHorizon = pow(sunCos, 3.6) * exp(-up * 5.2) * (0.14 + 0.52 * lowSun) * (1.0 - uNightAmount) * (1.0 - uStormAmount * 0.8);
  sky += goldMie * mieHorizon;
  float halo = pow(sunCos, 22.0) * (0.14 + 0.24 * lowSun);
  float sunCorona = pow(sunCos, 180.0) * (0.65 + 0.85 * lowSun);
  float disc = smoothstep(0.99972, 0.99990, sunCos) * (4.6 + 3.2 * lowSun);
  vec3 coreCol = mix(sunColLin, vec3(1.0, 0.95, 0.82), 0.80);
  sky += (goldMie * (halo + sunCorona) + coreCol * disc) * dayVis;

  // Placeholder moon disc disabled until we add a proper textured moon

  float cloudOcc = 0.0;
  if (dir.y > 0.015) {
    vec2 cloudUV = dir.xz / (dir.y + 0.18) * 0.62 + vec2(uTime * 0.010, uTime * 0.005);
    // Subtle domain warp for wispy coastal marine-layer cloud edges
    vec2 warp = vec2(noise2(cloudUV * 1.8 + 4.2), noise2(cloudUV * 1.8 + 17.6)) - 0.5;
    vec2 warpedUV = cloudUV + warp * 0.24;
    float cMain = cloudFbm(warpedUV);
    float cBillow = noise2(warpedUV * 5.4 + vec2(uTime * 0.015, -uTime * 0.008));
    float cWisp = cloudFbm(warpedUV * 4.6 + vec2(uTime * 0.016, -uTime * 0.010));
    float cCirrus = cloudFbm(cloudUV * vec2(2.1, 0.62) + vec2(uTime * 0.008, 12.4));

    float thresh = mix(0.57, 0.29, clamp(uCloudCover, 0.0, 1.0));
    float softness = mix(0.048, 0.10, uCloudCover);
    float mainAlpha = smoothstep(thresh, thresh + softness, cMain + (cWisp - 0.5) * 0.14 + (cBillow - 0.5) * 0.05);
    float cirrusAlpha = smoothstep(0.52, 0.68, cCirrus) * 0.52 * (1.0 - uStormAmount * 0.7);
    float cloudAlpha = clamp(mainAlpha + cirrusAlpha * (1.0 - mainAlpha), 0.0, 0.96);
    // Fade clouds cleanly before the horizon so perspective-compressed clouds don't form a dark grey stripe
    cloudAlpha *= smoothstep(0.035, 0.16, dir.y);
    cloudOcc = cloudAlpha;

    vec2 sunStep = normalize(uSunDir.xz + vec2(0.001)) * 0.12;
    float cSun = cloudFbm(warpedUV + sunStep);
    float cloudThickness = smoothstep(thresh, thresh + 0.30, cMain);
    float silverLining = pow(sunCos, 7.0) * (1.0 - cloudThickness * 0.72) * (1.0 - uNightAmount) * (1.0 - uStormAmount * 0.75);
    float cloudLit = clamp(0.48 + (cMain - cSun) * 5.2 + (cWisp - 0.5) * 0.34 + (cBillow - 0.5) * 0.18 + pow(sunCos, 3.0) * 0.45 - cloudThickness * 0.24, 0.08, 1.0);

    // Volumetric cloud depth in linear HDR: luminous white daytime tops, soft cool-gray undersides, coral-apricot sunset rims
    vec3 apricotRim = mix(sunColLin * 1.30, vec3(1.05, 0.32, 0.09), lowSun * 0.80);
    vec3 dayBright = mix(vec3(1.18, 1.20, 1.24), apricotRim, pow(sunCos, 1.6) * 0.65 * lowSun + lowSun * 0.45);
    dayBright += apricotRim * silverLining * 1.25;
    vec3 coolShadow = mix(vec3(0.15, 0.20, 0.30), skyTopLin * 0.85, 0.32);
    vec3 slateTaupeTop = vec3(0.055, 0.052, 0.095);
    vec3 warmUnderside = mix(slateTaupeTop, vec3(0.62, 0.16, 0.06), pow(sunCos, 2.2) * 0.60);
    vec3 dayShadow = mix(coolShadow, warmUnderside, lowSun * 0.92);
    float sunsetCloudLit = mix(cloudLit, clamp(cloudLit * 0.68 - cloudThickness * 0.28 + pow(sunCos, 3.0) * 0.32, 0.04, 1.0), lowSun * (1.0 - uNightAmount));
    vec3 stormBase = vec3(0.02, 0.028, 0.045);
    vec3 stormTop = vec3(0.085, 0.11, 0.16);

    dayBright = mix(dayBright, stormTop, uStormAmount * 0.85);
    dayShadow = mix(dayShadow, stormBase, uStormAmount * 0.90);

    if (uStormAmount > 0.15) {
      float flash = pow(max(0.0, sin(uTime * 1.7) * sin(uTime * 4.3) * sin(uTime * 7.1)), 14.0);
      dayBright += vec3(0.75, 0.85, 1.0) * flash * uStormAmount * 2.2;
    }

    vec3 dayCloud = mix(dayShadow, dayBright, sunsetCloudLit);
    vec3 nightCloud = mix(skyHorizLin * 0.75, skyHorizLin * 1.25, cloudLit * (1.0 - uStormAmount * 0.5));
    vec3 cloudColor = mix(dayCloud, nightCloud, uNightAmount);

    sky = mix(sky, cloudColor, cloudAlpha);
  }

  // Scale sky horizon mist ceiling with uFogDensity in linear HDR space
  float fogCeil = mix(0.042, 0.34, smoothstep(0.0005, 0.0021, uFogDensity));
  float horizonFog = smoothstep(fogCeil, -0.02, dir.y);
  vec3 horizonBase = mix(fogColLin, max(fogColLin, skyHorizLin), lowSun * (1.0 - uNightAmount) * 0.55);
  vec3 warmHorizonFog = horizonBase + sunColLin * (pow(sunCos, 5.0) * 0.14 * lowSun * (1.0 - uNightAmount) * (1.0 - uStormAmount * 0.8));
  sky = mix(sky, warmHorizonFog, horizonFog);
  sky += goldMie * mieHorizon * 0.18 * horizonFog;
  float sunAboveWater = smoothstep(-0.045, -0.020, dir.y) * smoothstep(-0.08, 0.005, uSunDir.y);
  float cloudTrans = 1.0 - cloudOcc * 0.55;
  float stormMute = (1.0 - uStormAmount * 0.92) * (1.0 - clamp(uFogDensity * 100.0, 0.0, 0.75));
  sky += (coreCol * disc * 0.65 + goldMie * sunCorona * 0.45) * sunAboveWater * cloudTrans * stormMute * (1.0 - uNightAmount);

  // ACES filmic tone map + true sRGB gamma encoding
  vec3 x = max(sky, vec3(0.0));
  vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
  fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
`;
