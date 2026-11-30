const { createSeason, SEASON } = require('../../electron/season.cjs');
const { pool, tx } = require('./db');
const { UserError } = require('./errors');

// The season logic of the launcher, run here against the player's row in season_state. Every
// action locks the row, so two clicks at once cannot spend the same coins twice.

async function view(uuid) {
  const { rows } = await pool.query('SELECT state FROM season_state WHERE uuid = $1 AND season = $2', [uuid, SEASON.id]);
  const season = createSeason({ storage: { read: async () => rows[0]?.state ?? null, write: async () => {} } });
  return season.load();
}

/** Runs one action on the locked row. act(season, row) → result; the ledger gets one line. */
function act(uuid, action, run) {
  return tx(async client => {
    await client.query('INSERT INTO season_state (uuid, season) VALUES ($1, $2) ON CONFLICT DO NOTHING', [uuid, SEASON.id]);
    const { rows } = await client.query('SELECT state, last_start_at FROM season_state WHERE uuid = $1 AND season = $2 FOR UPDATE', [uuid, SEASON.id]);
    let saved = rows[0].state, changed = false;
    const season = createSeason({ storage: { read: async () => saved, write: async state => { saved = structuredClone(state); changed = true; } } });
    const before = await season.load();
    let result, patch = {};
    try {
      ({ result, patch = {} } = await run(season, rows[0]));
    } catch (error) {
      if (error instanceof UserError) throw error;
      throw new UserError(error instanceof Error ? error.message : 'Aktion fehlgeschlagen.');
    }
    if (changed || 'last_start_at' in patch) {
      await client.query(
        'UPDATE season_state SET state = $3, last_start_at = $4, updated_at = now() WHERE uuid = $1 AND season = $2',
        [uuid, SEASON.id, JSON.stringify(saved), 'last_start_at' in patch ? patch.last_start_at : rows[0].last_start_at]);
    }
    if (changed && action) {
      const after = season.view();
      await client.query('INSERT INTO ledger (uuid, action, coins_delta, detail) VALUES ($1, $2, $3, $4)',
        [uuid, action, after.coins - before.coins, JSON.stringify(result?.detail ?? null)]);
    }
    return result?.body ?? result;
  });
}

const routes = {
  claimQuest: (uuid, id) => act(uuid, 'quest', async season => {
    const out = await season.claimQuest(String(id));
    return { result: { body: out, detail: { id, xp: out.xp } } };
  }),
  claimTier: (uuid, level) => act(uuid, 'tier', async season => {
    const out = await season.claimTier(Number(level));
    return { result: { body: out, detail: { level, reward: out.reward } } };
  }),
  claimAll: uuid => act(uuid, 'tier-all', async season => {
    const out = await season.claimAll();
    return { result: { body: out, detail: { rewards: out.rewards } } };
  }),
  buyCase: (uuid, id, amount) => act(uuid, 'case-buy', async season => {
    const out = await season.buyCase(String(id), Number(amount));
    return { result: { body: out, detail: { id, amount } } };
  }),
  buyCosmetic: (uuid, id, price, creator) => act(uuid, 'cosmetic-buy', async season => {
    const out = await season.buyCosmetic(id, price);
    return { result: { body: out, detail: { id, price, creator } } };
  }),
  openCase: (uuid, id) => act(uuid, 'case-open', async season => {
    const out = await season.openCase(String(id));
    return { result: { body: out, detail: { id, item: out.item.id, name: out.item.name, duplicate: out.duplicate, refund: out.refund, used: out.used } } };
  }),
  /** The launcher started Minecraft, optionally straight onto a server. */
  start: (uuid, server) => act(uuid, null, async season => {
    const host = typeof server === 'string' && /^[a-z0-9.-]{1,253}(:\d{1,5})?$/i.test(server) ? server : null;
    await season.recordStart(host);
    return { result: season.view(), patch: { last_start_at: new Date() } };
  }),
  /**
   * Minecraft closed after minutes of play. Counts at most the time since the last start, and only
   * once per start, so the launcher cannot report more play time than really passed.
   */
  play: (uuid, minutes) => act(uuid, null, async (season, row) => {
    const since = row.last_start_at ? (Date.now() - new Date(row.last_start_at).getTime()) / 60_000 : 0;
    const counted = Math.max(0, Math.min(Number(minutes) || 0, since + 1));
    if (counted > 0) await season.recordPlay(counted);
    return { result: season.view(), patch: { last_start_at: null } };
  }),
};

module.exports = { view, ...routes };
