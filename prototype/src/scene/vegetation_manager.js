// Deterministic per-chunk instanced coastal scrub, cypress groves, and offshore sea stacks

import * as THREE from 'https://esm.sh/three@0.170.0';
import { hash2D } from '../math/noise.js';
import { evalBeachFactor, evalCoastSpline } from '../math/road_spline.js';
import { sampleTerrainHeight } from '../math/coastal_terrain.js';
import { evalForestMask } from './canopy_shell.js';
import { computeBeachPlacements, computeHillsidePlacements } from './architecture_manager.js';

function mergeGeometries(geoms) {
  let totalVerts = 0;
  let totalIndices = 0;
  for (const g of geoms) {
    totalVerts += g.attributes.position.count;
    totalIndices += g.index ? g.index.count : g.attributes.position.count;
  }

  const positions = new Float32Array(totalVerts * 3);
  const normals = new Float32Array(totalVerts * 3);
  const uvs = new Float32Array(totalVerts * 2);
  const indices = new Uint16Array(totalIndices);

  let vOffset = 0;
  let iOffset = 0;
  for (const g of geoms) {
    const pos = g.attributes.position.array;
    const norm = g.attributes.normal.array;
    positions.set(pos, vOffset * 3);
    normals.set(norm, vOffset * 3);
    if (g.attributes.uv) {
      uvs.set(g.attributes.uv.array, vOffset * 2);
    }

    if (g.index) {
      const idx = g.index.array;
      for (let i = 0; i < idx.length; i++) {
        indices[iOffset + i] = idx[i] + vOffset;
      }
      iOffset += idx.length;
    } else {
      for (let i = 0; i < g.attributes.position.count; i++) {
        indices[iOffset + i] = vOffset + i;
      }
      iOffset += g.attributes.position.count;
    }
    vOffset += g.attributes.position.count;
    g.dispose();
  }

  const merged = new THREE.BufferGeometry();
  merged.setAttribute('position', new THREE.BufferAttribute(positions, 3));
  merged.setAttribute('normal', new THREE.BufferAttribute(normals, 3));
  merged.setAttribute('uv', new THREE.BufferAttribute(uvs, 2));
  merged.setIndex(new THREE.BufferAttribute(indices, 1));
  return merged;
}

// Build a single alpha-cutout foliage card oriented by yaw/pitch, with radial crown normals (zero X-plane seam)
function buildFoliageCard(cx, cy, cz, width, height, yaw, pitch, crownCenterY) {
  const hw = width * 0.5;
  const hh = height * 0.5;
  const localCorners = [
    [-hw, -hh, 0],
    [hw, -hh, 0],
    [hw, hh, 0],
    [-hw, hh, 0],
  ];
  const cardUvs = [0, 0, 1, 0, 1, 1, 0, 1];
  const cyaw = Math.cos(yaw), syaw = Math.sin(yaw);
  const cp = Math.cos(pitch), sp = Math.sin(pitch);

  const pos = new Float32Array(12);
  const norm = new Float32Array(12);
  for (let i = 0; i < 4; i++) {
    const lx = localCorners[i][0];
    const ly = localCorners[i][1];
    const lz = localCorners[i][2];
    // Pitch around X, then yaw around Y
    const py = ly * cp - lz * sp;
    const pz = ly * sp + lz * cp;
    const rx = lx * cyaw + pz * syaw;
    const rz = -lx * syaw + pz * cyaw;
    const wx = cx + rx;
    const wy = cy + py;
    const wz = cz + rz;
    pos[i * 3] = wx;
    pos[i * 3 + 1] = wy;
    pos[i * 3 + 2] = wz;

    // Soft spherical crown normal pointing outward & upward so intersecting cards blend seamlessly
    const nx = rx * 0.65;
    const ny = Math.max(0.35, (wy - crownCenterY) * 0.65 + 0.65);
    const nz = rz * 0.65;
    const nl = Math.hypot(nx, ny, nz) || 1.0;
    norm[i * 3] = nx / nl;
    norm[i * 3 + 1] = ny / nl;
    norm[i * 3 + 2] = nz / nl;
  }

  const geom = new THREE.BufferGeometry();
  geom.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  geom.setAttribute('normal', new THREE.BufferAttribute(norm, 3));
  geom.setAttribute('uv', new THREE.BufferAttribute(new Float32Array(cardUvs), 2));
  geom.setIndex([0, 1, 2, 0, 2, 3]);
  return geom;
}

