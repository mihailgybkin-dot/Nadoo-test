import * as THREE from 'three'

const REACH = 1.45

function iconTexture(color, glyph) {
  const canvas = document.createElement('canvas')
  canvas.width = 128
  canvas.height = 128
  const g = canvas.getContext('2d')
  g.fillStyle = '#fff8ee'
  g.fillRect(0, 0, 128, 128)
  g.fillStyle = color
  if (glyph === 'jar') {
    g.fillRect(44, 48, 40, 46)
    g.fillRect(52, 36, 24, 14)
  } else if (glyph === 'feather') {
    g.beginPath()
    g.ellipse(64, 64, 16, 42, 0.4, 0, Math.PI * 2)
    g.fill()
  } else {
    g.beginPath()
    g.arc(64, 64, 28, 0, Math.PI * 2)
    g.fill()
  }
  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  return tex
}

function roadTexture() {
  const canvas = document.createElement('canvas')
  canvas.width = 256
  canvas.height = 256
  const g = canvas.getContext('2d')
  g.fillStyle = '#6d7278'
  g.fillRect(0, 0, 256, 256)
  g.strokeStyle = '#d8d2c4'
  g.lineWidth = 6
  g.setLineDash([28, 22])
  g.beginPath()
  g.moveTo(0, 128)
  g.lineTo(256, 128)
  g.stroke()
  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  tex.wrapS = tex.wrapT = THREE.RepeatWrapping
  tex.repeat.set(12, 1)
  return tex
}

function signTexture(title, color) {
  const canvas = document.createElement('canvas')
  canvas.width = 256
  canvas.height = 96
  const g = canvas.getContext('2d')
  g.fillStyle = color
  g.fillRect(0, 0, 256, 96)
  g.fillStyle = '#fffaf2'
  g.font = 'bold 42px Segoe UI, sans-serif'
  g.textAlign = 'center'
  g.textBaseline = 'middle'
  g.fillText(title, 128, 50)
  const tex = new THREE.CanvasTexture(canvas)
  tex.colorSpace = THREE.SRGBColorSpace
  return tex
}

