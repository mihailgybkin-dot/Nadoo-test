import * as THREE from 'three';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js';
import { getEquippedSkin, getSkinConfig } from './fox-store.js';

const HEAD_BONE_HINTS = ['head', 'neck', 'skull', 'face'];

export class NadooFoxAvatar {
  /**
   * @param {HTMLCanvasElement} canvas
   * @param {{ assetBase?: string, enableControls?: boolean }} options
   */
  constructor(canvas, options = {}) {
    this.canvas = canvas;
    this.assetBase = options.assetBase || '../assets/fox/';
    this.enableControls = options.enableControls !== false;

    this.scene = new THREE.Scene();
    this.clock = new THREE.Clock();
    this.loader = new GLTFLoader();
    this.mixer = null;
    this.animations = [];
    this.activeAction = null;
    this.isAnimating = false;
    this.characterRoot = null;
    this.skinGroup = new THREE.Group();
    this.skinGroup.name = 'equipped-skin';
    this.headBone = null;
    this.skinFollowBone = false;
    this.rafId = null;
    this._boundResize = () => this.resize();
    this._pointerDown = null;
    this._boundPointerDown = (e) => {
      this._pointerDown = { x: e.clientX, y: e.clientY };
    };
    this._boundPointerUp = (e) => this.onPointerUp(e);
    this._boundSkinChange = () => this.applyEquippedSkin();
  }

  async init() {
    const { clientWidth, clientHeight } = this.canvas.parentElement || this.canvas;
    const w = Math.max(clientWidth, 280);
    const h = Math.max(clientHeight, 280);

    this.renderer = new THREE.WebGLRenderer({
      canvas: this.canvas,
      alpha: true,
      antialias: true,
    });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    this.renderer.setSize(w, h);
    this.renderer.outputColorSpace = THREE.SRGBColorSpace;
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;

    this.camera = new THREE.PerspectiveCamera(42, w / h, 0.1, 200);
    this.camera.position.set(0, 1.1, 3.2);

    this.scene.add(new THREE.AmbientLight(0xffffff, 0.65));
    const key = new THREE.DirectionalLight(0x00ecec, 1.4);
    key.position.set(3, 5, 4);
    this.scene.add(key);
    const fill = new THREE.DirectionalLight(0xcd96ff, 0.55);
    fill.position.set(-4, 2, -2);
    this.scene.add(fill);

    if (this.enableControls) {
      this.controls = new OrbitControls(this.camera, this.canvas);
      this.controls.enablePan = false;
      this.controls.enableZoom = true;
      this.controls.minDistance = 1.8;
      this.controls.maxDistance = 6;
      this.controls.target.set(0, 0.9, 0);
      this.controls.enableDamping = true;
      this.controls.dampingFactor = 0.08;
    }

    await this.loadCharacter();
    await this.applyEquippedSkin();

    this.canvas.addEventListener('pointerdown', this._boundPointerDown);
    this.canvas.addEventListener('pointerup', this._boundPointerUp);
    window.addEventListener('resize', this._boundResize);
    window.addEventListener('nadoo-skin-change', this._boundSkinChange);

    this.animate();
  }

  resize() {
    const parent = this.canvas.parentElement;
    if (!parent || !this.renderer) return;
    const w = parent.clientWidth;
    const h = parent.clientHeight;
    if (w < 1 || h < 1) return;
    this.camera.aspect = w / h;
    this.camera.updateProjectionMatrix();
    this.renderer.setSize(w, h);
  }

  async loadCharacter() {
    const gltf = await this.loadGlb('fox-base.glb');
    this.characterRoot = gltf.scene;
    this.scene.add(this.characterRoot);
    this.characterRoot.add(this.skinGroup);

    this.headBone = this.findHeadBone(this.characterRoot);
    this.frameModel(this.characterRoot);

    if (gltf.animations?.length) {
      this.animations = gltf.animations;
      this.mixer = new THREE.AnimationMixer(this.characterRoot);
      this.activeAction = this.mixer.clipAction(gltf.animations[0]);
      this.activeAction.loop = THREE.LoopRepeat;
    }
  }