// Build a tapered, gently wind-bent cypress bark trunk (uv.x = -1 signals bark in fragment shader)
function buildBarkTrunk(tx, tz, baseR, topR, height, leanX, leanZ, sides = 5) {
  const pos = [];
  const norm = [];
  const uvs = [];
  const idx = [];
  const y0 = -0.65; // rooted deep into slope so trunks never float
  const y1 = height;
  for (let ring = 0; ring < 2; ring++) {
    const r = ring === 0 ? baseR : topR;
    const y = ring === 0 ? y0 : y1;
    const ox = ring === 0 ? tx : tx + leanX;
    const oz = ring === 0 ? tz : tz + leanZ;
    for (let i = 0; i < sides; i++) {
      const a = (i / sides) * Math.PI * 2;
      const ca = Math.cos(a), sa = Math.sin(a);
      pos.push(ox + ca * r, y, oz + sa * r);
      norm.push(ca, 0.12, sa);
      uvs.push(-1.0, ring);
    }
  }
  for (let i = 0; i < sides; i++) {
    const n = (i + 1) % sides;
    idx.push(i, n, sides + i);
    idx.push(sides + i, n, sides + n);
  }
  const geom = new THREE.BufferGeometry();
  geom.setAttribute('position', new THREE.BufferAttribute(new Float32Array(pos), 3));
  geom.setAttribute('normal', new THREE.BufferAttribute(new Float32Array(norm), 3));
  geom.setAttribute('uv', new THREE.BufferAttribute(new Float32Array(uvs), 2));
  geom.setIndex(idx);
  return geom;
}

function buildMontereyCypressTree(tx, tz, radius, height, seedAngle) {
  const leanX = Math.cos(seedAngle) * height * 0.08;
  const leanZ = Math.sin(seedAngle) * height * 0.08;
  const crownX = tx + leanX;
  const crownZ = tz + leanZ;
  const crownY = height * 0.64;
  const parts = [];

  // Grounded tapered dark-bark trunk
  parts.push(buildBarkTrunk(tx, tz, radius * 0.15, radius * 0.05, height * 0.80, leanX, leanZ, 5));

  // Crossed vertical/angled feathery branch cards for lush, full tree volume from side & diagonal angles
  parts.push(buildFoliageCard(crownX, crownY, crownZ, radius * 2.65, height * 0.90, seedAngle, 0.10, crownY));
  parts.push(buildFoliageCard(crownX, crownY + 0.18, crownZ, radius * 2.55, height * 0.86, seedAngle + Math.PI * 0.35, -0.09, crownY));
  parts.push(buildFoliageCard(crownX, crownY - 0.12, crownZ, radius * 2.45, height * 0.82, seedAngle + Math.PI * 0.69, 0.08, crownY));

  // Broad, slightly tilted windswept top & mid canopy tiers (looks full from both aerial drone & road-level views)
  parts.push(buildFoliageCard(crownX, height * 0.86, crownZ, radius * 2.40, radius * 2.25, seedAngle + 0.4, Math.PI * 0.40, crownY));
  parts.push(buildFoliageCard(crownX - leanX * 0.25, height * 0.54, crownZ - leanZ * 0.25, radius * 2.35, radius * 2.15, seedAngle + 1.9, Math.PI * 0.44, crownY));

  return parts;
}

function createTreeGroveGeometry() {
  const trees = [
    { x: 0.0, z: 0.0, r: 2.1, h: 5.4, a: 0.3 },
    { x: 2.3, z: 1.5, r: 1.75, h: 4.3, a: 1.4 },
    { x: -2.2, z: 1.8, r: 1.85, h: 4.7, a: 2.6 },
    { x: 1.7, z: -2.2, r: 1.65, h: 4.0, a: 4.1 },
    { x: -1.9, z: -1.8, r: 1.95, h: 4.9, a: 5.2 },
  ];
  const allParts = [];
  for (const t of trees) {
    allParts.push(...buildMontereyCypressTree(t.x, t.z, t.r, t.h, t.a));
  }
  return mergeGeometries(allParts);
}

