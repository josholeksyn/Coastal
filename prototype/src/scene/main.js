// Phase 1 WebGL2 prototype entry point (synced with Android features)

import * as THREE from 'https://esm.sh/three@0.170.0';
import { evaluateAtmosphere } from '../math/atmosphere_model.js';
import { terrainVertexShader, terrainFragmentShader } from '../shaders/terrain.glsl.js';
import { oceanVertexShader, oceanFragmentShader } from '../shaders/ocean.glsl.js';
import { skyVertexShader, skyFragmentShader } from '../shaders/sky.glsl.js';
import {
  roadVertexShader,
  roadFragmentShader,
  guardrailVertexShader,
  guardrailFragmentShader,
  bridgeFragmentShader,
} from '../shaders/road.glsl.js';
import {
  canopyVertexShader,
  foliageVertexShader,
  foliageFragmentShader,
  treeCardFragmentShader,
  seaStackFragmentShader,
} from '../shaders/foliage.glsl.js';
import { architectureVertexShader, architectureFragmentShader } from '../shaders/architecture.glsl.js';
import { VegetationManager } from './vegetation_manager.js';
import { ArchitectureManager, computeBeachPlacements, computeBeachStripBounds, computeHillsidePlacements } from './architecture_manager.js';
import { createArchAtlasTextures } from './arch_atlas.js';
import { ChunkManager } from './chunk_manager.js';
import { DroneCamera } from './drone_camera.js';

const canvas = document.getElementById('gl-canvas');
const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'high-performance' });
renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
renderer.setSize(window.innerWidth, window.innerHeight);

const scene = new THREE.Scene();
const camera = new THREE.PerspectiveCamera(58, window.innerWidth / window.innerHeight, 2.0, 2600);

const initAtm = evaluateAtmosphere(12.0, false);

const texLoader = new THREE.TextureLoader();
const maxAniso = Math.min(8, renderer.capabilities.getMaxAnisotropy());
function loadTileTex(url) {
  const t = texLoader.load(url);
  t.wrapS = THREE.RepeatWrapping;
  t.wrapT = THREE.RepeatWrapping;
  t.minFilter = THREE.LinearMipmapLinearFilter;
  t.magFilter = THREE.LinearFilter;
  t.anisotropy = maxAniso;
  t.generateMipmaps = true;
  return t;
}

const rockTex = loadTileTex('./assets/textures/cliff_rock.jpg');
const rockNormalTex = loadTileTex('./assets/textures/cliff_rock_n.jpg');
const grassTex = loadTileTex('./assets/textures/coastal_grass.jpg');
const grassNormalTex = loadTileTex('./assets/textures/coastal_grass_n.jpg');
const asphaltTex = loadTileTex('./assets/textures/asphalt.jpg');
const asphaltNormalTex = loadTileTex('./assets/textures/asphalt_n.jpg');
const foamTex = loadTileTex('./assets/textures/ocean_foam.jpg');
const waterNormalTex = loadTileTex('./assets/textures/water_normal.jpg');
const foliageTex = loadTileTex('./assets/textures/cypress_foliage.jpg');
const foliageNormalTex = loadTileTex('./assets/textures/cypress_foliage_n.jpg');
const branchCardTex = texLoader.load('./assets/textures/cypress_branch_card.png');
branchCardTex.wrapS = THREE.ClampToEdgeWrapping;
branchCardTex.wrapT = THREE.ClampToEdgeWrapping;
branchCardTex.minFilter = THREE.LinearMipmapLinearFilter;
branchCardTex.magFilter = THREE.LinearFilter;
branchCardTex.anisotropy = maxAniso;
branchCardTex.generateMipmaps = true;
const archAtlas = createArchAtlasTextures();

// Lightweight 1024x1024 directional shadow map (terrain ridges, viaduct bridges & cypress trees)
const SHADOW_SIZE = 1024;
const shadowTarget = new THREE.WebGLRenderTarget(SHADOW_SIZE, SHADOW_SIZE, {
  minFilter: THREE.NearestFilter,
  magFilter: THREE.NearestFilter,
  format: THREE.RGBAFormat,
});
shadowTarget.depthTexture = new THREE.DepthTexture(SHADOW_SIZE, SHADOW_SIZE, THREE.UnsignedIntType);
shadowTarget.depthTexture.minFilter = THREE.NearestFilter;
shadowTarget.depthTexture.magFilter = THREE.NearestFilter;
const shadowCamera = new THREE.OrthographicCamera(-260, 260, 280, -280, 10, 1100);
const shadowDepthMaterial = new THREE.MeshDepthMaterial({ side: THREE.FrontSide });
const shadowMatrix = new THREE.Matrix4();
const shadowTargetPos = new THREE.Vector3();
const shadowLightVec = new THREE.Vector3();

