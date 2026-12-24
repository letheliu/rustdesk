ALTER TABLE heartbeat ADD COLUMN conn_ids_json TEXT NOT NULL DEFAULT '[]';

CREATE TABLE device_strategy (
    device_id BIGINT PRIMARY KEY REFERENCES device(id) ON DELETE CASCADE,
    config_options_json TEXT NOT NULL DEFAULT '{}',
    modified_at BIGINT NOT NULL
);

CREATE TABLE device_disconnect (
    id BIGSERIAL PRIMARY KEY,
    device_id BIGINT NOT NULL REFERENCES device(id) ON DELETE CASCADE,
    conn_id INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    delivered_at TIMESTAMPTZ
);

CREATE INDEX device_disconnect_pending_idx ON device_disconnect (device_id) WHERE delivered_at IS NULL;
