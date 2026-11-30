const { pool, tx } = require('./db');
const { UserError } = require('./errors');

// Friends between Savira players. A request is pending until the other player accepts; a
// request back to someone who already asked you accepts it right away.
const MAX_FRIENDS = 200;
const ONLINE_MS = 2 * 60_000;
const NAME = /^[A-Za-z0-9_]{1,16}$/;
const UUID = /^[0-9a-f]{32}$/;
const HOST = /^[a-z0-9.-]{1,253}(:\d{1,5})?$/i;
const ACTIVITY = ['launcher', 'game'];
const PREFS = ['online', 'away', 'busy', 'invisible'];
const ms = value => (value ? new Date(value).getTime() : null);

// What friends see. presence: online, away, busy or offline (invisible shows offline);
// activity: launcher or game, with the server while in game.
function person(row) {
  const connected = row.last_seen && Date.now() - new Date(row.last_seen).getTime() < ONLINE_MS;
  const pref = PREFS.includes(row.status_pref) ? row.status_pref : 'online';
  const online = Boolean(connected) && pref !== 'invisible';
  const activity = online ? (row.presence === 'game' ? 'game' : 'launcher') : null;
  return {
    uuid: row.uuid, name: row.name, online,
    presence: online ? pref : 'offline',
    // Kept for 0.4.5 launchers: launcher, game or offline.
    status: online ? activity : 'offline',
    activity, server: activity === 'game' ? row.server || null : null,
    since: online ? ms(row.activity_since) : null,
    lastSeen: pref === 'invisible' ? null : ms(row.last_seen),
  };
}
const PERSON_COLUMNS = 'p.uuid, p.name, p.last_seen, p.status AS presence, p.server, p.status_pref, p.activity_since';

async function list(uuid) {
  const { rows } = await pool.query(
    `SELECT f.requester, f.addressee, f.status, f.created_at, f.accepted_at, ${PERSON_COLUMNS}
       FROM friendships f
       JOIN players p ON p.uuid = CASE WHEN f.requester = $1 THEN f.addressee ELSE f.requester END
      WHERE f.requester = $1 OR f.addressee = $1
      ORDER BY lower(p.name)`, [uuid]);
  const out = { friends: [], incoming: [], outgoing: [] };
  for (const row of rows) {
    const entry = person(row);
    if (row.status === 'accepted') out.friends.push({ ...entry, friendsSince: ms(row.accepted_at || row.created_at) });
    else if (row.addressee === uuid) out.incoming.push({ uuid: entry.uuid, name: entry.name, at: ms(row.created_at) });
    else out.outgoing.push({ uuid: entry.uuid, name: entry.name, at: ms(row.created_at) });
  }
  out.friends.sort((a, b) => Number(b.online) - Number(a.online) || a.name.localeCompare(b.name));
  const { rows: [me] } = await pool.query('SELECT status_pref FROM players WHERE uuid = $1', [uuid]);
  out.me = { status: me?.status_pref || 'online' };
  return out;
}

async function request(uuid, name) {
  if (typeof name !== 'string' || !NAME.test(name)) throw new UserError('Bitte einen gültigen Minecraft-Namen eingeben.');
  await tx(async client => {
    const { rows: [target] } = await client.query('SELECT uuid, name FROM players WHERE name_lower = lower($1) ORDER BY last_login DESC LIMIT 1', [name]);
    if (!target) throw new UserError(`${name} nutzt Savira noch nicht. Freunde müssen sich einmal im Savira-Launcher anmelden.`, 404);
    if (target.uuid === uuid) throw new UserError('Du kannst dich nicht selbst hinzufügen.');
    const { rows: [existing] } = await client.query(
      'SELECT requester, status FROM friendships WHERE LEAST(requester, addressee) = LEAST($1, $2) AND GREATEST(requester, addressee) = GREATEST($1, $2) FOR UPDATE',
      [uuid, target.uuid]);
    if (existing?.status === 'accepted') throw new UserError(`${target.name} ist schon dein Freund.`);
    if (existing?.requester === uuid) throw new UserError(`Du hast ${target.name} schon eine Anfrage geschickt.`);
    if (existing) {
      await client.query("UPDATE friendships SET status = 'accepted', accepted_at = now() WHERE requester = $1 AND addressee = $2", [target.uuid, uuid]);
      return;
    }
    const { rows: [{ count }] } = await client.query('SELECT count(*)::int AS count FROM friendships WHERE requester = $1 OR addressee = $1', [uuid]);
    if (count >= MAX_FRIENDS) throw new UserError(`Höchstens ${MAX_FRIENDS} Freunde und Anfragen.`);
    await client.query("INSERT INTO friendships (requester, addressee, status) VALUES ($1, $2, 'pending')", [uuid, target.uuid]);
  });
  return list(uuid);
}

const checkUuid = other => { if (typeof other !== 'string' || !UUID.test(other)) throw new UserError('Unbekannter Spieler.'); };

async function accept(uuid, other) {
  checkUuid(other);
  const { rowCount } = await pool.query("UPDATE friendships SET status = 'accepted', accepted_at = now() WHERE requester = $1 AND addressee = $2 AND status = 'pending'", [other, uuid]);
  if (!rowCount) throw new UserError('Diese Anfrage gibt es nicht mehr.', 404);
  return list(uuid);
}

/** Declines a request, withdraws one's own, or removes a friend. */
async function remove(uuid, other) {
  checkUuid(other);
  await pool.query('DELETE FROM friendships WHERE (requester = $1 AND addressee = $2) OR (requester = $2 AND addressee = $1)', [uuid, other]);
  return list(uuid);
}

async function presence(uuid, { status, server } = {}) {
  const value = ACTIVITY.includes(status) ? status : 'launcher';
  const host = value === 'game' && typeof server === 'string' && HOST.test(server) ? server.toLowerCase() : null;
  // The activity starts over when it changes or the player was offline.
  await pool.query(
    `UPDATE players SET
       activity_since = CASE WHEN last_seen IS NULL OR last_seen < now() - interval '2 minutes' OR status IS DISTINCT FROM $2 OR server IS DISTINCT FROM $3 THEN now() ELSE activity_since END,
       last_seen = now(), status = $2, server = $3
     WHERE uuid = $1`, [uuid, value, host]);
  return { ok: true };
}

async function offline(uuid) {
  await pool.query('UPDATE players SET last_seen = NULL WHERE uuid = $1', [uuid]);
  return { ok: true };
}

/** The own status the player picked: online, away, busy (do not disturb) or invisible. */
async function setStatus(uuid, status) {
  if (!PREFS.includes(status)) throw new UserError('Unbekannter Status.');
  await pool.query('UPDATE players SET status_pref = $2 WHERE uuid = $1', [uuid, status]);
  return list(uuid);
}

async function areFriends(client, a, b) {
  const { rows } = await client.query(
    "SELECT 1 FROM friendships WHERE status = 'accepted' AND LEAST(requester, addressee) = LEAST($1, $2) AND GREATEST(requester, addressee) = GREATEST($1, $2)", [a, b]);
  return rows.length > 0;
}

module.exports = { list, request, accept, remove, presence, offline, setStatus, areFriends, person, PERSON_COLUMNS, HOST, UUID };
