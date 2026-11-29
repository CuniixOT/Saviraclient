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
