import * as THREE from 'three'
import { GLTFLoader } from 'three/addons/loaders/GLTFLoader.js'
import { clone as cloneSkeleton } from 'three/addons/utils/SkeletonUtils.js'
import { setupYard, WORLD } from './yard.js'
import { setupStreet } from './street.js'

export function startChildRoom(root, options) {

const loadEl = root.querySelector('#load')
const stage = root.querySelector('#stage')
const abort = new AbortController()
const { signal } = abort
let raf = 0
let resizeObserver = null

const renderer = new THREE.WebGLRenderer({ antialias: true })
renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 1.5))
renderer.setSize(window.innerWidth, window.innerHeight)
renderer.outputColorSpace = THREE.SRGBColorSpace
renderer.shadowMap.enabled = true
renderer.shadowMap.type = THREE.PCFSoftShadowMap
renderer.toneMapping = THREE.ACESFilmicToneMapping
renderer.toneMappingExposure = 1.05
stage.appendChild(renderer.domElement)
renderer.domElement.style.touchAction = 'none'
renderer.domElement.style.display = 'block'

const scene = new THREE.Scene()
scene.background = new THREE.Color('#9ec7ea')
scene.fog = new THREE.Fog('#9ec7ea', 36, 98)

const camera = new THREE.PerspectiveCamera(62, window.innerWidth / window.innerHeight, 0.08, 140)

scene.add(new THREE.HemisphereLight('#d7ecff', '#8faf72', 0.95))

const sun = new THREE.DirectionalLight('#fff4dd', 1.35)
sun.position.set(8, 12, 6)
sun.castShadow = true
sun.shadow.mapSize.set(1024, 1024)
sun.shadow.camera.near = 1
sun.shadow.camera.far = 48
sun.shadow.camera.left = -16
sun.shadow.camera.right = 16
sun.shadow.camera.top = 16
sun.shadow.camera.bottom = -16
sun.shadow.bias = -0.0004
scene.add(sun)
scene.add(sun.target)

const lamp = new THREE.PointLight('#ffd2a1', 8, 9, 2)
lamp.position.set(-2.1, 2.15, -2.0)
scene.add(lamp)

function canvasTexture(draw, repeatX, repeatY) {
  const canvas = document.createElement('canvas')
  canvas.width = 512
  canvas.height = 512
  draw(canvas.getContext('2d'))
  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping
  tex.repeat.set(repeatX, repeatY)
  tex.anisotropy = 4
  return tex
}

const floorMat = new THREE.MeshStandardMaterial({
  map: canvasTexture((g) => {
    g.fillStyle = '#c9a56b'
    g.fillRect(0, 0, 512, 512)
    for (let i = 0; i < 8; i += 1) {
      g.fillStyle = i % 2 === 0 ? '#d7b57e' : '#c19a62'
      g.fillRect(0, i * 64, 512, 62)
      g.strokeStyle = 'rgba(90, 55, 25, 0.28)'
      g.beginPath()
      g.moveTo(0, i * 64 + 63)
      g.lineTo(512, i * 64 + 63)
      g.stroke()
    }
  }, 4, 3),
  roughness: 0.86,
  metalness: 0.02,
})

const wallMat = new THREE.MeshStandardMaterial({
  map: canvasTexture((g) => {
    g.fillStyle = '#f3e6d4'
    g.fillRect(0, 0, 512, 512)
    for (let i = 0; i < 1400; i += 1) {
      const shade = 220 + Math.floor(Math.random() * 25)
      g.fillStyle = `rgba(${shade}, ${shade - 12}, ${shade - 28}, 0.18)`
      g.fillRect(Math.random() * 512, Math.random() * 512, 2, 2)
    }
  }, 2, 1),
  roughness: 0.92,
})

const trimMat = new THREE.MeshStandardMaterial({ color: '#efe4d4', roughness: 0.7 })
const woodMat = new THREE.MeshStandardMaterial({ color: '#8b5a34', roughness: 0.62 })
const clothMat = new THREE.MeshStandardMaterial({ color: '#3d6b8a', roughness: 0.84 })
const clothMat2 = new THREE.MeshStandardMaterial({ color: '#d4654a', roughness: 0.84 })
const leafMat = new THREE.MeshStandardMaterial({ color: '#2f8f55', roughness: 0.7 })
const screenMat = new THREE.MeshStandardMaterial({
  color: '#16324a',
  emissive: '#2f6f9a',
  emissiveIntensity: 0.45,
  roughness: 0.3,
})
const rugMat = new THREE.MeshStandardMaterial({ color: '#e7c36a', roughness: 0.95 })