function createScrubClusterGeometry() {
  // Low, broad, windswept coastal chaparral/cypress scrub cards (zero pointy cones)
  const parts = [
    buildFoliageCard(0.0, 0.72, 0.0, 3.1, 1.8, 0.2, 0.25, 0.6),
    buildFoliageCard(0.0, 0.68, 0.0, 2.9, 1.7, 1.75, -0.22, 0.6),
    buildFoliageCard(0.0, 0.95, 0.0, 3.2, 2.9, 0.9, Math.PI * 0.44, 0.6),
    buildFoliageCard(1.3, 0.55, 0.7, 2.4, 1.5, 2.4, 0.20, 0.5),
    buildFoliageCard(-1.2, 0.58, 0.6, 2.5, 1.5, 0.8, -0.18, 0.5),
  ];
  return mergeGeometries(parts);
}

function createSeaStackGeometry() {
  const rocks = [
    { r: 2.7, sx: 0.95, sy: 2.05, sz: 0.85, x: 0.0, y: 1.5, z: 0.0, crag: 0.44 },
    { r: 1.85, sx: 1.35, sy: 0.95, sz: 1.05, x: 2.1, y: 0.35, z: 1.0, crag: 0.42 },
    { r: 1.55, sx: 1.10, sy: 0.80, sz: 1.25, x: -1.9, y: 0.20, z: -1.2, crag: 0.40 },
  ];
  const geoms = rocks.map((rk) => {
    const g = new THREE.IcosahedronGeometry(rk.r, 1).toNonIndexed();
    const pos = g.attributes.position;
    for (let i = 0; i < pos.count; i++) {
      const vx = pos.getX(i);
      const vy = pos.getY(i);
      const vz = pos.getZ(i);
      const ridge = Math.sin(vx * 2.1 + vz * 1.7) * 0.5 + Math.cos(vy * 1.9 - vx * 1.3) * 0.5;
      const fracture = (1.0 - Math.abs(Math.sin(vz * 2.6 - vy * 2.1))) * 0.45 - 0.15;
      const disp = 1.0 + rk.crag * (ridge + fracture);
      pos.setXYZ(i, vx * rk.sx * disp + rk.x, vy * rk.sy * disp + rk.y, vz * rk.sz * disp + rk.z);
    }
    g.computeVertexNormals();
    return g;
  });
  return mergeGeometries(geoms);
}

export class VegetationManager {
  constructor(foliageMaterial, seaStackMaterial) {
    this.foliageMaterial = foliageMaterial;
    this.seaStackMaterial = seaStackMaterial;
    this.scrubGeom = createScrubClusterGeometry();
    this.groveGeom = createTreeGroveGeometry();
    this.seaStackGeom = createSeaStackGeometry();
    this._dummy = new THREE.Object3D();
    this._color = new THREE.Color();
  }

