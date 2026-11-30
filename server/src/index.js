const Fastify = require('fastify');
const { migrate, pool } = require('./db');
const auth = require('./auth');
const season = require('./season');
const friends = require('./friends');
const chats = require('./chats');
const cosmetics = require('./cosmetics');
const { UserError } = require('./errors');

const app = Fastify({ logger: { level: process.env.LOG_LEVEL || 'info' }, bodyLimit: 16 * 1024, trustProxy: true });

app.register(require('@fastify/rate-limit'), { max: 240, timeWindow: '1 minute' });

// An empty JSON body (e.g. "leave group") counts as {}.
app.addContentTypeParser('application/json', { parseAs: 'string' }, (request, text, done) => {
  if (!text) return done(null, {});
  try { done(null, JSON.parse(text)); } catch (error) { error.statusCode = 400; done(error); }
});

app.setErrorHandler((error, request, reply) => {
  if (error instanceof UserError) return reply.code(error.status).send({ error: error.message });
  if (error.statusCode === 429) return reply.code(429).send({ error: 'Zu viele Anfragen. Bitte kurz warten.' });
  if (error.validation || error.statusCode === 400 || error.statusCode === 415) return reply.code(400).send({ error: 'Ungültige Anfrage.' });
  request.log.error(error);
  return reply.code(500).send({ error: 'Serverfehler. Bitte später erneut versuchen.' });
});

// Routes behind a Savira session get the player as request.player.
const player = async request => { request.player = await auth.authenticate(request); };
const body = request => (request.body && typeof request.body === 'object' ? request.body : {});

app.get('/health', async () => { await pool.query('SELECT 1'); return { ok: true }; });

app.post('/v1/auth/challenge', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async () => auth.challenge());
app.post('/v1/auth/login', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async request => auth.login(body(request)));
app.post('/v1/auth/logout', async request => { await auth.logout(request); return { ok: true }; });

app.register(async scope => {
  scope.addHook('preHandler', player);
  scope.get('/v1/me', async request => request.player);

  scope.get('/v1/season', async request => season.view(request.player.uuid));
  scope.post('/v1/season/quest', async request => season.claimQuest(request.player.uuid, body(request).id));
  scope.post('/v1/season/tier', async request => season.claimTier(request.player.uuid, body(request).level));
  scope.post('/v1/season/claim-all', async request => season.claimAll(request.player.uuid));
  scope.post('/v1/season/start', async request => season.start(request.player.uuid, body(request).server));
  scope.post('/v1/season/play', async request => season.play(request.player.uuid, body(request).minutes));
  scope.post('/v1/cases/buy', { config: { rateLimit: { max: 30, timeWindow: '1 minute' } } }, async request => season.buyCase(request.player.uuid, body(request).id, body(request).amount));
  scope.post('/v1/cases/open', { config: { rateLimit: { max: 60, timeWindow: '1 minute' } } }, async request => season.openCase(request.player.uuid, body(request).id));

  scope.get('/v1/friends', async request => friends.list(request.player.uuid));
  scope.post('/v1/friends/request', { config: { rateLimit: { max: 20, timeWindow: '1 minute' } } }, async request => friends.request(request.player.uuid, body(request).name));
  scope.post('/v1/friends/accept', async request => friends.accept(request.player.uuid, body(request).uuid));
  scope.post('/v1/friends/remove', async request => friends.remove(request.player.uuid, body(request).uuid));
  scope.post('/v1/presence', async request => friends.presence(request.player.uuid, body(request)));
  scope.post('/v1/presence/offline', async request => friends.offline(request.player.uuid));
  scope.post('/v1/status', async request => friends.setStatus(request.player.uuid, body(request).status));

  scope.get('/v1/cosmetics', async request => cosmetics.state(request.player.uuid));
  scope.post('/v1/cosmetics/buy', { config: { rateLimit: { max: 30, timeWindow: '1 minute' } } }, async request => cosmetics.buy(request.player.uuid, body(request).id, body(request).creator));
  scope.post('/v1/cosmetics/equip', async request => cosmetics.equip(request.player.uuid, body(request).slot, body(request).id ?? null));
  scope.get('/v1/cosmetics/worn', async request => cosmetics.worn(request.query?.u));

  scope.get('/v1/chats', async request => chats.list(request.player.uuid));
  scope.post('/v1/chats/direct', async request => chats.direct(request.player.uuid, body(request).uuid));
  scope.post('/v1/chats/group', { config: { rateLimit: { max: 10, timeWindow: '1 minute' } } }, async request => chats.group(request.player.uuid, body(request)));
  scope.get('/v1/chats/:id/messages', async request => chats.messages(request.player.uuid, request.params.id, request.query || {}));
  scope.post('/v1/chats/:id/messages', { config: { rateLimit: { max: 40, timeWindow: '1 minute' } } }, async request => chats.send(request.player.uuid, request.params.id, body(request)));
  scope.post('/v1/chats/:id/read', async request => chats.read(request.player.uuid, request.params.id));
  scope.post('/v1/chats/:id/mute', async request => chats.mute(request.player.uuid, request.params.id, body(request).muted));
  scope.post('/v1/chats/:id/leave', async request => chats.leave(request.player.uuid, request.params.id));
});

(async () => {
  for (let attempt = 1; ; attempt++) {
    try { await migrate(); break; } catch (error) {
      if (attempt >= 30) throw error;
      app.log.warn(`Datenbank noch nicht bereit (${attempt}), neuer Versuch …`);
      await new Promise(resolve => setTimeout(resolve, 2000));
    }
  }
  await app.listen({ host: '0.0.0.0', port: Number(process.env.PORT) || 3000 });
})().catch(error => { console.error(error); process.exit(1); });

for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, () => app.close().then(() => pool.end()).finally(() => process.exit(0)));