/** @type {{minX:number,maxX:number,minY:number,maxY:number,minZ:number,maxZ:number}[]} */
const solids = []

function addBox(w, h, d, x, y, z, material, { solid = true, shadow = true } = {}) {
  const mesh = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), material)
  mesh.position.set(x, y + h / 2, z)
  mesh.castShadow = shadow
  mesh.receiveShadow = true
  scene.add(mesh)
  if (solid) {
    solids.push({
      minX: x - w / 2,
      maxX: x + w / 2,
      minY: y,
      maxY: y + h,
      minZ: z - d / 2,
      maxZ: z + d / 2,
    })
  }
  return mesh
}

const ROOM_W = 14
const ROOM_D = 11
const WALL_H = 3.15
const T = 0.28

addBox(ROOM_W, 0.2, ROOM_D, 0, -0.2, 0, floorMat, { solid: false })

addBox(ROOM_W + T, WALL_H, T, 0, 0, -ROOM_D / 2, wallMat)
addBox(T, WALL_H, ROOM_D, -ROOM_W / 2, 0, 0, wallMat)
addBox(T, WALL_H, ROOM_D, ROOM_W / 2, 0, 0, wallMat)

addBox(2.6, 0.48, 1.05, -2.3, 0, -2.15, clothMat)
addBox(2.6, 0.55, 0.22, -2.3, 0.48, -2.58, clothMat)
addBox(0.22, 0.42, 1.05, -3.5, 0.48, -2.15, clothMat)
addBox(1.15, 0.42, 0.7, 1.55, 0, -1.35, woodMat)
addBox(1.7, 0.45, 0.42, 0.1, 0, -4.85, woodMat)
addBox(1.45, 0.82, 0.08, 0.1, 0.45, -5.05, screenMat, { solid: false, shadow: false })
addBox(0.85, 0.38, 0.85, 4.6, 0, 1.35, clothMat2)
addBox(0.42, 0.55, 0.42, 5.15, 0, -3.15, woodMat)
addBox(1.6, 1.15, 0.38, -5.35, 0, 1.6, woodMat)
addBox(3.4, 0.03, 2.3, -1.6, 0, -1.7, rugMat, { solid: false, shadow: false })

const plant = new THREE.Mesh(new THREE.SphereGeometry(0.38, 20, 16), leafMat)
plant.position.set(5.15, 1.15, -3.15)
plant.castShadow = true
scene.add(plant)

const windowFrame = new THREE.Mesh(
  new THREE.PlaneGeometry(2.4, 1.5),
  new THREE.MeshStandardMaterial({
    color: '#b9e4ff',
    emissive: '#9fd4ff',
    emissiveIntensity: 0.35,
    roughness: 0.2,
  }),
)
windowFrame.position.set(ROOM_W / 2 - 0.16, 1.7, -1.2)
windowFrame.rotation.y = -Math.PI / 2
scene.add(windowFrame)

const bulb = new THREE.Mesh(
  new THREE.SphereGeometry(0.08, 12, 10),
  new THREE.MeshBasicMaterial({ color: '#ffe1b5' }),
)
bulb.position.copy(lamp.position)
scene.add(bulb)

const player = new THREE.Group()
scene.add(player)

const blob = new THREE.Mesh(
  new THREE.CircleGeometry(0.42, 24),
  new THREE.MeshBasicMaterial({ color: '#000000', transparent: true, opacity: 0.28, depthWrite: false }),
)
blob.rotation.x = -Math.PI / 2
blob.position.y = 0.025
player.add(blob)

const visual = new THREE.Group()
visual.rotation.y = Math.PI
player.add(visual)
const emoteRig = new THREE.Group()
visual.add(emoteRig)

