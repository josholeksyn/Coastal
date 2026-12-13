// Deterministic per-chunk instanced coastal scrub, cypress groves, and offshore sea stacks

import * as THREE from 'https://esm.sh/three@0.170.0';
import { hash2D } from '../math/noise.js';
import { evalBeachFactor, evalCoastSpline } from '../math/road_spline.js';
import { sampleTerrainHeight } from '../math/coastal_terrain.js';
import { evalForestMask } from './canopy_shell.js';

function mergeGeometries(geoms) {
  let totalVerts = 0;
  let totalIndices = 0;
  for (const g of geoms) {
    totalVerts += g.attributes.position.count;
    totalIndices += g.index ? g.index.count : g.attributes.position.count;
  }

  const positions = new Float32Array(totalVerts * 3);
  const normals = new Float32Array(totalVerts * 3);
  const indices = new Uint16Array(totalIndices);

  let vOffset = 0;
  let iOffset = 0;
  for (const g of geoms) {
    const pos = g.attributes.position.array;
    const norm = g.attributes.normal.array;
    positions.set(pos, vOffset * 3);
    normals.set(norm, vOffset * 3);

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
  merged.setIndex(new THREE.BufferAttribute(indices, 1));
  return merged;
}

function buildIrregularConicalCrown(radius, height, tx, ty, tz, sides = 7) {
  const pos = [];
  const norm = [];
  const idx = [];

  function addRing(r, y, wobble) {
    const start = pos.length / 3;
    for (let i = 0; i < sides; i++) {
      const a = (i / sides) * Math.PI * 2;
      const rr = r * (1 + wobble * Math.sin(a * 3 + tx + tz));
      const x = Math.cos(a) * rr + tx;
      const z = Math.sin(a) * rr + tz;
      pos.push(x, y + ty, z);
      const nx = Math.cos(a);
      const nz = Math.sin(a);
      const nl = Math.hypot(nx, 0.45, nz);
      norm.push(nx / nl, 0.45 / nl, nz / nl);
    }
    return start;
  }

  const base = addRing(radius, 0, 0.18);
  const mid = addRing(radius * 0.62, height * 0.52, 0.22);
  const tipIdx = pos.length / 3;
  pos.push(tx + 0.12, height + ty, tz - 0.1);
  norm.push(0, 1, 0);

  for (let i = 0; i < sides; i++) {
    const next = (i + 1) % sides;
    idx.push(base + i, base + next, mid + i);
    idx.push(mid + i, base + next, mid + next);
    idx.push(mid + i, mid + next, tipIdx);
  }

  const geom = new THREE.BufferGeometry();
  geom.setAttribute('position', new THREE.BufferAttribute(new Float32Array(pos), 3));
  geom.setAttribute('normal', new THREE.BufferAttribute(new Float32Array(norm), 3));
  geom.setIndex(idx);
  return geom;
}

function createTreeGroveGeometry() {
  const trees = [
    { x: 0.0, z: 0.0, r: 1.9, h: 4.8 },
    { x: 2.2, z: 1.4, r: 1.6, h: 3.9 },
    { x: -2.1, z: 1.7, r: 1.7, h: 4.2 },
    { x: 1.6, z: -2.1, r: 1.5, h: 3.6 },
    { x: -1.8, z: -1.7, r: 1.8, h: 4.4 },
  ];
  return mergeGeometries(trees.map((t) => buildIrregularConicalCrown(t.r, t.h, t.x, 0.4, t.z)));
}

function createScrubClusterGeometry() {
  const puffs = [
    { x: 0.0, y: 0.35, z: 0.0, rx: 1.4, ry: 0.65, rz: 1.2 },
    { x: 1.4, y: 0.28, z: 0.8, rx: 1.1, ry: 0.55, rz: 1.0 },
    { x: -1.3, y: 0.30, z: 0.7, rx: 1.2, ry: 0.60, rz: 1.1 },
    { x: 0.6, y: 0.25, z: -1.2, rx: 1.0, ry: 0.50, rz: 1.2 },
    { x: -0.9, y: 0.22, z: -1.0, rx: 1.1, ry: 0.52, rz: 0.9 },
  ];
  const geoms = puffs.map((p) => {
    const g = new THREE.IcosahedronGeometry(1.0, 1);
    g.scale(p.rx, p.ry, p.rz);
    g.translate(p.x, p.y, p.z);
    return g;
  });
  return mergeGeometries(geoms);
}

function createSeaStackGeometry() {
  const rocks = [
    { r: 2.8, sx: 1.1, sy: 1.9, sz: 1.0, x: 0.0, y: 1.6, z: 0.0 },
    { r: 1.9, sx: 1.3, sy: 1.1, sz: 1.2, x: 2.2, y: 0.4, z: 1.1 },
    { r: 1.6, sx: 1.2, sy: 0.9, sz: 1.1, x: -2.0, y: 0.2, z: -1.3 },
  ];
  const geoms = rocks.map((rk) => {
    const g = new THREE.IcosahedronGeometry(rk.r, 1);
    const pos = g.attributes.position;
    for (let i = 0; i < pos.count; i++) {
      const vx = pos.getX(i);
      const vy = pos.getY(i);
      const vz = pos.getZ(i);
      const disp = 1.0 + 0.26 * (Math.sin(vx * 2.1 + vz * 1.7) * 0.5 + Math.cos(vy * 1.9 - vx * 1.3) * 0.5);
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

    if (hash2D(chunkIdx, 0, 9300) < 0.28) {
      const baseRz = hash2D(chunkIdx, 1, 9301);
      const baseZ = zStart + baseRz * chunkLength;
      if (evalBeachFactor(baseZ) <= 0.40) {
        const baseSpline = evalCoastSpline(baseZ);
        const baseRx = hash2D(chunkIdx, 2, 9302);
        const groupX = baseSpline.x + 48 + baseRx * 28;
        const countInGroup = 2 + Math.floor(hash2D(chunkIdx, 3, 9303) * 2);

        for (let i = 0; i < countInGroup; i++) {
          const jx = (hash2D(chunkIdx, i * 4 + 1, 9310) - 0.5) * 18;
          const jz = (hash2D(chunkIdx, i * 4 + 2, 9311) - 0.5) * 18;
          const rs = hash2D(chunkIdx, i * 4 + 3, 9312);
          const isRareLarge = i === 0 && hash2D(chunkIdx, 99, 9313) > 0.82;

          const sXZ = isRareLarge ? 0.80 + rs * 0.35 : 0.30 + rs * 0.35;
          const sY = isRareLarge ? 0.80 + rs * 0.40 : 0.25 + rs * 0.32;
          stackTransforms.push({
            x: groupX + jx,
            y: -0.55,
            z: baseZ + jz,
            sx: sXZ,
            sy: sY,
            sz: sXZ * (0.8 + rs * 0.35),
            rotX: 0,
            rotY: rs * Math.PI * 2,
            rotZ: 0,
          });
          stackColors.push([0.24 + rs * 0.08, 0.22 + rs * 0.07, 0.20 + rs * 0.06]);
        }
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
