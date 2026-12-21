// Deterministic coastal terrain heightfield with erosion gullies, varying steepness, and vertex AO
// Convention: -X is inland, +X is oceanward, Y = 0 is sea level.

import { fbm2D, ridgedFbm2D } from './noise.js';
import { evalBeachFactor, evalBridgeFactor, evalCoastSpline } from './road_spline.js';

function smoothstep(edge0, edge1, x) {
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

function lerp(a, b, t) {
  return a + (b - a) * t;
}

/**
 * Sample terrain height at world (x, z).
 * @param {number} x
 * @param {number} z
 * @param {number} [steepnessOverride]
 * @returns {number} Height in meters (sea level = 0)
 */
export function sampleTerrainHeight(x, z, steepnessOverride = -1, includeRoad = true) {
  const spline = evalCoastSpline(z);
  const beachFactor = evalBeachFactor(z);
  const bridgeFactor = includeRoad ? evalBridgeFactor(z) : 0;
  const dxRaw = x - spline.x;
  const coveNoise = fbm2D(x * 0.014 + 7.1, z * 0.014 - 3.4, 2, 3307);
  const dx = dxRaw + bridgeFactor * (36.0 + (coveNoise - 0.5) * 24.0);

  const autoSteepness = 0.5 + 0.5 * Math.sin(z * 0.0022 + 0.5);
  const steepness = steepnessOverride >= 0 ? steepnessOverride : autoSteepness;

  // Domain warp to break up grid-aligned smoothness and create natural ridges/gullies
  const warpX = (fbm2D(x * 0.008, z * 0.008, 3, 901) - 0.5) * 44.0;
  const warpZ = (fbm2D(x * 0.008 + 31.7, z * 0.008 - 17.3, 3, 902) - 0.5) * 44.0;
  const wx = x + warpX;
  const wz = z + warpZ;

  // Broad low-frequency domes with rounded-cap shaping (derivative -> 0 at summit: zero upside-down Vs)
  const massifRaw = fbm2D(wx * 0.0038, wz * 0.0038, 3, 4242, 0.36);
  const massifBase = smoothstep(0.12, 0.88, massifRaw);
  const massif = 1.0 - Math.pow(1.0 - massifBase, 1.65);
  const gullyMask = smoothstep(0.25, 0.78, fbm2D(wx * 0.022, wz * 0.022, 3, 7711, 0.42));
  const hills = fbm2D(wx * 0.011, wz * 0.011, 4, 2026, 0.40);
  const detail = fbm2D(x * 0.065, z * 0.065, 3, 1337, 0.42) - 0.5;

  const benchHeight = spline.y + (hills - 0.5) * lerp(6.0, 2.2, beachFactor) + detail * 1.4;

  // Dramatic Big Sur cliff-wall rise right beside Highway 1 that rounds smoothly into broad domes inland
  const inlandDist = Math.max(0, -dx - 14.0);
  const riseT = 1.0 - Math.exp(-inlandDist / 145.0);
  const farTaper = 1.0 - 0.06 * smoothstep(380.0, 860.0, inlandDist);
  const maxRidgeH = lerp(24.0, 215.0, steepness);
  const ridgeProfile = riseT * farTaper * maxRidgeH;
  const rollingHills = (hills - 0.35) * lerp(10.0, 28.0, steepness) * smoothstep(0, 85, inlandDist);
  const erosionCut = (1.0 - gullyMask) * lerp(-1.5, -7.5, steepness) * smoothstep(14, 80, inlandDist);

  const mountainHeight =
    benchHeight +
    ridgeProfile * (0.58 + massif * 0.52) +
    rollingHills +
    erosionCut +
    detail * lerp(1.5, 3.6, steepness) * smoothstep(0, 50, inlandDist);

  // Oceanward rocky/sandy bluffs & wide gentle sandy beach coves
  const oceanDist = Math.max(0, dx - 10.0);
  const cliffDropWidth = lerp(76.0, 40.0, steepness);
  const dropWidth = lerp(cliffDropWidth, 115.0, beachFactor);
  const cliffDrop = smoothstep(0, dropWidth, oceanDist);
  const seaFloor = lerp(-12.0, -5.5, beachFactor) + detail * lerp(4.0, 1.2, beachFactor);
  const coveBluffNoise =
    (hills - 0.45) * 14.0 * (1.0 - beachFactor * 0.8) * smoothstep(4, 30, oceanDist) * (1.0 - smoothstep(35, 85, oceanDist));

  let h = benchHeight;
  if (dx < -14.0) {
    const t = smoothstep(-14.0, -42.0, dx);
    h = lerp(h, mountainHeight, t);
  } else if (dx > 10.0) {
    h = lerp(h, seaFloor, cliffDrop) + coveBluffNoise;
  }

  // Carve flat highway roadbed + smooth inland cut-slope along spline when road is enabled (suppressed on bridge spans)
  if (includeRoad) {
    const absDx = Math.abs(dxRaw);
    const roadHalfW = 7.0;
    const shoulderBlend = smoothstep(roadHalfW, roadHalfW + 9.0, absDx);
    const roadbedY = spline.y - 0.70;
    const carveWeight = 1.0 - smoothstep(0.05, 0.25, bridgeFactor);
    const carved = lerp(roadbedY, h, shoulderBlend);
    h = lerp(h, carved, carveWeight);
  }

  return h;
}

/**
 * Build indexed vertex arrays + local concavity AO for a terrain chunk.
 */
export function buildTerrainChunkData({
  zStart,
  chunkLength = 120,
  xMin = -1100,
  xMax = 200,
  segX = 62,
  segZ = 40,
  steepness = -1,
  includeRoad = true,
}) {
  const cols = segX + 1;
  const rows = segZ + 1;
  const vertCount = cols * rows;

  const positions = new Float32Array(vertCount * 3);
  const normals = new Float32Array(vertCount * 3);
  const ao = new Float32Array(vertCount);
  const indices = new Uint32Array(segX * segZ * 6);

  // Non-uniform X offsets: dense near the coast/road [-160..+200], stretching to -1100m inland
  const farInlandCols = 14;
  const xOffsets = new Float32Array(cols);
  for (let ix = 0; ix < cols; ix++) {
    if (ix <= farInlandCols) {
      const u = ix / farInlandCols;
      const eased = 1 - (1 - u) * (1 - u);
      xOffsets[ix] = lerp(xMin, -160, eased);
    } else {
      const u = (ix - farInlandCols) / (segX - farInlandCols);
      xOffsets[ix] = lerp(-160, xMax, u);
    }
  }

  const stepZ = chunkLength / segZ;

  for (let iz = 0; iz < rows; iz++) {
    const z = zStart + iz * stepZ;
    const center = evalCoastSpline(z).x;
    for (let ix = 0; ix < cols; ix++) {
      const x = center + xOffsets[ix];
      const y = sampleTerrainHeight(x, z, steepness, includeRoad);
      const idx = (iz * cols + ix) * 3;
      positions[idx] = x;
      positions[idx + 1] = y;
      positions[idx + 2] = z;
    }
  }

  const eps = 1.2;
  const aoSampleDist = 5.5;
  for (let i = 0; i < vertCount; i++) {
    const x = positions[i * 3];
    const y = positions[i * 3 + 1];
    const z = positions[i * 3 + 2];

    const hL = sampleTerrainHeight(x - eps, z, steepness, includeRoad);
    const hR = sampleTerrainHeight(x + eps, z, steepness, includeRoad);
    const hD = sampleTerrainHeight(x, z - eps, steepness, includeRoad);
    const hU = sampleTerrainHeight(x, z + eps, steepness, includeRoad);

    const nx = hL - hR;
    const ny = 2.0 * eps;
    const nz = hD - hU;
    const len = Math.hypot(nx, ny, nz);
    normals[i * 3] = nx / len;
    normals[i * 3 + 1] = ny / len;
    normals[i * 3 + 2] = nz / len;

    // Local concavity AO: valleys/gullies (where neighbors are higher) get darker contact AO
    const avgAround =
      0.25 *
      (sampleTerrainHeight(x - aoSampleDist, z, steepness, includeRoad) +
        sampleTerrainHeight(x + aoSampleDist, z, steepness, includeRoad) +
        sampleTerrainHeight(x, z - aoSampleDist, steepness, includeRoad) +
        sampleTerrainHeight(x, z + aoSampleDist, steepness, includeRoad));
    const concavity = Math.max(0, avgAround - y);
    ao[i] = Math.max(0.45, Math.min(1.0, 1.0 - concavity * 0.14));
  }

  let ptr = 0;
  for (let iz = 0; iz < segZ; iz++) {
    for (let ix = 0; ix < segX; ix++) {
      const a = iz * cols + ix;
      const b = a + 1;
      const c = a + cols;
      const d = c + 1;
      indices[ptr++] = a;
      indices[ptr++] = c;
      indices[ptr++] = b;
      indices[ptr++] = b;
      indices[ptr++] = c;
      indices[ptr++] = d;
    }
  }

  return { positions, normals, ao, indices, cols, rows };
}