const clock = new THREE.Clock()
const keys = {}
let yaw = 0.15
let pitch = -0.22
let vy = 0
let grounded = true
let spaceWas = false
let characterKind = 'fox'
let mixer = null
const actions = {}
let activeAnim = ''
let emote = ''
let emoteUntil = 0
const foxClips = {}
const templates = new Map()
const remotes = new Map()
const roomEl = root.querySelector('#room')
let netId = 0
let roomLabel = 'Комната подключается…'
let socket = null
let sendAt = 0
let pendingPeers = null
let syncingPeers = false
const vel = new THREE.Vector2()
const camPos = new THREE.Vector3(0, 2, 8)
const raycaster = new THREE.Raycaster()
const street = setupStreet(scene, solids)
const yard = setupYard(scene, solids, visual)
const goalEl = root.querySelector('#goal')
const nearEl = root.querySelector('#near')
let useWas = false

const wallMeshes = []
scene.traverse((obj) => {
  if (obj.isMesh && obj.geometry?.type === 'BoxGeometry') wallMeshes.push(obj)
})

const PLAYER_R = 0.36
const EYE = 1.2

player.position.set(0, 0, 1.15)

function fitSkinned(root) {
  root.updateMatrixWorld(true)
  const box = new THREE.Box3()
  const point = new THREE.Vector3()
  let bones = 0
  root.traverse((node) => {
    if (!node.isBone) return
    bones += 1
    node.getWorldPosition(point)
    box.expandByPoint(point)
  })
  if (bones === 0) box.setFromObject(root)
  const size = box.getSize(new THREE.Vector3())
  const target = 1.45
  const scale = size.y > 1e-4 ? target / size.y : 1
  root.scale.setScalar(scale)
  root.updateMatrixWorld(true)
  box.makeEmpty()
  if (bones > 0) {
    root.traverse((node) => {
      if (!node.isBone) return
      node.getWorldPosition(point)
      box.expandByPoint(point)
    })
  } else {
    box.setFromObject(root)
  }
  const center = box.getCenter(new THREE.Vector3())
  root.position.x -= center.x
  root.position.z -= center.z
  root.position.y -= box.min.y
}

function prepareMaterials(root) {
  root.traverse((node) => {
    if (!node.isMesh) return
    node.castShadow = false
    node.frustumCulled = false
    const mats = Array.isArray(node.material) ? node.material : [node.material]
    for (const mat of mats) {
      if (!mat) continue
      mat.metalness = 0
      mat.roughness = 0.72
      if ('specularIntensity' in mat) mat.specularIntensity = 0.2
      if (mat.specularColor) mat.specularColor.setRGB(1, 1, 1)
      for (const tex of [mat.map, mat.emissiveMap]) {
        if (!tex) continue
        tex.colorSpace = THREE.SRGBColorSpace
        const big = tex.image && ((tex.image.width || 0) > 1024 || (tex.image.height || 0) > 1024)
        tex.minFilter = big ? THREE.LinearFilter : THREE.LinearMipmapLinearFilter
        tex.generateMipmaps = !big
        tex.needsUpdate = true
      }
      if (mat.emissive) mat.emissive.setRGB(1, 1, 1)
      mat.emissiveIntensity = mat.emissiveMap ? 0.45 : 0
      mat.needsUpdate = true
    }
  })
}

function disposeExtraGltf(gltf) {
  gltf.scene.traverse((node) => {
    if (!node.isMesh) return
    node.geometry?.dispose()
    const mats = Array.isArray(node.material) ? node.material : [node.material]
    for (const mat of mats) {
      if (!mat) continue
      mat.map?.dispose()
      mat.emissiveMap?.dispose()
      mat.normalMap?.dispose()
      mat.dispose()
    }
  })
}

function loadGltf(url) {
  return new Promise((resolve, reject) => {
    new GLTFLoader().load(url, resolve, undefined, reject)
  })
}

function loadImageBlob(blob) {
  return new Promise((resolve) => {
    const image = new Image()
    const url = URL.createObjectURL(blob)
    image.onload = () => {
      URL.revokeObjectURL(url)
      resolve(image)
    }
    image.onerror = () => {
      URL.revokeObjectURL(url)
      resolve(null)
    }
    image.src = url
  })
}