function createHouse(scene, solids, options) {
  const ox = options.ox
  const root = new THREE.Group()
  root.position.x = ox
  scene.add(root)

  function addBox(w, h, d, x, y, z, material, { solid = true, shadow = false } = {}) {
    const mesh = new THREE.Mesh(new THREE.BoxGeometry(w, h, d), material)
    mesh.position.set(x, y + h / 2, z)
    mesh.castShadow = shadow
    mesh.receiveShadow = true
    root.add(mesh)
    if (solid) {
      solids.push({
        minX: ox + x - w / 2,
        maxX: ox + x + w / 2,
        minY: y,
        maxY: y + h,
        minZ: z - d / 2,
        maxZ: z + d / 2,
      })
    }
    return mesh
  }

  const wall = new THREE.MeshStandardMaterial({ color: options.wall, roughness: 0.9 })
  const floor = new THREE.MeshStandardMaterial({ color: '#c9a56b', roughness: 0.86 })
  const grass = new THREE.MeshStandardMaterial({ color: '#67a84a', roughness: 1 })
  const fence = new THREE.MeshStandardMaterial({ color: '#efe6d4', roughness: 0.8 })
  const wood = new THREE.MeshStandardMaterial({ color: '#8d5b34', roughness: 0.7 })

  addBox(14, 0.16, 11, 0, -0.16, 0, floor, { solid: false })
  addBox(14.2, 3.05, 0.24, 0, 0, -5.5, wall, { shadow: true })
  addBox(0.24, 3.05, 11, -7.05, 0, 0, wall, { shadow: true })
  addBox(0.24, 3.05, 11, 7.05, 0, 0, wall, { shadow: true })
  addBox(6.1, 3.05, 0.24, -4.05, 0, 5.5, wall, { shadow: true })
  addBox(6.1, 3.05, 0.24, 4.05, 0, 5.5, wall, { shadow: true })
  addBox(2, 0.8, 0.24, 0, 2.25, 5.5, wall)
  addBox(14.2, 0.12, 10.4, 0, -0.12, 11, grass, { solid: false })
  addBox(0.2, 1.1, 10.2, -7.05, 0, 11, fence)
  addBox(0.2, 1.1, 10.2, 7.05, 0, 11, fence)
  addBox(5.6, 1.1, 0.2, -4.35, 0, 16.15, fence)
  addBox(5.6, 1.1, 0.2, 4.35, 0, 16.15, fence)
  addBox(2.2, 0.28, 0.9, -2.4, 0, 7.1, wood, { solid: false })

  const windowMat = new THREE.MeshStandardMaterial({
    color: '#b9e4ff',
    emissive: '#9fd4ff',
    emissiveIntensity: 0.35,
    roughness: 0.25,
  })
  const windowPane = new THREE.Mesh(new THREE.PlaneGeometry(1.6, 1.1), windowMat)
  windowPane.position.set(-4.2, 1.7, -5.36)
  root.add(windowPane)

  const sign = new THREE.Mesh(
    new THREE.PlaneGeometry(1.8, 0.68),
    new THREE.MeshBasicMaterial({ map: signTexture(options.title, options.sign) }),
  )
  sign.position.set(0, 2.55, 5.28)
  root.add(sign)

  const order = options.order
  const pieces = order.map((item, index) => {
    const mesh = new THREE.Mesh(
      new THREE.BoxGeometry(0.32, 0.32, 0.08),
      new THREE.MeshStandardMaterial({
        map: iconTexture(item.color, options.glyph),
        emissive: item.color,
        emissiveIntensity: 0.2,
        roughness: 0.55,
      }),
    )
    mesh.position.set(item.x, item.y, item.z)
    root.add(mesh)
    return { ...item, mesh, homeY: item.y }
  })

  const buttons = order.map((item, index) => {
    const x = -1.1 + index * 1.1
    const z = 9.3
    addBox(0.4, 0.28, 0.4, x, 0, z, wood, { solid: false })
    const top = new THREE.Mesh(
      new THREE.BoxGeometry(0.34, 0.34, 0.06),
      new THREE.MeshStandardMaterial({
        map: iconTexture(item.color, options.glyph),
        emissive: item.color,
        emissiveIntensity: 0.08,
      }),
    )
    top.position.set(x, 0.5, z)
    root.add(top)
    return { id: item.id, x, z, top }
  })

  const parcel = new THREE.Mesh(
    new THREE.BoxGeometry(0.34, 0.28, 0.34),
    new THREE.MeshStandardMaterial({ color: options.parcel, roughness: 0.6 }),
  )
  parcel.position.set(0.2, 0.55, -1.2)
  parcel.visible = false
  root.add(parcel)

  const drop = addBox(0.7, 0.34, 0.7, 0, 0, 15.15, new THREE.MeshStandardMaterial({ color: options.drop, roughness: 0.7 }), { solid: false })

  const found = new Set()
  const presses = []
  let delivered = false
  let carrying = false
  let note = ''
  let noteUntil = 0
  let lastProgress = performance.now()

  function worldX(x) {
    return ox + x
  }

  function near(pos, x, z, reach = REACH) {
    return Math.hypot(pos.x - worldX(x), pos.z - z) <= reach
  }

  function stage() {
    if (found.size < 3) return 'find'
    if (presses.length < 3) return 'order'
    if (!delivered) return 'carry'
    return 'done'
  }

  function progress() {
    lastProgress = performance.now()
    note = ''
  }

  return {
    id: options.id,
    title: options.title,
    inside(pos) {
      return Math.abs(pos.x - ox) < 8.4 && pos.z > -6.2 && pos.z < 16.6
    },
    update(dt, pos, pressed, now) {
      const hint = now - lastProgress > 30000
      for (const piece of pieces) {
        if (found.has(piece.id)) continue
        piece.mesh.position.y = piece.homeY + Math.sin(now * 0.003 + piece.mesh.position.x) * 0.05
        piece.mesh.rotation.y += dt
        if (hint) piece.mesh.material.emissiveIntensity = 0.45 + Math.sin(now * 0.006) * 0.35
      }
      let step = stage()
      if (pressed && this.inside(pos)) {
        if (step === 'find') {
          for (const piece of pieces) {
            if (found.has(piece.id) || !near(pos, piece.mesh.position.x, piece.mesh.position.z)) continue
            found.add(piece.id)
            piece.mesh.visible = false
            progress()
            break
          }
        } else if (step === 'order') {
          let best = null
          let bestD = 1.15
          for (const button of buttons) {
            const dist = Math.hypot(pos.x - worldX(button.x), pos.z - button.z)
            if (dist <= bestD) {
              bestD = dist
              best = button
            }
          }
          if (best) {
            const expected = order[presses.length].id
            if (best.id === expected) {
              presses.push(best.id)
              best.top.material.emissiveIntensity = 0.9
              if (presses.length === 3) parcel.visible = true
              progress()
            } else {
              presses.length = 0
              for (const button of buttons) button.top.material.emissiveIntensity = 0.08
              note = 'Порядок сбился. Нажми снова, как на табличках.'
              noteUntil = now + 2600
            }
          }
        } else if (step === 'carry') {
          if (!carrying && near(pos, parcel.position.x, parcel.position.z)) {
            carrying = true
            parcel.visible = false
            progress()
          } else if (carrying && near(pos, drop.position.x, drop.position.z, 1.7)) {
            carrying = false
            delivered = true
            parcel.visible = true
            parcel.position.set(drop.position.x, 0.7, drop.position.z)
            progress()
          }
        }
      }
      step = stage()
      const names = {
        find: options.findText,
        order: options.orderText,
        carry: carrying ? options.dropText : options.takeText,
        done: options.doneText,
      }
      const prompt =
        step === 'find' && pieces.some((piece) => !found.has(piece.id) && near(pos, piece.mesh.position.x, piece.mesh.position.z))
          ? 'E — взять'
          : step === 'order' && buttons.some((button) => near(pos, button.x, button.z, 1.15))
            ? 'E — нажать'
            : step === 'carry' && !carrying && near(pos, parcel.position.x, parcel.position.z)
              ? 'E — взять'
              : step === 'carry' && carrying && near(pos, drop.position.x, drop.position.z, 1.7)
                ? 'E — положить'
                : ''
      const extra = note && now < noteUntil ? note : hint && this.inside(pos) ? 'Подсказка: ищи мягкое свечение.' : ''
      return {
        goal: `${options.title}. ${names[step]}`,
        near: [prompt, extra].filter(Boolean).join(' '),
        done: step === 'done',
        step,
      }
    },
  }
}