  buildChunkVegetation({ zStart, chunkLength = 120, steepness = -1, includeRoad = true }) {
    const scrubTransforms = [];
    const scrubColors = [];
    const groveTransforms = [];
    const groveColors = [];
    const stackTransforms = [];
    const stackColors = [];

    const chunkIdx = Math.round(zStart / chunkLength);

    for (let i = 0; i < 165; i++) {
      const rz = hash2D(chunkIdx, i * 3 + 1, 5101);
      const rx = hash2D(chunkIdx, i * 3 + 2, 5102);
      const rs = hash2D(chunkIdx, i * 3 + 3, 5103);
      const rt = hash2D(chunkIdx, i * 3 + 4, 5104);

      const z = zStart + rz * chunkLength;
      const spline = evalCoastSpline(z);
      const dx = -190 + rx * 235;
      if (includeRoad && Math.abs(dx) < 9.5) continue;

      const x = spline.x + dx;
      const y = sampleTerrainHeight(x, z, steepness, includeRoad);
      if (y < 3.5) continue;

      const hR = sampleTerrainHeight(x + 2.5, z, steepness, includeRoad);
      const hU = sampleTerrainHeight(x, z + 2.5, steepness, includeRoad);
      const gx = (hR - y) / 2.5;
      const gz = (hU - y) / 2.5;
      const slope = Math.hypot(gx, gz);
      if (slope > 0.78) continue;

      const fMask = evalForestMask(x, z, steepness, includeRoad, y, slope);
      if (fMask > 0.48) continue;

      const dryBlend = Math.max(0, Math.min(1, slope * 0.7 + rt * 0.5));
      const sXZ = 0.95 + rs * 1.45;
      scrubTransforms.push({
        x,
        y: y - 0.55,
        z,
        sx: sXZ,
        sy: sXZ * (0.35 + rt * 0.20),
        sz: sXZ * (0.85 + rz * 0.30),
        rotX: Math.max(-0.28, Math.min(0.28, gz * 0.31)),
        rotY: rs * Math.PI * 2,
        rotZ: Math.max(-0.28, Math.min(0.28, -gx * 0.31)),
      });
      scrubColors.push([
        0.16 + dryBlend * 0.16 + rs * 0.05,
        0.18 + dryBlend * 0.10 + rz * 0.04,
        0.10 + (1 - dryBlend) * 0.04 + rx * 0.03,
      ]);
    }

    // Dune scrub / iceplant clusters around beach house pilings, stairs & between-lot hedges
    const beachHomes = computeBeachPlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad);
    if (beachHomes.length > 0) {
      for (const b of beachHomes) {
        const c = Math.cos(b.yawRad);
        const s = Math.sin(b.yawRad);
        const localSpots = [
          [4.8, -5.8], [5.4, 5.2], [7.2, 2.2], [-3.8, -6.2],
        ];
        for (let si = 0; si < localSpots.length; si++) {
          const r1 = hash2D(chunkIdx, b.houseIdx * 13 + si * 3 + 1, 8701);
          const r2 = hash2D(chunkIdx, b.houseIdx * 13 + si * 3 + 2, 8702);
          if (r1 < 0.22) continue;
          const lx = localSpots[si][0] * b.scale;
          const lz = localSpots[si][1] * b.scale;
          const wx = b.x + lx * c + lz * s;
          const wz = b.z - lx * s + lz * c;
          const wy = sampleTerrainHeight(wx, wz, steepness, includeRoad);
          if (wy < 1.0) continue;
          const sXZ = 0.85 + r1 * 0.75;
          scrubTransforms.push({
            x: wx, y: wy - 0.35, z: wz,
            sx: sXZ, sy: sXZ * (0.38 + r2 * 0.18), sz: sXZ * 1.15,
            rotX: 0, rotY: r2 * Math.PI * 2, rotZ: 0,
          });
          scrubColors.push([0.16 + r1 * 0.06, 0.21 + r2 * 0.05, 0.11 + r1 * 0.03]);
        }
      }
      // Between-lot coastal hedges + outer end framing pines
      const gapPts = [
        [beachHomes[0].x - 1.2, beachHomes[0].z - beachHomes[0].halfW - 2.6, true],
      ];
      for (let bi = 0; bi < beachHomes.length - 1; bi++) {
        gapPts.push([
          0.5 * (beachHomes[bi].x + beachHomes[bi + 1].x),
          0.5 * (beachHomes[bi].z + beachHomes[bi + 1].z),
          false,
        ]);
      }
      const lastB = beachHomes[beachHomes.length - 1];
      gapPts.push([lastB.x - 1.2, lastB.z + lastB.halfW + 2.6, true]);

      for (let gi = 0; gi < gapPts.length; gi++) {
        const r1 = hash2D(chunkIdx, gi * 7 + 1, 8751);
        const r2 = hash2D(chunkIdx, gi * 7 + 2, 8752);
        const gx = gapPts[gi][0] + (r1 - 0.5) * 1.6;
        const gz = gapPts[gi][1] + (r2 - 0.5) * 1.0;
        const gy = sampleTerrainHeight(gx, gz, steepness, includeRoad);
        if (gy < 1.1) continue;
        const hXZ = 1.05 + r1 * 0.55;
        scrubTransforms.push({
          x: gx, y: gy - 0.30, z: gz,
          sx: hXZ, sy: hXZ * (0.42 + r2 * 0.18), sz: hXZ * 1.25,
          rotX: 0, rotY: r1 * Math.PI * 2, rotZ: 0,
        });
        scrubColors.push([0.14 + r1 * 0.05, 0.20 + r2 * 0.05, 0.10 + r1 * 0.03]);
      }
    }