async function downscaleEmbeddedImages(gltf) {
  const images = gltf.parser?.json?.images || []
  let texture = null
  for (const spec of images) {
    if (spec.bufferView == null || texture) continue
    const bufferView = await gltf.parser.getDependency('bufferView', spec.bufferView)
    const bytes = new Uint8Array(bufferView)
    const image = await loadImageBlob(new Blob([bytes], { type: spec.mimeType || 'image/png' }))
    if (!image) continue
    const canvas = document.createElement('canvas')
    canvas.width = 1024
    canvas.height = 1024
    canvas.getContext('2d').drawImage(image, 0, 0, 1024, 1024)
    texture = new THREE.CanvasTexture(canvas)
    texture.colorSpace = THREE.SRGBColorSpace
    texture.flipY = false
    texture.needsUpdate = true
  }
  if (!texture) return
  gltf.scene.traverse((node) => {
    if (!node.isMesh) return
    const mats = Array.isArray(node.material) ? node.material : [node.material]
    for (const mat of mats) {
      if (!mat) continue
      mat.map = texture
      mat.emissiveMap = texture
      mat.needsUpdate = true
    }
  })
}

function pinHips(clip) {
  const copy = clip.clone()
  for (const track of copy.tracks) {
    if (!track.name.endsWith('Hips.position')) continue
    const values = track.values
    const x = values[0]
    const z = values[2]
    for (let i = 0; i < values.length; i += 3) {
      values[i] = x
      values[i + 2] = z
    }
  }
  return copy
}

function setAnim(name) {
  const next = actions[name]
  if (!next || activeAnim === name) return
  const prev = actions[activeAnim]
  next.enabled = true
  next.setEffectiveWeight(1)
  next.reset()
  if (name === 'jump') {
    next.setLoop(THREE.LoopOnce, 1)
    next.clampWhenFinished = true
  } else {
    next.setLoop(THREE.LoopRepeat, Infinity)
  }
  next.play()
  if (prev) next.crossFadeFrom(prev, 0.16, true)
  activeAnim = name
}

const CHARACTER_URLS = {
  fox: options.modelUrl('fox-idle.glb'),
  bear: options.modelUrl('bear.glb'),
  eagle: options.modelUrl('eagle.glb'),
}
const CHARACTER_NAMES = { fox: 'Лиса', bear: 'Миша', eagle: 'Орёл' }

function cloneCharacter(kind) {
  const source = templates.get(kind)
  if (!source) return null
  const model = kind === 'fox' ? cloneSkeleton(source) : source.clone(true)
  model.traverse((node) => {
    if (!node.isMesh) return
    node.castShadow = false
    node.frustumCulled = false
  })
  return model
}

function attachFoxMixer(model) {
  mixer = new THREE.AnimationMixer(model)
  for (const name of ['idle', 'walk', 'run', 'jump']) {
    if (!foxClips[name]) continue
    actions[name] = mixer.clipAction(foxClips[name])
  }
  actions.idle?.play()
  activeAnim = 'idle'
}

function clearEmoteRig() {
  while (emoteRig.children.length) emoteRig.remove(emoteRig.children[0])
  mixer = null
  activeAnim = ''
  for (const key of Object.keys(actions)) delete actions[key]
}

async function ensureTemplate(kind) {
  if (templates.has(kind)) return
  const gltf = await loadGltf(CHARACTER_URLS[kind])
  const model = gltf.scene
  await downscaleEmbeddedImages(gltf)
  prepareMaterials(model)
  fitSkinned(model)
  templates.set(kind, model)
  if (kind === 'fox') {
    foxClips.idle = pinHips(gltf.animations[0])
    const [walkGltf, runGltf, jumpGltf] = await Promise.all([
      loadGltf(options.modelUrl('fox-walk.glb')),
      loadGltf(options.modelUrl('fox-run.glb')),
      loadGltf(options.modelUrl('fox-jump.glb')),
    ])
    foxClips.walk = pinHips(walkGltf.animations[0])
    foxClips.run = pinHips(runGltf.animations[0])
    foxClips.jump = pinHips(jumpGltf.animations[0])
    disposeExtraGltf(walkGltf)
    disposeExtraGltf(runGltf)
    disposeExtraGltf(jumpGltf)
  }
}

