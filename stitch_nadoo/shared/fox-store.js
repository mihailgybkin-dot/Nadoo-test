/** Состояние лисички и Nadliks (localStorage) */
export const FOX_STORAGE = {
  EQUIPPED: 'nadoo_fox_equipped_skin',
  OWNED: 'nadoo_fox_owned_skins',
  NADLIKS: 'nadoo_nadliks',
};

export const FOX_SKINS = [
  {
    id: 'none',
    name: 'Базовый',
    price: 0,
    model: null,
    description: 'Стандартный образ Cyber Hopper',
  },
  {
    id: 'glasses',
    name: 'Очки Nexus',
    price: 200,
    model: 'skin-glasses.glb',
    description: 'Кибер-очки с неоновой подсветкой',
  },
];

export function getNadliks() {
  const raw = localStorage.getItem(FOX_STORAGE.NADLIKS);
  if (raw === null) {
    localStorage.setItem(FOX_STORAGE.NADLIKS, '450');
    return 450;
  }
  return Math.max(0, parseInt(raw, 10) || 0);
}

export function setNadliks(value) {
  const v = Math.max(0, Math.floor(value));
  localStorage.setItem(FOX_STORAGE.NADLIKS, String(v));
  window.dispatchEvent(new CustomEvent('nadoo-nadliks-change', { detail: { nadliks: v } }));
  return v;
}

export function getOwnedSkins() {
  try {
    const list = JSON.parse(localStorage.getItem(FOX_STORAGE.OWNED) || '[]');
    return Array.isArray(list) ? list : [];
  } catch {
    return [];
  }
}

export function ownsSkin(skinId) {
  if (!skinId || skinId === 'none') return true;
  return getOwnedSkins().includes(skinId);
}

export function addOwnedSkin(skinId) {
  const owned = getOwnedSkins();
  if (!owned.includes(skinId)) {
    owned.push(skinId);
    localStorage.setItem(FOX_STORAGE.OWNED, JSON.stringify(owned));
  }
}

export function getEquippedSkin() {
  return localStorage.getItem(FOX_STORAGE.EQUIPPED) || 'none';
}

export function setEquippedSkin(skinId) {
  const id = skinId || 'none';
  if (id !== 'none' && !ownsSkin(id)) return { ok: false, error: 'not_owned' };
  localStorage.setItem(FOX_STORAGE.EQUIPPED, id);
  window.dispatchEvent(new CustomEvent('nadoo-skin-change', { detail: { skinId: id } }));
  return { ok: true, skinId: id };
}

export function getSkinConfig(skinId) {
  return FOX_SKINS.find((s) => s.id === skinId) || FOX_SKINS[0];
}

/** Покупка и автоматическое надевание */
export function buyAndEquipSkin(skinId) {
  const skin = getSkinConfig(skinId);
  if (!skin || skin.id === 'none') return { ok: false, error: 'invalid' };
  if (ownsSkin(skinId)) return setEquippedSkin(skinId);

  const balance = getNadliks();
  if (balance < skin.price) return { ok: false, error: 'insufficient_funds' };

  setNadliks(balance - skin.price);
  addOwnedSkin(skinId);
  return setEquippedSkin(skinId);
}
