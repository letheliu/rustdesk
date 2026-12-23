CREATE TABLE employee (
    id BIGSERIAL PRIMARY KEY,
    username TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    display_name TEXT NOT NULL DEFAULT '',
    email TEXT NOT NULL DEFAULT '',
    status SMALLINT NOT NULL DEFAULT 1,
    is_admin BOOLEAN NOT NULL DEFAULT FALSE,
    failed_attempts INTEGER NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    last_failed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE device (
    id BIGSERIAL PRIMARY KEY,
    rustdesk_id TEXT NOT NULL UNIQUE,
    hostname TEXT NOT NULL DEFAULT '',
    platform TEXT NOT NULL DEFAULT '',
    os_user TEXT NOT NULL DEFAULT '',
    device_group TEXT NOT NULL DEFAULT '开发机',
    note TEXT NOT NULL DEFAULT '',
    enrolled_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ,
    sysinfo_json TEXT NOT NULL DEFAULT ''
);

CREATE TABLE device_credential (
    device_id BIGINT PRIMARY KEY REFERENCES device(id) ON DELETE CASCADE,
    password_ciphertext TEXT NOT NULL,
    key_version INTEGER NOT NULL DEFAULT 1,
    rotated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE employee_device (
    employee_id BIGINT NOT NULL REFERENCES employee(id) ON DELETE CASCADE,
    device_id BIGINT NOT NULL REFERENCES device(id) ON DELETE CASCADE,
    permission TEXT NOT NULL DEFAULT 'connect',
    PRIMARY KEY (employee_id, device_id)
);

CREATE TABLE address_book_profile (
    guid TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    owner TEXT NOT NULL,
    note TEXT,
    info_json TEXT NOT NULL DEFAULT '{}',
    rule SMALLINT NOT NULL DEFAULT 1
);

CREATE TABLE address_book_peer (
    profile_guid TEXT NOT NULL REFERENCES address_book_profile(guid) ON DELETE CASCADE,
    device_id BIGINT NOT NULL REFERENCES device(id) ON DELETE CASCADE,
    alias TEXT NOT NULL DEFAULT '',
    note TEXT NOT NULL DEFAULT '',
    tags_json TEXT NOT NULL DEFAULT '[]',
    PRIMARY KEY (profile_guid, device_id)
);

CREATE TABLE address_book_tag (
    profile_guid TEXT NOT NULL REFERENCES address_book_profile(guid) ON DELETE CASCADE,
    name TEXT NOT NULL,
    color INTEGER NOT NULL,
    PRIMARY KEY (profile_guid, name)
);

CREATE TABLE audit_log (
    id BIGSERIAL PRIMARY KEY,
    employee_id BIGINT,
    device_id BIGINT,
    action TEXT NOT NULL,
    result TEXT NOT NULL,
    src_ip TEXT NOT NULL DEFAULT '',
    client_id TEXT NOT NULL DEFAULT '',
    detail TEXT NOT NULL DEFAULT '',
    nonce TEXT UNIQUE,
    started_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ended_at TIMESTAMPTZ
);

CREATE INDEX audit_log_device_idx ON audit_log (device_id, started_at);

CREATE TABLE heartbeat (
    device_id BIGINT PRIMARY KEY REFERENCES device(id) ON DELETE CASCADE,
    last_seen_at TIMESTAMPTZ NOT NULL,
    version_int BIGINT,
    conns INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE enroll_token (
    id BIGSERIAL PRIMARY KEY,
    token_sha256 TEXT NOT NULL UNIQUE,
    label TEXT NOT NULL DEFAULT '',
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    used_at TIMESTAMPTZ
);

CREATE TABLE revoked_token (
    jti TEXT PRIMARY KEY,
    expires_at TIMESTAMPTZ NOT NULL
);

INSERT INTO address_book_profile (guid, name, owner, note, info_json, rule)
VALUES ('shared-development', '开发机', 'admin', '公司开发电脑', '{}', 1);
