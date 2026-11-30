const { pool, tx } = require('./db');
const { UserError } = require('./errors');
const { areFriends, person, PERSON_COLUMNS, HOST, UUID } = require('./friends');

// Direct chats between friends and group chats. The launcher polls; nothing is pushed.
const MAX_TEXT = 500;
const MAX_GROUP = 20;
const PAGE = 100;

const ms = value => (value ? new Date(value).getTime() : null);
const message = row => ({ id: Number(row.id), sender: row.sender, senderName: row.sender_name || null, kind: row.kind, body: row.body, server: row.server, at: ms(row.at) });

async function member(client, uuid, id) {
  const conv = Number(id);
  if (!Number.isSafeInteger(conv) || conv <= 0) throw new UserError('Unbekannter Chat.', 404);
  const { rows: [row] } = await client.query(
    `SELECT c.id, c.kind, c.name, c.dm_key FROM conversations c JOIN conversation_members m ON m.conversation_id = c.id
      WHERE c.id = $1 AND m.uuid = $2`, [conv, uuid]);
  if (!row) throw new UserError('Unbekannter Chat.', 404);
  return row;
}

/** Every chat of the player with members, last message and unread count. */
async function list(uuid) {
  const { rows: convs } = await pool.query(
    `SELECT c.id, c.kind, c.name, c.created_at, m.muted, m.last_read,
            (SELECT count(*)::int FROM messages x WHERE x.conversation_id = c.id AND x.id > m.last_read AND x.sender IS DISTINCT FROM $1 AND x.kind <> 'system') AS unread
       FROM conversations c JOIN conversation_members m ON m.conversation_id = c.id AND m.uuid = $1`, [uuid]);
  if (!convs.length) return { chats: [] };
  const ids = convs.map(c => c.id);
  const { rows: members } = await pool.query(
    `SELECT m.conversation_id, ${PERSON_COLUMNS} FROM conversation_members m JOIN players p ON p.uuid = m.uuid
      WHERE m.conversation_id = ANY($1) AND m.uuid <> $2 ORDER BY lower(p.name)`, [ids, uuid]);
  const { rows: last } = await pool.query(
    `SELECT DISTINCT ON (x.conversation_id) x.*, p.name AS sender_name FROM messages x LEFT JOIN players p ON p.uuid = x.sender
      WHERE x.conversation_id = ANY($1) ORDER BY x.conversation_id, x.id DESC`, [ids]);
  const chats = convs.map(c => {
    const lastRow = last.find(row => row.conversation_id === c.id);
    return {
      id: Number(c.id), kind: c.kind, name: c.name, muted: c.muted, unread: c.unread,
      members: members.filter(row => row.conversation_id === c.id).map(person),
      last: lastRow ? message(lastRow) : null, created: ms(c.created_at),
    };
  });
  chats.sort((a, b) => (b.last?.at ?? b.created) - (a.last?.at ?? a.created));
  return { chats };
}

/** The direct chat with a friend, created on first use. */
async function direct(uuid, other) {
  if (typeof other !== 'string' || !UUID.test(other) || other === uuid) throw new UserError('Unbekannter Spieler.');
  const id = await tx(async client => {
    if (!(await areFriends(client, uuid, other))) throw new UserError('Ihr seid keine Freunde.', 403);
    const key = [uuid, other].sort().join(':');
    const { rows: [existing] } = await client.query('SELECT id FROM conversations WHERE dm_key = $1', [key]);
    if (existing) return existing.id;
    const { rows: [conv] } = await client.query("INSERT INTO conversations (kind, dm_key, created_by) VALUES ('dm', $1, $2) ON CONFLICT (dm_key) DO UPDATE SET dm_key = EXCLUDED.dm_key RETURNING id", [key, uuid]);
    await client.query('INSERT INTO conversation_members (conversation_id, uuid) VALUES ($1, $2), ($1, $3) ON CONFLICT DO NOTHING', [conv.id, uuid, other]);
    return conv.id;
  });
  return { id: Number(id) };
}

