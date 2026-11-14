import * as THREE from 'three'

export const WORLD = {
  minX: -36,
  maxX: 36,
  minZ: -5.15,
  maxZ: 26,
  maxCamY: 3.6,
}

const REACH = 1.45
const ORDER = ['leaf', 'sun', 'shell']
const LANTERN_ORDER = ['yellow', 'green', 'pink']
const PICNIC = ['plate', 'apple', 'cup']

function iconTexture(kind) {
  const canvas = document.createElement('canvas')
  canvas.width = 128
  canvas.height = 128
  const g = canvas.getContext('2d')
  g.fillStyle = '#fff8ee'
  g.fillRect(0, 0, 128, 128)
  if (kind === 'leaf') {
    g.fillStyle = '#2f9a45'
    g.beginPath()
    g.ellipse(64, 68, 28, 40, -0.5, 0, Math.PI * 2)
    g.fill()
    g.strokeStyle = '#1d6b30'
    g.lineWidth = 4
    g.beginPath()
    g.moveTo(52, 96)
    g.lineTo(78, 40)
    g.stroke()
  } else if (kind === 'sun') {
    g.fillStyle = '#f2b000'
    g.beginPath()
    g.arc(64, 64, 24, 0, Math.PI * 2)
    g.fill()
    g.strokeStyle = '#f2b000'
    g.lineWidth = 6
    for (let i = 0; i < 8; i += 1) {
      const a = (i / 8) * Math.PI * 2
      g.beginPath()
      g.moveTo(64 + Math.cos(a) * 32, 64 + Math.sin(a) * 32)
      g.lineTo(64 + Math.cos(a) * 46, 64 + Math.sin(a) * 46)
      g.stroke()
    }
  } else if (kind === 'shell') {
    g.strokeStyle = '#e07a3d'
    g.lineWidth = 5
    g.beginPath()
    g.arc(64, 78, 32, Math.PI, 0)
    g.stroke()
    g.beginPath()
    g.arc(64, 78, 20, Math.PI, 0)
    g.stroke()
    g.beginPath()
    g.arc(64, 78, 10, Math.PI, 0)
    g.stroke()
  } else if (kind === 'yellow' || kind === 'green' || kind === 'pink') {
    const colors = { yellow: '#f2c014', green: '#3cba6b', pink: '#ef6ea8' }
    g.fillStyle = colors[kind]
    g.beginPath()
    g.arc(64, 64, 36, 0, Math.PI * 2)
    g.fill()
  }
  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  return tex
}

function grassTexture() {
  const canvas = document.createElement('canvas')
  canvas.width = 256
  canvas.height = 256
  const g = canvas.getContext('2d')
  g.fillStyle = '#67a84a'
  g.fillRect(0, 0, 256, 256)
  for (let i = 0; i < 700; i += 1) {
    g.fillStyle = i % 2 ? '#7cbc58' : '#4e8f38'
    g.fillRect(Math.random() * 256, Math.random() * 256, 2, 5)
  }
  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping
  tex.repeat.set(6, 6)
  return tex
}

