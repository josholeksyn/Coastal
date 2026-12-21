// Infinite chunk streaming (terrain + road + guardrails + instanced vegetation) + origin rebasing

import * as THREE from 'https://esm.sh/three@0.170.0';
import { buildTerrainChunkData, sampleTerrainHeight } from '../math/coastal_terrain.js';
import { buildRoadChunkData, buildGuardrailChunkData, buildBridgeChunkData } from '../math/road_spline.js';
import { buildCanopyChunkData } from './canopy_shell.js';

export class ChunkManager {
  /**
   * @param {THREE.Scene} scene
   * @param {object} materials
   * @param {object} [opts]
   */
  constructor(scene, materials, opts = {}) {
    this.scene = scene;
    this.terrainMaterial = materials.terrainMaterial;
    this.roadMaterial = materials.roadMaterial;
    this.guardrailMaterial = materials.guardrailMaterial;
    this.bridgeMaterial = materials.bridgeMaterial ?? materials.guardrailMaterial;
    this.canopyMaterial = materials.canopyMaterial;
    this.vegetationManager = opts.vegetationManager ?? null;
    this.architectureManager = opts.architectureManager ?? null;

    this.chunkLength = opts.chunkLength ?? 120;
    this.chunksAhead = opts.chunksAhead ?? 12;
    this.chunksBehind = opts.chunksBehind ?? 1;
    this.rebaseThreshold = opts.rebaseThreshold ?? 600;

    this.originZ = 0;
    this.steepness = -1; // -1 = auto-varying along coast, [0..1] = manual override
    this.includeRoad = true;
    this.includeHouses = true;
    this.activeChunks = new Map(); // chunkIndex -> { group, zStart, disposableGeoms }
  }

  _rebuildAll() {
    for (const chunk of this.activeChunks.values()) {
      this._disposeChunk(chunk);
    }
    this.activeChunks.clear();
  }

  setSteepness(value) {
    this.steepness = value;
    this._rebuildAll();
  }

  setIncludeRoad(value) {
    this.includeRoad = value;
    this._rebuildAll();
  }

  setIncludeHouses(value) {
    this.includeHouses = value;
    this._rebuildAll();
  }

  _disposeChunk(chunk) {
    this.scene.remove(chunk.group);
    for (const g of chunk.disposableGeoms) {
      g.dispose();
    }
  }