    // Hillside house downhill corner landscaping
    const hillHomes = computeHillsidePlacements(chunkIdx, zStart, chunkLength, steepness, includeRoad);
    for (const h of hillHomes) {
      const c = Math.cos(h.yawRad);
      const s = Math.sin(h.yawRad);
      const slots = [[4.2, -6.6], [4.2, 6.6], [1.2, -7.2]];
      for (let li = 0; li < slots.length; li++) {
        const r1 = hash2D(chunkIdx, h.houseIdx * 11 + li * 3 + 2, 8402);
        const r2 = hash2D(chunkIdx, h.houseIdx * 11 + li * 3 + 3, 8403);
        const lx = slots[li][0] * h.scale;
        const lz = slots[li][1] * h.scale;
        const wx = h.x + lx * c + lz * s;
        const wz = h.z - lx * s + lz * c;
        const wy = sampleTerrainHeight(wx, wz, steepness, includeRoad);
        const scXZ = 1.15 + r1 * 0.85;
        scrubTransforms.push({
          x: wx, y: wy - 0.35, z: wz,
          sx: scXZ, sy: scXZ * (0.45 + r2 * 0.22), sz: scXZ * 0.92,
          rotX: 0, rotY: r1 * Math.PI * 2, rotZ: 0,
        });
        scrubColors.push([0.14 + r1 * 0.06, 0.18 + r2 * 0.05, 0.10 + r1 * 0.03]);
      }
    }

    for (let i = 0; i < 85; i++) {
      const rz = hash2D(chunkIdx, i * 3 + 1, 8201);
      const rx = hash2D(chunkIdx, i * 3 + 2, 8202);
      const rs = hash2D(chunkIdx, i * 3 + 3, 8203);
      const rt = hash2D(chunkIdx, i * 3 + 4, 8204);

      const z = zStart + rz * chunkLength;
      const spline = evalCoastSpline(z);
      const dx = -230 + rx * 220;
      if (includeRoad && Math.abs(dx) < 15.0) continue;
      if (!includeRoad && dx > 5.0) continue;

      const x = spline.x + dx;
      const y = sampleTerrainHeight(x, z, steepness, includeRoad);
      if (y < 7.5) continue;

      const hR = sampleTerrainHeight(x + 3.0, z, steepness, includeRoad);
      const hU = sampleTerrainHeight(x, z + 3.0, steepness, includeRoad);
      const gx = (hR - y) / 3.0;
      const gz = (hU - y) / 3.0;
      const slope = Math.hypot(gx, gz);
      if (slope > 0.85) continue;

      const fMask = evalForestMask(x, z, steepness, includeRoad, y, slope);
      if (fMask > 0.52) continue;
      if (fMask < 0.24 && rs > 0.35) continue;

      const elevT = Math.max(0, Math.min(1, (y - 10) / 60));
      const sW = 0.85 + rs * 1.15;
      groveTransforms.push({
        x,
        y: y - 1.1,
        z,
        sx: sW,
        sy: sW * (0.45 + rt * 0.35),
        sz: sW * (0.85 + rz * 0.30),
        rotX: Math.max(-0.15, Math.min(0.15, gz * 0.17)),
        rotY: rs * Math.PI * 2,
        rotZ: Math.max(-0.15, Math.min(0.15, -gx * 0.17)),
      });
      groveColors.push([
        0.10 + (1 - elevT) * 0.08 + rs * 0.04,
        0.14 + rt * 0.05 + (1 - elevT) * 0.04,
        0.08 + elevT * 0.03 + rx * 0.03,
      ]);
    }

