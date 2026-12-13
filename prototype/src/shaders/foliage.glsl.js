// Raw GLSL 300 es compatible instanced foliage shader with leafy dapple texture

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
out float vLocalY;

void main() {
  vec4 localWorld = modelMatrix * instanceMatrix * vec4(position, 1.0);
  vWorldPos = localWorld.xyz + uWorldOffset;
  vNormal = mat3(modelMatrix) * mat3(instanceMatrix) * normal;
  vColor = instanceColor;
  vLocalY = position.y;
  gl_Position = projectionMatrix * viewMatrix * localWorld;
}
`;

export const foliageFragmentShader = /* glsl */ `
precision mediump float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vLocalY;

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

void main() {
  vec3 N = normalize(vNormal);
  vec3 L = normalize(uSunDir);

  // Leafy canopy dapple so clusters look textured rather than smooth blobs
  const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
  float leafDapple = noise2(vWorldPos.xz * 1.4 + vWorldPos.y * 0.7) * 0.6 +
                     noise2((rot * vWorldPos.xz) * 3.6) * 0.4;

  float ndotl = max(0.0, (dot(N, L) + 0.25) / 1.25);
  float baseAO = clamp(0.55 + vLocalY * 0.20, 0.50, 1.0) * mix(0.72, 1.15, leafDapple);

  vec3 albedo = vColor * mix(0.82, 1.18, leafDapple);
  vec3 lit = albedo * baseAO * (uAmbientColor * 0.85 + uSunColor * ndotl * 1.15);

  float dist = length(vWorldPos - uCameraWorldPos);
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
in float vLocalY;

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