const sharedUniforms = {
  uTime: { value: 0 },
  uTimeOfDay: { value: 12.0 },
  uWorldOffset: { value: new THREE.Vector3(0, 0, 0) },
  uCameraWorldPos: { value: new THREE.Vector3(0, 90, 0) },
  uSunDir: { value: new THREE.Vector3(...initAtm.lightDir) },
  uSkySunDir: { value: new THREE.Vector3(...initAtm.sunDir) },
  uMoonDir: { value: new THREE.Vector3(...initAtm.moonDir) },
  uNightAmount: { value: initAtm.nightAmount },
  uCloudCover: { value: initAtm.cloudCover },
  uStormAmount: { value: initAtm.stormAmount },
  uIncludeRoad: { value: 1.0 },
  uSunColor: { value: new THREE.Vector3(...initAtm.sunColor) },
  uAmbientColor: { value: new THREE.Vector3(...initAtm.ambientColor) },
  uSkyTop: { value: new THREE.Vector3(...initAtm.skyTop) },
  uSkyHorizon: { value: new THREE.Vector3(...initAtm.skyHorizon) },
  uFogColor: { value: new THREE.Vector3(...initAtm.fogColor) },
  uFogDensity: { value: initAtm.fogDensity },
  uWaterShallow: { value: new THREE.Vector3(...initAtm.waterShallow) },
  uWaterDeep: { value: new THREE.Vector3(...initAtm.waterDeep) },
  uRockTex: { value: rockTex },
  uRockNormal: { value: rockNormalTex },
  uGrassTex: { value: grassTex },
  uGrassNormal: { value: grassNormalTex },
  uAsphaltTex: { value: asphaltTex },
  uAsphaltNormal: { value: asphaltNormalTex },
  uFoamTex: { value: foamTex },
  uWaterNormal: { value: waterNormalTex },
  uFoliageTex: { value: foliageTex },
  uFoliageNormal: { value: foliageNormalTex },
  uBranchCardTex: { value: branchCardTex },
  uArchAtlas: { value: archAtlas.albedo },
  uArchNormal: { value: archAtlas.normal },
  uArchRoughness: { value: archAtlas.roughness },
  uBeachStrips: { value: [new THREE.Vector4(), new THREE.Vector4(), new THREE.Vector4(), new THREE.Vector4()] },
  uHouseFootprints: { value: Array.from({ length: 16 }, () => new THREE.Vector4()) },
  uShadowMap: { value: shadowTarget.depthTexture },
  uShadowMatrix: { value: shadowMatrix },
  uShadowStrength: { value: 1.0 },
};

const skyUniforms = {
  ...sharedUniforms,
  uSunDir: sharedUniforms.uSkySunDir,
};

const terrainMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: terrainVertexShader,
  fragmentShader: terrainFragmentShader,
  uniforms: sharedUniforms,
});

const oceanMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: oceanVertexShader,
  fragmentShader: oceanFragmentShader,
  uniforms: sharedUniforms,
});

const skyMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: skyVertexShader,
  fragmentShader: skyFragmentShader,
  uniforms: skyUniforms,
  side: THREE.BackSide,
  depthWrite: false,
});

const roadMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: roadVertexShader,
  fragmentShader: roadFragmentShader,
  uniforms: sharedUniforms,
  polygonOffset: true,
  polygonOffsetFactor: -2,
  polygonOffsetUnits: -2,
});

const guardrailMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: guardrailVertexShader,
  fragmentShader: guardrailFragmentShader,
  uniforms: sharedUniforms,
});

const bridgeMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: guardrailVertexShader,
  fragmentShader: bridgeFragmentShader,
  uniforms: sharedUniforms,
});

const foliageMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: foliageVertexShader,
  fragmentShader: treeCardFragmentShader,
  uniforms: sharedUniforms,
  side: THREE.DoubleSide,
});

const canopyMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: canopyVertexShader,
  fragmentShader: foliageFragmentShader,
  uniforms: sharedUniforms,
});

const seaStackMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: foliageVertexShader,
  fragmentShader: seaStackFragmentShader,
  uniforms: sharedUniforms,
});

const architectureMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: architectureVertexShader,
  fragmentShader: architectureFragmentShader,
  uniforms: sharedUniforms,
});

const skyDome = new THREE.Mesh(new THREE.SphereGeometry(2000, 32, 20), skyMaterial);
scene.add(skyDome);

const oceanPlane = new THREE.Mesh(new THREE.PlaneGeometry(4400, 4200, 1, 1), oceanMaterial);
oceanPlane.rotation.x = -Math.PI / 2;
oceanPlane.position.y = 0;
scene.add(oceanPlane);

const vegetationManager = new VegetationManager(foliageMaterial, seaStackMaterial);
const architectureManager = new ArchitectureManager(architectureMaterial);
const chunkManager = new ChunkManager(
  scene,
  { terrainMaterial, roadMaterial, guardrailMaterial, bridgeMaterial, canopyMaterial },
  { vegetationManager, architectureManager }
);
const droneCamera = new DroneCamera(camera);
droneCamera.worldZ = Math.floor(Math.random() * 200) * 120;
chunkManager.originZ = Math.floor(droneCamera.worldZ / 600) * 600;
sharedUniforms.uTime.value = Math.random() * 180;

let isPaused = false;
let clockMode = 'device'; // 'device' | 'cycle' | 'manual'
let weatherMode = 'auto'; // 'auto' | 'clear' | 'partlyCloudy' | 'overcast' | 'foggy' | 'stormy'
let sunOverWater = 'both'; // 'sunrise' | 'sunset' | 'both'
let timeOfDayHours = 12.0;

const clockSelect = document.getElementById('clock-select');
const timeLabel = document.getElementById('time-label');
const timeSlider = document.getElementById('time-slider');
const skySelect = document.getElementById('sky-select');
const steepnessSelect = document.getElementById('steepness-select');
const speedSlider = document.getElementById('speed-slider');
const heightLabel = document.getElementById('height-label');
const heightSlider = document.getElementById('height-slider');
const varyHeight = document.getElementById('vary-height');
const roadToggle = document.getElementById('road-toggle');
const homesToggle = document.getElementById('homes-toggle');
const sunWaterSelect = document.getElementById('sun-water-select');
const pauseBtn = document.getElementById('pause-btn');
const hudStats = document.getElementById('hud-stats');

function formatHour(h) {
  const norm = ((h % 24) + 24) % 24;
  const hh = Math.floor(norm);
  const mm = Math.floor((norm - hh) * 60);
  return `${String(hh).padStart(2, '0')}:${String(mm).padStart(2, '0')}`;
}

clockSelect.addEventListener('change', (e) => {
  clockMode = e.target.value;
});

skySelect.addEventListener('change', (e) => {
  weatherMode = e.target.value;
});

timeSlider.addEventListener('input', (e) => {
  timeOfDayHours = parseInt(e.target.value, 10) / 4;
  timeLabel.textContent = formatHour(timeOfDayHours);
  if (clockMode !== 'manual') {
    clockMode = 'manual';
    clockSelect.value = 'manual';
  }
});

steepnessSelect.addEventListener('change', (e) => {
  chunkManager.setSteepness(parseFloat(e.target.value));
});
speedSlider.addEventListener('input', (e) => {
  droneCamera.speed = parseFloat(e.target.value);
});
heightSlider.addEventListener('input', (e) => {
  const h = parseFloat(e.target.value);
  droneCamera.heightOffset = h;
  heightLabel.textContent = `Height: ${Math.round(h)}`;
  if (varyHeight.checked) {
    varyHeight.checked = false;
    droneCamera.autoHeight = false;
  }
});
varyHeight.addEventListener('change', (e) => {
  droneCamera.autoHeight = e.target.checked;
});
roadToggle.addEventListener('change', (e) => {
  chunkManager.setIncludeRoad(e.target.checked);
  sharedUniforms.uIncludeRoad.value = e.target.checked ? 1.0 : 0.0;
});
homesToggle.addEventListener('change', (e) => {
  chunkManager.setIncludeHouses(e.target.checked);
});
sunWaterSelect.addEventListener('change', (e) => {
  sunOverWater = e.target.value;
});
pauseBtn.addEventListener('click', () => {
  isPaused = !isPaused;
  pauseBtn.textContent = isPaused ? 'Play' : 'Pause';
});

