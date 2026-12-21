// Procedural forest canopy shell generator for WebGL2 prototype (matches CanopyShellBuilder.kt)

import { fbm2D } from '../math/noise.js';
import { evalCoastSpline } from '../math/road_spline.js';
import { sampleTerrainHeight } from '../math/coastal_terrain.js';

const THRESHOLD = 0.44;

function smoothstep(edge0, edge1, x) {
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

export function evalForestMask(x, z, steepness, includeRoad, terrainY, slope) {
  if (terrainY < 6.0 || slope > 0.72) return 0;
  const spline = evalCoastSpline(z);
  const dx = x - spline.x;
  if (includeRoad && Math.abs(dx) < 12.0) return 0;
  if (dx > 22.0 || dx < -420.0) return 0;

  const macro = fbm2D(x * 0.012, z * 0.012, 3, 6101, 0.48);
  const roadWarp = (fbm2D(x * 0.024, z * 0.024, 2, 6105) - 0.5) * 42.0;
  const dxWarped = dx + roadWarp;
  const zoneBias = smoothstep(14, -26, dxWarped) * (1 - smoothstep(-230, -390, dx));
  const altFade = 1 - smoothstep(85, 155, terrainY);
  const cliffFade = 1 - smoothstep(0.45, 0.72, slope);

  return (macro * 0.75 + 0.25) * zoneBias * altFade * cliffFade;
}

function sampleCanopySurface(x, z, steepness, includeRoad) {
  const terrainY = sampleTerrainHeight(x, z, steepness, includeRoad);
  const hR = sampleTerrainHeight(x + 2.5, z, steepness, includeRoad);
  const hU = sampleTerrainHeight(x, z + 2.5, steepness, includeRoad);
  const slope = Math.hypot(hR - terrainY, hU - terrainY) / 2.5;

  const mask = evalForestMask(x, z, steepness, includeRoad, terrainY, slope);
  const edgeT = smoothstep(THRESHOLD - 0.06, THRESHOLD + 0.16, mask);

  const domeA = fbm2D(x * 0.12, z * 0.12, 2, 6202);
  const domeB = Math.abs(Math.sin(x * 0.24 + domeA * 2.8) * Math.cos(z * 0.24 - domeA * 2.3));
  const crownOffset = 2.4 + domeA * 3.0 + domeB * 2.2;

  const heightAboveTerrain = -0.15 + (crownOffset + 0.15) * edgeT;
  return [terrainY + heightAboveTerrain, edgeT];
}

export function buildCanopyChunkData({ zStart, chunkLength = 120, steepness = -1, includeRoad = true }) {
  const xMin = -320;
  const xMax = 28;
  const segX = 76;
  const segZ = 48;
  const cols = segX + 1;
  const rows = segZ + 1;
  const vertCount = cols * rows;

  const worldX = new Float32Array(vertCount);
  const worldY = new Float32Array(vertCount);
  const worldZ = new Float32Array(vertCount);
  const crownH = new Float32Array(vertCount);

  const stepX = (xMax - xMin) / segX;
  const stepZ = chunkLength / segZ;

  let anyVisible = false;
  for (let iz = 0; iz < rows; iz++) {
    const z = zStart + iz * stepZ;
    const center = evalCoastSpline(z).x;
    for (let ix = 0; ix < cols; ix++) {
      const x = center + xMin + ix * stepX;
      const [cy, ch] = sampleCanopySurface(x, z, steepness, includeRoad);
      const idx = iz * cols + ix;
      worldX[idx] = x;
      worldY[idx] = cy;
      worldZ[idx] = z;
      crownH[idx] = ch;
      if (ch > 0.02) anyVisible = true;
    }
  }

  if (!anyVisible) return null;

  const idxList = [];
  for (let iz = 0; iz < segZ; iz++) {
    for (let ix = 0; ix < segX; ix++) {
      const a = iz * cols + ix;
      const b = a + 1;
      const c = a + cols;
      const d = c + 1;
      if (crownH[a] > 0.02 || crownH[c] > 0.02 || crownH[b] > 0.02) {
        idxList.push(a, c, b);
      }
      if (crownH[b] > 0.02 || crownH[c] > 0.02 || crownH[d] > 0.02) {
        idxList.push(b, c, d);
      }
    }
  }

  if (idxList.length === 0) return null;

  const positions = new Float32Array(vertCount * 3);
  const normals = new Float32Array(vertCount * 3);
  const eps = 1.6;
  for (let iz = 0; iz < rows; iz++) {
    for (let ix = 0; ix < cols; ix++) {
      const i = iz * cols + ix;
      const x = worldX[i];
      const z = worldZ[i];
      positions[i * 3] = x;
      positions[i * 3 + 1] = worldY[i];
      positions[i * 3 + 2] = z;

      if (crownH[i] > 0.01) {
        let nx, ny, nz;
        if (ix > 0 && ix < cols - 1 && iz > 0 && iz < rows - 1) {
          // Fast interior grid normal (avoids 12 extra terrain heightfield queries per vertex)
          const dxSpan = Math.max(0.5, worldX[i + 1] - worldX[i - 1]);
          const dzSpan = Math.max(0.5, worldZ[i + cols] - worldZ[i - cols]);
          nx = (worldY[i - 1] - worldY[i + 1]) / dxSpan;
          ny = 1.0;
          nz = (worldY[i - cols] - worldY[i + cols]) / dzSpan;
        } else {
          // Exact border normal so adjacent chunk seams remain C1-continuous
          const hL = sampleCanopySurface(x - eps, z, steepness, includeRoad)[0];
          const hR = sampleCanopySurface(x + eps, z, steepness, includeRoad)[0];
          const hD = sampleCanopySurface(x, z - eps, steepness, includeRoad)[0];
          const hU = sampleCanopySurface(x, z + eps, steepness, includeRoad)[0];
          nx = hL - hR;
          ny = 2 * eps;
          nz = hD - hU;
        }
        const len = Math.hypot(nx, ny, nz);
        normals[i * 3] = nx / len;
        normals[i * 3 + 1] = ny / len;
        normals[i * 3 + 2] = nz / len;
      } else {
        normals[i * 3] = 0;
        normals[i * 3 + 1] = 1;
        normals[i * 3 + 2] = 0;
      }
    }
  }

  return {
    positions,
    normals,
    crownHeights: crownH,
    indices: new Uint32Array(idxList),
  };
}
