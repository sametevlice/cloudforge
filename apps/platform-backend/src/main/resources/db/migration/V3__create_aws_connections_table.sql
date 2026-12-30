CREATE TABLE aws_connections (
    id UUID PRIMARY KEY,
    aws_region VARCHAR(50) NOT NULL,
    access_key_id VARCHAR(128) NOT NULL,
    secret_access_key VARCHAR(256) NOT NULL,
    account_id VARCHAR(32) NOT NULL,
    caller_arn VARCHAR(512) NOT NULL,
    connected_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);
