-- Savira database. Runs at every start; every statement is idempotent.

-- Minecraft accounts that signed in to Savira at least once. uuid without dashes, lower case.
CREATE TABLE IF NOT EXISTS players (
  uuid        text PRIMARY KEY,
  name        text NOT NULL,
  name_lower  text NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  last_login  timestamptz NOT NULL DEFAULT now(),
  -- Presence: the launcher reports every minute; online means last_seen within two minutes.
  last_seen   timestamptz,
  status      text,
  server      text
);
CREATE INDEX IF NOT EXISTS players_name_lower ON players (name_lower);

-- Savira sessions. Only the SHA-256 of the token is stored.
CREATE TABLE IF NOT EXISTS sessions (
  token_hash  text PRIMARY KEY,
  uuid        text NOT NULL REFERENCES players ON DELETE CASCADE,
  created_at  timestamptz NOT NULL DEFAULT now(),
  expires_at  timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS sessions_uuid ON sessions (uuid);

-- Season Pass, quests, coins, cases and cosmetics of one player in one season, in the format of
-- electron/season.cjs. Rows are locked (SELECT … FOR UPDATE) while an action changes them.
CREATE TABLE IF NOT EXISTS season_state (
  uuid           text NOT NULL REFERENCES players ON DELETE CASCADE,
  season         integer NOT NULL,
  state          jsonb,
  last_start_at  timestamptz,
  updated_at     timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (uuid, season)
);

-- Every change to coins, cases or items, to trace bugs and abuse.
CREATE TABLE IF NOT EXISTS ledger (
  id           bigserial PRIMARY KEY,
  uuid         text NOT NULL,
  at           timestamptz NOT NULL DEFAULT now(),
  action       text NOT NULL,
  coins_delta  integer NOT NULL DEFAULT 0,
  detail       jsonb
);
CREATE INDEX IF NOT EXISTS ledger_uuid_at ON ledger (uuid, at DESC);

-- Friends: one row per pair. pending until the addressee accepts.
CREATE TABLE IF NOT EXISTS friendships (
  requester   text NOT NULL REFERENCES players ON DELETE CASCADE,
  addressee   text NOT NULL REFERENCES players ON DELETE CASCADE,
  status      text NOT NULL CHECK (status IN ('pending', 'accepted')),
  created_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (requester, addressee),
  CHECK (requester <> addressee)
);
CREATE UNIQUE INDEX IF NOT EXISTS friendships_pair ON friendships (LEAST(requester, addressee), GREATEST(requester, addressee));
CREATE INDEX IF NOT EXISTS friendships_addressee ON friendships (addressee);

-- Own status the player picked (Discord-like). invisible: friends see offline.
ALTER TABLE players ADD COLUMN IF NOT EXISTS status_pref text NOT NULL DEFAULT 'online';
-- When the current activity (launcher / game on a server) started.
ALTER TABLE players ADD COLUMN IF NOT EXISTS activity_since timestamptz;
ALTER TABLE friendships ADD COLUMN IF NOT EXISTS accepted_at timestamptz;

-- Chats: a direct chat between two friends (dm_key = "uuidA:uuidB", sorted) or a group.
CREATE TABLE IF NOT EXISTS conversations (
  id          bigserial PRIMARY KEY,
  kind        text NOT NULL CHECK (kind IN ('dm', 'group')),
  dm_key      text UNIQUE,
  name        text,
  created_by  text REFERENCES players ON DELETE SET NULL,
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS conversation_members (
  conversation_id  bigint NOT NULL REFERENCES conversations ON DELETE CASCADE,
  uuid             text NOT NULL REFERENCES players ON DELETE CASCADE,
  joined_at        timestamptz NOT NULL DEFAULT now(),
  last_read        bigint NOT NULL DEFAULT 0,
  muted            boolean NOT NULL DEFAULT false,
  PRIMARY KEY (conversation_id, uuid)
);
CREATE INDEX IF NOT EXISTS conversation_members_uuid ON conversation_members (uuid);
-- kind text: body is the text; invite: server is the address; system: body is the event.
CREATE TABLE IF NOT EXISTS messages (
  id               bigserial PRIMARY KEY,
  conversation_id  bigint NOT NULL REFERENCES conversations ON DELETE CASCADE,
  sender           text REFERENCES players ON DELETE SET NULL,
  kind             text NOT NULL CHECK (kind IN ('text', 'invite', 'system')),
  body             text NOT NULL DEFAULT '',
  server           text,
  at               timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS messages_conversation ON messages (conversation_id, id DESC);

-- Cosmetics a player wears, one per slot (back, hat). Owned ones are in season_state.
CREATE TABLE IF NOT EXISTS equipped (
  uuid  text NOT NULL REFERENCES players ON DELETE CASCADE,
  slot  text NOT NULL,
  item  text NOT NULL,
  PRIMARY KEY (uuid, slot)
);