async function group(uuid, { name, members } = {}) {
  const title = typeof name === 'string' ? name.trim().replace(/\s+/g, ' ').slice(0, 40) : '';
  const picked = [...new Set(Array.isArray(members) ? members.filter(m => typeof m === 'string' && UUID.test(m) && m !== uuid) : [])];
  if (picked.length < 2) throw new UserError('Wähle mindestens zwei Freunde für die Gruppe.');
  if (picked.length + 1 > MAX_GROUP) throw new UserError(`Eine Gruppe hat höchstens ${MAX_GROUP} Mitglieder.`);
  const id = await tx(async client => {
    for (const other of picked) if (!(await areFriends(client, uuid, other))) throw new UserError('Nur Freunde können in deine Gruppe.', 403);
    const { rows: names } = await client.query('SELECT name FROM players WHERE uuid = ANY($1) ORDER BY lower(name)', [picked]);
    const label = title || `${names.slice(0, 2).map(n => n.name).join(', ')} & du`;
    const { rows: [conv] } = await client.query("INSERT INTO conversations (kind, name, created_by) VALUES ('group', $1, $2) RETURNING id", [label, uuid]);
    await client.query('INSERT INTO conversation_members (conversation_id, uuid) SELECT $1, unnest($2::text[])', [conv.id, [uuid, ...picked]]);
    await client.query("INSERT INTO messages (conversation_id, sender, kind, body) VALUES ($1, $2, 'system', 'created')", [conv.id, uuid]);
    return conv.id;
  });
  return { id: Number(id) };
}

/** Messages after `after` (new ones) or the newest page before `before`, oldest first. */
async function messages(uuid, id, { after, before } = {}) {
  const conv = await member(pool, uuid, id);
  const a = Number(after) || 0, b = Number(before) || 0;
  const { rows } = await pool.query(
    `SELECT x.*, p.name AS sender_name FROM messages x LEFT JOIN players p ON p.uuid = x.sender
      WHERE x.conversation_id = $1 AND x.id > $2 AND ($3 = 0 OR x.id < $3) ORDER BY x.id DESC LIMIT ${PAGE}`, [conv.id, a, b]);
  return { messages: rows.reverse().map(message) };
}

async function send(uuid, id, { text, server } = {}) {
  return tx(async client => {
    const conv = await member(client, uuid, id);
    if (conv.kind === 'dm') {
      const other = conv.dm_key.split(':').find(u => u !== uuid);
      if (!(await areFriends(client, uuid, other))) throw new UserError('Ihr seid keine Freunde mehr.', 403);
    }
    let row;
    if (typeof server === 'string' && server) {
      if (!HOST.test(server)) throw new UserError('Ungültige Server-Adresse.');
      ({ rows: [row] } = await client.query("INSERT INTO messages (conversation_id, sender, kind, server) VALUES ($1, $2, 'invite', $3) RETURNING *", [conv.id, uuid, server.toLowerCase()]));
    } else {
      const body = typeof text === 'string' ? text.trim() : '';
      if (!body) throw new UserError('Die Nachricht ist leer.');
      if (body.length > MAX_TEXT) throw new UserError(`Höchstens ${MAX_TEXT} Zeichen pro Nachricht.`);
      ({ rows: [row] } = await client.query("INSERT INTO messages (conversation_id, sender, kind, body) VALUES ($1, $2, 'text', $3) RETURNING *", [conv.id, uuid, body]));
    }
    await client.query('UPDATE conversation_members SET last_read = $3 WHERE conversation_id = $1 AND uuid = $2', [conv.id, uuid, row.id]);
    return message(row);
  });
}

async function read(uuid, id) {
  const conv = await member(pool, uuid, id);
  await pool.query('UPDATE conversation_members SET last_read = COALESCE((SELECT max(id) FROM messages WHERE conversation_id = $1), 0) WHERE conversation_id = $1 AND uuid = $2', [conv.id, uuid]);
  return { ok: true };
}

async function mute(uuid, id, muted) {
  const conv = await member(pool, uuid, id);
  await pool.query('UPDATE conversation_members SET muted = $3 WHERE conversation_id = $1 AND uuid = $2', [conv.id, uuid, Boolean(muted)]);
  return { muted: Boolean(muted) };
}

/** Leaves a group; the last one to leave deletes it. */
async function leave(uuid, id) {
  await tx(async client => {
    const conv = await member(client, uuid, id);
    if (conv.kind !== 'group') throw new UserError('Direkte Chats lassen sich nicht verlassen.');
    await client.query('DELETE FROM conversation_members WHERE conversation_id = $1 AND uuid = $2', [conv.id, uuid]);
    const { rows: [{ left }] } = await client.query('SELECT count(*)::int AS left FROM conversation_members WHERE conversation_id = $1', [conv.id]);
    if (!left) await client.query('DELETE FROM conversations WHERE id = $1', [conv.id]);
    else await client.query("INSERT INTO messages (conversation_id, sender, kind, body) VALUES ($1, $2, 'system', 'left')", [conv.id, uuid]);
  });
  return { ok: true };
}

module.exports = { list, direct, group, messages, send, read, mute, leave };
