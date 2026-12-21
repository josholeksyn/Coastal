package com.joko.coastalhighway.gl

object Shaders {
    const val SHADOW_DEPTH_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;

uniform mat4 uModel;
uniform mat4 uViewProj;

void main() {
    gl_Position = uViewProj * (uModel * vec4(aPosition, 1.0));
}
"""

    const val SHADOW_DEPTH_FRAG = """#version 300 es
precision highp float;
void main() {}
"""

    const val SHADOW_INST_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 2) in vec4 aInstCol0;
layout(location = 3) in vec4 aInstCol1;
layout(location = 4) in vec4 aInstCol2;
layout(location = 5) in vec4 aInstCol3;

uniform mat4 uModel;
uniform mat4 uViewProj;

void main() {
    mat4 instMat = mat4(aInstCol0, aInstCol1, aInstCol2, aInstCol3);
    gl_Position = uViewProj * (uModel * instMat * vec4(aPosition, 1.0));
}
"""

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
uniform float uNightAmount;
uniform float uDrawDist;
uniform float uIncludeRoad;
uniform float uSteepness;
uniform sampler2D uRockTex;
uniform sampler2D uRockNormal;
uniform sampler2D uGrassTex;
uniform sampler2D uGrassNormal;
uniform sampler2D uFoamTex;
uniform vec3 uWorldOffset;
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;
uniform int uSnowMode;
uniform float uSnowIntensity;
uniform vec4 uBeachStrips[4];
uniform int uBeachStripCount;
uniform vec4 uHouseFootprints[16];
uniform int uHouseFootprintCount;

out vec4 fragColor;

vec3 toLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

vec3 acesToneMap(vec3 hdr) {
    vec3 x = max(hdr, vec3(0.0));
    vec3 num = x * (2.51 * x + 0.03);
    vec3 den = x * (2.43 * x + 0.59) + 0.14;
    return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
}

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

float sampleShadow(vec3 worldPos, vec3 N, vec3 L) {
    if (uShadowStrength <= 0.01) return 1.0;
    vec3 localPos = worldPos - uWorldOffset + N * 0.45;
    vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
    vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
    if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
    float bias = 0.0014 + 0.0028 * (1.0 - max(dot(N, L), 0.0));
    vec2 texel = vec2(1.35 / 1024.0);
    float lit = 0.0;
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-1.0, -1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 1.0, -1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-1.0,  1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 1.0,  1.0) * texel).r);
    lit *= 0.25;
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
    float midDetail = (detailFade > 0.05) ? fbm4(grainRot * vWorldPos.xz * 0.48) : clumpField;
    float fineGrain = (detailFade > 0.05) ? (noise2(grainRot * vWorldPos.xz * 2.1) * 0.6 + noise2(vWorldPos.xz * 5.2 + 7.3) * 0.4) : 0.5;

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

    // Dual-scale photographic coastal bunchgrass/chaparral texture
    vec2 grassUvNear = vWorldPos.xz * 0.068;
    vec2 grassUvMacro = grainRot * vWorldPos.xz * 0.022;
    vec3 grassPhoto = mix(texture(uGrassTex, grassUvNear).rgb, texture(uGrassTex, grassUvMacro).rgb, 0.35 + 0.30 * farBlend);

    float strataC = 0.5;
    float strataY = 0.5;
    vec3 rockWorldPerturb = vec3(0.0);
    vec3 grassWorldPerturb = vec3(0.0);
    if (detailFade > 0.02) {
        vec3 rnX = texture(uRockNormal, rockUvX).xyz * 2.0 - 1.0;
        vec3 rnZ = texture(uRockNormal, rockUvZ).xyz * 2.0 - 1.0;
        vec3 rnY = texture(uRockNormal, rockUvY).xyz * 2.0 - 1.0;
        rockWorldPerturb = vec3(0.0, rnX.y, rnX.x) * triW.x
                         + vec3(rnY.x, 0.0, rnY.y) * triW.y
                         + vec3(rnZ.x, rnZ.y, 0.0) * triW.z;
        vec3 gnNear = texture(uGrassNormal, grassUvNear).xyz * 2.0 - 1.0;
        vec3 gnMacro = texture(uGrassNormal, grassUvMacro).xyz * 2.0 - 1.0;
        grassWorldPerturb = vec3(gnNear.x * 0.7 + gnMacro.x * 0.3, 0.0, gnNear.y * 0.7 + gnMacro.y * 0.3);
        strataY = noise2(vec2((vWorldPos.y + 0.34) * 0.30 + macroPatch * 2.6, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
        strataC = noise2(vec2(vWorldPos.y * 0.30 + macroPatch * 2.6, vWorldPos.z * 0.035 + vWorldPos.x * 0.025));
    }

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

    // Seaward cliff rock exposure: force steep slopes between highway and water (N.y < 0.82) into craggy rock & ochre bluffs
    float roadX = sin(vWorldPos.z * 0.0045) * 85.0 + sin(vWorldPos.z * 0.0115 + 1.2) * 32.0 + cos(vWorldPos.z * 0.023 + 0.4) * 10.0;
    float dxRoad = vWorldPos.x - roadX;
    float seawardMask = smoothstep(4.0, 13.0, dxRoad);
    float highMassif = smoothstep(75.0, 140.0, vWorldPos.y) * 0.42;
    float inlandRock = smoothstep(0.24, 0.40, slope + highMassif + (clumpField - 0.5) * 0.14);
    float seaCliffRock = smoothstep(0.11, 0.22, slope + (clumpField - 0.5) * 0.05);
    float rawRockMask = mix(inlandRock, seaCliffRock, seawardMask);

    // Height-weighted splat blending (chaparral & grass settle sharply into rock crevices instead of airbrushed mix)
    float rockH = dot(rockPhoto, vec3(0.35, 0.45, 0.20));
    float grassH = dot(grassPhoto, vec3(0.30, 0.55, 0.15));
    float hA = grassH + (1.0 - rawRockMask);
    float hB = rockH + rawRockMask;
    float hMax = max(hA, hB) - 0.22;
    float wA = max(hA - hMax, 0.0);
    float wB = max(hB - hMax, 0.0);
    float rockMask = wB / (wA + wB + 0.0001);

    float strataBump = (strataC - strataY) * smoothstep(0.16, 0.46, slope) * 1.9 * detailFade;
    vec3 normalPerturb = mix(grassWorldPerturb * 0.58, rockWorldPerturb * 1.15, rockMask) * detailFade;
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
    float pebbleGrain = dot(rockPhoto, vec3(0.33, 0.34, 0.33));
    vec3 sandBeach = mix(vec3(0.76, 0.69, 0.56), vec3(0.62, 0.55, 0.43), clamp(fineGrain * 0.45 + pebbleGrain * 0.50, 0.0, 1.0));
    float beachWave = sin(vWorldPos.z * 0.0017 - 0.9) * 0.5 + 0.5;
    float autoSteep = 0.5 + 0.5 * sin(vWorldPos.z * 0.0022 + 0.5);
    float effSteep = (uSteepness >= 0.0) ? uSteepness : autoSteep;
    float beachFactor = smoothstep(mix(0.14, 0.60, effSteep), mix(0.52, 0.90, effSteep), beachWave);
    float beachNoise = (clumpField - 0.5) * 2.2 + (midDetail - 0.5) * 1.1;
    float flatBeach = (1.0 - smoothstep(0.08, 0.22, slope)) * smoothstep(-1.5, -0.2, vWorldPos.y) * (1.0 - smoothstep(2.4, 8.2, vWorldPos.y + beachNoise));

    float wetZone = (1.0 - smoothstep(0.4, 3.6, vWorldPos.y)) * smoothstep(-1.0, 0.2, vWorldPos.y) * (1.0 - flatBeach);
    vec3 wetRock = finalRock * 0.30;
    albedo = mix(albedo, wetRock, wetZone * mix(0.40, 0.92, seawardMask));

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

    vec3 beachSandFinal = mix(sandBeach, sandBeach * 0.74, wetSandZone * 0.85);
    beachSandFinal = mix(beachSandFinal, vec3(0.30, 0.58, 0.60), max(swashWater * 0.55, waterEdgeBlend * 0.80));
    albedo = mix(albedo, beachSandFinal, flatBeach * 0.96);

    // Roadside gravel/packed-dirt pullout strip connecting highway shoulder to beach-house communities
    if (uIncludeRoad > 0.5 && uBeachStripCount > 0 && vWorldPos.y > 0.9) {
        float stripMask = 0.0;
        for (int bi = 0; bi < 4; bi++) {
            if (bi >= uBeachStripCount) break;
            float activeB = step(0.5, uBeachStrips[bi].w);
            float inZ = smoothstep(uBeachStrips[bi].x - 2.0, uBeachStrips[bi].x + 4.0, vWorldPos.z) *
                        (1.0 - smoothstep(uBeachStrips[bi].y - 4.0, uBeachStrips[bi].y + 2.0, vWorldPos.z));
            stripMask = max(stripMask, activeB * inZ);
        }
        if (stripMask > 0.01) {
            float pulloutX = smoothstep(5.4, 7.0, dxRoad) * (1.0 - smoothstep(14.5, 17.5, dxRoad));
            float pulloutNoise = 0.65 + 0.35 * clumpField;
            vec3 gravelPullout = mix(vec3(0.44, 0.39, 0.32), vec3(0.32, 0.28, 0.23), fineGrain);
            albedo = mix(albedo, gravelPullout, stripMask * pulloutX * pulloutNoise * 0.82);
        }
    }

    // Subtle warm-sand contact shadow AO directly beneath house footprints (skipped when no houses or far away)
    if (uHouseFootprintCount > 0 && dist < 960.0) {
        float houseAO = 0.0;
        for (int hi = 0; hi < 16; hi++) {
            if (hi >= uHouseFootprintCount) break;
            vec4 fp = uHouseFootprints[hi];
            vec2 d = abs(vWorldPos.xz - fp.xy) / fp.zw;
            float boxDist = max(d.x, d.y);
            houseAO = max(houseAO, 1.0 - smoothstep(0.65, 1.25, boxDist));
        }
        albedo *= mix(1.0, 0.68, houseAO);
    }

    // Winter snow accumulation (Light Snow = patchy upper-elevation dusting; Heavy Snow = deep blanket)
    float snowMask = 0.0;
    vec3 snowSparkle = vec3(0.0);
    if (uSnowIntensity > 0.01) {
        float snowBase = max(0.0, N.y);
        float driftNoise = noise2(vWorldPos.xz * 0.15);
        float fineDrift = noise2(vWorldPos.xz * 0.48 + 3.7);
        float lightSnow = smoothstep(0.68, 0.82, snowBase) * smoothstep(10.0, 28.0, vWorldPos.y) * smoothstep(0.42, 0.58, driftNoise + (fineDrift - 0.5) * 0.22);
        float heavySnow = smoothstep(0.32, 0.52, snowBase + (driftNoise - 0.5) * 0.14) * smoothstep(1.4, 4.2, vWorldPos.y) * (1.0 - flatBeach * 0.35);
        float heavyT = smoothstep(0.25, 1.0, uSnowIntensity);
        snowMask = mix(lightSnow * smoothstep(0.0, 0.25, uSnowIntensity) * 0.88, heavySnow, heavyT);
        snowMask *= (1.0 - wetZone * 0.95) * (1.0 - swashWater);
        if (snowMask > 0.02) {
            vec3 snowN = normalize(N + vec3((fineDrift - 0.5) * 0.22, 0.0, (driftNoise - 0.5) * 0.22) * heavyT);
            N = normalize(mix(N, snowN, snowMask));
            vec3 snowCol = mix(vec3(0.84, 0.88, 0.93), vec3(0.95, 0.97, 0.99), fineDrift);
            albedo = mix(albedo, snowCol, snowMask);
            float sparkleNoise = hash(floor(vWorldPos.xz * 4.5));
            snowSparkle = vec3(0.85, 0.92, 1.0) * step(0.92, sparkleNoise) * snowMask * 0.35 * detailFade;
        }
    }

    // Linear-space PBR lighting: Cook-Torrance GGX + Hemisphere Sky/Ground-Bounce Ambient + 4-tap PCF Directional Shadows
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float ndotl = max(dot(N, L), 0.0);
    float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);
    float microAO = mix(0.42, 1.0, vAO) * mix(0.74, 1.0, clumpField);

    vec3 albedoLin = toLinear(albedo);
    vec3 sunLin = toLinear(uSunColor) * mix(3.8, 4.6, lowSun);
    vec3 ambLin = toLinear(uAmbientColor);
    vec3 skyTopLin = toLinear(uSkyTop);
    vec3 skyHorizLin = toLinear(uSkyHorizon);
    vec3 fogLin = toLinear(uFogColor);

    float dryRough = mix(0.90, 0.82, rockMask);
    dryRough = mix(dryRough, 0.62, snowMask);
    float stormWet = uStormAmount * (1.0 - snowMask);
    albedo *= mix(1.0, 0.72, stormWet * rockMask);
    float wetness = clamp(wetZone * mix(0.45, 1.0, seawardMask) + wetSandZone * 0.85 + swashWater + stormWet * 0.42, 0.0, 1.0);
    float roughness = mix(dryRough, 0.15, wetness);
    float F0 = mix(0.035, 0.055, wetness);

    float cloudPatch = noise2(vWorldPos.xz * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
    float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
    float sunVis = (1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.48 * cloudShadowStrength) * sampleShadow(vWorldPos, baseN, L);
    float ledgeShadow = mix(1.0, clamp(0.72 + 0.38 * (strataC - strataY + 0.5), 0.64, 1.10), rockMask * detailFade);

    vec3 directLit = evalGGX(N, V, L, albedoLin, roughness, F0) * sunLin * sunVis * ledgeShadow * mix(0.55, 1.0, vAO);

    vec3 skyTint = mix(vec3(0.88, 0.95, 1.10), vec3(1.08, 0.90, 0.78), lowSun * 0.70);
    vec3 skyAmbient = ambLin * skyTint * 1.12;
    float sunBounce = 0.15 + 0.85 * clamp(L.y * 2.5 + 0.15, 0.0, 1.0);
    vec3 ochreGround = vec3(0.11, 0.075, 0.042) * sunBounce;
    vec3 oceanGround = vec3(0.03, 0.095, 0.11) * sunBounce;
    vec3 groundBounce = mix(ochreGround, oceanGround, seawardMask * (1.0 - smoothstep(4.0, 48.0, vWorldPos.y)));
    float backlitShade = mix(1.0, mix(0.38, 1.0, smoothstep(-0.35, 0.35, dot(baseN, L))), lowSun);
    vec3 hemiAmb = mix(groundBounce, skyAmbient, N.y * 0.5 + 0.5) * microAO * mix(1.0, 0.58, lowSun) * backlitShade;

    float fresnelWet = pow(1.0 - max(dot(N, V), 0.0), 4.8) * wetness * 0.22;
    float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0) * pow(ndotl, 1.8) * (1.0 - rockMask * 0.5);
    vec3 rimGlow = sunLin * rim * lowSun * 0.08 * smoothstep(8.0, 55.0, vWorldPos.y) * sunVis;

    vec3 lit = albedoLin * hemiAmb + directLit + skyHorizLin * fresnelWet + rimGlow + snowSparkle * sunLin * sunVis;

    vec3 swashFoamCol = vec3(0.86, 0.91, 0.96) * (hemiAmb * 1.15 + sunLin * (0.14 + 0.24 * ndotl) * sunVis);
    float swashFoamAmt = clamp(max(swashFoamEdge * 0.90, waterEdgeBlend * (0.55 + 0.38 * foamTex)) + swashWater * 0.35, 0.0, 0.92);
    lit = mix(lit, swashFoamCol, swashFoamAmt);

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
    float physFog = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
    float distFade = smoothstep(uDrawDist * 0.72, uDrawDist * 0.96, dist);
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun) * (1.0 - uNightAmount);
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
    // Match exact linear sky gradient + horizon mist along the view ray so far peaks dissolve invisibly
    vec3 rayDir = -V;
    float rayUp = clamp(rayDir.y, 0.0, 1.0);
    float fogCeil = mix(0.042, 0.34, smoothstep(0.0005, 0.0021, uFogDensity));
    float skyHorizonFog = smoothstep(fogCeil, -0.02, rayDir.y);
    float skyCurve = pow(rayUp, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
    skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
    vec3 skyGrad = mix(skyHorizLin, skyTopLin, skyCurve);
    vec3 farSkyTarget = mix(skyGrad, inscatterFog, skyHorizonFog);
    vec3 color = mix(lit, inscatterFog, clamp(physFog, 0.0, 1.0));
    color = mix(color, farSkyTarget, distFade);

    fragColor = vec4(acesToneMap(color), 1.0);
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
uniform float uNightAmount;
uniform float uDrawDist;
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

    // Three non-harmonic, rotated, hardware-mipmapped 2D FFT wave normal layers (zero striping or moire)
    const mat2 wRot1 = mat2(0.84, -0.54, 0.54, 0.84);
    const mat2 wRot2 = mat2(0.59, 0.81, -0.81, 0.59);
    const mat2 wRot3 = mat2(-0.32, 0.95, -0.95, -0.32);
    float footprint = length(fwidth(p));
    float rip2AA = 1.0 - smoothstep(0.22, 0.85, footprint);
    float midAA = 1.0 - smoothstep(0.75, 2.8, footprint);
    float detailFade = 1.0 - smoothstep(140.0, 900.0, dist);

    float swellWarp = noise2(p * 0.009 + vec2(uTime * 0.02, -uTime * 0.015)) * 2.2;
    vec3 wn0 = texture(uWaterNormal, (wRot2 * p) * 0.011 + vec2(uTime * 0.007, uTime * 0.004)).xyz * 2.0 - 1.0;
    vec3 wn1 = texture(uWaterNormal, (wRot1 * p) * 0.029 + vec2(-uTime * 0.012, uTime * 0.009)).xyz * 2.0 - 1.0;
    vec3 wn2 = texture(uWaterNormal, (wRot3 * p) * 0.074 - vec2(uTime * 0.019, uTime * 0.015)).xyz * 2.0 - 1.0;

    vec2 n0 = vec2(wn0.x * 0.59 - wn0.y * 0.81, wn0.x * 0.81 + wn0.y * 0.59);
    vec2 n1 = vec2(wn1.x * 0.84 + wn1.y * 0.54, -wn1.x * 0.54 + wn1.y * 0.84);
    vec2 n2 = vec2(-wn2.x * 0.32 - wn2.y * 0.95, wn2.x * 0.95 - wn2.y * 0.32);

    float sw1 = dot(p, vec2(0.055, 0.032)) + swellWarp + uTime * 1.15;
    float sw2 = dot(p, vec2(-0.028, 0.068)) - swellWarp * 0.8 + uTime * 0.92;
    float hC = (sin(sw1) * 0.22 + sin(sw2) * 0.18 + (wn0.x + wn1.y) * 0.24);
    float crest = clamp(hC * 0.65 + 0.45, 0.0, 1.0);

    float ripC = clamp((wn0.z + wn1.z) * 0.25 + 0.5, 0.0, 1.0);
    float rip2C = wn2.x * 0.5 + 0.5;
    float ripDetail = (rip2C - 0.5) * 0.28 * rip2AA + 0.14;

    // Physically realistic ocean wave slopes (sleek liquid ripples at low camera heights, enough distant slope to break up horizon glare)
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
    float shallowT = exp(-shoreDist * 0.024);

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

    float sssView = pow(max(dot(V, -L), 0.0), 3.5);
    float sssMask = (0.28 + 0.72 * shallowT) * pow(crest, 2.2) * (0.30 + 0.70 * sssView);
    waterBody += waterShallowLin * sunLin * sssMask * 0.42;

    const mat2 fRot = mat2(0.80, -0.60, 0.60, 0.80);
    float nA = noise2(p * 0.24 + vec2(uTime * 0.22, uTime * 0.08));
    float nB = noise2((fRot * p) * 0.62 - vec2(uTime * 0.16, uTime * 0.20));
    float kelpMacro = smoothstep(0.68, 0.90, sin(vWorldPos.z * 0.0042 + 1.3) * 0.5 + 0.5);
    float kelpZone = smoothstep(16.0, 28.0, shoreDist) * (1.0 - smoothstep(46.0, 68.0, shoreDist));
    float kelpPatch = smoothstep(0.75, 0.88, nA * 0.65 + ripC * 0.35) * kelpZone * kelpMacro * (1.0 - beachFactor * 0.8);
    waterBody = mix(waterBody, vec3(0.006, 0.016, 0.006), kelpPatch * 0.55);

    vec3 reflDir = reflect(-V, N);
    float reflUp = clamp(reflDir.y, 0.0, 1.0);
    vec3 skyRefl = mix(skyHorizLin * 0.88, skyTopLin * 1.12, pow(reflUp, 0.48));
    float fresnel = 0.02 + 0.78 * pow(1.0 - max(dot(N, V), 0.0), 5.0);
    fresnel = clamp(fresnel, 0.02, 0.80);
    vec3 color = mix(waterBody, skyRefl, fresnel);

    // Horizon-safe area-sun ocean reflection: uses reflect(-V, N) so the glitter path never pinches to a point at the horizon
    float lowSun = smoothstep(0.38, 0.02, max(L.y, 0.0)) * smoothstep(-0.08, 0.04, L.y) * (1.0 - uNightAmount);
    float nightSpecMute = 1.0 - smoothstep(0.35, 0.80, uNightAmount);
    vec3 specSunCol = mix(sunLin, vec3(1.0, 0.48, 0.12), lowSun * 0.68) * 2.4;
    // Stretch wave tilt slightly more vertically than horizontally so ripples stretch the sun into a broad vertical column
    vec3 Nglint = normalize(vec3(N.x * 1.15, N.y, N.z * 1.35));
    vec3 R = reflect(-V, Nglint);
    float rDotL = max(dot(R, L), 0.0);
    float specAA = smoothstep(0.35, 2.2, footprint);
    float facetBreak = mix(0.62 + 0.38 * smoothstep(0.25, 0.78, rip2C), 0.74 + 0.26 * smoothstep(0.28, 0.76, ripC), 1.0 - rip2AA);
    // Broad solar disc reflection (wider than the sky sun disc right at the waterline) + shimmering golden aureole column
    float sunDiscRefl = smoothstep(mix(0.9968, 0.9945, lowSun), 0.9996, rDotL) * (1.35 + 1.15 * lowSun) * (0.75 + 0.25 * facetBreak);
    float corePow = mix(140.0, 58.0, specAA);
    float sunColumn = pow(rDotL, corePow) * (1.25 + 1.55 * lowSun) * facetBreak;
    float sunGlow = pow(rDotL, 26.0) * (0.32 + 0.68 * lowSun) * (0.80 + 0.20 * facetBreak);
    float sunSheen = pow(rDotL, 7.0) * (0.10 + 0.28 * lowSun);
    color += specSunCol * (sunDiscRefl + sunColumn + sunGlow + sunSheen) * sunVis * nightSpecMute;

    // 3D rolling cove breakers in linear HDR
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
    fogAmt = max(fogAmt, smoothstep(max(1350.0, uDrawDist * 0.80), max(2050.0, uDrawDist * 1.15), dist));
    float sunScatter = pow(max(dot(-V, L), 0.0), 3.0) * (0.22 + 0.45 * lowSun) * (1.0 - uNightAmount);
    vec3 horizonBase = mix(fogLin, max(fogLin, skyHorizLin), lowSun * 0.80);
    vec3 inscatterFog = horizonBase + sunLin * clamp(sunScatter, 0.0, 0.75) * 0.42;
    color = mix(color, inscatterFog, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(acesToneMap(color), 1.0);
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
    vec4 clipPos = uViewProj * vec4(aPosition * 2800.0 + uCamLocalPos, 1.0);
    gl_Position = clipPos.xyww;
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
uniform float uSunOrbVis;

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

float cloudFbm3(vec2 p) {
    const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    float s = 0.0;
    s += noise2(p) * 0.54;
    p = rot * p * 2.08 + 7.3;
    s += noise2(p) * 0.29;
    p = rot * p * 2.11 + 19.1;
    s += noise2(p) * 0.17;
    return s;
}

float cloudFbm(vec2 p) {
    const mat2 rot = mat2(0.80, -0.60, 0.60, 0.80);
    float s = 0.0;
    s += noise2(p) * 0.48;
    p = rot * p * 2.08 + 7.3;
    s += noise2(p) * 0.25;
    p = rot * p * 2.11 + 19.1;
    s += noise2(p) * 0.15;
    p = rot * p * 2.05 + 37.7;
    s += noise2(p) * 0.08;
    p = rot * p * 2.09 + 61.3;
    s += noise2(p) * 0.04;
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
    float skyCurve = pow(up, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
    skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
    vec3 sky = mix(skyHorizLin, skyTopLin, skyCurve);
    float clearFactor = (1.0 - clamp(uFogDensity * 120.0, 0.0, 0.78)) * (1.0 - smoothstep(0.55, 0.92, uCloudCover));

    // Crisp circular pinpoint stars at night
    if (uNightAmount > 0.02 && dir.y > 0.04) {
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

    // Crisp white-gold solar disc + warm golden-amber Mie aureole hugging the horizon
    float sunCos = max(dot(dir, normalize(uSunDir)), 0.0);
    float dayVis = (1.0 - uNightAmount) * clearFactor;
    vec3 goldMie = mix(sunColLin, vec3(1.0, 0.40, 0.09), lowSun * 0.72);
    float mieHorizon = pow(sunCos, 3.6) * exp(-up * 5.2) * (0.14 + 0.52 * lowSun) * (1.0 - uNightAmount) * (1.0 - uStormAmount * 0.8);
    sky += goldMie * mieHorizon;
    float halo = pow(sunCos, 22.0) * (0.14 + 0.24 * lowSun) * uSunOrbVis;
    float sunCorona = pow(sunCos, 180.0) * (0.65 + 0.85 * lowSun) * uSunOrbVis;
    float disc = smoothstep(0.99972, 0.99990, sunCos) * (4.6 + 3.2 * lowSun) * uSunOrbVis;
    vec3 coreCol = mix(sunColLin, vec3(1.0, 0.95, 0.82), 0.80);
    sky += (goldMie * (halo + sunCorona) + coreCol * disc) * dayVis;

    // Multi-layer procedural clouds in linear HDR
    float cloudOcc = 0.0;
    if (dir.y > 0.015) {
        vec2 cloudUV = dir.xz / (dir.y + 0.18) * 0.62 + vec2(uTime * 0.010, uTime * 0.005);
        vec2 warp = vec2(noise2(cloudUV * 1.8 + 4.2), noise2(cloudUV * 1.8 + 17.6)) - 0.5;
        vec2 warpedUV = cloudUV + warp * 0.24;
        float cMain = cloudFbm(warpedUV);
        float cBillow = noise2(warpedUV * 5.4 + vec2(uTime * 0.015, -uTime * 0.008));
        float cWisp = cloudFbm3(warpedUV * 4.6 + vec2(uTime * 0.016, -uTime * 0.010));
        float cCirrus = cloudFbm3(cloudUV * vec2(2.1, 0.62) + vec2(uTime * 0.008, 12.4));

        float thresh = mix(0.57, 0.29, clamp(uCloudCover, 0.0, 1.0)) - smoothstep(0.90, 1.0, uCloudCover) * 0.22;
        float softness = mix(0.048, 0.10, uCloudCover);
        float mainAlpha = smoothstep(thresh, thresh + softness, cMain + (cWisp - 0.5) * 0.14 + (cBillow - 0.5) * 0.05);
        float cirrusAlpha = smoothstep(0.52, 0.68, cCirrus) * 0.52 * (1.0 - uStormAmount * 0.7);
        float cloudAlpha = clamp(mainAlpha + cirrusAlpha * (1.0 - mainAlpha), 0.0, 0.96);
        cloudAlpha *= smoothstep(0.035, 0.16, dir.y);
        cloudOcc = cloudAlpha;

        vec2 sunStep = normalize(uSunDir.xz + vec2(0.001)) * 0.12;
        float cSun = cloudFbm3(warpedUV + sunStep);
        float cloudThickness = smoothstep(thresh, thresh + 0.30, cMain);
        float silverLining = pow(sunCos, 7.0) * (1.0 - cloudThickness * 0.72) * (1.0 - uNightAmount) * (1.0 - uStormAmount * 0.75);
        float cloudLit = clamp(0.48 + (cMain - cSun) * 5.2 + (cWisp - 0.5) * 0.34 + (cBillow - 0.5) * 0.18 + pow(sunCos, 3.0) * 0.45 - cloudThickness * 0.24, 0.08, 1.0);

        vec3 apricotRim = mix(sunColLin * 1.25, vec3(1.02, 0.34, 0.10), lowSun * 0.78);
        float warmHorizonCloud = exp(-up * 2.2) * 0.65 + 0.35;
        vec3 highCloudTop = mix(vec3(0.32, 0.30, 0.42), apricotRim, warmHorizonCloud);
        vec3 dayBright = mix(vec3(1.18, 1.20, 1.24), highCloudTop, pow(sunCos, 1.6) * 0.65 * lowSun + lowSun * 0.50);
        dayBright += apricotRim * silverLining * 1.15;
        vec3 coolShadow = mix(vec3(0.15, 0.20, 0.30), skyTopLin * 0.85, 0.32);
        vec3 slateTaupeTop = vec3(0.055, 0.052, 0.095);
        vec3 warmUnderside = mix(slateTaupeTop, vec3(0.62, 0.16, 0.06), pow(sunCos, 2.2) * 0.60);
        vec3 dayShadow = mix(coolShadow, warmUnderside, lowSun * 0.92);
        float sunsetCloudLit = mix(cloudLit, clamp(cloudLit * 0.68 - cloudThickness * 0.28 + pow(sunCos, 3.0) * 0.32, 0.04, 1.0), lowSun * (1.0 - uNightAmount));
        vec3 stormBase = vec3(0.032, 0.034, 0.038);
        vec3 stormTop = vec3(0.11, 0.115, 0.125);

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

    vec3 x = max(sky, vec3(0.0));
    vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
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

uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uNightAmount;
uniform float uDrawDist;
uniform float uIncludeRoad;
uniform float uSteepness;
uniform int uSnowMode;
uniform float uSnowIntensity;
uniform vec4 uBeachStrips[4];
uniform int uBeachStripCount;
uniform vec4 uHouseFootprints[16];
uniform int uHouseFootprintCount;
uniform sampler2D uAsphaltTex;
uniform sampler2D uAsphaltNormal;
uniform vec3 uWorldOffset;
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;

out vec4 fragColor;

vec3 rToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

vec3 rTonemap(vec3 hdr) {
    vec3 x = max(hdr, vec3(0.0));
    vec3 num = x * (2.51 * x + 0.03);
    vec3 den = x * (2.43 * x + 0.59) + 0.14;
    return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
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
    vec3 spec = vec3((D * G * F) / (4.0 * NdotV * NdotL + 1e-4));
    vec3 kD = (1.0 - F) * albedoLin * 0.31830989;
    return (kD + spec) * NdotL;
}

float rSampleShadow(vec3 worldPos, vec3 N, vec3 L) {
    if (uShadowStrength <= 0.01) return 1.0;
    vec3 localPos = worldPos - uWorldOffset + N * 0.35;
    vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
    vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
    if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
    float bias = 0.0012 + 0.0024 * (1.0 - max(dot(N, L), 0.0));
    vec2 texel = vec2(1.35 / 1024.0);
    float lit = 0.0;
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-1.0, -1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 1.0, -1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-1.0,  1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 1.0,  1.0) * texel).r);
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
    float u = vUv.x;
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

    float crackMask1 = smoothstep(0.62, 0.84, noise2(vec2(u * 1.4, roadZ * 0.022 + 2.1)));
    float crackMask2 = smoothstep(0.66, 0.86, noise2(vec2(u * 1.6, roadZ * 0.026 + 9.4)));
    float crackWave = sin(roadZ * 0.14 + noise2(vec2(u * 2.0, roadZ * 0.08)) * 4.0) * 0.045;
    float tarCrackLong = smoothstep(0.008, 0.002, abs(u - 0.24 - crackWave)) * 0.032 * crackMask1;
    float crackWave2 = sin(roadZ * 0.19 - noise2(vec2(u * 2.4, roadZ * 0.11)) * 3.5) * 0.05;
    float tarCrackLong2 = smoothstep(0.007, 0.002, abs(u + 0.31 - crackWave2)) * 0.028 * crackMask2;
    float transCrack = smoothstep(0.013, 0.004, abs(fract(roadZ * 0.045 + noise2(vec2(u * 3.5, roadZ * 0.04)) * 0.18) - 0.5)) * smoothstep(0.62, 0.84, macroMottle) * 0.030;

    float tireWear = (exp(-pow((absU - 0.22) * 8.5, 2.0)) + exp(-pow((absU - 0.46) * 8.5, 2.0)));
    float oilCenter = exp(-pow((absU - 0.34) * 9.5, 2.0)) * 0.026;

    vec2 asphaltUv = vWorldPos.xz * 0.15;
    vec3 asphaltPhoto = texture(uAsphaltTex, asphaltUv).rgb;
    vec3 asphalt = asphaltPhoto * 0.62 + patchStep + (macroMottle - 0.5) * 0.012 - tireWear * 0.024 - oilCenter - tarCrackLong - tarCrackLong2 - transCrack;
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

    // Ragged gravel/dirt shoulders on land; clean weathered concrete deck edge on bridges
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

    // Winter road & plowed shoulder treatment
    float snowRoadMask = 0.0;
    if (uSnowIntensity > 0.01) {
        float lightT = smoothstep(0.0, 0.25, uSnowIntensity);
        float heavyT = smoothstep(0.25, 1.0, uSnowIntensity);
        float edgeNoiseS = noise2(vec2(u * 8.0, roadZ * 0.25)) * 0.14;
        float surfacePatch = smoothstep(0.32, 0.72, noise2(vWorldPos.xz * 0.22 + vec2(3.7, 9.1)));
        float fineDust = smoothstep(0.45, 0.82, noise2(vWorldPos.xz * 0.95 + vec2(1.3, 5.7)));
        // Light snow: very subtle wind-blown frost/dusting (no bright shoulder stripe against bare grass)
        // Heavy snow: continuous snow cover across road with compressed slushy tire ruts & thick shoulder snowbanks
        float shoulderBank = smoothstep(0.56, 0.72, absU + edgeNoiseS);
        float centerSlush = exp(-pow(absU * 12.0, 2.0)) * 0.78 * heavyT;
        float laneClear = clamp(tireWear * 1.35, 0.0, 1.0);
        float outerFade = 1.0 - smoothstep(0.72, 0.96, absU);
        float lightMask = (0.04 + 0.14 * fineDust * surfacePatch) * (1.0 - laneClear * 0.55) * outerFade * lightT * (1.0 - heavyT);
        float heavyBase = mix(0.66, 0.94, surfacePatch * 0.65 + 0.35);
        float heavyMask = max(max(heavyBase, shoulderBank * 0.98), centerSlush) * (1.0 - laneClear * 0.42) * heavyT;
        snowRoadMask = clamp(max(lightMask, heavyMask), 0.0, 0.96);
        vec3 snowBankCol = mix(vec3(0.68, 0.72, 0.76), mix(vec3(0.76, 0.80, 0.85), vec3(0.94, 0.96, 0.99), smoothstep(0.50, 0.84, absU)), heavyT);
        albedo = mix(albedo, snowBankCol, snowRoadMask);
        // Slightly darkened damp asphalt in partially cleared ruts
        albedo *= mix(1.0, 0.84, clamp(uSnowIntensity * 1.5, 0.0, 1.0) * (1.0 - snowRoadMask) * (1.0 - gravelMask));
    }
    float stormRain = clamp((uStormAmount - 0.12) * 1.15, 0.0, 1.0) * (1.0 - clamp(uSnowIntensity * 2.0, 0.0, 1.0));
    albedo *= mix(1.0, 0.62, stormRain * (1.0 - gravelMask));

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
    roughness = mix(roughness, 0.48, clamp(uSnowIntensity * 2.2, 0.0, 1.0) * (1.0 - snowRoadMask) * (1.0 - gravelMask));
    roughness = mix(roughness, 0.46, stormRain * (1.0 - gravelMask));
    roughness = mix(roughness, 0.78, snowRoadMask);
    float shadow = rSampleShadow(vWorldPos, vNormal, L);
    float roadF0 = mix(0.014, 0.024, max(stormRain, clamp(uSnowIntensity * 1.5, 0.0, 1.0)));
    vec3 rawGGX = rEvalGGX(N, V, L, albedoLin, roughness, roadF0) * sunLin * shadow;
    vec3 directLit = clamp(rawGGX, vec3(0.0), albedoLin * sunLin * 0.55 + vec3(0.18));
    vec3 hemiAmb = mix(vec3(0.06, 0.05, 0.04), ambLin * vec3(0.86, 0.96, 1.15) * 1.10, N.y * 0.5 + 0.5);
    float fresnelStrength = (0.006 + 0.010 * tireWear + 0.018 * lowSun) * (1.0 - uNightAmount * 0.90) + 0.055 * stormRain;
    float asphaltFresnel = pow(1.0 - max(dot(N, V), 0.0), 4.0) * (1.0 - gravelMask) * fresnelStrength;
    vec3 sheenSky = mix(skyHorizLin, sunLin * 0.35, 0.35 * lowSun);

    vec3 lit = albedoLin * hemiAmb + directLit + sheenSky * asphaltFresnel;

    float fogDist = max(0.0, dist - 100.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
    fogAmt = max(fogAmt, smoothstep(uDrawDist * 0.65, uDrawDist * 0.95, dist));
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * 0.25 * (1.0 - uNightAmount);
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.12, clamp(sunScatter, 0.0, 0.65));
    vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

    fragColor = vec4(rTonemap(color), 1.0);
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

uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uNightAmount;
uniform float uDrawDist;
uniform float uIncludeRoad;
uniform float uSteepness;
uniform float uSnowIntensity;

out vec4 fragColor;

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
    float rib = sin(vWorldPos.y * 28.0);
    vec3 N = normalize(baseN + vec3(0.0, rib * 0.24, 0.0));
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);

    float patina = gNoise(vec2(vWorldPos.z * 0.65, vWorldPos.y * 4.5));
    float rustSpot = smoothstep(0.72, 0.90, gNoise(vec2(vWorldPos.z * 1.4, vWorldPos.y * 6.0)));
    vec3 steel = mix(vec3(0.48, 0.51, 0.54), vec3(0.64, 0.66, 0.68), patina);
    vec3 albedo = mix(steel, vec3(0.38, 0.24, 0.16), rustSpot * 0.55);
    if (uSnowIntensity > 0.01) {
        float gSnow = smoothstep(0.42, 0.78, N.y) * smoothstep(0.05, 0.55, uSnowIntensity);
        albedo = mix(albedo, vec3(0.92, 0.95, 0.98), gSnow * 0.90);
    }

    vec3 albedoLin = pow(max(albedo, vec3(0.0)), vec3(2.2));
    vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * 3.6;
    vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
    vec3 skyHorizLin = pow(max(uSkyHorizon, vec3(0.0)), vec3(2.2));
    vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));

    float ndotl = max(dot(N, L), 0.0);
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(N, H), 0.0), 48.0) * (0.45 - rustSpot * 0.30);
    float fresnel = pow(1.0 - max(dot(N, V), 0.0), 4.0) * 0.20;
    vec3 hemiAmb = mix(vec3(0.05, 0.045, 0.04), ambLin * 1.10, N.y * 0.5 + 0.5);

    vec3 lit = albedoLin * (hemiAmb + sunLin * ndotl * 0.34) + sunLin * spec * 0.25 + skyHorizLin * fresnel;

    float dist = length(vWorldPos - uCameraWorldPos);
    float fogDist = max(0.0, dist - 100.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
    fogAmt = max(fogAmt, smoothstep(uDrawDist * 0.65, uDrawDist * 0.95, dist));
    vec3 color = mix(lit, fogLin, clamp(fogAmt, 0.0, 1.0));

    vec3 x = max(color, vec3(0.0));
    vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
"""

    const val BRIDGE_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;

uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uDrawDist;
uniform float uSnowIntensity;
uniform sampler2D uRockTex;
uniform sampler2D uArchAtlas;
uniform sampler2D uArchNormal;
uniform sampler2D uArchRoughness;

vec4 sampleArchAtlas(sampler2D tex, float col, float row, vec2 uvIn, vec2 scale) {
    vec2 tileSize = vec2(0.5, 0.25);
    vec2 pad = vec2(1.5 / 512.0, 1.5 / 512.0);
    vec2 origin = vec2(col, row) * tileSize + pad;
    vec2 span = tileSize - pad * 2.0;
    vec2 localUv = fract(uvIn * scale);
    return textureGrad(tex, origin + localUv * span, dFdx(uvIn * scale) * span, dFdy(uvIn * scale) * span);
}
uniform sampler2D uRockNormal;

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
    albedo *= mix(0.76, 1.04, smoothstep(0.28, 0.76, streaks));

    float wetBase = 1.0 - smoothstep(0.3, 3.8, vWorldPos.y);
    vec3 algaeTint = vec3(0.14, 0.17, 0.13);
    albedo = mix(albedo, algaeTint, wetBase * 0.62);
    if (uSnowIntensity > 0.01) {
        float bSnow = smoothstep(0.48, 0.80, baseN.y) * smoothstep(0.10, 0.65, uSnowIntensity) * (1.0 - wetBase);
        albedo = mix(albedo, vec3(0.91, 0.94, 0.97), bSnow * 0.88);
    }

    float soffitAO = mix(0.46, 1.0, smoothstep(-0.6, 0.3, baseN.y));
    float ndotl = max(dot(N, L), 0.0);
    vec3 H = normalize(L + V);
    float wetSpec = pow(max(dot(N, H), 0.0), 48.0) * wetBase * 0.50;

    vec3 albedoLin = pow(max(albedo, vec3(0.0)), vec3(2.2));
    vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * 3.6;
    vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
    vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));

    vec3 hemiAmb = mix(vec3(0.07, 0.055, 0.035), ambLin * vec3(0.84, 0.94, 1.12) * 1.10, N.y * 0.5 + 0.5) * soffitAO;
    vec3 warmKey = sunLin * ndotl * 0.36 * soffitAO;
    vec3 lit = albedoLin * (hemiAmb + warmKey) + sunLin * wetSpec * 0.25;

    float fogDist = max(0.0, dist - 100.0);
    float fogAmt = 1.0 - exp(-fogDist * uFogDensity * 0.72);
    fogAmt = max(fogAmt, smoothstep(uDrawDist * 0.65, uDrawDist * 0.95, dist));
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * 0.25;
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.12, clamp(sunScatter, 0.0, 0.65));
    vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

    vec3 x = max(color, vec3(0.0));
    vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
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
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform float uDrawDist;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out float vCrownHeight;

void main() {
    vec4 localWorld = uModel * vec4(aPosition, 1.0);
    vec3 worldPos = localWorld.xyz + uWorldOffset;
    float camDist = length(worldPos - uCameraWorldPos);
    // Distance-morphed canopy carpet: low 0.5-1.5m scrub mat in foreground (0-240m), swelling to full 3.5-5m forest (240-465m+)
    float farBlend = smoothstep(240.0, 465.0, camDist);
    localWorld.y -= (1.0 - farBlend) * 3.2 * aCrownHeight;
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
layout(location = 7) in vec2 aUv;
layout(location = 8) in float aVertAO;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform float uDrawDist;

out vec3 vWorldPos;
out vec3 vNormal;
out vec3 vColor;
out vec2 vUv;
out float vCrownHeight;
out float vVertAO;
out float vDitherFade;

void main() {
    mat4 instMat = mat4(aInstCol0, aInstCol1, aInstCol2, aInstCol3);
    vec3 instCenter = (uModel * vec4(instMat[3].xyz, 1.0)).xyz + uWorldOffset;
    float camDist = length(instCenter - uCameraWorldPos);
    // Keep 3D trees full-size; dissolve seamlessly in mid-distance (390m-475m) into the swelling canopy shell (0 extra chunks)
    vDitherFade = 1.0 - smoothstep(390.0, 475.0, camDist);
    vec4 localWorld = uModel * instMat * vec4(aPosition, 1.0);
    vWorldPos = localWorld.xyz + uWorldOffset;
    vNormal = mat3(uModel) * mat3(instMat) * aNormal;
    vColor = aInstanceColor;
    vUv = aUv;
    vCrownHeight = clamp(aPosition.y / 5.5, 0.0, 1.0);
    vVertAO = aVertAO;
    gl_Position = uViewProj * localWorld;
}
"""

    const val TREE_CARD_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in vec2 vUv;
in float vCrownHeight;
in float vVertAO;
in float vDitherFade;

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
uniform float uNightAmount;
uniform float uDrawDist;
uniform float uSnowIntensity;
uniform sampler2D uFoliageAtlas;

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
    // Mid-distance screen-door dither fade (390m-475m) using Interleaved Gradient Noise (no boxy Bayer grid)
    if (vDitherFade < 0.99) {
        if (vDitherFade <= 0.01) discard;
        float ign = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
        if (vDitherFade < ign) discard;
    }

    // Alpha-test foliage cards BEFORE lighting/vector normalization to skip transparent border work
    vec3 albedo;
    float ao = clamp(vVertAO, 0.25, 1.0);
    float isBark = step(vUv.x, -0.1);

    if (isBark > 0.5) {
        float fissure = noise2(vec2((vWorldPos.x + vWorldPos.z) * 5.5, vWorldPos.y * 1.4));
        vec3 barkDark = vec3(0.06, 0.05, 0.045);
        vec3 barkGrey = vec3(0.18, 0.16, 0.14);
        albedo = mix(barkDark, barkGrey, smoothstep(0.22, 0.78, fissure));
        ao = mix(0.25, 0.65, clamp(vCrownHeight, 0.0, 1.0));
    } else {
        vec4 card = texture(uFoliageAtlas, vUv);
        if (card.a < 0.45) discard;
        // uFoliageAtlas is GL_SRGB8_ALPHA8 so card.rgb is already linear
        vec3 tintLin = pow(max(vColor, vec3(0.0)), vec3(2.2));
        albedo = card.rgb * tintLin * 2.0;
    }

    // Volumetric spherical crown normals (never flip on backfaces so sunlight wraps smoothly)
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float dist = length(vWorldPos - uCameraWorldPos);

    float rawNdotL = max(dot(N, L), 0.0);
    float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
    float sunVis = 1.0;
    if (cloudShadowStrength > 0.01) {
        float cloudPatch = noise2(vWorldPos.xz * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
        sunVis = 1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.48 * cloudShadowStrength;
    }

    float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);
    vec3 albedoLin = (isBark > 0.5) ? pow(max(albedo, vec3(0.0)), vec3(2.2)) : albedo;
    vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * mix(3.4, 4.2, lowSun);
    vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
    vec3 skyTopLin = pow(max(uSkyTop, vec3(0.0)), vec3(2.2));
    vec3 skyHorizLin = pow(max(uSkyHorizon, vec3(0.0)), vec3(2.2));
    vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));

    float keyCurve = mix(max(0.0, (dot(N, L) + 0.15) / 1.15), pow(rawNdotL, 2.5), lowSun * 0.85);
    float shadowFloor = mix(0.40, 0.24, lowSun);
    float litAO = max(ao, shadowFloor);
    vec3 skyAmb = ambLin * vec3(0.76, 0.88, 1.08) * 1.12;
    vec3 groundAmb = vec3(0.06, 0.045, 0.025) * (0.3 + 0.7 * clamp(L.y * 2.5 + 0.2, 0.0, 1.0));
    vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * litAO * mix(0.92, 0.58, lowSun);
    vec3 warmKey = sunLin * keyCurve * 0.46 * mix(shadowFloor, 1.0, ao) * sunVis;

    // Subtle subsurface backlit translucency at golden hour
    float backLit = pow(max(dot(V, -L), 0.0), 3.0) * (1.0 - isBark) * smoothstep(0.25, 1.0, ao);
    vec3 sss = sunLin * vec3(0.16, 0.20, 0.08) * backLit * (0.04 + 0.12 * lowSun) * sunVis;

    vec3 lit = albedoLin * (hemiAmb + warmKey) + sss;
    if (uSnowIntensity > 0.01 && isBark < 0.5) {
        float heavyT = smoothstep(0.25, 1.0, uSnowIntensity);
        float lightFrost = smoothstep(0.45, 0.78, N.y) * smoothstep(0.0, 0.25, uSnowIntensity) * 0.62;
        float heavyBlanket = smoothstep(0.22, 0.56, N.y) * heavyT;
        float cSnow = clamp(max(lightFrost, heavyBlanket), 0.0, 0.96);
        vec3 snowLit = vec3(0.92, 0.95, 0.98) * (hemiAmb + sunLin * (0.18 + 0.28 * rawNdotL) * sunVis);
        lit = mix(lit, snowLit, cSnow);
    }

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
    float physFog = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
    float distFade = smoothstep(uDrawDist * 0.72, uDrawDist * 0.96, dist);
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun) * (1.0 - uNightAmount);
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
    vec3 rayDir = -V;
    float rayUp = clamp(rayDir.y, 0.0, 1.0);
    float fogCeil = mix(0.042, 0.34, smoothstep(0.0005, 0.0021, uFogDensity));
    float skyHorizonFog = smoothstep(fogCeil, -0.02, rayDir.y);
    float skyCurve = pow(rayUp, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
    skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
    vec3 skyGrad = mix(skyHorizLin, skyTopLin, skyCurve);
    vec3 farSkyTarget = mix(skyGrad, inscatterFog, skyHorizonFog);
    vec3 color = mix(lit, inscatterFog, clamp(physFog, 0.0, 1.0));
    color = mix(color, farSkyTarget, distFade);

    vec3 x = max(color, vec3(0.0));
    vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
"""

    const val FOLIAGE_FRAG = """#version 300 es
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
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uNightAmount;
uniform float uDrawDist;
uniform float uSnowIntensity;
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
    float detailFade = 1.0 - smoothstep(220.0, 980.0, dist);

    // Triplanar dual-scale photographic Monterey cypress & coastal pine canopy texture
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

    vec3 folPerturb = vec3(0.0);
    if (detailFade > 0.05) {
        vec3 fnY = texture(uFoliageNormal, uvY).xyz * 2.0 - 1.0;
        vec3 fnX = texture(uFoliageNormal, uvX).xyz * 2.0 - 1.0;
        vec3 fnZ = texture(uFoliageNormal, uvZ).xyz * 2.0 - 1.0;
        folPerturb = vec3(fnY.x, 0.0, fnY.y) * triW.y
                   + vec3(0.0, fnX.y, fnX.x) * triW.x
                   + vec3(fnZ.x, fnZ.y, 0.0) * triW.z;
    }

    // Organic domain-warped treetop variation (replaces rigid Voronoi turtle-shell cells with natural photographic needles)
    vec2 warpOff = vec2(noise2(vWorldPos.xz * 0.18 + 3.1), noise2(vWorldPos.xz * 0.18 + 19.7)) - 0.5;
    vec4 crownTop = (dist < 620.0)
        ? crownWorley(vWorldPos.xz * 0.22 + warpOff * 1.35)
        : vec4(0.0, 0.0, 0.35 + noise2(vWorldPos.xz * 0.14) * 0.35, noise2(vWorldPos.xz * 0.14));
    float organicClump = noise2(vWorldPos.xz * 0.11 + 5.2) * 0.6 + noise2(fRot * vWorldPos.xz * 0.27 + 11.4) * 0.4;
    float crownDome = clamp(1.0 - crownTop.z * 1.10, 0.0, 1.0);
    vec3 crownN = normalize(vec3(-crownTop.x * 0.65, 0.85, -crownTop.y * 0.65));
    vec3 N = normalize(mix(baseN, crownN, 0.18 * detailFade) + folPerturb * 1.25 * detailFade);

    float needleLum = dot(folPhoto, vec3(0.3, 0.6, 0.1));
    float leafFine = (needleLum - 0.18) * 3.2;
    float combinedDome = organicClump * 0.42 + crownDome * 0.16 + clamp(needleLum * 2.8, 0.0, 1.0) * 0.42;

    float edgeCut = vCrownHeight + (combinedDome - 0.45) * 0.34 + leafFine * 0.20;
    if (edgeCut < 0.20) discard;

    float baseShadow = smoothstep(0.10, 0.44, edgeCut);
    float tip = clamp(vCrownHeight * 0.55 + combinedDome * 0.45, 0.0, 1.0) * mix(0.62, 1.0, baseShadow);

    float sp = clamp(organicClump * 0.65 + crownTop.w * 0.35, 0.0, 1.0);
    vec3 folLin = pow(max(folPhoto, vec3(0.0)), vec3(2.2));
    vec3 tintCypress = vec3(0.46, 0.62, 0.44);
    vec3 tintLiveOak = vec3(0.58, 0.62, 0.40);
    vec3 tintSage = vec3(0.62, 0.64, 0.48);
    vec3 speciesTint = mix(tintCypress, tintLiveOak, smoothstep(0.18, 0.62, sp));
    speciesTint = mix(speciesTint, tintSage, smoothstep(0.62, 0.92, sp));

    vec3 albedoLin = folLin * speciesTint * mix(0.45, 0.84, pow(tip, 1.05));
    float leafMid = clamp(needleLum * 2.5, 0.0, 1.0);

    float rawNdotL = max(dot(N, L), 0.0);
    float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);
    float ndotl = mix(max(0.0, (dot(N, L) + 0.12) / 1.12), pow(rawNdotL, 2.5), lowSun * 0.85);
    float cloudPatch = noise2(vWorldPos.xz * 0.0028 + vec2(uTime * 0.014, uTime * 0.007));
    float cloudShadowStrength = smoothstep(0.18, 0.55, uCloudCover) * (1.0 - smoothstep(0.75, 0.96, uCloudCover)) * (1.0 - uStormAmount * 0.85);
    float sunVis = 1.0 - smoothstep(0.46, 0.72, cloudPatch) * 0.48 * cloudShadowStrength;

    vec3 sunLin = pow(max(uSunColor, vec3(0.0)), vec3(2.2)) * mix(3.5, 4.4, lowSun);
    vec3 ambLin = pow(max(uAmbientColor, vec3(0.0)), vec3(2.2));
    vec3 skyTopLin = pow(max(uSkyTop, vec3(0.0)), vec3(2.2));
    vec3 skyHorizLin = pow(max(uSkyHorizon, vec3(0.0)), vec3(2.2));
    vec3 fogLin = pow(max(uFogColor, vec3(0.0)), vec3(2.2));

    float gapAO = pow(clamp(combinedDome * 0.45 + vCrownHeight * 0.55, 0.0, 1.0), 1.15);
    float shadowFloor = mix(0.40, 0.24, lowSun);
    float creviceAO = mix(shadowFloor, 0.94, gapAO * mix(0.60, 1.0, baseShadow)) * mix(0.84, 1.06, leafMid);
    vec3 skyAmb = ambLin * vec3(0.76, 0.88, 1.08) * 1.12;
    vec3 groundAmb = vec3(0.06, 0.045, 0.025) * (0.3 + 0.7 * clamp(L.y * 2.5 + 0.2, 0.0, 1.0));
    vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * creviceAO * mix(0.92, 0.58, lowSun);
    vec3 warmKey = sunLin * ndotl * 0.46 * mix(shadowFloor, 1.0, creviceAO) * sunVis;

    float backLit = pow(max(dot(V, -L), 0.0), 3.0) * (0.3 + 0.7 * tip);
    vec3 sss = sunLin * vec3(0.16, 0.20, 0.08) * backLit * (0.04 + 0.12 * lowSun) * sunVis;
    vec3 H = normalize(L + V);
    float leafSheen = pow(max(dot(N, H), 0.0), 22.0) * (0.015 + 0.03 * tip) * creviceAO * detailFade;

    vec3 lit = albedoLin * (hemiAmb + warmKey) + sss + sunLin * leafSheen;
    if (uSnowIntensity > 0.01) {
        float heavyT = smoothstep(0.25, 1.0, uSnowIntensity);
        float lightFrost = smoothstep(0.45, 0.78, N.y) * smoothstep(0.0, 0.25, uSnowIntensity) * 0.62;
        float heavyBlanket = smoothstep(0.22, 0.56, N.y) * heavyT;
        float fSnow = clamp(max(lightFrost, heavyBlanket), 0.0, 0.96);
        float sparkle = step(0.93, hash(floor(vWorldPos.xz * 4.2))) * heavyT * 0.32 * detailFade;
        vec3 snowLit = vec3(0.92, 0.95, 0.98) * (hemiAmb + sunLin * (0.18 + 0.28 * rawNdotL) * sunVis) + sunLin * sparkle;
        lit = mix(lit, snowLit, fSnow);
    }

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
    float physFog = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
    float distFade = smoothstep(uDrawDist * 0.72, uDrawDist * 0.96, dist);
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun) * (1.0 - uNightAmount);
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
    vec3 rayDir = -V;
    float rayUp = clamp(rayDir.y, 0.0, 1.0);
    float fogCeil = mix(0.042, 0.34, smoothstep(0.0005, 0.0021, uFogDensity));
    float skyHorizonFog = smoothstep(fogCeil, -0.02, rayDir.y);
    float skyCurve = pow(rayUp, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
    skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
    vec3 skyGrad = mix(skyHorizLin, skyTopLin, skyCurve);
    vec3 farSkyTarget = mix(skyGrad, inscatterFog, skyHorizonFog);
    vec3 color = mix(lit, inscatterFog, clamp(physFog, 0.0, 1.0));
    color = mix(color, farSkyTarget, distFade);

    vec3 x = max(color, vec3(0.0));
    vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
"""

    const val SEA_STACK_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec3 vColor;
in float vCrownHeight;

uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uDrawDist;
uniform float uSnowIntensity;
uniform sampler2D uRockTex;
uniform sampler2D uArchAtlas;
uniform sampler2D uArchNormal;
uniform sampler2D uArchRoughness;

vec4 sampleArchAtlas(sampler2D tex, float col, float row, vec2 uvIn, vec2 scale) {
    vec2 tileSize = vec2(0.5, 0.25);
    vec2 pad = vec2(1.5 / 512.0, 1.5 / 512.0);
    vec2 origin = vec2(col, row) * tileSize + pad;
    vec2 span = tileSize - pad * 2.0;
    vec2 localUv = fract(uvIn * scale);
    return textureGrad(tex, origin + localUv * span, dFdx(uvIn * scale) * span, dFdy(uvIn * scale) * span);
}
uniform sampler2D uRockNormal;

out vec4 fragColor;

float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float sNoise(vec2 p) {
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
    vec3 baseN = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float dist = length(vWorldPos - uCameraWorldPos);
    float detailFade = 1.0 - smoothstep(100.0, 520.0, dist);

    // Triplanar photographic fractured cliff rock texture & normal map on shoreline boulders & sea stacks
    vec3 triW = pow(abs(baseN), vec3(4.0));
    triW /= (triW.x + triW.y + triW.z + 0.0001);
    vec2 rUvX = vWorldPos.zy * 0.11;
    vec2 rUvY = vWorldPos.xz * 0.11;
    vec2 rUvZ = vWorldPos.xy * 0.11;
    vec3 rockPhoto = texture(uRockTex, rUvX).rgb * triW.x
                   + texture(uRockTex, rUvY).rgb * triW.y
                   + texture(uRockTex, rUvZ).rgb * triW.z;
    vec3 N = baseN;
    if (detailFade > 0.05) {
        vec3 rnX = texture(uRockNormal, rUvX).xyz * 2.0 - 1.0;
        vec3 rnY = texture(uRockNormal, rUvY).xyz * 2.0 - 1.0;
        vec3 rnZ = texture(uRockNormal, rUvZ).xyz * 2.0 - 1.0;
        vec3 rPerturb = vec3(0.0, rnX.y, rnX.x) * triW.x
                      + vec3(rnY.x, 0.0, rnY.y) * triW.y
                      + vec3(rnZ.x, rnZ.y, 0.0) * triW.z;
        N = normalize(baseN + rPerturb * 0.95 * detailFade);
    }
    float fracC = sNoise(vWorldPos.xz * 1.1 + vec2(vWorldPos.y * 0.35));

    float ndotl = max(dot(N, L), 0.0);
    float wet = 1.0 - smoothstep(0.15, 3.4, vWorldPos.y);
    vec3 bandedRock = rockPhoto * mix(vec3(0.68, 0.66, 0.64), vec3(1.06, 0.94, 0.82), vColor.r * 2.4);
    float topCap = smoothstep(0.62, 0.88, N.y) * smoothstep(2.5, 5.5, vWorldPos.y);
    bandedRock = mix(bandedRock, vec3(0.44, 0.42, 0.35), topCap * 0.42);
    if (uSnowIntensity > 0.01) {
        float rockSnow = smoothstep(0.46, 0.78, N.y) * smoothstep(2.0, 4.0, vWorldPos.y) * smoothstep(0.12, 0.75, uSnowIntensity);
        bandedRock = mix(bandedRock, vec3(0.93, 0.96, 0.99), rockSnow * 0.92);
    }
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
    fogAmt = max(fogAmt, smoothstep(uDrawDist * 0.65, uDrawDist * 0.95, dist));
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * 0.25;
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.12, clamp(sunScatter, 0.0, 0.65));
    vec3 color = mix(lit, inscatterFog, clamp(fogAmt, 0.0, 1.0));

    vec3 x = max(color, vec3(0.0));
    vec3 mapped = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
    fragColor = vec4(pow(mapped, vec3(1.0 / 2.2)), 1.0);
}
"""

    const val ARCH_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aInstCol0;
layout(location = 3) in vec4 aInstCol1;
layout(location = 4) in vec4 aInstCol2;
layout(location = 5) in vec4 aInstCol3;
layout(location = 6) in vec3 aInstanceColor;
layout(location = 7) in vec2 aUv;
layout(location = 8) in float aMatId;

uniform mat4 uModel;
uniform mat4 uViewProj;
uniform vec3 uWorldOffset;

out vec3 vWorldPos;
out vec3 vNormal;
out vec2 vUv;
out float vMatId;
out vec3 vHouseSeed;

void main() {
    mat4 instMat = mat4(aInstCol0, aInstCol1, aInstCol2, aInstCol3);
    mat4 worldInst = uModel * instMat;
    vec4 localWorld = worldInst * vec4(aPosition, 1.0);
    vWorldPos = localWorld.xyz + uWorldOffset;
    vNormal = normalize(mat3(worldInst) * aNormal);
    vUv = aUv;
    vMatId = aMatId;
    vHouseSeed = aInstanceColor;
    gl_Position = uViewProj * localWorld;
}
"""

    const val ARCH_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;
in float vMatId;
in vec3 vHouseSeed;

uniform vec3 uWorldOffset;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSkySunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uNightAmount;
uniform float uTimeOfDay;
uniform float uDrawDist;
uniform float uSnowIntensity;
uniform sampler2D uRockTex;
uniform sampler2D uArchAtlas;
uniform sampler2D uArchNormal;
uniform sampler2D uArchRoughness;

vec4 sampleArchAtlas(sampler2D tex, float col, float row, vec2 uvIn, vec2 scale) {
    vec2 tileSize = vec2(0.5, 0.25);
    vec2 pad = vec2(1.5 / 512.0, 1.5 / 512.0);
    vec2 origin = vec2(col, row) * tileSize + pad;
    vec2 span = tileSize - pad * 2.0;
    vec2 localUv = fract(uvIn * scale);
    return textureGrad(tex, origin + localUv * span, dFdx(uvIn * scale) * span, dFdy(uvIn * scale) * span);
}
uniform sampler2D uShadowMap;
uniform mat4 uShadowMatrix;
uniform float uShadowStrength;

out vec4 fragColor;

vec3 aToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

vec3 aTonemap(vec3 hdr) {
    vec3 x = max(hdr, vec3(0.0));
    vec3 num = x * (2.51 * x + 0.03);
    vec3 den = x * (2.43 * x + 0.59) + 0.14;
    return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
}

float aHash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float aNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(aHash(i), aHash(i + vec2(1.0, 0.0)), f.x),
        mix(aHash(i + vec2(0.0, 1.0)), aHash(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

vec3 aEvalGGX(vec3 N, vec3 V, vec3 L, vec3 albedoLin, float roughness, float F0) {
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

float aSampleShadow(vec3 worldPos, vec3 N, vec3 L) {
    if (uShadowStrength <= 0.01) return 1.0;
    vec3 localPos = worldPos - uWorldOffset + N * 0.40;
    vec4 sc = uShadowMatrix * vec4(localPos, 1.0);
    vec3 proj = sc.xyz / sc.w * 0.5 + 0.5;
    if (proj.x < 0.01 || proj.x > 0.99 || proj.y < 0.01 || proj.y > 0.99 || proj.z > 0.995) return 1.0;
    float bias = 0.0014 + 0.0026 * (1.0 - max(dot(N, L), 0.0));
    vec2 texel = vec2(1.35 / 1024.0);
    float lit = 0.0;
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-1.0, -1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 1.0, -1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2(-1.0,  1.0) * texel).r);
    lit += step(proj.z - bias, texture(uShadowMap, proj.xy + vec2( 1.0,  1.0) * texel).r);
    lit *= 0.25;
    vec2 edge = smoothstep(vec2(0.01), vec2(0.10), proj.xy) * smoothstep(vec2(0.01), vec2(0.10), 1.0 - proj.xy);
    return mix(1.0, lit, edge.x * edge.y * uShadowStrength);
}

void main() {
    vec3 N = normalize(vNormal);
    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float dist = length(vWorldPos - uCameraWorldPos);

    float matId = floor(vMatId + 0.5);
    float lowSun = smoothstep(0.45, 0.04, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);

    vec3 sunLin = aToLinear(uSunColor) * mix(3.8, 4.6, lowSun);
    vec3 ambLin = aToLinear(uAmbientColor);
    vec3 skyTopLin = aToLinear(uSkyTop);
    vec3 skyHorizLin = aToLinear(uSkyHorizon);
    vec3 fogLin = aToLinear(uFogColor);

    vec3 albedo = vec3(0.5);
    float roughness = 0.78;
    float F0 = 0.04;
    float isGlass = 0.0;
    vec3 emissive = vec3(0.0);

    if (matId < 0.5) {
        vec4 atlasCol = sampleArchAtlas(uArchAtlas, 1.0, 2.0, vUv, vec2(0.22, 0.28));
        roughness = sampleArchAtlas(uArchRoughness, 1.0, 2.0, vUv, vec2(0.22, 0.28)).r;
        albedo = atlasCol.rgb * mix(vec3(0.68, 0.64, 0.59), vec3(0.84, 0.78, 0.71), vHouseSeed.g);
    } else if (matId < 1.5) {
        vec4 atlasCol = sampleArchAtlas(uArchAtlas, 0.0, 0.0, vUv, vec2(0.26, 0.36));
        roughness = sampleArchAtlas(uArchRoughness, 0.0, 0.0, vUv, vec2(0.26, 0.36)).r;
        vec3 cedarWarm = vec3(0.56, 0.36, 0.22);
        vec3 cedarDriftwood = vec3(0.46, 0.42, 0.37);
        vec3 cedarDark = vec3(0.36, 0.24, 0.16);
        vec3 tint = mix(cedarDark, cedarWarm, vHouseSeed.g);
        tint = mix(tint, cedarDriftwood, smoothstep(0.55, 0.90, vHouseSeed.r) * 0.65);
        albedo = atlasCol.rgb * tint;
    } else if (matId < 2.5) {
        vec4 atlasCol = sampleArchAtlas(uArchAtlas, 1.0, 0.0, vUv, vec2(0.32, 0.32));
        roughness = sampleArchAtlas(uArchRoughness, 1.0, 0.0, vUv, vec2(0.32, 0.32)).r;
        vec3 stuccoCream = vec3(0.82, 0.78, 0.70);
        vec3 stuccoSand = vec3(0.76, 0.69, 0.58);
        vec3 driftwoodGray = vec3(0.64, 0.62, 0.58);
        vec3 mutedSage = vec3(0.62, 0.67, 0.60);
        vec3 warmTerracottaCream = vec3(0.79, 0.68, 0.62);
        vec3 wallTint = stuccoCream;
        if (vHouseSeed.r < 0.22) wallTint = stuccoSand;
        else if (vHouseSeed.r < 0.44) wallTint = driftwoodGray;
        else if (vHouseSeed.r < 0.64) wallTint = mutedSage;
        else if (vHouseSeed.r < 0.80) wallTint = warmTerracottaCream;
        albedo = atlasCol.rgb * mix(wallTint, stuccoCream, vHouseSeed.g * 0.22);
        if (N.y > 0.7) {
            vec3 roofAtlas = sampleArchAtlas(uArchAtlas, 0.0, 1.0, vUv, vec2(0.28, 0.28)).rgb;
            vec3 roofCol = vec3(0.42, 0.40, 0.36);
            if (vHouseSeed.g < 0.28) roofCol = vec3(0.20, 0.21, 0.23);
            else if (vHouseSeed.g < 0.52) roofCol = vec3(0.44, 0.24, 0.17);
            else if (vHouseSeed.g < 0.76) roofCol = vec3(0.31, 0.22, 0.15);
            albedo = roofAtlas * roofCol;
            roughness = 0.78;
        }
    } else if (matId < 3.5) {
        if (N.y > 0.35) {
            vec4 atlasCol = sampleArchAtlas(uArchAtlas, 0.0, 1.0, vUv, vec2(0.28, 0.28));
            float rSample = sampleArchAtlas(uArchRoughness, 0.0, 1.0, vUv, vec2(0.28, 0.28)).r;
            vec3 roofSlate = vec3(0.18, 0.19, 0.21);
            vec3 roofTerracotta = vec3(0.46, 0.24, 0.17);
            vec3 roofShingle = vec3(0.30, 0.21, 0.14);
            vec3 roofSandGray = vec3(0.42, 0.40, 0.36);
            vec3 baseRoof = roofSlate;
            float roofRough = 0.58;
            if (vHouseSeed.r < 0.26) { baseRoof = roofTerracotta; roofRough = 0.78; }
            else if (vHouseSeed.r < 0.54) { baseRoof = roofShingle; roofRough = 0.76; }
            else if (vHouseSeed.r < 0.78) { baseRoof = roofSandGray; roofRough = 0.72; }
            albedo = atlasCol.rgb * baseRoof;
            roughness = mix(roofRough, rSample, 0.35);
            F0 = 0.08;
        } else {
            vec4 atlasCol = sampleArchAtlas(uArchAtlas, 1.0, 3.0, vUv, vec2(0.4, 0.4));
            albedo = atlasCol.rgb * vec3(0.85, 0.88, 0.92);
            roughness = 0.40;
            F0 = 0.20;
        }
    } else if (matId < 4.5) {
        vec4 winAtlas = sampleArchAtlas(uArchAtlas, 1.0, 1.0, vUv, vec2(0.34, 0.36));
        // Anti-aliased pane mask eliminates shimmering/z-fight-like sparkle on thin window mullions
        float aFw = clamp(fwidth(winAtlas.a) * 1.1, 0.08, 0.32);
        float paneMask = smoothstep(0.45 - aFw, 0.45 + aFw, winAtlas.a);
        // Smoothly soften high-frequency mullion noise into warm window glow at longer distances
        float distSmooth = smoothstep(75.0, 185.0, dist);
        paneMask = mix(paneMask, clamp(winAtlas.a * 1.05, 0.0, 1.0), distSmooth * 0.80);
        isGlass = paneMask;
        albedo = winAtlas.rgb;
        roughness = mix(0.38, 0.08, paneMask);
        F0 = mix(0.05, 0.09, paneMask);

        float duskGlow = smoothstep(0.10, -0.06, uSkySunDir.y);
        float eveningHour = (uTimeOfDay < 5.0) ? (uTimeOfDay + 24.0) : uTimeOfDay;
        float isEveningWindow = step(16.5, eveningHour) * (1.0 - step(25.0, eveningHour));
        float houseOccupied = step(0.25, vHouseSeed.b);
        vec2 uvFw = fwidth(vUv);
        float roomIdx = floor(vUv.x * 0.42);
        float floorIdx = floor(vUv.y * 0.35);
        float roomRoll = aHash(vec2(roomIdx + vHouseSeed.r * 37.0, floorIdx + vHouseSeed.b * 53.0));
        float bedRoll = aHash(vec2(roomIdx * 3.1 + vHouseSeed.g * 71.0, floorIdx * 5.7 + vHouseSeed.r * 29.0));
        float bedtime = 20.5 + bedRoll * 4.4;
        float stillAwake = 1.0 - step(bedtime, eveningHour);
        float roomLit = smoothstep(0.36, 0.48, roomRoll) * houseOccupied * stillAwake * isEveningWindow;
        float roomAA = max(smoothstep(0.18, 0.65, uvFw.x * 0.42), smoothstep(65.0, 160.0, dist));
        float avgHouseLit = smoothstep(0.28, 0.52, vHouseSeed.r) * houseOccupied * (1.0 - smoothstep(22.5, 25.0, eveningHour)) * isEveningWindow;
        float stableLit = mix(roomLit, avgHouseLit * 0.65, roomAA);
        vec3 tungstenLin = vec3(1.0, 0.50, 0.16) * mix(0.32, 0.70, mix(roomRoll, 0.5, roomAA));
        emissive = tungstenLin * duskGlow * stableLit * paneMask;
    } else if (matId < 5.5) {
        vec4 railAtlas = sampleArchAtlas(uArchAtlas, 0.0, 2.0, vUv, vec2(0.38, 1.0));
        if (railAtlas.a < 0.45) discard;
        albedo = railAtlas.rgb * mix(vec3(0.75, 0.65, 0.55), vec3(0.90, 0.88, 0.84), vHouseSeed.g);
        roughness = 0.68;
    } else if (matId < 6.5) {
        if (vHouseSeed.b >= 0.28) discard;
        isGlass = 1.0;
        albedo = vec3(0.04, 0.06, 0.09);
        roughness = 0.06;
        F0 = 0.12;
    } else if (matId < 7.5) {
        vec4 stairAtlas = sampleArchAtlas(uArchAtlas, 0.0, 3.0, vUv, vec2(0.45, 0.32));
        albedo = stairAtlas.rgb * vec3(0.55, 0.40, 0.28);
        roughness = 0.76;
    } else if (matId < 8.5) {
        vec3 carWhite = vec3(0.84, 0.83, 0.80);
        vec3 carSilver = vec3(0.62, 0.65, 0.68);
        vec3 carNavy = vec3(0.14, 0.20, 0.32);
        vec3 carCharcoal = vec3(0.18, 0.19, 0.21);
        vec3 carTan = vec3(0.64, 0.58, 0.46);
        albedo = carWhite;
        if (vHouseSeed.r < 0.22) albedo = carSilver;
        else if (vHouseSeed.r < 0.44) albedo = carNavy;
        else if (vHouseSeed.r < 0.68) albedo = carCharcoal;
        else if (vHouseSeed.r < 0.86) albedo = carTan;
        roughness = 0.26;
        F0 = 0.06;
    } else {
        isGlass = step(0.25, N.y);
        albedo = mix(vec3(0.08, 0.08, 0.09), vec3(0.04, 0.06, 0.08), isGlass);
        roughness = mix(0.82, 0.12, isGlass);
        F0 = mix(0.04, 0.09, isGlass);
    }

    vec3 albedoLin = aToLinear(albedo);
    if (uSnowIntensity > 0.01 && N.y > 0.6 && isGlass < 0.5) {
        float roofSnow = smoothstep(0.60, 0.85, N.y) * smoothstep(0.08, 0.70, uSnowIntensity);
        albedoLin = mix(albedoLin, vec3(0.84, 0.88, 0.94), roofSnow * 0.92);
        roughness = mix(roughness, 0.65, roofSnow);
    }
    float shadow = aSampleShadow(vWorldPos, N, L);
    float underSoft = clamp(smoothstep(0.15, -0.35, N.y) * 0.55 + (1.0 - smoothstep(2.0, 9.0, vWorldPos.y)) * 0.25, 0.0, 0.55);
    shadow = max(shadow, underSoft);
    vec3 directLit = aEvalGGX(N, V, L, albedoLin, roughness, F0) * sunLin * shadow;

    vec3 skyAmb = ambLin * vec3(0.86, 0.96, 1.18) * 1.12;
    vec3 sandBounce = mix(vec3(0.16, 0.13, 0.09), vec3(0.28, 0.23, 0.15), 1.0 - smoothstep(2.0, 12.0, vWorldPos.y));
    vec3 groundAmb = sandBounce * (0.35 + 0.65 * clamp(L.y * 2.5 + 0.25, 0.0, 1.0)) * mix(1.0, 0.18, uNightAmount);
    vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * mix(1.0, 0.68, lowSun);

    vec3 lit = albedoLin * hemiAmb + directLit + emissive;

    if (isGlass > 0.5) {
        vec3 R = reflect(-V, N);
        float rUp = clamp(R.y, 0.0, 1.0);
        vec3 skyRefl = mix(skyHorizLin * 0.95, skyTopLin * 1.10, pow(rUp, 0.55));
        float glassFres = 0.08 + 0.82 * pow(1.0 - max(dot(N, V), 0.0), 4.0);
        lit = mix(lit, skyRefl + emissive * 0.65, glassFres * (1.0 - uNightAmount * 0.55));
    }

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
    float physFog = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
    float distFade = smoothstep(uDrawDist * 0.70, uDrawDist * 0.95, dist);
    float sunScatter = pow(max(dot(-V, L), 0.0), 5.0) * (0.20 + 0.35 * lowSun) * (1.0 - uNightAmount);
    vec3 inscatterFog = mix(fogLin, fogLin + sunLin * 0.14, clamp(sunScatter, 0.0, 0.65));
    vec3 rayDir = -V;
    float rayUp = clamp(rayDir.y, 0.0, 1.0);
    float fogCeil = mix(0.042, 0.34, smoothstep(0.0005, 0.0021, uFogDensity));
    float skyHorizonFog = smoothstep(fogCeil, -0.02, rayDir.y);
    float skyCurve = pow(rayUp, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
    skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
    vec3 skyGrad = mix(skyHorizLin, skyTopLin, skyCurve);
    vec3 farSkyTarget = mix(skyGrad, inscatterFog, skyHorizonFog);
    vec3 color = mix(lit, inscatterFog, clamp(physFog, 0.0, 1.0));
    color = mix(color, farSkyTarget, distFade);

    fragColor = vec4(aTonemap(color), 1.0);
}
"""

    const val SNOW_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec4 aSeed; // xyz in [0..1], w = size/speed seed

uniform mat4 uViewProj;
uniform vec3 uCamLocalPos;
uniform float uCloudCover;
uniform float uStormAmount;
uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform float uSnowIntensity;
uniform float uScreenH;

out float vAlpha;

void main() {
    vec3 boxSize = vec3(68.0, 40.0, 68.0);
    float fallSpeed = 3.2 + aSeed.w * 2.4 + uSnowIntensity * 1.6;
    vec3 drift = vec3(
        sin(uTime * 0.7 + aSeed.z * 6.283) * 1.8 - uTime * (1.2 + uSnowIntensity * 1.4),
        -uTime * fallSpeed,
        cos(uTime * 0.6 + aSeed.x * 6.283) * 1.4
    );
    vec3 wrapped = mod(aSeed.xyz * boxSize - uCamLocalPos + drift, boxSize) - boxSize * 0.5;
    vec3 localPos = uCamLocalPos + wrapped;
    vec3 worldPos = localPos + vec3(0.0, 0.0, uCameraWorldPos.z - uCamLocalPos.z);

    float dist = length(wrapped);
    float distFade = smoothstep(2.5, 7.5, dist) * (1.0 - smoothstep(22.0, 34.0, dist));
    float waterFade = smoothstep(0.6, 2.8, worldPos.y);
    vAlpha = clamp(distFade * waterFade * smoothstep(0.05, 0.35, uSnowIntensity) * (0.48 + 0.42 * uSnowIntensity), 0.0, 0.90);

    gl_Position = uViewProj * vec4(localPos, 1.0);
    float basePx = (0.045 + aSeed.w * 0.055) * uScreenH / max(gl_Position.w, 1.0);
    gl_PointSize = clamp(basePx, 2.0, 9.0);
}
"""

    const val SNOW_FRAG = """#version 300 es
precision highp float;

in float vAlpha;
uniform vec3 uSkyHorizon;
uniform float uNightAmount;

out vec4 fragColor;

void main() {
    vec2 c = gl_PointCoord * 2.0 - 1.0;
    float r2 = dot(c, c);
    if (r2 > 1.0) discard;
    float soft = pow(1.0 - r2, 1.4);
    vec3 col = mix(vec3(0.92, 0.95, 0.99), max(uSkyHorizon * 1.4, vec3(0.32, 0.38, 0.48)), uNightAmount * 0.75);
    fragColor = vec4(col, soft * vAlpha);
}
"""

    const val RAIN_VERT = """#version 300 es
precision highp float;

layout(location = 0) in vec4 aSeed; // xyz in [0..1], w = endFlag (0=top, 1=bottom) + seed fraction

uniform mat4 uViewProj;
uniform vec3 uCamLocalPos;
uniform vec3 uCameraWorldPos;
uniform float uTime;
uniform float uStormAmount;

out float vAlpha;

void main() {
    float isTip = step(0.5, aSeed.w);
    float speedRand = fract(aSeed.w * 2.0);
    vec3 boxSize = vec3(58.0, 36.0, 58.0);
    vec3 vel = vec3(-5.2 - speedRand * 2.2, -26.0 - speedRand * 7.0, -2.0);
    vec3 drift = vel * uTime;
    vec3 wrapped = mod(aSeed.xyz * boxSize - uCamLocalPos + drift, boxSize) - boxSize * 0.5;
    vec3 localPos = uCamLocalPos + wrapped + normalize(vel) * (isTip * 1.45);
    vec3 worldPos = localPos + vec3(0.0, 0.0, uCameraWorldPos.z - uCamLocalPos.z);

    float dist = length(wrapped);
    float distFade = smoothstep(2.5, 6.5, dist) * (1.0 - smoothstep(18.0, 29.0, dist));
    float waterFade = smoothstep(0.5, 2.5, worldPos.y);
    float stormVis = smoothstep(0.12, 0.55, uStormAmount);
    float endFade = mix(0.25, 1.0, isTip);
    vAlpha = clamp(distFade * waterFade * stormVis * endFade * 0.34, 0.0, 0.42);

    gl_Position = uViewProj * vec4(localPos, 1.0);
}
"""

    const val RAIN_FRAG = """#version 300 es
precision highp float;

in float vAlpha;
uniform vec3 uSkyHorizon;
uniform float uNightAmount;

out vec4 fragColor;

void main() {
    vec3 col = mix(vec3(0.76, 0.84, 0.92), max(uSkyHorizon * 1.5, vec3(0.24, 0.30, 0.40)), uNightAmount * 0.75);
    fragColor = vec4(col, vAlpha);
}
"""

    const val DRIVEWAY_VERT = """#version 300 es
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

    const val DRIVEWAY_FRAG = """#version 300 es
precision highp float;

in vec3 vWorldPos;
in vec3 vNormal;
in vec2 vUv;

uniform vec3 uCameraWorldPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbientColor;
uniform vec3 uSkyTop;
uniform vec3 uSkyHorizon;
uniform vec3 uFogColor;
uniform float uFogDensity;
uniform float uNightAmount;
uniform float uStormAmount;
uniform float uDrawDist;
uniform float uSnowIntensity;
uniform sampler2D uAsphaltTex;
uniform sampler2D uAsphaltNormal;

out vec4 fragColor;

float dHash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}

float dNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(dHash(i), dHash(i + vec2(1.0, 0.0)), f.x),
        mix(dHash(i + vec2(0.0, 1.0)), dHash(i + vec2(1.0, 1.0)), f.x),
        f.y
    );
}

vec3 dToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }

vec3 dTonemap(vec3 hdr) {
    vec3 x = max(hdr, vec3(0.0));
    vec3 num = x * (2.51 * x + 0.03);
    vec3 den = x * (2.43 * x + 0.59) + 0.14;
    return pow(clamp(num / den, 0.0, 1.0), vec3(1.0 / 2.2));
}

void main() {
    float dist = length(vWorldPos - uCameraWorldPos);

    // 1. Grounded under-car contact shadow AO blob (flagged by vUv.x < -0.5)
    if (vUv.x < -0.5) {
        vec2 luv = vec2(vUv.x + 2.0, vUv.y);
        vec2 d = (luv - vec2(0.5)) * vec2(2.05, 2.05);
        // Rounded rectangle/ellipse AO under chassis & tires
        float boxD = length(max(abs(d) - vec2(0.45, 0.58), vec2(0.0)));
        float alpha = (1.0 - smoothstep(0.0, 0.48, boxD)) * 0.56;
        if (alpha < 0.01) discard;
        // Fade shadow cleanly with fog & draw distance
        float fogDist = max(0.0, dist - 100.0);
        float physFog = 1.0 - exp(-fogDist * uFogDensity * 0.85);
        alpha *= (1.0 - clamp(physFog, 0.0, 1.0));
        fragColor = vec4(vec3(0.015, 0.018, 0.024), alpha);
        return;
    }

    // 2. Terrain-conforming weathered asphalt / gravel driveway apron
    float n1 = dNoise(vWorldPos.xz * 0.65);
    float n2 = dNoise(vWorldPos.xz * 1.9 + 7.3);
    float edgeNoise = (n1 * 0.65 + n2 * 0.35 - 0.5) * 0.18;

    // Soft alpha-feathered side edges (v = 0, 1) and house edge (u = 1), flush at highway shoulder (u = 0)
    float sideFade = smoothstep(0.0, 0.18, vUv.y + edgeNoise) * smoothstep(0.0, 0.18, 1.0 - vUv.y + edgeNoise);
    float houseFade = smoothstep(0.0, 0.22, 1.0 - vUv.x + edgeNoise * 0.9);
    float roadFlush = smoothstep(-0.02, 0.03, vUv.x);
    float alpha = clamp(sideFade * houseFade * roadFlush, 0.0, 1.0);
    if (alpha < 0.02) discard;

    vec2 texUv = vWorldPos.xz * 0.22;
    vec3 aspSample = texture(uAsphaltTex, texUv).rgb;
    vec3 dustyGravel = vec3(0.42, 0.38, 0.33);
    // Sun-bleached weathered asphalt blended with coastal gravel dust near feathered edges
    float edgeDust = 1.0 - clamp(sideFade * houseFade, 0.0, 1.0);
    vec3 albedo = mix(aspSample * vec3(1.12, 1.08, 1.02), dustyGravel, 0.26 + edgeDust * 0.45);

    // Subtle darker dual wheel tracks leading from highway into the parking apron
    float trackL = exp(-pow((vUv.y - 0.35) / 0.085, 2.0));
    float trackR = exp(-pow((vUv.y - 0.65) / 0.085, 2.0));
    float tracks = max(trackL, trackR) * smoothstep(0.0, 0.15, vUv.x) * (1.0 - smoothstep(0.68, 0.95, vUv.x));
    albedo *= mix(1.0, 0.78, tracks * 0.65);

    // Normal perturbation from existing asphalt normal map
    vec3 an = texture(uAsphaltNormal, texUv).xyz * 2.0 - 1.0;
    vec3 N = normalize(vNormal + vec3(an.x * 0.45, 0.0, an.y * 0.45));

    // Snow dusting / blanket matching highway shoulders
    if (uSnowIntensity > 0.01) {
        float heavyT = smoothstep(0.25, 1.0, uSnowIntensity);
        float lightDust = smoothstep(0.38, 0.68, n1 + edgeDust * 0.35) * smoothstep(0.0, 0.25, uSnowIntensity) * 0.45;
        float heavyBlanket = clamp((0.55 + edgeDust * 0.40 + (n1 - 0.5) * 0.35) * (1.0 - tracks * 0.48), 0.0, 0.94) * heavyT;
        float snowAmt = clamp(max(lightDust, heavyBlanket), 0.0, 0.94);
        vec3 snowCol = mix(vec3(0.84, 0.88, 0.93), vec3(0.95, 0.97, 0.99), n2);
        albedo = mix(albedo, snowCol, snowAmt);
    }

    vec3 L = normalize(uSunDir);
    vec3 V = normalize(uCameraWorldPos - vWorldPos);
    float ndotl = max(dot(N, L), 0.0);
    float lowSun = smoothstep(0.45, 0.05, max(L.y, 0.0)) * smoothstep(-0.04, 0.08, L.y);

    vec3 albedoLin = dToLinear(albedo);
    vec3 sunLin = dToLinear(uSunColor) * mix(3.4, 4.2, lowSun);
    vec3 ambLin = dToLinear(uAmbientColor);
    vec3 skyTopLin = dToLinear(uSkyTop);
    vec3 skyHorizLin = dToLinear(uSkyHorizon);
    vec3 fogLin = dToLinear(uFogColor);

    float stormDark = 1.0 - uStormAmount * (1.0 - uSnowIntensity) * 0.25;
    vec3 skyAmb = ambLin * vec3(0.88, 0.96, 1.15) * 1.10;
    vec3 groundAmb = vec3(0.08, 0.06, 0.04) * (0.2 + 0.8 * clamp(L.y * 2.5 + 0.15, 0.0, 1.0));
    vec3 hemiAmb = mix(groundAmb, skyAmb, N.y * 0.5 + 0.5) * mix(1.0, 0.62, lowSun);
    vec3 lit = albedoLin * stormDark * (hemiAmb + sunLin * ndotl * 0.42);

    float fogDist = max(0.0, dist - 100.0);
    float heightFactor = exp(-max(vWorldPos.y, 0.0) * 0.022);
    float physFog = 1.0 - exp(-fogDist * uFogDensity * (0.20 + 0.92 * heightFactor));
    float distFade = smoothstep(uDrawDist * 0.72, uDrawDist * 0.96, dist);
    vec3 rayDir = -V;
    float rayUp = clamp(rayDir.y, 0.0, 1.0);
    float fogCeil = mix(0.042, 0.34, smoothstep(0.0005, 0.0021, uFogDensity));
    float skyHorizonFog = smoothstep(fogCeil, -0.02, rayDir.y);
    float skyCurve = pow(rayUp, mix(0.55, 0.36, lowSun * (1.0 - uNightAmount)));
    skyCurve = mix(skyCurve, smoothstep(0.0, 1.0, skyCurve), lowSun * (1.0 - uNightAmount) * 0.65);
    vec3 farSkyTarget = mix(mix(skyHorizLin, skyTopLin, skyCurve), fogLin, skyHorizonFog);
    vec3 color = mix(lit, fogLin, clamp(physFog, 0.0, 1.0));
    color = mix(color, farSkyTarget, distFade);

    fragColor = vec4(dTonemap(color), alpha);
}
"""
}
