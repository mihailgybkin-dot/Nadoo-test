import * as THREE from 'three'

/** Собираем uuid геометрий тела базовой лисички. */
export function collectGeometryIds(root: THREE.Object3D): Set<string> {
  const ids = new Set<string>()
  root.traverse((node) => {
    const mesh = node as THREE.Mesh
    if (mesh.isMesh && mesh.geometry) {
      ids.add(mesh.geometry.uuid)
    }
  })
  return ids
}

/** Меши из Blender-сборки, которых нет в базе (аксессуар). */
export function extractAccessoryMeshes(
  baseScene: THREE.Object3D,
  outfitScene: THREE.Object3D,
  hint?: string,
): THREE.Object3D[] {
  const baseGeo = collectGeometryIds(baseScene)
  const baseBounds = collectMeshBounds(baseScene)
  const extras: THREE.Object3D[] = []
  const hintTokens = accessoryNameHints(hint)

  baseScene.updateMatrixWorld(true)
  outfitScene.updateMatrixWorld(true)
  let matchedByName = 0
  outfitScene.traverse((node) => {
    const mesh = node as THREE.Mesh
    if (!mesh.isMesh || !mesh.geometry) return

    const isNewGeo = !baseGeo.has(mesh.geometry.uuid)
    const name = (mesh.name || '').toLowerCase()
    const nameMatch = hintTokens.some((t) => name.includes(t))

    // В Blender-GLB "лисичка + аксессуар" геометрии тела могут отличаться от базовой лисички,
    // и тогда isNewGeo=true для ВСЕГО тела → добавляем копию корпуса и получаем артефакты (z-fighting).
    // Поэтому если есть hint (код аксессуара), стараемся добавлять меши по имени.
    // Но если в GLB имена мешей "Object_123" и т.п., делаем fallback: берем только "новые" меши,
    // которые не похожи на базовый меш тела (чтобы не подмешать тело).
    if (hintTokens.length > 0) {
      if (!nameMatch) {
        if (!isNewGeo) return
        if (isSimilarToBaseMesh(mesh, baseBounds)) return
      } else {
        matchedByName += 1
      }
    } else {
      if (!isNewGeo) return
    }

    const clone = mesh.clone(true)
    clone.castShadow = false
    clone.receiveShadow = false
    clone.frustumCulled = false

    const worldPos = new THREE.Vector3()
    const worldQuat = new THREE.Quaternion()
    const worldScale = new THREE.Vector3()
    mesh.getWorldPosition(worldPos)
    mesh.getWorldQuaternion(worldQuat)
    mesh.getWorldScale(worldScale)
    clone.position.copy(worldPos)
    clone.quaternion.copy(worldQuat)
    clone.scale.copy(worldScale)

    extras.push(clone)
  })

  // Если нашли хоть один меш по имени — оставляем только их (fallback может всё равно тянуть лишнее).
  if (hintTokens.length > 0 && matchedByName > 0) {
    return extras.filter((m) => hintTokens.some((t) => (m.name || '').toLowerCase().includes(t)))
  }

  return extras
}

/** Если hint/геометрия не сработали — берём меши из outfit, не совпадающие с базой по размеру/позиции. */
export function extractAccessoryMeshesFallback(
  baseScene: THREE.Object3D,
  outfitScene: THREE.Object3D,
  hint?: string,
): THREE.Object3D[] {
  const primary = extractAccessoryMeshes(baseScene, outfitScene, hint)
  if (primary.length > 0) return primary

  const baseBounds = collectMeshBounds(baseScene)
  const extras: THREE.Object3D[] = []
  const hintTokens = accessoryNameHints(hint)

  baseScene.updateMatrixWorld(true)
  outfitScene.updateMatrixWorld(true)
  outfitScene.traverse((node) => {
    const mesh = node as THREE.Mesh
    if (!mesh.isMesh || !mesh.geometry) return
    if (isSimilarToBaseMesh(mesh, baseBounds)) return

    const name = (mesh.name || '').toLowerCase()
    if (hintTokens.length > 0 && !hintTokens.some((t) => name.includes(t))) {
      const box = new THREE.Box3().setFromObject(mesh)
      const size = box.getSize(new THREE.Vector3())
      const maxDim = Math.max(size.x, size.y, size.z)
      if (maxDim < 0.08) return
    }

    const clone = mesh.clone(true)
    clone.castShadow = false
    clone.receiveShadow = false
    clone.frustumCulled = false

    const worldPos = new THREE.Vector3()
    const worldQuat = new THREE.Quaternion()
    const worldScale = new THREE.Vector3()
    mesh.getWorldPosition(worldPos)
    mesh.getWorldQuaternion(worldQuat)
    mesh.getWorldScale(worldScale)
    clone.position.copy(worldPos)
    clone.quaternion.copy(worldQuat)
    clone.scale.copy(worldScale)

    extras.push(clone)
  })

  if (hintTokens.length > 0) {
    const byName = extras.filter((m) => hintTokens.some((t) => (m.name || '').toLowerCase().includes(t)))
    if (byName.length > 0) return byName
  }

  return extras
}

type MeshBounds = {
  center: THREE.Vector3
  size: THREE.Vector3
}

function collectMeshBounds(root: THREE.Object3D): MeshBounds[] {
  const bounds: MeshBounds[] = []
  root.updateMatrixWorld(true)
  root.traverse((node) => {
    const mesh = node as THREE.Mesh
    if (!mesh.isMesh || !mesh.geometry) return
    const box = new THREE.Box3().setFromObject(mesh)
    bounds.push({
      center: box.getCenter(new THREE.Vector3()),
      size: box.getSize(new THREE.Vector3()),
    })
  })
  return bounds
}

