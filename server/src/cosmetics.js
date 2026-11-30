const { pool } = require('./db');
const { UserError } = require('./errors');
const season = require('./season');

// The shop's catalog. id = model file in the mod (assets/savira/cosmetics/<id>.json) and in the
// launcher. slot: where it is worn; one item per slot. Prices in coins by rarity.
const PRICE = { L: 1200, E: 900, R: 600, U: 350, C: 200 };
const item = (id, name, slot, rarity, extra = {}) => ({ id, name, slot, rarity, price: PRICE[rarity], ...extra });
const CATALOG = [
  item('angel_wings', 'Engelsflügel', 'back', 'L', { featured: true }),
  item('phoenix_wings', 'Phönixflügel', 'back', 'L', { featured: true }),
  item('dragon_wings', 'Drachenflügel', 'back', 'L'),
  item('demon_wings', 'Dämonenflügel', 'back', 'E', { featured: true }),
  item('golden_wings', 'Goldene Flügel', 'back', 'E'),
  item('bluefire_wings', 'Blaufeuer-Flügel', 'back', 'E'),
  item('astronaut_wings', 'Astronauten-Flügel', 'back', 'R'),
  item('butterfly_wings', 'Schmetterlingsflügel', 'back', 'R'),
  item('ocean_wings', 'Ozeanflügel', 'back', 'R'),
  item('purple_wings', 'Lila Flügel', 'back', 'U'),
  item('eagle_wings', 'Adlerflügel', 'back', 'U'),
  item('brown_wings', 'Braune Flügel', 'back', 'C'),
  item('diving_helmet', 'Taucherhelm', 'hat', 'E'),
  item('flight_hat', 'Fliegermütze', 'hat', 'R'),
  item('motorcycle_helmet', 'Motorradhelm', 'hat', 'R'),
  item('military_helmet', 'Militärhelm', 'hat', 'U'),
  item('chicken_hat', 'Hühnerhut', 'hat', 'U'),
  item('pot_hat', 'Topfhut', 'hat', 'C'),
];
const BY_ID = new Map(CATALOG.map(c => [c.id, c]));
// A sale: name, end (the countdown in the shop) and the discount per item. After the end, normal prices.
const SALE = { name: 'Black Week', endsAt: '2026-12-04T23:59:59+01:00', items: { angel_wings: .5, phoenix_wings: .5, demon_wings: .5 } };
const saleOn = () => Date.now() < Date.parse(SALE.endsAt);
/** The catalog with today's prices: price is what it costs now, oldPrice the normal price on sale. */
function catalog() {
  const on = saleOn();
  return CATALOG.map(c => {
    const f = on ? SALE.items[c.id] : undefined;
    return f ? { ...c, price: Math.round(c.price * f / 10) * 10, oldPrice: c.price, discount: Math.round((1 - f) * 100) } : c;
  });
}
const priceOf = id => catalog().find(c => c.id === id)?.price;
const SLOTS = ['back', 'hat'];
const UUID = /^[0-9a-f]{32}$/;

async function equippedOf(uuid) {
  const { rows } = await pool.query('SELECT slot, item FROM equipped WHERE uuid = $1', [uuid]);
  return Object.fromEntries(rows.map(r => [r.slot, r.item]));
}

/** Catalog, what the player owns and wears, and the coins. */
async function state(uuid) {
  const view = await season.view(uuid);
  return { items: catalog(), sale: saleOn() ? { name: SALE.name, endsAt: Date.parse(SALE.endsAt) } : null, owned: view.inventory.cosmetics.filter(id => BY_ID.has(id)), equipped: await equippedOf(uuid), coins: view.coins };
}

async function buy(uuid, id, creator) {
  const entry = BY_ID.get(id);
  if (!entry) throw new UserError('Dieses Item gibt es nicht.', 404);
  const code = typeof creator === 'string' && /^[A-Za-z0-9]{3,16}$/.test(creator) ? creator.toUpperCase() : null;
  await season.buyCosmetic(uuid, entry.id, priceOf(entry.id), code);
  return state(uuid);
}

/** Puts an owned item on (id) or takes the slot off (id null). */
async function equip(uuid, slot, id) {
  if (!SLOTS.includes(slot)) throw new UserError('Unbekannter Slot.');
  if (id == null || id === '') {
    await pool.query('DELETE FROM equipped WHERE uuid = $1 AND slot = $2', [uuid, slot]);
    return state(uuid);
  }
  const entry = BY_ID.get(id);
  if (!entry || entry.slot !== slot) throw new UserError('Dieses Item passt nicht in diesen Slot.');
  const view = await season.view(uuid);
  if (!view.inventory.cosmetics.includes(id)) throw new UserError('Kauf das Item zuerst.', 403);
  await pool.query('INSERT INTO equipped (uuid, slot, item) VALUES ($1, $2, $3) ON CONFLICT (uuid, slot) DO UPDATE SET item = EXCLUDED.item', [uuid, slot, id]);
  return state(uuid);
}

/** What these players wear, for drawing them in game: { uuid: { slot: id } }. */
async function worn(list) {
  const uuids = [...new Set(String(list || '').split(',').map(u => u.replace(/-/g, '').toLowerCase()).filter(u => UUID.test(u)))].slice(0, 200);
  if (!uuids.length) return { worn: {} };
  const { rows } = await pool.query('SELECT uuid, slot, item FROM equipped WHERE uuid = ANY($1)', [uuids]);
  const out = {};
  for (const r of rows) (out[r.uuid] ??= {})[r.slot] = r.item;
  return { worn: out };
}

module.exports = { state, buy, equip, worn, CATALOG };