    // Organic headland boulder piles & jagged sea stacks (dense at rocky headlands, open sandy coves in between)
    const headlandRoll = hash2D(chunkIdx, 77, 9450);
    const clusterCount = headlandRoll < 0.38 ? 0 : (headlandRoll < 0.75 ? 4 : 7);
    for (let pIdx = 0; pIdx < clusterCount; pIdx++) {
      const rz = hash2D(chunkIdx, pIdx * 9 + 1, 9401);
      const zCenter = zStart + 10 + rz * (chunkLength - 20);
      if (evalBeachFactor(zCenter) > 0.48) continue;

      const spline = evalCoastSpline(zCenter);
      let lo = 16, hi = 84;
      for (let step = 0; step < 6; step++) {
        const mid = 0.5 * (lo + hi);
        const ym = sampleTerrainHeight(spline.x + mid, zCenter, steepness, includeRoad);
        if (ym > 0.6) lo = mid; else hi = mid;
      }
      const shoreX = spline.x + 0.5 * (lo + hi);
      const subCount = 2 + Math.floor(hash2D(chunkIdx, pIdx * 9 + 2, 9402) * 3);

      for (let j = 0; j < subCount; j++) {
        const r1 = hash2D(chunkIdx, pIdx * 13 + j * 4 + 1, 9411);
        const r2 = hash2D(chunkIdx, pIdx * 13 + j * 4 + 2, 9412);
        const r3 = hash2D(chunkIdx, pIdx * 13 + j * 4 + 3, 9413);
        const r4 = hash2D(chunkIdx, pIdx * 13 + j * 4 + 4, 9414);

        const x = shoreX + (r1 - 0.25) * 18;
        const z = zCenter + (r2 - 0.5) * 14;
        const y = sampleTerrainHeight(x, z, steepness, includeRoad);
        if (y < -2.6 || y > 6.2) continue;

        const sizeTier = (j === 0 && r3 > 0.72) ? (1.55 + r4 * 0.85)
          : ((j === 0 || r3 > 0.45) ? (0.50 + r4 * 0.65) : (0.16 + r4 * 0.22));
        const sXZ = sizeTier * (0.78 + r1 * 0.44);
        const sY = sizeTier * (0.68 + r2 * 0.62);
        stackTransforms.push({
          x,
          y: y - 0.55,
          z,
          sx: sXZ,
          sy: sY,
          sz: sXZ * (0.72 + r4 * 0.52),
          rotX: (r1 - 0.5) * 0.45,
          rotY: r3 * Math.PI * 2,
          rotZ: 0,
        });
        stackColors.push([0.18 + r3 * 0.12, 0.16 + r3 * 0.10, 0.15 + r3 * 0.08]);
      }
    }

    const meshes = [];
    if (scrubTransforms.length > 0) {
      meshes.push(this._createInstancedMesh(this.scrubGeom, this.foliageMaterial, scrubTransforms, scrubColors));
    }
    if (groveTransforms.length > 0) {
      meshes.push(this._createInstancedMesh(this.groveGeom, this.foliageMaterial, groveTransforms, groveColors));
    }
    if (stackTransforms.length > 0 && this.seaStackMaterial) {
      meshes.push(this._createInstancedMesh(this.seaStackGeom, this.seaStackMaterial, stackTransforms, stackColors));
    }
    return meshes;
  }

  _createInstancedMesh(geom, mat, transforms, colors) {
    const mesh = new THREE.InstancedMesh(geom, mat, transforms.length);
    mesh.frustumCulled = false;
    for (let i = 0; i < transforms.length; i++) {
      const t = transforms[i];
      this._dummy.position.set(t.x, t.y, t.z);
      this._dummy.rotation.set(t.rotX, t.rotY, t.rotZ);
      this._dummy.scale.set(t.sx, t.sy, t.sz);
      this._dummy.updateMatrix();
      mesh.setMatrixAt(i, this._dummy.matrix);

      const c = colors[i];
      this._color.setRGB(c[0], c[1], c[2]);
      mesh.setColorAt(i, this._color);
    }
    mesh.instanceMatrix.needsUpdate = true;
    if (mesh.instanceColor) mesh.instanceColor.needsUpdate = true;
    return mesh;
  }
}