let characterToken = 0
async function showCharacter(kind) {
  const token = ++characterToken
  if (!templates.has(kind)) {
    loadEl.style.display = 'grid'
    loadEl.textContent = `Загрузка: ${CHARACTER_NAMES[kind]}…`
  }
  await ensureTemplate(kind)
  if (token !== characterToken) return
  clearEmoteRig()
  const model = cloneCharacter(kind)
  if (!model) return
  emoteRig.add(model)
  characterKind = kind
  if (kind === 'fox') attachFoxMixer(model)
  loadEl.style.display = 'none'
  root.querySelectorAll('[data-character]').forEach((button) => {
    button.classList.toggle('on', button.dataset.character === kind)
  })
}

function playEmote(name) {
  emote = name
  emoteUntil = performance.now() + (name === 'dance' ? 2800 : 2200)
  root.querySelectorAll('[data-emote]').forEach((button) => {
    button.classList.toggle('on', button.dataset.emote === name)
  })
}

function applyEmote(rig, name, now, bob) {
  const t = now * 0.001
  if (name === 'wave') {
    rig.rotation.z = Math.sin(t * 8) * 0.18
    rig.rotation.x = 0
    rig.rotation.y = 0
    rig.position.y = 0
  } else if (name === 'bow') {
    rig.rotation.x = 0.65
    rig.rotation.y = 0
    rig.rotation.z = 0
    rig.position.y = 0
  } else if (name === 'dance') {
    rig.rotation.y = Math.sin(t * 6) * 0.35
    rig.rotation.x = Math.abs(Math.sin(t * 8)) * 0.12
    rig.rotation.z = 0
    rig.position.y = Math.abs(Math.sin(t * 8)) * 0.08
  } else if (bob) {
    rig.position.y = Math.abs(Math.sin(t * 8)) * 0.05
    rig.rotation.set(0, 0, 0)
  } else {
    rig.rotation.set(0, 0, 0)
    rig.position.y = 0
  }
}

async function loadFox() {
  try {
    loadEl.style.display = 'grid'
    loadEl.textContent = 'Загрузка лисы…'
    await showCharacter(options.character || 'fox')
    loadEl.style.display = 'none'
  } catch (error) {
    loadEl.style.display = 'grid'
    loadEl.textContent = `Модель не встала в сцену: ${error}`
  }
}

loadFox()

root.querySelectorAll('[data-character]').forEach((button) => {
  button.addEventListener('click', () => {
    showCharacter(button.dataset.character).catch((error) => {
      loadEl.style.display = 'grid'
      loadEl.textContent = `Модель не встала в сцену: ${error}`
    })
  }, { signal })
})
root.querySelectorAll('[data-emote]').forEach((button) => {
  button.addEventListener('click', () => playEmote(button.dataset.emote), { signal })
})

const fit = () => {
  const w = Math.max(1, stage.clientWidth || root.clientWidth || window.innerWidth)
  const h = Math.max(1, stage.clientHeight || root.clientHeight || window.innerHeight)
  camera.aspect = w / h
  camera.updateProjectionMatrix()
  renderer.setSize(w, h)
}
fit()
resizeObserver = new ResizeObserver(() => fit())
resizeObserver.observe(stage)

