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
  s += noise2(p) * 0.50;
  p = rot * p * 2.08 + 7.3;
  s += noise2(p) * 0.26;
  p = rot * p * 2.11 + 19.1;
  s += noise2(p) * 0.15;
  p = rot * p * 2.05 + 37.7;
  s += noise2(p) * 0.09;
  return s;
}

void main() {
  vec3 dir = normalize(vDir);
  float up = clamp(dir.y, 0.0, 1.0);

  vec3 sky = mix(uSkyHorizon, uSkyTop, pow(up, 0.55));
  float clearFactor = (1.0 - clamp(uFogDensity * 120.0, 0.0, 0.78)) * (1.0 - smoothstep(0.55, 0.92, uCloudCover));

  if (uNightAmount > 0.02 && dir.y > 0.04) {
    vec3 starCell = floor(dir * 240.0);
    float s = hash3(starCell);
    float star = smoothstep(0.9965, 0.9996, s) * smoothstep(0.04, 0.30, dir.y);
    sky += vec3(0.85, 0.90, 1.0) * star * uNightAmount * clearFactor * 0.95;
  }

  float sunCos = max(dot(dir, normalize(uSunDir)), 0.0);
  float dayVis = (1.0 - uNightAmount) * clearFactor;
  float halo = pow(sunCos, 10.0) * 0.34;
  float disc = smoothstep(0.9985, 0.9996, sunCos) * 1.4;
  sky += uSunColor * (halo + disc) * dayVis;

  if (uNightAmount > 0.02) {
    float moonCos = max(dot(dir, normalize(uMoonDir)), 0.0);
    float moonHalo = pow(moonCos, 18.0) * 0.22;
    float moonDisc = smoothstep(0.9988, 0.9994, moonCos) * 1.1;
    sky += vec3(0.74, 0.84, 1.0) * (moonHalo + moonDisc) * uNightAmount * clearFactor;
  }

  if (dir.y > 0.015) {
    vec2 cloudUV = dir.xz / (dir.y + 0.18) * 0.58 + vec2(uTime * 0.010, uTime * 0.005);
    float cMain = cloudFbm(cloudUV);
    float cCirrus = cloudFbm(cloudUV * vec2(1.9, 0.65) + vec2(uTime * 0.008, 12.4));

    float thresh = mix(0.58, 0.28, clamp(uCloudCover, 0.0, 1.0));
    float softness = mix(0.11, 0.16, uCloudCover);
    float mainAlpha = smoothstep(thresh, thresh + softness, cMain);
    float cirrusAlpha = smoothstep(0.50, 0.66, cCirrus) * 0.55 * (1.0 - uStormAmount * 0.7);
    float cloudAlpha = clamp(mainAlpha + cirrusAlpha * (1.0 - mainAlpha), 0.0, 0.96);
    cloudAlpha *= smoothstep(0.015, 0.10, dir.y);

    vec2 sunStep = normalize(uSunDir.xz + vec2(0.001)) * 0.14;
    float cSun = cloudFbm(cloudUV + sunStep);
    float cloudLit = clamp(0.55 + (cMain - cSun) * 3.8 + pow(sunCos, 3.0) * 0.45, 0.12, 1.0);

    vec3 dayBright = mix(vec3(0.95, 0.96, 0.98), uSunColor * 1.08, pow(sunCos, 2.2) * 0.65);
    vec3 dayShadow = mix(vec3(0.52, 0.57, 0.66), uSkyHorizon * 0.72, 0.45);
    vec3 stormBase = vec3(0.14, 0.17, 0.23);
    vec3 stormTop = vec3(0.32, 0.36, 0.43);

    dayBright = mix(dayBright, stormTop, uStormAmount * 0.85);
    dayShadow = mix(dayShadow, stormBase, uStormAmount * 0.90);

    if (uStormAmount > 0.15) {
      float flash = pow(max(0.0, sin(uTime * 1.7) * sin(uTime * 4.3) * sin(uTime * 7.1)), 14.0);
      dayBright += vec3(0.75, 0.85, 1.0) * flash * uStormAmount * 1.8;
    }

    vec3 dayCloud = mix(dayShadow, dayBright, cloudLit);
    vec3 nightCloud = mix(uSkyHorizon * 0.75, uSkyHorizon * 1.25, cloudLit * (1.0 - uStormAmount * 0.5));
    vec3 cloudColor = mix(dayCloud, nightCloud, uNightAmount);

    sky = mix(sky, cloudColor, cloudAlpha);
  }

  float horizonFog = smoothstep(0.14, -0.02, dir.y);
  sky = mix(sky, uFogColor, horizonFog);

  fragColor = vec4(sky, 1.0);
}
`;
