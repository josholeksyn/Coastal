package com.joko.coastalhighway.gl

object Shaders {
    const val TERRAIN_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in float aAO;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out float vAO;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    vNormal = aNormal;
    vAO = aAO;
    gl_Position = uViewProj * localPos;
}
"""

    const val TERRAIN_FRAG = """#version 300 es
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

    const mat2 grainRot = mat2(0.866, -0.5, 0.5, 0.866);
    float macroPatch = fbm4(vWorldPos.xz * 0.032);
    float clumpField = fbm4(vWorldPos.xz * 0.15);
    float fineGrain = noise2(grainRot * vWorldPos.xz * 1.9) * 0.6 + noise2(vWorldPos.xz * 4.7 + 7.3) * 0.4;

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

    // Mottled coastal chaparral palette: deep olive, dusty sage, muted brown-green, dry golden grass
    vec3 oliveDeep = mix(vec3(0.11, 0.16, 0.09), vec3(0.16, 0.21, 0.11), fineGrain);
    vec3 sageDusty = mix(vec3(0.24, 0.28, 0.17), vec3(0.29, 0.31, 0.20), fineGrain);
    vec3 brownScrub = mix(vec3(0.26, 0.24, 0.15), vec3(0.20, 0.19, 0.12), fineGrain);
    vec3 dryGrass = mix(vec3(0.46, 0.40, 0.23), vec3(0.36, 0.32, 0.18), fineGrain);

    // Weathered dark gray-brown craggy cliff rock
    vec3 rockDark = vec3(0.20, 0.18, 0.16);
    vec3 rockMid = vec3(0.34, 0.30, 0.26);
    vec3 rockBase = mix(rockDark, rockMid, strata);
    rockBase *= mix(0.68, 1.12, smoothstep(0.10, 0.55, rockCrack * 0.6 + vertFracture * 0.4));

    // Blend mottled chaparral & dry golden grass across slopes & concave gullies
    float gullyMask = smoothstep(0.94, 0.62, vAO);
    vec3 chaparral = mix(oliveDeep, sageDusty, smoothstep(0.32, 0.68, clumpField));
    chaparral = mix(chaparral, brownScrub, smoothstep(0.50, 0.78, macroPatch));
    vec3 veg = mix(dryGrass, chaparral, clamp(0.45 + bushMask * 0.45 + gullyMask * 0.45, 0.0, 1.0));
    veg *= 1.0 - bushEdgeShadow * 0.26 * detailFade;

    // Transition into fractured gray-brown cliff rock on steep slopes (N.y < 0.65) and high upper massifs
    float highMassif = smoothstep(78.0, 145.0, vWorldPos.y) * 0.45;
    float rockMask = smoothstep(0.26, 0.44, slope + highMassif + (clumpField - 0.5) * 0.12);
    vec3 albedo = mix(veg, rockBase, rockMask);

    // Exposed ochre/tan soil & loose scree along the inland road cut-bank
    if (uIncludeRoad > 0.5) {
        float roadX = sin(vWorldPos.z * 0.0045) * 85.0 + sin(vWorldPos.z * 0.0115 + 1.2) * 32.0 + cos(vWorldPos.z * 0.023 + 0.4) * 10.0;
        float dxRoad = vWorldPos.x - roadX;
        float cutBank = smoothstep(-21.0, -13.0, dxRoad) * (1.0 - smoothstep(-8.5, -5.0, dxRoad));
        vec3 cutScree = mix(vec3(0.48, 0.40, 0.28), vec3(0.36, 0.31, 0.23), fineGrain);
        albedo = mix(albedo, cutScree, cutBank * 0.78);
    }

    // Sandy beach / wet dark rock near sea level
    vec3 sandSoil = mix(vec3(0.58, 0.48, 0.34), vec3(0.46, 0.37, 0.26), fineGrain);
    vec3 wetRock = vec3(0.19, 0.18, 0.16);
    vec3 beach = mix(wetRock, sandSoil * 1.12, smoothstep(0.0, 2.2, vWorldPos.y));
    albedo = mix(beach, albedo, smoothstep(1.8, 5.5, vWorldPos.y));

    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float ndotl = max(dot(N, L), 0.0);
    float hemi = 0.45 + 0.55 * N.y;
    float microAO = mix(0.76, 1.0, vAO) * mix(0.82, 1.0, clumpField);

    // Cool sky-tinted shadow fill vs. warm directional sun key
    vec3 coolFill = uAmbientColor * vec3(0.86, 0.94, 1.12) * hemi * microAO;
    vec3 warmKey = uSunColor * ndotl * 1.32 * mix(0.62, 1.0, vAO);

    // Subtle ridge-crest Fresnel rim glow during low-angle sunrise/sunset
    float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * step(0.0, L.y);
    float rim = pow(1.0 - max(dot(N, V), 0.0), 3.5) * max(dot(N, L) * 0.5 + 0.5, 0.0);
    vec3 rimGlow = uSunColor * rim * lowSun * 0.28 * smoothstep(10.0, 55.0, vWorldPos.y);

    vec3 lit = albedo * (coolFill + warmKey) + rimGlow;

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.015);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * (0.58 + 0.52 * heightFactor));
    vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val OCEAN_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    gl_Position = uViewProj * localPos;
}
"""

    const val OCEAN_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;

uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform vec3 uWaterShallow;
uniform vec3 uWaterDeep;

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

float waveHeight(vec2 p, float t) {
    float h = 0.0;
    h += sin(dot(p, vec2(0.11, 0.05)) + t * 1.4) * 0.35;
    h += sin(dot(p, vec2(0.06, -0.13)) + t * 1.1) * 0.28;
    h += (noise2(p * 0.22 + vec2(t * 0.35, -t * 0.22)) - 0.5) * 0.55;
    h += (noise2(p * 0.58 + vec2(-t * 0.45, t * 0.38)) - 0.5) * 0.28;
    h += (noise2(p * 1.45 + vec2(t * 0.70, t * 0.55)) - 0.5) * 0.14;
    return h;
}

float coastCenterX(float z) {
    return sin(z * 0.0045) * 85.0 + sin(z * 0.0115 + 1.2) * 32.0 + cos(z * 0.023 + 0.4) * 10.0;
}

void main() {
    vec2 p = vWorldPos.xz;
    float dist = length(vWorldPos - uCameraWorldPos);

    float detailFade = 1.0 - smoothstep(120.0, 750.0, dist);
    float eps = 0.45;
    // Fast analytical swell derivatives (3 directional swells) + 2-tap ripple noise
    float sw1 = dot(p, vec2(0.11, 0.05)) + uTime * 1.4;
    float sw2 = dot(p, vec2(0.06, -0.13)) + uTime * 1.1;
    float sw3 = dot(p, vec2(0.042, 0.025)) + uTime * 0.85; // long offshore swell band
    float hC = sin(sw1) * 0.30 + sin(sw2) * 0.24 + sin(sw3) * 0.25;
    float ripC = noise2(p * 0.28 + vec2(uTime * 0.35, -uTime * 0.22));
    float ripX = noise2((p + vec2(eps, 0.0)) * 0.28 + vec2(uTime * 0.35, -uTime * 0.22));
    float ripZ = noise2((p + vec2(0.0, eps)) * 0.28 + vec2(uTime * 0.35, -uTime * 0.22));
    float ripDetail = noise2(p * 0.95 - vec2(uTime * 0.45, uTime * 0.38)) * 0.35;

    float dhdx = cos(sw1) * 0.033 + cos(sw2) * 0.014 + cos(sw3) * 0.011 + (ripX - ripC) * 0.9;
    float dhdz = cos(sw1) * 0.015 - cos(sw2) * 0.031 + cos(sw3) * 0.006 + (ripZ - ripC) * 0.9;
    float bumpScale = mix(0.20, 0.55, detailFade);
    vec3 N = normalize(vec3(-dhdx * bumpScale, 1.0, -dhdz * bumpScale));

    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    vec3 L = normalize(uSunDir);

    float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
    float beachFactor = smoothstep(0.56, 0.88, beachWave);
    float approxShoreX = coastCenterX(vWorldPos.z) + mix(46.0, 62.0, beachFactor);
    float shoreDist = max(0.0, vWorldPos.x - approxShoreX);
    float shallowT = exp(-shoreDist * 0.014);

    vec3 waterBody = mix(uWaterDeep, uWaterShallow, shallowT);
    waterBody += uWaterShallow * max(0.0, hC + ripDetail) * 0.10 * detailFade;

    // Occasional organic kelp forest patches in sheltered coves (sparse along coast)
    const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
    float nA = noise2(p * 0.26 + vec2(uTime * 0.24, uTime * 0.09));
    float nB = noise2((fRot * p) * 0.68 - vec2(uTime * 0.18, uTime * 0.22));
    float kelpMacro = smoothstep(0.66, 0.88, sin(vWorldPos.z * 0.0042 + 1.3) * 0.5 + 0.5);
    float kelpZone = smoothstep(14.0, 26.0, shoreDist) * (1.0 - smoothstep(46.0, 68.0, shoreDist));
    float kelpPatch = smoothstep(0.74, 0.88, nA * 0.65 + ripC * 0.35) * kelpZone * kelpMacro * (1.0 - beachFactor * 0.8);
    waterBody = mix(waterBody, vec3(0.06, 0.12, 0.06), kelpPatch * 0.50);

    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 4.5);
    fresnel = clamp(0.03 + 0.40 * fresnel, 0.03, 0.43);
    vec3 color = mix(waterBody, uSkyHorizon * 0.92, fresnel);

    // Multi-octave normal-perturbed specular glitter path (sun & moon)
    vec3 R = reflect(-L, N);
    float rDotV = max(dot(R, V), 0.0);
    float specBroad = pow(rDotV, 36.0) * 0.35;
    float specGlint = pow(rDotV, 260.0) * 2.4;
    float sparkle = pow(rDotV, 700.0) * 4.5 * detailFade;
    color += uSunColor * (specBroad + specGlint + sparkle);

    // Lacy shoreline surf breakup using 2 rotated noise octaves
    float lacy = smoothstep(0.28, 0.78, abs(nA - nB) * 1.6 + nB * 0.45);
    float surfWave = sin(shoreDist * 0.48 - uTime * 2.1 + nA * 4.0) * 0.5 + 0.5;
    float foamDepth = smoothstep(13.0, 0.0, shoreDist);
    float shoreFoam = foamDepth * smoothstep(0.38, 0.82, surfWave * 0.50 + lacy * 0.45 + nA * 0.25);
    float whitecaps = smoothstep(0.76, 0.94, ripC * 0.65 + ripDetail) * detailFade * 0.28;
    color = mix(color, vec3(0.92, 0.96, 0.98), clamp(shoreFoam * 0.78 + whitecaps, 0.0, 0.85));

    float fogDist = max(0.0, dist - 220.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.85);
    color = mix(color, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val SKY_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;

uniform mat4 uViewProj;
uniform vec3 uCamLocalPos;

out vec3 vDir;

void main() {
    vDir = normalize(aPosition);
    gl_Position = uViewProj * vec4(aPosition * 1500.0 + uCamLocalPos, 1.0);
}
"""

    const val SKY_FRAG = """#version 300 es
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

    // Stars at night (hidden behind thick clouds)
    if (uNightAmount > 0.02 && dir.y > 0.04) {
        vec3 starCell = floor(dir * 240.0);
        float s = hash3(starCell);
        float star = smoothstep(0.9965, 0.9996, s) * smoothstep(0.04, 0.30, dir.y);
        sky += vec3(0.85, 0.90, 1.0) * star * uNightAmount * clearFactor * 0.95;
    }

    // Sun disc + Mie glow (muted by heavy overcast/storm)
    float sunCos = max(dot(dir, normalize(uSunDir)), 0.0);
    float dayVis = (1.0 - uNightAmount) * clearFactor;
    float halo = pow(sunCos, 10.0) * 0.34;
    float disc = smoothstep(0.9985, 0.9996, sunCos) * 1.4;
    sky += uSunColor * (halo + disc) * dayVis;

    // Moon disc + silver halo at night
    if (uNightAmount > 0.02) {
        float moonCos = max(dot(dir, normalize(uMoonDir)), 0.0);
        float moonHalo = pow(moonCos, 18.0) * 0.22;
        float moonDisc = smoothstep(0.9988, 0.9994, moonCos) * 1.1;
        sky += vec3(0.74, 0.84, 1.0) * (moonHalo + moonDisc) * uNightAmount * clearFactor;
    }

    // Multi-layer procedural clouds (wispy high cirrus + 3D-shaded cumulus/storm deck)
    if (dir.y > 0.015) {
        vec2 cloudUV = dir.xz / (dir.y + 0.18) * 0.58 + vec2(uTime * 0.010, uTime * 0.005);
        float cMain = cloudFbm(cloudUV);
        float cCirrus = cloudFbm(cloudUV * vec2(1.9, 0.65) + vec2(uTime * 0.008, 12.4));

        // 4-octave FBM clusters tightly around [0.35..0.62]; map thresh across that band
        float thresh = mix(0.58, 0.28, clamp(uCloudCover, 0.0, 1.0));
        float softness = mix(0.11, 0.16, uCloudCover);
        float mainAlpha = smoothstep(thresh, thresh + softness, cMain);
        float cirrusAlpha = smoothstep(0.50, 0.66, cCirrus) * 0.55 * (1.0 - uStormAmount * 0.7);
        float cloudAlpha = clamp(mainAlpha + cirrusAlpha * (1.0 - mainAlpha), 0.0, 0.96);
        cloudAlpha *= smoothstep(0.015, 0.10, dir.y);

        // Self-shadowing toward sun for 3D cloud volume
        vec2 sunStep = normalize(uSunDir.xz + vec2(0.001)) * 0.14;
        float cSun = cloudFbm(cloudUV + sunStep);
        float cloudLit = clamp(0.55 + (cMain - cSun) * 3.8 + pow(sunCos, 3.0) * 0.45, 0.12, 1.0);

        vec3 dayBright = mix(vec3(0.95, 0.96, 0.98), uSunColor * 1.08, pow(sunCos, 2.2) * 0.65);
        vec3 dayShadow = mix(vec3(0.52, 0.57, 0.66), uSkyHorizon * 0.72, 0.45);
        vec3 stormBase = vec3(0.14, 0.17, 0.23);
        vec3 stormTop = vec3(0.32, 0.36, 0.43);

        dayBright = mix(dayBright, stormTop, uStormAmount * 0.85);
        dayShadow = mix(dayShadow, stormBase, uStormAmount * 0.90);

        // Occasional distant sheet-lightning pulse inside storm clouds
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
"""

    const val ROAD_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    vNormal = aNormal;
    vUv = aUv;
    gl_Position = uViewProj * localPos;
}
"""

    const val ROAD_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;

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

void main() {
    float dist = length(vWorldPos - uCameraWorldPos);
    float u = vUv.x;
    float absU = abs(u);

    // Multi-scale aggregate, gravel pebbles, and asphalt patch wear
    float fineGrain = hash(floor(vWorldPos.xz * 7.5)) * 0.065;
    float pebble = noise2(vWorldPos.xz * 3.8) * 0.55 + noise2(vWorldPos.xz * 9.5) * 0.45;
    float patchNoise = noise2(vec2(u * 2.2, vUv.y * 0.035));
    float patchStep = smoothstep(0.45, 0.58, patchNoise) * 0.065;

    // Subtle longitudinal tar-sealed crack
    float crackWave = sin(vUv.y * 0.14 + noise2(vec2(u * 2.0, vUv.y * 0.08)) * 4.0) * 0.06;
    float tarCrack = smoothstep(0.014, 0.004, abs(u - 0.24 - crackWave)) * 0.12;

    // Dual wheel-track wear in each lane (darker + smoother specular sheen)
    float tireWear = (exp(-pow((absU - 0.22) * 8.5, 2.0)) + exp(-pow((absU - 0.46) * 8.5, 2.0)));

    vec3 asphalt = vec3(0.28, 0.285, 0.295) + fineGrain + patchStep - tireWear * 0.05 - tarCrack;

    // Thinner, weathered double-yellow center & white edge lines
    float paintWear = 0.68 + 0.32 * noise2(vec2(u * 14.0, vUv.y * 0.45));
    float yellowLine = smoothstep(0.022, 0.014, abs(absU - 0.022)) * paintWear;
    vec3 yellowColor = vec3(0.76, 0.58, 0.18);

    float whiteLine = smoothstep(0.020, 0.012, abs(absU - 0.62)) * paintWear;
    vec3 whiteColor = vec3(0.76, 0.77, 0.78);

    vec3 roadSurf = mix(asphalt, yellowColor, yellowLine);
    roadSurf = mix(roadSurf, whiteColor, whiteLine);

    // Ragged, organic gravel & sandy-dirt shoulders bleeding over the pavement edge
    float edgeNoise = noise2(vec2(u * 5.0, vUv.y * 0.22)) * 0.09 + noise2(vec2(u * 12.0, vUv.y * 0.75)) * 0.04;
    float gravelMask = smoothstep(0.67, 0.76, absU + edgeNoise - 0.05);
    float outerDirtMask = smoothstep(0.84, 0.98, absU + edgeNoise * 0.6);

    vec3 gravelColor = mix(vec3(0.40, 0.38, 0.33), vec3(0.55, 0.50, 0.41), pebble);
    vec3 dirtColor = mix(vec3(0.46, 0.39, 0.29), vec3(0.32, 0.28, 0.21), pebble);
    vec3 shoulder = mix(gravelColor, dirtColor, outerDirtMask);

    vec3 albedo = mix(roadSurf, shoulder, gravelMask);

    // Lighting with subtle grazing specular sheen on worn asphalt wheel tracks
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float ndotl = max(dot(N, L), 0.0);
    vec3 H = normalize(L + V);
    float specPower = mix(22.0, 48.0, tireWear);
    float specAmt = pow(max(dot(N, H), 0.0), specPower) * (1.0 - gravelMask) * (0.10 + 0.18 * tireWear);

    vec3 lit = albedo * (uAmbientColor * 0.80 + uSunColor * ndotl * 1.15) + uSunColor * specAmt;

    float fogDist = max(0.0, dist - 100.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
    vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val GUARDRAIL_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;

void main() {
    vec4 localPos = uModel * vec4(aPosition, 1.0);
    vWorldPos = localPos.xyz + uWorldOffset;
    vNormal = aNormal;
    gl_Position = uViewProj * localPos;
}
"""

    const val GUARDRAIL_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;

uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uIncludeRoad;

out vec4 fragColor;

void main() {
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);

    vec3 albedo = vec3(0.56, 0.58, 0.60);
    float ndotl = max(dot(N, L), 0.0);
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(N, H), 0.0), 32.0) * 0.35;

    vec3 lit = albedo * (uAmbientColor * 0.85 + uSunColor * ndotl * 1.1) + uSunColor * spec;

    float dist = length(vWorldPos - uCameraWorldPos);
    float fogDist = max(0.0, dist - 100.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
    vec3 color = mix(lit, uFogColor, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(color, 1.0);
}
"""

    const val CANOPY_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in float aCrownHeight;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out float vCrownHeight;

void main() {
    vec4 localWorld = uModel * vec4(aPosition, 1.0);
    vWorldPos = localWorld.xyz + uWorldOffset;
    vNormal = aNormal;
    vColor = vec3(0.11, 0.14, 0.08);
    vCrownHeight = aCrownHeight;
    gl_Position = uViewProj * localWorld;
}
"""

    const val FOLIAGE_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aInstCol0;
layout(location = 3) in vec4 aInstCol1;
layout(location = 4) in vec4 aInstCol2;
layout(location = 5) in vec4 aInstCol3;
layout(location = 6) in vec3 aInstanceColor;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out float vCrownHeight;

void main() {
    mat4 instMat = mat4(aInstCol0, aInstCol1, aInstCol2, aInstCol3);
    vec4 localWorld = uModel * instMat * vec4(aPosition, 1.0);
    vWorldPos = localWorld.xyz + uWorldOffset;
    vNormal = mat3(uModel) * mat3(instMat) * aNormal;
    vColor = aInstanceColor;
    vCrownHeight = clamp(aPosition.y / 3.2, 0.0, 1.0);
    gl_Position = uViewProj * localWorld;
}
"""

    const val FOLIAGE_FRAG = """#version 300 es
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

// Analytical 2D Worley treetop crown normal + fine leaf-tuft breakup (1 pass, zero finite-diff taps)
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
            vec2 delta = g + o - f; // vector from fragment to crown center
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

    // Treetop crown domes (~3.5m wide) + fine leaf-cluster dapple
    vec4 crown = crownWorley(vWorldPos.xz * 0.28);
    float leafFine = noise2(vWorldPos.xz * 1.9 + vec2(vWorldPos.y * 0.8, -vWorldPos.y * 0.7)) * 2.0 - 1.0;
    vec3 crownNormal = normalize(vec3(-crown.x * 1.35, 0.55, -crown.y * 1.35));
    vec3 finePerturb = vec3(leafFine * 0.35, 0.0, (noise2(vWorldPos.xz * 2.3 + 7.1) * 2.0 - 1.0) * 0.35);
    vec3 N = normalize(mix(baseN, crownNormal, 0.65 * detailFade) + finePerturb * detailFade);

    // Crown-to-base & center-to-crevice color gradient (muted dusty California olive-sage-bronze)
    float crownDome = clamp(1.0 - crown.z * 1.35, 0.0, 1.0);
    float tip = clamp(vCrownHeight * 0.60 + crownDome * 0.45 + leafFine * 0.15, 0.0, 1.0);
    vec3 deepShadow = vColor * vec3(0.48, 0.52, 0.46);
    vec3 midOlive = vColor * mix(vec3(0.96, 0.98, 0.80), vec3(1.14, 1.04, 0.74), crown.w);
    vec3 sunlitTip = mix(midOlive * 1.22, vec3(0.25, 0.25, 0.14), 0.36);
    vec3 albedo = mix(deepShadow, sunlitTip, tip);

    // Crisp crown crevice AO + cool sky fill + warm directional sun
    float ndotl = max(0.0, (dot(N, L) + 0.18) / 1.18);
    float creviceAO = mix(0.35, 1.0, crownDome * 0.65 + vCrownHeight * 0.35) * mix(0.80, 1.12, leafFine * 0.5 + 0.5);
    vec3 coolFill = uAmbientColor * vec3(0.84, 0.94, 1.12) * creviceAO;
    vec3 warmKey = uSunColor * ndotl * 1.35 * mix(0.55, 1.0, creviceAO);

    // Subtle warm subsurface translucency when backlit by low morning/evening sun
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
"""

    const val SEA_STACK_FRAG = """#version 300 es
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

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

void main() {
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    float ndotl = max(dot(N, L), 0.0);

    // Dark craggy basalt rock, wet & glossy near the waterline with animated foam collar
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
"""
}
