// Raw GLSL 300 es compatible sky dome shader with clouds, stars, and moon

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
precision mediump float;

in vec3 vDir;

uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uMoonDir;
uniform float uNightAmount;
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
  s += noise2(p) * 0.52;
  p = rot * p * 2.1 + 7.3;
  s += noise2(p) * 0.28;
  p = rot * p * 2.1 + 19.1;
  s += noise2(p) * 0.20;
  return s;
}

void main() {
  vec3 dir = normalize(vDir);
  float up = clamp(dir.y, 0.0, 1.0);

  vec3 sky = mix(uSkyHorizon, uSkyTop, pow(up, 0.55));
  float clearFactor = 1.0 - clamp(uFogDensity * 140.0, 0.0, 0.80);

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

  if (dir.y > 0.02) {
    vec2 cloudUV = dir.xz / (dir.y + 0.14) * 1.15 + vec2(uTime * 0.008, uTime * 0.004);
    float c = cloudFbm(cloudUV);
    float cloudMask = smoothstep(0.52, 0.78, c) * smoothstep(0.02, 0.18, dir.y) * (1.0 - smoothstep(0.65, 0.95, dir.y));
    vec3 dayCloud = mix(vec3(0.92, 0.95, 0.98), uSunColor * 1.05, pow(sunCos, 2.5) * 0.65);
    vec3 nightCloud = uSkyHorizon * 1.15;
    vec3 cloudColor = mix(dayCloud, nightCloud, uNightAmount);
    sky = mix(sky, cloudColor, cloudMask * mix(0.55, 0.32, uNightAmount));
  }

  float horizonFog = smoothstep(0.18, -0.02, dir.y);
  sky = mix(sky, uFogColor, horizonFog);

  fragColor = vec4(sky, 1.0);
}
`;
