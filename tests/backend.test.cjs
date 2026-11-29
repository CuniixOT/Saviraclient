const test = require('node:test');
const assert = require('node:assert/strict');
const { createBackend, createRemoteSeason } = require('../electron/backend.cjs');

const UUID = '0123456789abcdef0123456789abcdef';
const mc = { mcToken: 'mc-token', profile: { id: UUID, name: 'Tester' } };

// A fake Savira server and Mojang session server behind global fetch.
function fakeServer({ expireFirst = false } = {}) {
  const calls = [];
  let issued = 0;
  global.fetch = async (url, init = {}) => {
    const body = init.body ? JSON.parse(init.body) : null;
    calls.push({ url, method: init.method, body, auth: init.headers?.Authorization });
    const reply = (status, data) => ({ ok: status < 300, status, json: async () => data });
    if (url.endsWith('/v1/auth/challenge')) return reply(200, { serverId: 'abc' });
    if (url.includes('sessionserver.mojang.com')) {
      assert.equal(body.accessToken, 'mc-token');
      assert.equal(body.serverId, 'abc');
      return reply(204, null);
    }
    if (url.endsWith('/v1/auth/login')) { issued += 1; return reply(200, { token: `t${issued}`, uuid: UUID, name: 'Tester' }); }
    if (url.endsWith('/v1/season')) {
      if (expireFirst && init.headers.Authorization === 'Bearer t1') return reply(401, { error: 'Sitzung abgelaufen.' });
      return reply(200, { coins: 42, inventory: { cases: {} } });
    }
    if (url.endsWith('/v1/cases/buy')) return reply(400, { error: 'Nicht genug Coins.' });
    return reply(404, { error: 'unbekannt' });
  };
  return calls;
}

test('signs in through Mojang once and sends the Savira token', async () => {
  const calls = fakeServer();
  let signIns = 0;
  const backend = createBackend({ baseUrl: 'https://api.test', activeUuid: () => UUID, signIn: async () => { signIns += 1; return mc; } });
  const [a, b] = await Promise.all([backend.call('GET', '/v1/season'), backend.call('GET', '/v1/season')]);
  assert.equal(a.coins, 42);
  assert.equal(b.coins, 42);
  assert.equal(signIns, 1);
  assert.ok(calls.filter(c => c.url.endsWith('/v1/season')).every(c => c.auth === 'Bearer t1'));
  // The Minecraft token goes only to Mojang.
  assert.ok(calls.filter(c => c.url.startsWith('https://api.test')).every(c => !JSON.stringify(c.body ?? '').includes('mc-token')));
});

test('an expired session signs in again and retries', async () => {
  fakeServer({ expireFirst: true });
  const backend = createBackend({ baseUrl: 'https://api.test', activeUuid: () => UUID, signIn: async () => mc });
  const view = await backend.call('GET', '/v1/season');
  assert.equal(view.coins, 42);
});

test('server errors reach the player; an unreachable server marks the season offline', async () => {
  fakeServer();
  const backend = createBackend({ baseUrl: 'https://api.test', activeUuid: () => UUID, signIn: async () => mc });
  const season = createRemoteSeason({ backend, activeUuid: () => UUID });
  assert.equal((await season.state()).coins, 42);
  await assert.rejects(season.buyCase('savira', 1), /Nicht genug Coins/);
  global.fetch = async () => { throw new Error('ECONNREFUSED'); };
  const offline = await season.state();
  assert.equal(offline.offline, true);
  assert.equal(offline.coins, 42);
  await assert.rejects(season.openCase('savira'), /nicht erreichbar/);
});
