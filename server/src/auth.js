const crypto = require('node:crypto');
const { pool } = require('./db');
const { UserError } = require('./errors');

// Sign-in like a Minecraft server: the launcher gets a random serverId, joins it at Mojang with
// the account's Minecraft token, and we ask Mojang (hasJoined) who joined. The Minecraft token
// never reaches this server.
const CHALLENGE_TTL = 2 * 60_000;
const SESSION_DAYS = 30;
const NAME = /^[A-Za-z0-9_]{1,16}$/;
const UUID = /^[0-9a-f]{32}$/;
const challenges = new Map(); // serverId → created at

const sha256 = text => crypto.createHash('sha256').update(text).digest('hex');

function challenge() {
  const now = Date.now();
  for (const [id, at] of challenges) if (now - at > CHALLENGE_TTL) challenges.delete(id);
  if (challenges.size > 50_000) throw new UserError('Zu viele Anmeldungen gerade. Bitte gleich erneut versuchen.', 503);
  const serverId = crypto.randomBytes(20).toString('hex');
  challenges.set(serverId, now);
  return { serverId };
}

async function hasJoined(name, serverId) {
  const url = `https://sessionserver.mojang.com/session/minecraft/hasJoined?username=${encodeURIComponent(name)}&serverId=${encodeURIComponent(serverId)}`;
  const response = await fetch(url, { signal: AbortSignal.timeout(10_000), redirect: 'error' });
  if (response.status === 204) return null;
  if (!response.ok) throw new UserError('Mojang ist gerade nicht erreichbar. Bitte später erneut versuchen.', 502);
  const profile = await response.json();
  return UUID.test(profile?.id) && NAME.test(profile?.name) ? { uuid: profile.id, name: profile.name } : null;
}

async function login({ name, serverId } = {}) {
  if (typeof name !== 'string' || !NAME.test(name) || typeof serverId !== 'string' || !challenges.has(serverId)) {
    throw new UserError('Anmeldung abgelaufen. Bitte erneut versuchen.', 401);
  }
  challenges.delete(serverId);
  const profile = await hasJoined(name, serverId);
  if (!profile) throw new UserError('Mojang hat die Anmeldung nicht bestätigt.', 401);
  await pool.query(
    `INSERT INTO players (uuid, name, name_lower) VALUES ($1, $2, lower($2))
     ON CONFLICT (uuid) DO UPDATE SET name = EXCLUDED.name, name_lower = EXCLUDED.name_lower, last_login = now()`,
    [profile.uuid, profile.name]);
  const token = crypto.randomBytes(32).toString('base64url');
  const expires = new Date(Date.now() + SESSION_DAYS * 86400_000);
  await pool.query('INSERT INTO sessions (token_hash, uuid, expires_at) VALUES ($1, $2, $3)', [sha256(token), profile.uuid, expires]);
  // Old sessions of this player are dropped now and then.
  await pool.query('DELETE FROM sessions WHERE uuid = $1 AND expires_at < now()', [profile.uuid]);
  return { token, uuid: profile.uuid, name: profile.name, expiresAt: expires.getTime() };
}

/** The player of a Bearer token, or a 401. */
async function authenticate(request) {
  const header = request.headers.authorization || '';
  const token = header.startsWith('Bearer ') ? header.slice(7) : '';
  if (!token || token.length > 100) throw new UserError('Nicht angemeldet.', 401);
  const { rows } = await pool.query(
    'SELECT p.uuid, p.name FROM sessions s JOIN players p ON p.uuid = s.uuid WHERE s.token_hash = $1 AND s.expires_at > now()',
    [sha256(token)]);
  if (!rows[0]) throw new UserError('Sitzung abgelaufen.', 401);
  return rows[0];
}

async function logout(request) {
  const header = request.headers.authorization || '';
  if (header.startsWith('Bearer ')) await pool.query('DELETE FROM sessions WHERE token_hash = $1', [sha256(header.slice(7))]);
}

module.exports = { challenge, login, authenticate, logout };