export function setupYard(scene, solids, visual) {
  const carry = new THREE.Group()
  carry.position.set(0, 1.05, 0.62)
  visual.add(carry)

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

  const wallMat = new THREE.MeshStandardMaterial({ color: '#f3e6d4', roughness: 0.92 })
  const fenceMat = new THREE.MeshStandardMaterial({ color: '#efe6d4', roughness: 0.8 })
  const woodMat = new THREE.MeshStandardMaterial({ color: '#8d5b34', roughness: 0.7 })
  const grassMat = new THREE.MeshStandardMaterial({ map: grassTexture(), roughness: 1 })
  const sandMat = new THREE.MeshStandardMaterial({ color: '#e4c98a', roughness: 0.95 })
  const rimMat = new THREE.MeshStandardMaterial({ color: '#d7efe8', roughness: 0.45 })
  const waterMat = new THREE.MeshStandardMaterial({
    color: '#c6ad78',
    transparent: true,
    opacity: 0.88,
    roughness: 0.15,
  })
  const invisible = new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false })

  const doorZ = 5.5
  const doorHalf = 0.95
  const houseEdge = 7.14
  addBox(houseEdge - doorHalf, 3.15, 0.28, -(houseEdge + doorHalf) / 2, 0, doorZ, wallMat)
  addBox(houseEdge - doorHalf, 3.15, 0.28, (houseEdge + doorHalf) / 2, 0, doorZ, wallMat)
  addBox(doorHalf * 2, 0.85, 0.28, 0, 2.3, doorZ, wallMat)
  addBox(2.2, 0.04, 1.1, 0, 0.01, 5.15, new THREE.MeshStandardMaterial({ color: '#c4554a', roughness: 0.8 }), {
    solid: false,
    shadow: false,
  })

  addBox(14.3, 0.16, 11.2, 0, -0.16, 10.9, grassMat, { solid: false })
  addBox(0.22, 1.15, 10.6, -7.05, 0, 10.9, fenceMat)
  addBox(0.22, 1.15, 10.6, 7.05, 0, 10.9, fenceMat)
  addBox(5.6, 1.15, 0.22, -4.35, 0, 16.15, fenceMat)
  addBox(5.6, 1.15, 0.22, 4.35, 0, 16.15, fenceMat)
  addBox(1.6, 0.04, 4.2, 0, 0.02, 7.7, new THREE.MeshStandardMaterial({ color: '#d7c3a0', roughness: 0.9 }), {
    solid: false,
    shadow: false,
  })

  const pool = { x: 1.35, z: 11.55, w: 4.1, d: 2.5 }
  addBox(pool.w + 0.7, 0.08, pool.d + 0.7, pool.x, 0, pool.z, sandMat, { solid: false, shadow: false })
  addBox(pool.w + 0.55, 0.42, 0.28, pool.x, 0, pool.z - pool.d / 2 - 0.1, rimMat)
  addBox(pool.w + 0.55, 0.42, 0.28, pool.x, 0, pool.z + pool.d / 2 + 0.1, rimMat)
  addBox(0.28, 0.42, pool.d, pool.x - pool.w / 2 - 0.14, 0, pool.z, rimMat)
  addBox(0.28, 0.42, pool.d, pool.x + pool.w / 2 + 0.14, 0, pool.z, rimMat)
  addBox(pool.w - 0.15, 1.7, pool.d - 0.15, pool.x, 0, pool.z, invisible, { shadow: false })

  const water = addBox(pool.w - 0.35, 0.18, pool.d - 0.35, pool.x, 0.02, pool.z, waterMat, {
    solid: false,
    shadow: false,
  })
  const fullWater = new THREE.Color('#3eb7e6')

  const ball = new THREE.Mesh(
    new THREE.SphereGeometry(0.22, 20, 16),
    new THREE.MeshStandardMaterial({ color: '#ff4d6a', roughness: 0.4 }),
  )
  ball.position.set(pool.x + 0.4, 0.42, pool.z + 0.55)
  ball.visible = false
  scene.add(ball)
  const rimMark = new THREE.Mesh(
    new THREE.RingGeometry(0.28, 0.4, 20),
    new THREE.MeshBasicMaterial({ color: '#7ee0ff', side: THREE.DoubleSide }),
  )
  rimMark.rotation.x = -Math.PI / 2
  rimMark.position.set(pool.x, 0.06, pool.z - pool.d / 2 - 0.85)
  rimMark.visible = false
  scene.add(rimMark)

  function tokenMesh(kind, x, y, z) {
    const mesh = new THREE.Mesh(
      new THREE.BoxGeometry(0.34, 0.34, 0.08),
      new THREE.MeshStandardMaterial({
        map: iconTexture(kind),
        emissive: '#fff2cc',
        emissiveIntensity: 0.18,
        roughness: 0.55,
      }),
    )
    mesh.position.set(x, y, z)
    scene.add(mesh)
    return mesh
  }

  const pieces = {
    leaf: { mesh: tokenMesh('leaf', -2.35, 0.42, -1.05), home: new THREE.Vector3(-2.35, 0.42, -1.05) },
    sun: { mesh: tokenMesh('sun', -5.35, 1.32, 1.6), home: new THREE.Vector3(-5.35, 1.32, 1.6) },
    shell: { mesh: tokenMesh('shell', -3.15, 0.55, 6.25), home: new THREE.Vector3(-3.15, 0.55, 6.25) },
  }
  pieces.leaf.mesh.rotation.y = 0.4
  pieces.sun.mesh.rotation.y = 0.8

  const frame = new THREE.Group()
  frame.position.set(-2.55, 1.72, 5.28)
  scene.add(frame)
  const frameBack = new THREE.Mesh(
    new THREE.BoxGeometry(1.55, 0.62, 0.06),
    new THREE.MeshStandardMaterial({ color: '#6b4228', roughness: 0.7 }),
  )
  frame.add(frameBack)
  const slots = {}
  ORDER.forEach((kind, index) => {
    const slot = new THREE.Mesh(
      new THREE.PlaneGeometry(0.4, 0.4),
      new THREE.MeshBasicMaterial({ map: iconTexture(kind), transparent: true, opacity: 0.18 }),
    )
    slot.position.set(-0.46 + index * 0.46, 0, 0.05)
    frame.add(slot)
    slots[kind] = slot
  })

  const outdoorBoard = frame.clone()
  outdoorBoard.position.set(pool.x, 1.35, pool.z - pool.d / 2 - 1.35)
  outdoorBoard.rotation.y = Math.PI
  scene.add(outdoorBoard)
  const outdoorSlots = {}
  outdoorBoard.children.forEach((child) => {
    if (child.geometry?.type === 'PlaneGeometry') {
      const index = Math.round((child.position.x + 0.46) / 0.46)
      outdoorSlots[ORDER[index]] = child
    }
  })

  const bed = addBox(2.4, 0.28, 0.9, -2.55, 0, 6.75, new THREE.MeshStandardMaterial({ color: '#6a4a32', roughness: 1 }))
  const flowers = [-3.25, -2.55, -1.85].map((x, index) => {
    const stem = new THREE.Mesh(
      new THREE.CylinderGeometry(0.04, 0.05, 0.38, 8),
      new THREE.MeshStandardMaterial({ color: '#3e7a3a', roughness: 0.7 }),
    )
    stem.position.set(x, 0.46, 6.75)
    scene.add(stem)
    const head = new THREE.Mesh(
      new THREE.SphereGeometry(0.16, 14, 12),
      new THREE.MeshStandardMaterial({ color: '#b7b1a4', emissive: '#fff1c9', emissiveIntensity: 0.05, roughness: 0.5 }),
    )
    head.position.set(x, 0.72, 6.75)
    scene.add(head)
    const colors = ['#ff5d8f', '#ffd23f', '#7c6bff']
    return { head, color: colors[index], watered: false, x, z: 6.75 }
  })

  function pedestal(kind, x, z) {
    const base = addBox(0.42, 0.32, 0.42, x, 0, z, woodMat, { shadow: false })
    const top = tokenMesh(kind, x, 0.5, z)
    top.material.emissiveIntensity = 0.05
    return { kind, x, z, base, top }
  }
  const buttons = [
    pedestal('leaf', pool.x - 1.15, pool.z - pool.d / 2 - 1.15),
    pedestal('sun', pool.x, pool.z - pool.d / 2 - 1.15),
    pedestal('shell', pool.x + 1.15, pool.z - pool.d / 2 - 1.15),
  ]

  const basket = addBox(0.7, 0.38, 0.7, -4.4, 0, 9.4, new THREE.MeshStandardMaterial({ color: '#c47a3a', roughness: 0.75 }))
  const hookPost = addBox(0.16, 1.35, 0.16, 4.55, 0, 10.2, woodMat, { shadow: false })
  const hook = new THREE.Mesh(
    new THREE.TorusGeometry(0.1, 0.025, 8, 14),
    new THREE.MeshStandardMaterial({ color: '#d7d2c8', metalness: 0.4, roughness: 0.35 }),
  )
  hook.position.set(4.55, 1.15, 10.02)
  scene.add(hook)

  const towel = new THREE.Mesh(
    new THREE.BoxGeometry(0.46, 0.08, 0.28),
    new THREE.MeshStandardMaterial({ color: '#4aa3d8', roughness: 0.8 }),
  )
  towel.position.set(-2.3, 0.62, -1.95)
  scene.add(towel)

  const can = new THREE.Mesh(
    new THREE.CylinderGeometry(0.1, 0.12, 0.32, 10),
    new THREE.MeshStandardMaterial({ color: '#3a8f4a', roughness: 0.45 }),
  )
  can.position.set(1.15, 0.28, 6.45)
  can.visible = false
  scene.add(can)

  const lanternColors = { yellow: '#f2c014', green: '#3cba6b', pink: '#ef6ea8' }
  const lanterns = LANTERN_ORDER.map((kind, index) => {
    const z = 8.15 + index * 2.15
    addBox(0.12, 1.05, 0.12, 6.15, 0, z, woodMat, { shadow: false })
    const lamp = new THREE.Mesh(
      new THREE.SphereGeometry(0.16, 14, 12),
      new THREE.MeshStandardMaterial({
        color: lanternColors[kind],
        emissive: lanternColors[kind],
        emissiveIntensity: 0.08,
        roughness: 0.4,
      }),
    )
    lamp.position.set(6.15, 1.12, z)
    scene.add(lamp)
    return { kind, x: 6.15, z, lamp, on: false }
  })
  const plaque = tokenMesh('yellow', 6.35, 1.55, 7.15)
  plaque.material.map = iconRowTexture()
  plaque.material.needsUpdate = true
  plaque.scale.set(2.4, 0.7, 1)

  const blanket = addBox(1.8, 0.04, 1.3, -3.3, 0.02, 13.4, new THREE.MeshStandardMaterial({ color: '#e36b5a', roughness: 0.9 }), {
    solid: false,
    shadow: false,
  })
  const picnicHome = {
    plate: new THREE.Vector3(1.25, 0.68, -1.35),
    apple: new THREE.Vector3(1.55, 0.66, -1.15),
    cup: new THREE.Vector3(1.85, 0.66, -1.5),
  }
  const picnicSlots = {
    plate: new THREE.Vector3(-3.7, 0.2, 13.4),
    apple: new THREE.Vector3(-3.3, 0.24, 13.55),
    cup: new THREE.Vector3(-2.9, 0.22, 13.25),
  }
  const picnicMeshes = {
    plate: new THREE.Mesh(
      new THREE.CylinderGeometry(0.16, 0.16, 0.04, 16),
      new THREE.MeshStandardMaterial({ color: '#f4f1ea', roughness: 0.4 }),
    ),
    apple: new THREE.Mesh(
      new THREE.SphereGeometry(0.11, 14, 12),
      new THREE.MeshStandardMaterial({ color: '#d73838', roughness: 0.45 }),
    ),
    cup: new THREE.Mesh(
      new THREE.CylinderGeometry(0.07, 0.08, 0.16, 12),
      new THREE.MeshStandardMaterial({ color: '#3d74d6', roughness: 0.35 }),
    ),
  }
  for (const id of PICNIC) {
    picnicMeshes[id].position.copy(picnicHome[id])
    scene.add(picnicMeshes[id])
  }

  const star = new THREE.Mesh(
    new THREE.OctahedronGeometry(0.28),
    new THREE.MeshStandardMaterial({ color: '#ffe36b', emissive: '#ffbf1f', emissiveIntensity: 0.8 }),
  )
  star.position.set(-3.3, 1.5, 13.4)
  star.visible = false
  scene.add(star)
  const partyLight = new THREE.PointLight('#ffd27a', 0, 8, 2)
  partyLight.position.set(-3.3, 1.8, 13.4)
  scene.add(partyLight)

  const found = new Set()
  const buttonPresses = []
  const lanternPresses = []
  const picnicDone = new Set()
  let poolFilled = false
  let ballCalled = false
  let ballInBasket = false
  let towelHung = false
  let watered = 0
  let lanternsDone = false
  let carryId = null
  let note = ''
  let noteUntil = 0
  let lastProgress = performance.now()
  let ballFrom = ball.position.clone()
  let ballTo = new THREE.Vector3(pool.x, 0.55, rimMark.position.z + 0.35)
  let ballT = 1

  function iconRowTexture() {
    const canvas = document.createElement('canvas')
    canvas.width = 192
    canvas.height = 64
    const g = canvas.getContext('2d')
    g.fillStyle = '#fff8ee'
    g.fillRect(0, 0, 192, 64)
    const colors = ['#f2c014', '#3cba6b', '#ef6ea8']
    colors.forEach((color, index) => {
      g.fillStyle = color
      g.beginPath()
      g.arc(32 + index * 64, 32, 16, 0, Math.PI * 2)
      g.fill()
    })
    const tex = new THREE.CanvasTexture(canvas)
    tex.colorSpace = THREE.SRGBColorSpace
    return tex
  }

  function stage() {
    if (found.size < 3) return 'picture'
    if (!poolFilled) return 'buttons'
    if (!ballInBasket) return 'ball'
    if (!towelHung) return 'towel'
    if (watered < 3) return 'flowers'
    if (!lanternsDone) return 'lanterns'
    if (picnicDone.size < 3) return 'picnic'
    return 'done'
  }

  function progress() {
    lastProgress = performance.now()
    note = ''
  }

  function say(text, now) {
    note = text
    noteUntil = now + 2600
  }

  function near(pos, x, z, reach = REACH) {
    return Math.hypot(pos.x - x, pos.z - z) <= reach
  }

  function closest(list, pos, reach, point) {
    let best = null
    let bestD = reach
    for (const item of list) {
      const at = point(item)
      const dist = Math.hypot(pos.x - at.x, pos.z - at.z)
      if (dist <= bestD) {
        bestD = dist
        best = item
      }
    }
    return best
  }

  function take(mesh) {
    carry.add(mesh)
    mesh.position.set(0, 0, 0)
    mesh.rotation.set(0, 0, 0)
  }

  function dropTo(mesh, point) {
    scene.add(mesh)
    mesh.position.copy(point)
  }

  function showOnFrame(kind) {
    slots[kind].material.opacity = 1
    slots[kind].material.transparent = false
    if (outdoorSlots[kind]) {
      outdoorSlots[kind].material.opacity = 1
      outdoorSlots[kind].material.transparent = false
    }
    pieces[kind].mesh.visible = false
  }

  function fillPool() {
    poolFilled = true
    ball.visible = true
    ball.position.y = 0.55
    progress()
  }

  function interact(pos, now) {
    const step = stage()

    if (carryId === 'ball' && near(pos, basket.position.x, basket.position.z)) {
      dropTo(ball, new THREE.Vector3(basket.position.x, 0.62, basket.position.z))
      carryId = null
      ballInBasket = true
      progress()
      return
    }
    if (carryId === 'towel' && near(pos, hook.position.x, hook.position.z, 1.7)) {
      dropTo(towel, new THREE.Vector3(hook.position.x, 0.95, hook.position.z + 0.12))
      towel.scale.set(0.7, 2.2, 0.7)
      carryId = null
      towelHung = true
      can.visible = true
      progress()
      return
    }
    if (PICNIC.includes(carryId) && near(pos, blanket.position.x, blanket.position.z, 1.8)) {
      dropTo(picnicMeshes[carryId], picnicSlots[carryId])
      picnicDone.add(carryId)
      carryId = null
      progress()
      return
    }
    if (carryId === 'can') {
      const flower = closest(
        flowers.filter((item) => !item.watered),
        pos,
        1.2,
        (item) => item,
      )
      if (!flower) {
        say('Подойди к серому цветку с лейкой.', now)
        return
      }
      flower.watered = true
      flower.head.material.color.set(flower.color)
      flower.head.material.emissive.set(flower.color)
      flower.head.material.emissiveIntensity = 0.25
      watered += 1
      if (watered >= 3) {
        dropTo(can, new THREE.Vector3(-2.55, 0.2, 7.15))
        carryId = null
      }
      progress()
      return
    }
    if (carryId) {
      say('Сначала отнеси то, что уже в лапах.', now)
      return
    }

    if (step === 'picture') {
      for (const kind of ORDER) {
        if (found.has(kind)) continue
        const mesh = pieces[kind].mesh
        if (!near(pos, mesh.position.x, mesh.position.z)) continue
        found.add(kind)
        showOnFrame(kind)
        progress()
        return
      }
    }

    if (step === 'buttons') {
      const button = closest(buttons, pos, 1.15, (item) => item)
      if (button) {
        const expected = ORDER[buttonPresses.length]
        if (button.kind === expected) {
          buttonPresses.push(button.kind)
          button.top.material.emissiveIntensity = 0.85
          if (buttonPresses.length === ORDER.length) fillPool()
          else progress()
        } else {
          buttonPresses.length = 0
          for (const item of buttons) item.top.material.emissiveIntensity = 0.05
          say('Кнопки погасли. Посмотри на картинку и нажми снова.', now)
        }
        return
      }
    }

    if (step === 'ball') {
      if (!ballCalled && near(pos, rimMark.position.x, rimMark.position.z)) {
        ballCalled = true
        ballFrom.copy(ball.position)
        ballT = 0
        progress()
        return
      }
      if (ballCalled && ballT >= 1 && near(pos, ball.position.x, ball.position.z)) {
        carryId = 'ball'
        take(ball)
        progress()
        return
      }
    }

    if (step === 'towel' && near(pos, towel.position.x, towel.position.z, 1.6)) {
      carryId = 'towel'
      take(towel)
      towel.scale.set(1, 1, 1)
      progress()
      return
    }

    if (step === 'flowers' && can.visible && near(pos, can.position.x, can.position.z)) {
      carryId = 'can'
      take(can)
      progress()
      return
    }

    if (step === 'lanterns') {
      const lantern = closest(lanterns, pos, 1.2, (item) => item)
      if (lantern) {
        const expected = LANTERN_ORDER[lanternPresses.length]
        if (lantern.kind === expected) {
          lanternPresses.push(lantern.kind)
          lantern.on = true
          lantern.lamp.material.emissiveIntensity = 0.9
          if (lanternPresses.length === LANTERN_ORDER.length) lanternsDone = true
          progress()
        } else {
          lanternPresses.length = 0
          for (const item of lanterns) {
            item.on = false
            item.lamp.material.emissiveIntensity = 0.08
          }
          say('Фонарики погасли. Порядок на табличке: жёлтый, зелёный, розовый.', now)
        }
        return
      }
    }

    if (step === 'picnic') {
      const id = closest(
        PICNIC.filter((item) => !picnicDone.has(item)),
        pos,
        1.3,
        (item) => picnicMeshes[item].position,
      )
      if (id) {
        carryId = id
        take(picnicMeshes[id])
        progress()
      }
    }
  }

  function hintTargets() {
    const step = stage()
    if (step === 'picture') return ORDER.filter((kind) => !found.has(kind)).map((kind) => pieces[kind].mesh)
    if (step === 'buttons') {
      const next = buttons.find((button) => button.kind === ORDER[buttonPresses.length])
      return next ? [next.top] : buttons.map((button) => button.top)
    }
    if (step === 'ball') return ballCalled ? [ball] : [rimMark]
    if (step === 'towel') return carryId === 'towel' ? [hook] : [towel]
    if (step === 'flowers') return carryId === 'can' ? flowers.filter((flower) => !flower.watered).map((flower) => flower.head) : [can]
    if (step === 'lanterns') {
      const next = lanterns.find((lantern) => lantern.kind === LANTERN_ORDER[lanternPresses.length])
      return next ? [next.lamp] : lanterns.map((lantern) => lantern.lamp)
    }
    if (step === 'picnic') {
      if (carryId) return [blanket]
      return PICNIC.filter((id) => !picnicDone.has(id)).map((id) => picnicMeshes[id])
    }
    return [star]
  }

  function goal() {
    const step = stage()
    const titles = {
      picture: 'Шаг 1 из 6. Найди листик, солнышко и ракушку и подойди к ним.',
      buttons: 'Шаг 1 из 6. У бассейна нажми кнопки как на картинке: листик, солнышко, ракушка.',
      ball: ballCalled ? 'Шаг 2 из 6. Возьми мяч и отнеси его в оранжевую корзину.' : 'Шаг 2 из 6. Подойди к голубому кругу у бассейна и позови мяч.',
      towel: carryId === 'towel' ? 'Шаг 3 из 6. Повесь полотенце на крючок у бассейна.' : 'Шаг 3 из 6. Возьми синее полотенце с дивана.',
      flowers: carryId === 'can' ? `Шаг 4 из 6. Полей серые цветы на клумбе. Осталось ${3 - watered}.` : 'Шаг 4 из 6. Возьми зелёную лейку у двери.',
      lanterns: 'Шаг 5 из 6. Зажги фонарики по табличке: жёлтый, зелёный, розовый.',
      picnic: carryId ? 'Шаг 6 из 6. Поставь это на красный плед во дворе.' : 'Шаг 6 из 6. Перенеси тарелку, яблоко и стакан со стола на плед.',
      done: 'Праздник готов. Можно бегать по двору и прыгать.',
    }
    return titles[step]
  }

  function nearestPrompt(pos) {
    const step = stage()
    if (carryId === 'ball' && near(pos, basket.position.x, basket.position.z)) return 'E — положить мяч в корзину'
    if (carryId === 'towel' && near(pos, hook.position.x, hook.position.z, 1.7)) return 'E — повесить полотенце'
    if (PICNIC.includes(carryId) && near(pos, blanket.position.x, blanket.position.z, 1.8)) return 'E — поставить на плед'
    if (step === 'picture') {
      for (const kind of ORDER) {
        if (found.has(kind)) continue
        const mesh = pieces[kind].mesh
        if (near(pos, mesh.position.x, mesh.position.z)) {
          const names = { leaf: 'листик', sun: 'солнышко', shell: 'ракушку' }
          return `E — взять ${names[kind]}`
        }
      }
    }
    if (step === 'buttons' && buttons.some((button) => near(pos, button.x, button.z, 1.15))) return 'E — нажать кнопку'
    if (step === 'ball' && !ballCalled && near(pos, rimMark.position.x, rimMark.position.z)) return 'E — позвать мяч'
    if (step === 'ball' && ballCalled && ballT >= 1 && near(pos, ball.position.x, ball.position.z)) return 'E — взять мяч'
    if (step === 'towel' && near(pos, towel.position.x, towel.position.z, 1.6)) return 'E — взять полотенце'
    if (step === 'flowers' && !carryId && near(pos, can.position.x, can.position.z)) return 'E — взять лейку'
    if (step === 'flowers' && carryId === 'can' && flowers.some((flower) => !flower.watered && near(pos, flower.x, flower.z, 1.2))) return 'E — полить цветок'
    if (step === 'lanterns' && lanterns.some((lantern) => near(pos, lantern.x, lantern.z, 1.2))) return 'E — зажечь фонарик'
    if (step === 'picnic') {
      for (const id of PICNIC) {
        if (picnicDone.has(id)) continue
        const mesh = picnicMeshes[id]
        if (near(pos, mesh.position.x, mesh.position.z, 1.3)) return 'E — взять со стола'
      }
    }
    return ''
  }

  return {
    interact,
    update(dt, pos, pressed, now) {
      const hint = now - lastProgress > 30000
      for (const mesh of hintTargets()) {
        const mat = mesh.material
        if (!mat?.emissive) continue
        if (mesh.userData.baseGlow == null) mesh.userData.baseGlow = mat.emissiveIntensity
        mat.emissiveIntensity = hint ? 0.45 + Math.sin(now * 0.006) * 0.4 : mesh.userData.baseGlow
      }
      for (const kind of ORDER) {
        if (found.has(kind)) continue
        const mesh = pieces[kind].mesh
        mesh.position.y = pieces[kind].home.y + Math.sin(now * 0.003 + mesh.position.x) * 0.06
        mesh.rotation.y += dt * 0.8
      }
      if (poolFilled) {
        water.position.y = THREE.MathUtils.damp(water.position.y, 0.5, 2.2, dt)
        water.material.color.lerp(fullWater, 1 - Math.exp(-dt))
        water.material.opacity = THREE.MathUtils.damp(water.material.opacity, 0.78, 2, dt)
      }
      rimMark.visible = stage() === 'ball' && !ballCalled
      if (ballCalled && ballT < 1 && carryId !== 'ball') {
        ballT = Math.min(1, ballT + dt / 1.3)
        ball.position.lerpVectors(ballFrom, ballTo, ballT)
      }
      if (stage() === 'done') {
        star.visible = true
        star.rotation.y += dt
        partyLight.intensity = 6
      }
      if (pressed) interact(pos, now)
      const extra = note && now < noteUntil ? note : hint ? 'Подсказка: ищи то, что мягко светится.' : ''
      return {
        goal: goal(),
        near: [nearestPrompt(pos), extra].filter(Boolean).join(' '),
        stage: stage(),
      }
    },
  }
}