function isSimilarToBaseMesh(mesh: THREE.Mesh, baseBounds: MeshBounds[]): boolean {
  const box = new THREE.Box3().setFromObject(mesh)
  const center = box.getCenter(new THREE.Vector3())
  const size = box.getSize(new THREE.Vector3())
  return baseBounds.some((base) => {
    const maxDim = Math.max(base.size.x, base.size.y, base.size.z, 1e-6)
    const sizeDelta = size.distanceTo(base.size) / maxDim
    const centerDelta = center.distanceTo(base.center) / maxDim
    return sizeDelta < 0.03 && centerDelta < 0.03
  })
}

function accessoryNameHints(hint?: string): string[] {
  if (!hint) return []
  const h = hint.trim().toLowerCase()
  if (h === 'fox_nexus_visor') return ['visor', 'glasses', 'очки', 'nexus', 'spectacle']
  if (h === 'fox_neon_mask') return ['mask', 'маск', 'gas', 'respirator', 'pulse']
  if (h === 'fox_neural_crown') return ['crown', 'корон', 'ring', 'nexus', 'halo', 'corona']
  if (h === 'fox_cyber_wings') return ['wing', 'крыл', 'cyber']
  if (h === 'fox_neon_helmet') return ['helmet', 'шлем', 'visor', 'headwear', 'fox_helmet']
  if (h === 'fox_pulse_blade') return ['sword', 'меч', 'blade', 'pulse', 'hilt', 'weapon']
  if (h === 'fox_circuit_backpack') return ['backpack', 'рюкз', 'quit', 'pack', 'circuit', 'neuro']

  // Bear (Миша)
  if (h === 'bear_neon_mask') return ['mask', 'маск', 'respirator', 'gas', 'pulse']
  if (h === 'bear_aurora_helmet') return ['helmet', 'шлем', 'aurora']
  if (h === 'bear_flux_backpack') return ['backpack', 'рюкз', 'pack', 'flux']
  if (h === 'bear_neon_warhammer') return ['hammer', 'молот', 'warhammer', 'plasma']

  // Eagle
  if (h === 'eagle_cosmic_visor') return ['visor', 'glasses', 'очки', 'goggle', 'aviator']
  if (h === 'eagle_hawk_helmet') return ['helmet', 'шлем', 'hawk']
  if (h === 'eagle_neon_exosuit') return ['suit', 'armor', 'брон', 'защит', 'exo', 'exosuit', 'harness']
  if (h === 'eagle_arc_harvester') return ['harvest', 'scythe', 'жатв', 'arc', 'наклюв', 'beak']
  return []
}

function applyTextureColorSpace(tex: THREE.Texture | null | undefined) {
  if (!tex) return
  tex.colorSpace = THREE.SRGBColorSpace
  tex.needsUpdate = true
}

/** Клонируем материалы и выставляем colorSpace — иначе текстуры GLB серые/не грузятся в r160+. */
function cloneMeshMaterials(mesh: THREE.Mesh) {
  const mats = Array.isArray(mesh.material) ? mesh.material : [mesh.material]
  const next = mats.filter(Boolean).map((mat) => {
    const copy = mat.clone()
    if (copy instanceof THREE.MeshStandardMaterial || copy instanceof THREE.MeshPhysicalMaterial) {
      // sRGB только для "цветовых" карт. Остальные должны остаться в линейном пространстве,
      // иначе материалы выглядят "ломано" / мыльно / с неверным освещением.
      applyTextureColorSpace(copy.map)
      applyTextureColorSpace(copy.emissiveMap)
      copy.needsUpdate = true
    }
    return copy
  })
  if (next.length === 1) mesh.material = next[0]!
  else if (next.length > 1) mesh.material = next
}

export function prepareSceneMeshes(root: THREE.Object3D) {
  root.traverse((node) => {
    const mesh = node as THREE.Mesh
    if (!mesh.isMesh) return
    mesh.castShadow = false
    mesh.receiveShadow = false
    mesh.frustumCulled = false
    cloneMeshMaterials(mesh)
  })
}

export function frameObject(root: THREE.Object3D, targetHeight = 2.05) {
  const box = new THREE.Box3().setFromObject(root)
  const size = box.getSize(new THREE.Vector3())
  if (size.y < 1e-6) return
  const center = box.getCenter(new THREE.Vector3())
  root.position.set(-center.x, -box.min.y, -center.z)
  root.scale.setScalar(targetHeight / size.y)
}

/**
 * Масштаб как у базового героя (не по высоте bbox с аксессуаром).
 * Иначе шлем/крылья раздувают габарит → тело сжимается, аксессуар выглядит гигантским.
 */
export function frameObjectToBaseScale(
  root: THREE.Object3D,
  baseSource: THREE.Object3D,
  targetHeight = 2.05,
) {
  const baseProbe = baseSource.clone(true)
  baseProbe.position.set(0, 0, 0)
  baseProbe.rotation.set(0, 0, 0)
  baseProbe.scale.set(1, 1, 1)
  baseProbe.updateMatrixWorld(true)
  const baseBox = new THREE.Box3().setFromObject(baseProbe)
  const baseSize = baseBox.getSize(new THREE.Vector3())
  if (baseSize.y < 1e-6) {
    frameObject(root, targetHeight)
    return
  }
  const scale = targetHeight / baseSize.y

  root.position.set(0, 0, 0)
  root.rotation.set(0, 0, 0)
  root.scale.set(1, 1, 1)
  root.updateMatrixWorld(true)
  const box = new THREE.Box3().setFromObject(root)
  const center = box.getCenter(new THREE.Vector3())
  root.position.set(-center.x, -box.min.y, -center.z)
  root.scale.setScalar(scale)
}
