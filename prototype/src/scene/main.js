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
} from '../shaders/road.glsl.js';
import {
  canopyVertexShader,
  foliageVertexShader,
  foliageFragmentShader,
  seaStackFragmentShader,
} from '../shaders/foliage.glsl.js';
import { VegetationManager } from './vegetation_manager.js';
import { ChunkManager } from './chunk_manager.js';
import { DroneCamera } from './drone_camera.js';

const canvas = document.getElementById('gl-canvas');
const renderer = new THREE.WebGLRenderer({ canvas, antialias: true, powerPreference: 'high-performance' });
renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
renderer.setSize(window.innerWidth, window.innerHeight);

const scene = new THREE.Scene();
const camera = new THREE.PerspectiveCamera(58, window.innerWidth / window.innerHeight, 2.0, 2200);

const initAtm = evaluateAtmosphere(12.0, false);

const sharedUniforms = {
  uTime: { value: 0 },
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

const foliageMaterial = new THREE.RawShaderMaterial({
  glslVersion: THREE.GLSL3,
  vertexShader: foliageVertexShader,
  fragmentShader: foliageFragmentShader,
  uniforms: sharedUniforms,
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

const skyDome = new THREE.Mesh(new THREE.SphereGeometry(1500, 32, 20), skyMaterial);
scene.add(skyDome);

const oceanPlane = new THREE.Mesh(new THREE.PlaneGeometry(3200, 2400, 1, 1), oceanMaterial);
oceanPlane.rotation.x = -Math.PI / 2;
oceanPlane.position.y = 0;
scene.add(oceanPlane);

const vegetationManager = new VegetationManager(foliageMaterial, seaStackMaterial);
const chunkManager = new ChunkManager(
  scene,
  { terrainMaterial, roadMaterial, guardrailMaterial, canopyMaterial },
  { vegetationManager }
);
const droneCamera = new DroneCamera(camera);

let isPaused = false;
let clockMode = 'device'; // 'device' | 'cycle' | 'manual'
let weatherMode = 'auto'; // 'auto' | 'clear' | 'partlyCloudy' | 'overcast' | 'stormy'
let timeOfDayHours = 12.0;
let isFoggy = false;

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
const fogToggle = document.getElementById('fog-toggle');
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
fogToggle.addEventListener('change', (e) => {
  isFoggy = e.target.checked;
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
  if (weatherMode === 'clear') { cloudCover = 0.16; stormAmount = 0.0; }
  else if (weatherMode === 'partlyCloudy') { cloudCover = 0.48; stormAmount = 0.0; }
  else if (weatherMode === 'overcast') { cloudCover = 0.84; stormAmount = 0.10; }
  else if (weatherMode === 'stormy') { cloudCover = 0.95; stormAmount = 1.0; }
  else {
    const phase = 0.5 - 0.5 * Math.cos(sharedUniforms.uTime.value * 0.045 + 1.35);
    cloudCover = 0.16 + phase * 0.78;
    stormAmount = Math.max(0, Math.min(1, (phase - 0.72) / 0.28));
  }

  const atm = evaluateAtmosphere(timeOfDayHours, isFoggy, cloudCover, stormAmount);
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
  const camWorld = droneCamera.update(isPaused ? 0 : dt, originZ, sharedUniforms.uTime.value);

  sharedUniforms.uWorldOffset.value.set(0, 0, originZ);
  sharedUniforms.uCameraWorldPos.value.set(camWorld.x, camWorld.y, camWorld.z);

  skyDome.position.copy(camera.position);
  oceanPlane.position.set(camWorld.x + 400, 0, camera.position.z + 400);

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
