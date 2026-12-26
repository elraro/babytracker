-- +goose Up
-- One row per request sent to an AI provider, for the daily limit. Unlike ai_analyses it
-- also has the calls whose answer was refused: the provider charges for those too.
CREATE TABLE ai_calls (
  id          uuid PRIMARY KEY,
  family_id   uuid        NOT NULL REFERENCES families(id),
  created_at  timestamptz NOT NULL
);
CREATE INDEX ai_calls_recent ON ai_calls (family_id, created_at);

-- What was already used today still counts after the update.
INSERT INTO ai_calls (id, family_id, created_at)
SELECT id, family_id, created_at FROM ai_analyses WHERE created_at > now() - interval '24 hours';

-- +goose Down
DROP TABLE ai_calls;