window.addEventListener('pointermove', (e) => {
  const nx = (e.clientX / window.innerWidth) * 2 - 1;
  droneCamera.parallaxInput = nx;
});

window.addEventListener('resize', () => {
  camera.aspect = window.innerWidth / window.innerHeight;
  camera.updateProjectionMatrix();
  renderer.setSize(window.innerWidth, window.innerHeight);
});

let lastTime = performance.now();
let fpsAcc = 0;
let fpsFrames = 0;

function animate(now) {
  requestAnimationFrame(animate);
  const dt = Math.min((now - lastTime) / 1000, 0.1);
  lastTime = now;

  if (!isPaused) {
    sharedUniforms.uTime.value += dt;
    if (clockMode === 'cycle') {
      timeOfDayHours = (timeOfDayHours + dt * 0.20) % 24;
    }
  }
  if (clockMode === 'device') {
    const d = new Date();
    timeOfDayHours = d.getHours() + d.getMinutes() / 60 + d.getSeconds() / 3600;
  }

  let cloudCover = 0.45;
  let stormAmount = 0.0;
  let fogAmount = 0.0;
  if (weatherMode === 'clear') { cloudCover = 0.16; stormAmount = 0.0; fogAmount = 0.0; }
  else if (weatherMode === 'partlyCloudy') { cloudCover = 0.48; stormAmount = 0.0; fogAmount = 0.0; }
  else if (weatherMode === 'overcast') { cloudCover = 0.84; stormAmount = 0.10; fogAmount = 0.15; }
  else if (weatherMode === 'foggy') { cloudCover = 0.72; stormAmount = 0.0; fogAmount = 1.0; }
  else if (weatherMode === 'stormy') { cloudCover = 0.95; stormAmount = 1.0; fogAmount = 0.25; }
  else {
    // Auto (Varying): drifts naturally through Clear -> Partly Cloudy -> Coastal Marine Fog -> Overcast -> Stormy
    const phase = 0.5 - 0.5 * Math.cos(sharedUniforms.uTime.value * 0.045 + 1.35);
    cloudCover = 0.16 + phase * 0.78;
    stormAmount = Math.max(0, Math.min(1, (phase - 0.74) / 0.26));
    const fogWave = Math.max(0, Math.sin(sharedUniforms.uTime.value * 0.031 - 0.8));
    fogAmount = Math.max(0, Math.min(1, (fogWave - 0.58) / 0.42)) * (1.0 - stormAmount * 0.7);
  }

  const atm = evaluateAtmosphere(timeOfDayHours, fogAmount, cloudCover, stormAmount, sunOverWater);
  sharedUniforms.uTimeOfDay.value = ((timeOfDayHours % 24) + 24) % 24;
  sharedUniforms.uSunDir.value.set(...atm.lightDir);
  sharedUniforms.uSkySunDir.value.set(...atm.sunDir);
  sharedUniforms.uMoonDir.value.set(...atm.moonDir);
  sharedUniforms.uNightAmount.value = atm.nightAmount;
  sharedUniforms.uCloudCover.value = atm.cloudCover;
  sharedUniforms.uStormAmount.value = atm.stormAmount;
  sharedUniforms.uSunColor.value.set(...atm.sunColor);
  sharedUniforms.uAmbientColor.value.set(...atm.ambientColor);
  sharedUniforms.uSkyTop.value.set(...atm.skyTop);
  sharedUniforms.uSkyHorizon.value.set(...atm.skyHorizon);
  sharedUniforms.uFogColor.value.set(...atm.fogColor);
  sharedUniforms.uFogDensity.value = atm.fogDensity;
  sharedUniforms.uWaterShallow.value.set(...atm.waterShallow);
  sharedUniforms.uWaterDeep.value.set(...atm.waterDeep);

  const originZ = chunkManager.update(droneCamera.worldZ);
  const camWorld = droneCamera.update(isPaused ? 0 : dt, originZ, sharedUniforms.uTime.value, atm);

  sharedUniforms.uWorldOffset.value.set(0, 0, originZ);
  sharedUniforms.uCameraWorldPos.value.set(camWorld.x, camWorld.y, camWorld.z);

  const curIdx = Math.floor(droneCamera.worldZ / 120);
  const incRoad = sharedUniforms.uIncludeRoad.value > 0.5;
  const hillsVal = chunkManager.steepness;
  let bIdx = 0;
  let fpIdx = 0;
  for (let i = 0; i < 4; i++) sharedUniforms.uBeachStrips.value[i].set(0, 0, 0, 0);
  for (let i = 0; i < 16; i++) sharedUniforms.uHouseFootprints.value[i].set(0, 0, 0, 0);
  if (chunkManager.includeHouses) {
    for (let idx = curIdx; idx <= curIdx + 12 && (bIdx < 4 || fpIdx < 16); idx++) {
      const zS = idx * 120;
      if (incRoad && bIdx < 4) {
        const bounds = computeBeachStripBounds(idx, zS, 120, hillsVal, incRoad);
        if (bounds) {
          sharedUniforms.uBeachStrips.value[bIdx].set(bounds.zMin, bounds.zMax, 0, 1);
          bIdx++;
        }
      }
      if (fpIdx < 16) {
        if (incRoad) {
          for (const b of computeBeachPlacements(idx, zS, 120, hillsVal, incRoad)) {
            if (fpIdx >= 16) break;
            sharedUniforms.uHouseFootprints.value[fpIdx++].set(b.x, b.z, b.halfD, b.halfW);
          }
        }
        for (const h of computeHillsidePlacements(idx, zS, 120, hillsVal, incRoad)) {
          if (fpIdx >= 16) break;
          sharedUniforms.uHouseFootprints.value[fpIdx++].set(h.x, h.z, 5.0 * h.scale, 6.5 * h.scale);
        }
      }
    }
  }

  skyDome.position.copy(camera.position);
  oceanPlane.position.set(camWorld.x + 400, 0, camera.position.z + 400);

  // 1. Directional Shadow Map Pass (skip when sun is below horizon)
  const sunElev = atm.sunDir[1];
  const shadowActive = sunElev > 0.035 && atm.stormAmount < 0.85;
  sharedUniforms.uShadowStrength.value = shadowActive
    ? Math.min(1.0, (sunElev - 0.035) / 0.14) * (1.0 - atm.stormAmount * 0.85) * (1.0 - atm.cloudCover * 0.45)
    : 0.0;
  if (shadowActive) {
    // Center orthographic shadow frustum ahead of camera in scene-local space, snapped to reduce shimmer
    const snap = 4.0;
    const tx = Math.round((camera.position.x - 35) / snap) * snap;
    const ty = Math.round((camera.position.y * 0.35) / snap) * snap;
    const tz = Math.round((camera.position.z + 190) / snap) * snap;
    shadowTargetPos.set(tx, ty, tz);
    shadowLightVec.set(atm.lightDir[0], Math.max(0.14, atm.lightDir[1]), atm.lightDir[2]).normalize();
    shadowCamera.position.copy(shadowTargetPos).addScaledVector(shadowLightVec, 480);
    shadowCamera.lookAt(shadowTargetPos);
    shadowCamera.updateMatrixWorld();
    shadowMatrix.multiplyMatrices(shadowCamera.projectionMatrix, shadowCamera.matrixWorldInverse);

    skyDome.visible = false;
    oceanPlane.visible = false;
    scene.overrideMaterial = shadowDepthMaterial;
    renderer.setRenderTarget(shadowTarget);
    renderer.clear();
    renderer.render(scene, shadowCamera);
    renderer.setRenderTarget(null);
    scene.overrideMaterial = null;
    skyDome.visible = true;
    oceanPlane.visible = true;
  }

  // 2. Main HDR Linear-Space PBR Pass
  renderer.render(scene, camera);

  fpsAcc += dt;
  fpsFrames++;
  if (fpsAcc >= 0.5) {
    const currentFps = Math.round(fpsFrames / fpsAcc);
    fpsAcc = 0;
    fpsFrames = 0;
    hudStats.textContent = `${currentFps} FPS | Z: ${Math.round(camWorld.z)}m | Chunks: ${chunkManager.chunkCount}`;
    if (clockMode !== 'manual') {
      timeLabel.textContent = formatHour(timeOfDayHours);
      timeSlider.value = String(Math.min(95, Math.floor(timeOfDayHours * 4)));
    }
    if (droneCamera.autoHeight) {
      heightSlider.value = String(Math.round(droneCamera.heightOffset));
      heightLabel.textContent = `Height: ${Math.round(droneCamera.heightOffset)}`;
    }
  }
}

requestAnimationFrame(animate);