export function setupStreet(scene, solids) {
  const road = new THREE.Mesh(
    new THREE.BoxGeometry(68, 0.06, 3.4),
    new THREE.MeshStandardMaterial({ map: roadTexture(), roughness: 0.95 }),
  )
  road.position.set(0, 0.02, 18.7)
  road.receiveShadow = true
  scene.add(road)

  const pathMat = new THREE.MeshStandardMaterial({ color: '#d7c3a0', roughness: 0.92 })
  for (const x of [-24, 0, 24]) {
    const path = new THREE.Mesh(new THREE.BoxGeometry(1.8, 0.05, 2.6), pathMat)
    path.position.set(x, 0.03, 17.2)
    path.receiveShadow = true
    scene.add(path)
  }

  const bear = createHouse(scene, solids, {
    ox: 24,
    id: 'bear',
    title: 'Дом миши',
    wall: '#e7d3b0',
    sign: '#8a5a32',
    glyph: 'jar',
    parcel: '#e0a030',
    drop: '#c47a3a',
    order: [
      { id: 'honey', color: '#e0a106', x: -2.2, y: 0.55, z: -1.1 },
      { id: 'berry', color: '#d23b4a', x: -5.2, y: 1.15, z: 1.4 },
      { id: 'fish', color: '#3d7ec4', x: -4.4, y: 0.55, z: 4.2 },
    ],
    findText: 'Шаг 1 из 3. Найди мёд, ягоду и рыбку.',
    orderText: 'Шаг 2 из 3. На лужайке нажми их по порядку: мёд, ягода, рыбка.',
    takeText: 'Шаг 3 из 3. Возьми горшок в доме.',
    dropText: 'Шаг 3 из 3. Поставь горшок у калитки.',
    doneText: 'Готово. Можно идти в следующий дом.',
  })

  const eagle = createHouse(scene, solids, {
    ox: -24,
    id: 'eagle',
    title: 'Дом орла',
    wall: '#d5e4ef',
    sign: '#2d6f8a',
    glyph: 'feather',
    parcel: '#f4f1ea',
    drop: '#3d6f8a',
    order: [
      { id: 'white', color: '#f7f4ee', x: 1.6, y: 0.55, z: -1.4 },
      { id: 'blue', color: '#3d8fd4', x: 4.8, y: 1.15, z: 0.4 },
      { id: 'gold', color: '#e2b33a', x: 2.2, y: 0.55, z: 7.4 },
    ],
    findText: 'Шаг 1 из 3. Найди белое, синее и золотое перо.',
    orderText: 'Шаг 2 из 3. На лужайке нажми перья: белое, синее, золотое.',
    takeText: 'Шаг 3 из 3. Возьми письмо со стола.',
    dropText: 'Шаг 3 из 3. Положи письмо в ящик у калитки.',
    doneText: 'Готово. Можно идти в следующий дом.',
  })

  return {
    update(dt, pos, pressed, now) {
      const homes = [bear, eagle]
      const here = homes.find((home) => home.inside(pos))
      const reports = homes.map((home) => home.update(dt, pos, pressed && here === home, now))
      if (!here) {
        return {
          goal: 'Улица. Прямо дом лисы, направо дом миши, налево дом орла.',
          near: reports.map((report, index) => `${homes[index].title}: ${report.done ? 'готово' : 'ещё идёт'}`).join(' · '),
        }
      }
      return reports[homes.indexOf(here)]
    },
  }
}