  update(cameraWorldZ) {
    if (cameraWorldZ - this.originZ > this.rebaseThreshold) {
      this.originZ += this.rebaseThreshold;
      for (const chunk of this.activeChunks.values()) {
        chunk.group.position.z = -this.originZ;
      }
    }

    const currentIdx = Math.floor(cameraWorldZ / this.chunkLength);
    const minIdx = currentIdx - this.chunksBehind;
    const maxIdx = currentIdx + this.chunksAhead;

    for (const [idx, chunk] of this.activeChunks.entries()) {
      if (idx < minIdx || idx > maxIdx) {
        this._disposeChunk(chunk);
        this.activeChunks.delete(idx);
      }
    }

    for (let idx = minIdx; idx <= maxIdx; idx++) {
      if (!this.activeChunks.has(idx)) {
        const zStart = idx * this.chunkLength;
        const group = new THREE.Group();
        group.position.z = -this.originZ;
        const disposableGeoms = [];

        // 1. Terrain mesh
        const tData = buildTerrainChunkData({
          zStart,
          chunkLength: this.chunkLength,
          steepness: this.steepness,
          includeRoad: this.includeRoad,
        });
        const tGeom = new THREE.BufferGeometry();
        tGeom.setAttribute('position', new THREE.BufferAttribute(tData.positions, 3));
        tGeom.setAttribute('normal', new THREE.BufferAttribute(tData.normals, 3));
        tGeom.setAttribute('aAO', new THREE.BufferAttribute(tData.ao, 1));
        tGeom.setIndex(new THREE.BufferAttribute(tData.indices, 1));
        const tMesh = new THREE.Mesh(tGeom, this.terrainMaterial);
        tMesh.frustumCulled = false;
        group.add(tMesh);
        disposableGeoms.push(tGeom);

        // 2 & 3. Road ribbon + guardrail (when enabled)
        if (this.includeRoad) {
          const rData = buildRoadChunkData({ zStart, chunkLength: this.chunkLength, segZ: 48 });
          const rGeom = new THREE.BufferGeometry();
          rGeom.setAttribute('position', new THREE.BufferAttribute(rData.positions, 3));
          rGeom.setAttribute('normal', new THREE.BufferAttribute(rData.normals, 3));
          rGeom.setAttribute('uv', new THREE.BufferAttribute(rData.uvs, 2));
          rGeom.setIndex(new THREE.BufferAttribute(rData.indices, 1));
          const rMesh = new THREE.Mesh(rGeom, this.roadMaterial);
          rMesh.frustumCulled = false;
          group.add(rMesh);
          disposableGeoms.push(rGeom);

          const gData = buildGuardrailChunkData({ zStart, chunkLength: this.chunkLength, segZ: 40 });
          const gGeom = new THREE.BufferGeometry();
          gGeom.setAttribute('position', new THREE.BufferAttribute(gData.positions, 3));
          gGeom.setAttribute('normal', new THREE.BufferAttribute(gData.normals, 3));
          gGeom.setIndex(new THREE.BufferAttribute(gData.indices, 1));
          const gMesh = new THREE.Mesh(gGeom, this.guardrailMaterial);
          gMesh.frustumCulled = false;
          group.add(gMesh);
          disposableGeoms.push(gGeom);

          const bData = buildBridgeChunkData({
            zStart,
            chunkLength: this.chunkLength,
            segZ: 40,
            sampleGroundY: (x, z) => sampleTerrainHeight(x, z, this.steepness, true),
          });
          if (bData) {
            const bGeom = new THREE.BufferGeometry();
            bGeom.setAttribute('position', new THREE.BufferAttribute(bData.positions, 3));
            bGeom.setAttribute('normal', new THREE.BufferAttribute(bData.normals, 3));
            bGeom.setIndex(new THREE.BufferAttribute(bData.indices, 1));
            const bMesh = new THREE.Mesh(bGeom, this.bridgeMaterial);
            bMesh.frustumCulled = false;
            group.add(bMesh);
            disposableGeoms.push(bGeom);
          }
        }

        // 3b. Forest canopy shell mesh
        if (this.canopyMaterial) {
          const cData = buildCanopyChunkData({
            zStart,
            chunkLength: this.chunkLength,
            steepness: this.steepness,
            includeRoad: this.includeRoad,
          });
          if (cData) {
            const cGeom = new THREE.BufferGeometry();
            cGeom.setAttribute('position', new THREE.BufferAttribute(cData.positions, 3));
            cGeom.setAttribute('normal', new THREE.BufferAttribute(cData.normals, 3));
            cGeom.setAttribute('aCrownHeight', new THREE.BufferAttribute(cData.crownHeights, 1));
            cGeom.setIndex(new THREE.BufferAttribute(cData.indices, 1));
            const cMesh = new THREE.Mesh(cGeom, this.canopyMaterial);
            cMesh.frustumCulled = false;
            group.add(cMesh);
            disposableGeoms.push(cGeom);
          }
        }

        // 4. Instanced coastal scrub & pines (shared geometries, not disposed per chunk)
        if (this.vegetationManager) {
          const vegMeshes = this.vegetationManager.buildChunkVegetation({
            zStart,
            chunkLength: this.chunkLength,
            steepness: this.steepness,
            includeRoad: this.includeRoad,
          });
          for (const vm of vegMeshes) {
            group.add(vm);
          }
        }

        // 5. Sparse procedural coastal homes (hillside Big Sur pavilions + Malibu beach houses)
        if (this.architectureManager && this.includeHouses) {
          const houseMeshes = this.architectureManager.buildChunkHouses({
            zStart,
            chunkLength: this.chunkLength,
            steepness: this.steepness,
            includeRoad: this.includeRoad,
          });
          for (const hm of houseMeshes) {
            group.add(hm);
          }
        }

        this.scene.add(group);
        this.activeChunks.set(idx, { group, zStart, disposableGeoms });
      }
    }

    return this.originZ;
  }

  get chunkCount() {
    return this.activeChunks.size;
  }
}