window.addEventListener('keydown', (event) => {
  keys[event.code] = true
  if (event.code === 'Digit1') showCharacter('fox').catch(() => {})
  if (event.code === 'Digit2') showCharacter('bear').catch(() => {})
  if (event.code === 'Digit3') showCharacter('eagle').catch(() => {})
  if (event.code === 'KeyR') playEmote('wave')
  if (event.code === 'KeyF') playEmote('bow')
  if (event.code === 'KeyG') playEmote('dance')
  if (['Space', 'KeyE', 'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(event.code)) {
    event.preventDefault()
  }
}, { signal })
window.addEventListener('keyup', (event) => {
  keys[event.code] = false
}, { signal })

let dragging = false
renderer.domElement.addEventListener('pointerdown', (event) => {
  dragging = true
  renderer.domElement.setPointerCapture?.(event.pointerId)
}, { signal })
window.addEventListener('pointerup', () => {
  dragging = false
}, { signal })
window.addEventListener('pointermove', (event) => {
  const locked = document.pointerLockElement === renderer.domElement
  if (!locked && !dragging) return
  const sens = locked ? 0.0022 : 0.005
  yaw -= event.movementX * sens
  pitch -= event.movementY * sens * (locked ? 1 : 0.85)
  pitch = THREE.MathUtils.clamp(pitch, -0.95, 0.55)
}, { signal })

function overlapsXZ(box, x, z, radius) {
  return x + radius > box.minX && x - radius < box.maxX && z + radius > box.minZ && z - radius < box.maxZ
}

function resolveWalls(pos, feetY) {
  const head = feetY + 1.45
  for (let pass = 0; pass < 3; pass += 1) {
    for (const box of solids) {
      if (box.maxY <= feetY + 0.2 || box.minY >= head) continue
      const closestX = THREE.MathUtils.clamp(pos.x, box.minX, box.maxX)
      const closestZ = THREE.MathUtils.clamp(pos.z, box.minZ, box.maxZ)
      let dx = pos.x - closestX
      let dz = pos.z - closestZ
      const inside = dx === 0 && dz === 0
      if (inside) {
        const left = pos.x - box.minX
        const right = box.maxX - pos.x
        const near = pos.z - box.minZ
        const far = box.maxZ - pos.z
        const min = Math.min(left, right, near, far)
        if (min === left) pos.x = box.minX - PLAYER_R
        else if (min === right) pos.x = box.maxX + PLAYER_R
        else if (min === near) pos.z = box.minZ - PLAYER_R
        else pos.z = box.maxZ + PLAYER_R
        continue
      }
      const distSq = dx * dx + dz * dz
      if (distSq >= PLAYER_R * PLAYER_R) continue
      const dist = Math.sqrt(distSq) || 0.0001
      pos.x = closestX + (dx / dist) * PLAYER_R
      pos.z = closestZ + (dz / dist) * PLAYER_R
    }
  }
}

function floorHeight(x, z) {
  let height = 0
  for (const box of solids) {
    if (box.maxY > 1.25) continue
    if (!overlapsXZ(box, x, z, PLAYER_R * 0.72)) continue
    if (box.maxY > height) height = box.maxY
  }
  return height
}

const wish = new THREE.Vector3()
const forward = new THREE.Vector3()
const right = new THREE.Vector3()
const look = new THREE.Quaternion()
const euler = new THREE.Euler(0, 0, 0, 'YXZ')
const shoulder = new THREE.Vector3()
const pivot = new THREE.Vector3()
const desiredCam = new THREE.Vector3()
const rayDir = new THREE.Vector3()

function connectRoom() {
  if (!options.wsUrl || !options.token) {
    roomLabel = 'Комната без сети'
    return
  }
  socket = new WebSocket(options.wsUrl)
  socket.addEventListener('open', () => {
    if (socket.readyState !== 1) return
    socket.send(JSON.stringify({ type: 'auth', token: options.token }))
  })
  socket.addEventListener('message', (event) => {
    let data
    try {
      data = JSON.parse(event.data)
    } catch {
      return
    }
    if (data.type === 'welcome') {
      netId = data.id
      roomLabel = `Комната ${data.roomId} · ${data.count}/${data.max}`
    }
    if (data.type === 'peers') {
      roomLabel = `Комната ${data.roomId} · ${data.count}/${data.max}`
      queueRemotes(data.players || [])
    }
  })
  socket.addEventListener('error', () => {
    roomLabel = 'Комната не открылась'
  })
  socket.addEventListener('close', () => {
    if (!netId) roomLabel = 'Комната отключилась'
  })
}

function queueRemotes(players) {
  pendingPeers = players
  if (syncingPeers) return
  syncingPeers = true
  const run = async () => {
    while (pendingPeers) {
      const batch = pendingPeers
      pendingPeers = null
      await syncRemotes(batch)
    }
    syncingPeers = false
  }
  run()
}

async function syncRemotes(players) {
  const seen = new Set()
  for (const peer of players) {
    if (peer.id === netId) continue
    seen.add(peer.id)
    let remote = remotes.get(peer.id)
    if (!remote || remote.kind !== peer.character) {
      if (remote) {
        scene.remove(remote.group)
        remotes.delete(peer.id)
      }
      try {
        await ensureTemplate(peer.character || 'fox')
      } catch {
        continue
      }
      const group = new THREE.Group()
      const rig = new THREE.Group()
      group.add(rig)
      const model = cloneCharacter(peer.character || 'fox')
      if (!model) continue
      rig.add(model)
      let remoteMixer = null
      if (peer.character === 'fox' && foxClips.idle) {
        remoteMixer = new THREE.AnimationMixer(model)
        remoteMixer.clipAction(foxClips.idle).play()
      }
      group.position.set(Number(peer.x) || 0, Number(peer.y) || 0, Number(peer.z) || 0)
      scene.add(group)
      remote = { group, rig, kind: peer.character, mixer: remoteMixer }
      remotes.set(peer.id, remote)
    }
    remote.tx = peer.x
    remote.ty = peer.y
    remote.tz = peer.z
    remote.yaw = peer.yaw
    remote.emote = peer.emote
    remote.moving = peer.moving
  }
  for (const [id, remote] of remotes) {
    if (seen.has(id)) continue
    scene.remove(remote.group)
    remotes.delete(id)
  }
}

function update(dt) {
  euler.set(pitch, yaw, 0, 'YXZ')
  look.setFromEuler(euler)
  forward.set(0, 0, -1).applyQuaternion(look)
  forward.y = 0
  if (forward.lengthSq() > 0) forward.normalize()
  right.set(1, 0, 0).applyQuaternion(look)
  right.y = 0
  if (right.lengthSq() > 0) right.normalize()

  let ix = 0
  let iz = 0
  if (keys.KeyW || keys.ArrowUp) iz += 1
  if (keys.KeyS || keys.ArrowDown) iz -= 1
  if (keys.KeyD || keys.ArrowRight) ix += 1
  if (keys.KeyA || keys.ArrowLeft) ix -= 1

  wish.set(0, 0, 0)
  if (ix !== 0 || iz !== 0) {
    wish.addScaledVector(forward, iz).addScaledVector(right, ix).normalize()
  }

  const running = keys.ShiftLeft || keys.ShiftRight
  const speed = running ? 5.6 : 3.15
  const accel = grounded ? 14 : 3
  vel.x = THREE.MathUtils.damp(vel.x, wish.x * speed, accel, dt)
  vel.y = THREE.MathUtils.damp(vel.y, wish.z * speed, accel, dt)

  player.position.x += vel.x * dt
  player.position.z += vel.y * dt
  resolveWalls(player.position, player.position.y)

  const floor = floorHeight(player.position.x, player.position.z)
  const spaceDown = !!keys.Space
  if (spaceDown && !spaceWas && grounded) vy = 6.9
  spaceWas = spaceDown
  vy -= 20 * dt
  player.position.y += vy * dt
  if (player.position.y <= floor) {
    player.position.y = floor
    vy = 0
    grounded = true
  } else {
    grounded = false
  }

  const moving = wish.lengthSq() > 0.01 && grounded
  if (moving) {
    const targetYaw = Math.atan2(wish.x, wish.z)
    const delta = Math.atan2(Math.sin(targetYaw - visual.rotation.y), Math.cos(targetYaw - visual.rotation.y))
    visual.rotation.y += delta * Math.min(1, dt * 12)
  }

  const jumpLift = THREE.MathUtils.clamp(player.position.y - floor, 0, 1.2)
  blob.scale.setScalar(THREE.MathUtils.lerp(1, 0.55, jumpLift / 1.2))
  blob.material.opacity = THREE.MathUtils.lerp(0.3, 0.08, jumpLift / 1.2)

  if (mixer && actions.idle && performance.now() >= emoteUntil) {
    let clipName = 'idle'
    if (!grounded && actions.jump) clipName = 'jump'
    else if (moving && running && actions.run) clipName = 'run'
    else if (moving && actions.walk) clipName = 'walk'
    setAnim(clipName)
    const planar = Math.hypot(vel.x, vel.y)
    if (clipName === 'walk') actions.walk.setEffectiveTimeScale(THREE.MathUtils.clamp(planar / 1.25, 0.7, 1.85))
    if (clipName === 'run') actions.run.setEffectiveTimeScale(THREE.MathUtils.clamp(planar / 2.5, 0.8, 1.8))
  }
  if (mixer) mixer.update(dt)

  const nowMs = performance.now()
  const emoteName = nowMs < emoteUntil ? emote : ''
  if (!emoteName && emote) {
    emote = ''
    root.querySelectorAll('[data-emote].on').forEach((button) => button.classList.remove('on'))
  }
  applyEmote(emoteRig, emoteName, nowMs, moving && characterKind !== 'fox')

  const shadowX = Math.round(player.position.x)
  const shadowZ = Math.round(player.position.z)
  sun.position.set(shadowX + 8, 16, shadowZ + 5)
  sun.target.position.set(shadowX, 0, shadowZ)
  sun.target.updateMatrixWorld()

  pivot.copy(player.position)
  pivot.y += EYE
  shoulder.set(0.38, 0.35, 3.05).applyQuaternion(look)
  desiredCam.copy(pivot).add(shoulder)
  rayDir.copy(desiredCam).sub(pivot)
  const dist = rayDir.length()
  if (dist > 0.001) {
    rayDir.multiplyScalar(1 / dist)
    raycaster.set(pivot, rayDir)
    raycaster.far = dist
    const hits = raycaster.intersectObjects(wallMeshes, false)
    if (hits.length > 0) {
      const pull = Math.max(0.7, hits[0].distance - 0.3)
      desiredCam.copy(pivot).addScaledVector(rayDir, pull)
    }
  }
  const useEdge = !!keys.KeyE && !useWas
  useWas = !!keys.KeyE
  const foxHere = Math.abs(player.position.x) < 8.4 && player.position.z > -6.2 && player.position.z < 16.6
  const foxUi = yard.update(dt, player.position, useEdge && foxHere, nowMs)
  const streetUi = street.update(dt, player.position, useEdge && !foxHere, nowMs)
  const questUi = foxHere ? foxUi : streetUi
  if (goalEl) goalEl.textContent = questUi.goal
  if (nearEl) nearEl.textContent = questUi.near
  if (roomEl) roomEl.textContent = `${roomLabel} · ${CHARACTER_NAMES[characterKind]}`

  for (const remote of remotes.values()) {
    remote.group.position.x = THREE.MathUtils.damp(remote.group.position.x, remote.tx ?? remote.group.position.x, 10, dt)
    remote.group.position.y = THREE.MathUtils.damp(remote.group.position.y, remote.ty ?? remote.group.position.y, 10, dt)
    remote.group.position.z = THREE.MathUtils.damp(remote.group.position.z, remote.tz ?? remote.group.position.z, 10, dt)
    remote.group.rotation.y = remote.yaw ?? remote.group.rotation.y
    applyEmote(remote.rig, remote.emote || '', nowMs, !!remote.moving && remote.kind !== 'fox')
    remote.mixer?.update(dt)
  }
  if (socket && socket.readyState === 1 && nowMs - sendAt > 100) {
    sendAt = nowMs
    socket.send(JSON.stringify({
      type: 'state',
      x: player.position.x,
      y: player.position.y,
      z: player.position.z,
      yaw: visual.rotation.y,
      character: characterKind,
      emote: emoteName,
      moving,
    }))
  }

  desiredCam.x = THREE.MathUtils.clamp(desiredCam.x, WORLD.minX, WORLD.maxX)
  desiredCam.y = THREE.MathUtils.clamp(desiredCam.y, 0.55, WORLD.maxCamY)
  desiredCam.z = THREE.MathUtils.clamp(desiredCam.z, WORLD.minZ, WORLD.maxZ)
  const follow = 1 - Math.exp(-14 * dt)
  camPos.lerp(desiredCam, follow)
  camera.position.copy(camPos)
  camera.quaternion.copy(look)
  const fov = running && moving ? 70 : 62
  camera.fov = THREE.MathUtils.damp(camera.fov, fov, 6, dt)
  camera.updateProjectionMatrix()
}

function frame() {
  const dt = Math.min(clock.getDelta(), 0.05)
  update(dt)
  renderer.render(scene, camera)
  raf = requestAnimationFrame(frame)
}

connectRoom()
raf = requestAnimationFrame(frame)
return {
  keys,
  destroy() {
    abort.abort()
    cancelAnimationFrame(raf)
    if (resizeObserver) resizeObserver.disconnect()
    if (socket) {
      socket.onopen = null
      socket.onmessage = null
      socket.onerror = null
      socket.onclose = null
      try { socket.close() } catch { /* already closed */ }
      socket = null
    }
    renderer.dispose()
    renderer.domElement.remove()
  },
}
}