  async applySkinById(skinId) {
    while (this.skinGroup.children.length) {
      const child = this.skinGroup.children[0];
      this.skinGroup.remove(child);
      this.disposeObject(child);
    }
    this.skinFollowBone = false;

    const config = getSkinConfig(skinId || 'none');
    if (!config?.model) return;

    const gltf = await this.loadGlb(config.model);
    const accessory = gltf.scene;
    this.normalizeAccessory(accessory);
    this.frameAccessory(accessory);

    if (this.headBone) {
      this.headBone.add(accessory);
      this.skinFollowBone = false;
    } else {
      this.skinGroup.add(accessory);
      this.skinFollowBone = true;
    }
  }

  async applyEquippedSkin() {
    return this.applySkinById(getEquippedSkin());
  }

  normalizeAccessory(root) {
    root.traverse((obj) => {
      if (obj.isBone) obj.visible = false;
    });
  }

  frameAccessory(accessory) {
    const box = new THREE.Box3().setFromObject(accessory);
    const size = box.getSize(new THREE.Vector3());
    const maxDim = Math.max(size.x, size.y, size.z);
    if (maxDim > 0 && maxDim < 0.05) accessory.scale.setScalar(8);
    if (maxDim > 2) accessory.scale.setScalar(0.35);

    const center = box.getCenter(new THREE.Vector3());
    accessory.position.sub(center);

    if (this.headBone) {
      accessory.position.y += size.y * 0.15;
      accessory.position.z += size.z * 0.1;
    } else {
      const charBox = new THREE.Box3().setFromObject(this.characterRoot);
      accessory.position.y = charBox.max.y - charBox.min.y * 0.15;
    }
  }

  frameModel(root) {
    const box = new THREE.Box3().setFromObject(root);
    const size = box.getSize(new THREE.Vector3());
    const center = box.getCenter(new THREE.Vector3());
    root.position.sub(center);
    root.position.y += size.y * 0.5;

    const maxDim = Math.max(size.x, size.y, size.z);
    const scale = 1.8 / maxDim;
    root.scale.setScalar(scale);

    if (this.controls) this.controls.target.set(0, size.y * scale * 0.45, 0);
  }

  findHeadBone(root) {
    let found = null;
    let bestScore = -1;
    root.traverse((obj) => {
      if (!obj.isBone) return;
      const name = obj.name.toLowerCase();
      let score = 0;
      HEAD_BONE_HINTS.forEach((hint, i) => {
        if (name.includes(hint)) score += 10 - i;
      });
      if (name.includes('mixamorig') && name.includes('head')) score += 20;
      if (score > bestScore) {
        bestScore = score;
        found = obj;
      }
    });
    return found;
  }

  loadGlb(filename) {
    return new Promise((resolve, reject) => {
      this.loader.load(
        `${this.assetBase}${filename}`,
        resolve,
        undefined,
        reject
      );
    });
  }

  onPointerUp(event) {
    if (!this._pointerDown) return;
    const dx = event.clientX - this._pointerDown.x;
    const dy = event.clientY - this._pointerDown.y;
    this._pointerDown = null;
    if (Math.hypot(dx, dy) > 8) return;
    this.toggleAnimation();
  }

  toggleAnimation() {
    if (!this.mixer || !this.activeAction) return;
    if (this.isAnimating) {
      this.activeAction.fadeOut(0.25);
      setTimeout(() => {
        this.activeAction.stop();
        this.isAnimating = false;
      }, 250);
    } else {
      this.activeAction.reset().fadeIn(0.25).play();
      this.isAnimating = true;
    }
  }

  animate() {
    this.rafId = requestAnimationFrame(() => this.animate());
    const delta = this.clock.getDelta();
    if (this.mixer && this.isAnimating) this.mixer.update(delta);
    if (this.controls) this.controls.update();
    this.renderer.render(this.scene, this.camera);
  }

  disposeObject(obj) {
    obj.traverse((child) => {
      if (child.geometry) child.geometry.dispose();
      if (child.material) {
        const mats = Array.isArray(child.material) ? child.material : [child.material];
        mats.forEach((m) => m.dispose?.());
      }
    });
  }

  destroy() {
    if (this.rafId) cancelAnimationFrame(this.rafId);
    this.canvas.removeEventListener('pointerdown', this._boundPointerDown);
    this.canvas.removeEventListener('pointerup', this._boundPointerUp);
    window.removeEventListener('resize', this._boundResize);
    window.removeEventListener('nadoo-skin-change', this._boundSkinChange);
    this.controls?.dispose();
    this.renderer?.dispose();
  }
}
