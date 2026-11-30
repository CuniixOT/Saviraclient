const { createSeason } = require('./season.cjs');

// Talks to the Savira server (server/). Sign-in works like joining a Minecraft server: the server
// hands out a random serverId, the launcher joins it at Mojang with the account's Minecraft token,
// and the server asks Mojang who joined. The Minecraft token itself is only sent to Mojang.
const DEFAULT_URL = 'https://45-93-250-147.sslip.io';
const OFFLINE = 'Savira-Server nicht erreichbar. Bitte später erneut versuchen.';

class NoSession extends Error {}

/**
 * baseUrl: server address. activeUuid(): uuid of the active account. signIn(): renews the active
 * account at Microsoft and resolves to the msmc Minecraft object ({ mcToken, profile }).
 */
function createBackend({ baseUrl = process.env.SAVIRA_API_URL || DEFAULT_URL, activeUuid, signIn, log = () => {} }) {
  const sessions = new Map(); // uuid → Savira token
  let pending = null;

  async function raw(method, path, body, token) {
    let response;
    try {
      response = await fetch(baseUrl + path, {
        method, redirect: 'error', signal: AbortSignal.timeout(15_000),
        headers: { 'User-Agent': 'Savira-Launcher', ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
        body: body ? JSON.stringify(body) : undefined,
      });
    } catch { throw new Error(OFFLINE); }
    const data = await response.json().catch(() => ({}));
    if (response.status === 401 && token) throw new NoSession();
    if (!response.ok) throw new Error(typeof data.error === 'string' ? data.error : OFFLINE);
    return data;
  }

  /** Signs mc (msmc Minecraft object) in at the Savira server. */
  async function login(mc) {
    const uuid = String(mc.profile.id).replace(/-/g, '').toLowerCase();
    const { serverId } = await raw('POST', '/v1/auth/challenge');
    let joined;
    try {
      joined = await fetch('https://sessionserver.mojang.com/session/minecraft/join', {
        method: 'POST', redirect: 'error', signal: AbortSignal.timeout(15_000),
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ accessToken: mc.mcToken, selectedProfile: uuid, serverId }),
      });
    } catch { throw new Error('Mojang ist gerade nicht erreichbar.'); }
    if (joined.status !== 204 && !joined.ok) throw new Error(`Mojang hat die Anmeldung abgelehnt (${joined.status}).`);
    const session = await raw('POST', '/v1/auth/login', { name: mc.profile.name, serverId });
    sessions.set(session.uuid, session.token);
    log(`Beim Savira-Server angemeldet als ${session.name}`);
    return session;
  }

  // One sign-in at a time, however many requests need it.
  function track(promise) {
    const current = promise.finally(() => { if (pending === current) pending = null; });
    pending = current;
    return current;
  }
  const renew = () => pending || track(signIn().then(mc => login(mc)));
  /** The launcher just renewed mc at Microsoft: sign it in here too, in the background. */
  const adopt = mc => track(login(mc));

  /** A request as the active account; signs in first if needed. */
  async function call(method, path, body) {
    const uuid = activeUuid();
    if (!uuid) throw new Error('Bitte zuerst mit Microsoft anmelden.');
    if (pending) await pending.catch(() => {});
    if (!sessions.has(uuid)) await renew();
    try { return await raw(method, path, body, sessions.get(uuid)); } catch (error) {
      if (!(error instanceof NoSession)) throw error;
      sessions.delete(uuid);
      await renew();
      return raw(method, path, body, sessions.get(uuid));
    }
  }

  /** The active account's Savira session, signing in if needed: { api, token, uuid } or null. */
  async function session() {
    const uuid = activeUuid();
    if (!uuid) return null;
    if (pending) await pending.catch(() => {});
    if (!sessions.has(uuid)) await renew();
    return { api: baseUrl, token: sessions.get(uuid), uuid };
  }

  async function forget(uuid) {
    const token = sessions.get(uuid);
    sessions.delete(uuid);
    if (token) await raw('POST', '/v1/auth/logout', null, token).catch(() => {});
  }

  return { baseUrl, adopt, call, forget, session, hasSession: uuid => sessions.has(uuid) };
}

/**
 * The season of the active account, kept on the server. Same methods as createSeason, so main.cjs
 * uses it the same way. view() is the last answer of the server (or an empty season while it was
 * never reached), with offline: true when the last attempt failed.
 */
function createRemoteSeason({ backend, activeUuid }) {
  const local = createSeason({});
  let empty = null, last = null, owner = null, offline = false;
  void local.load().then(view => { empty = view; });

  // A season belongs to one account; switching accounts starts from the empty one.
  const mine = () => { const uuid = activeUuid(); if (uuid !== owner) { owner = uuid; last = null; } };
  const remember = view => { mine(); last = view; offline = false; return view; };
  const withView = result => { if (result?.view) remember(result.view); return result; };

  return {
    async load() { return this.state(); },
    view: () => { mine(); return { ...(last || empty), offline }; },
    /** Fresh from the server; on failure the last known season, marked offline. */
    async state() {
      mine();
      try { return { ...remember(await backend.call('GET', '/v1/season')), offline: false }; } catch {
        offline = true;
        return { ...(last || empty || await local.load()), offline: true };
      }
    },
    claimQuest: id => backend.call('POST', '/v1/season/quest', { id }).then(withView),
    claimTier: level => backend.call('POST', '/v1/season/tier', { level }).then(withView),
    claimAll: () => backend.call('POST', '/v1/season/claim-all', {}).then(withView),
    buyCase: (id, amount) => backend.call('POST', '/v1/cases/buy', { id, amount }).then(withView),
    openCase: id => backend.call('POST', '/v1/cases/open', { id }).then(withView),
    recordStart: server => backend.call('POST', '/v1/season/start', { server: server || null }).then(remember),
    recordPlay: minutes => backend.call('POST', '/v1/season/play', { minutes }).then(remember),
  };
}

module.exports = { createBackend, createRemoteSeason };
