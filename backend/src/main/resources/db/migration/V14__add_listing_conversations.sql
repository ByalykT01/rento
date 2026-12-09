CREATE TABLE conversations (
    id UUID PRIMARY KEY,
    listing_id UUID NOT NULL REFERENCES listings(id),
    owner_username TEXT NOT NULL,
    renter_username TEXT NOT NULL,
    last_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (owner_username <> renter_username),
    UNIQUE (listing_id, renter_username)
);

CREATE INDEX conversations_owner_idx ON conversations (owner_username);
CREATE INDEX conversations_renter_idx ON conversations (renter_username);

CREATE TABLE conversation_messages (
    conversation_id UUID NOT NULL REFERENCES conversations(id),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    sender_username TEXT NOT NULL,
    client_message_id UUID NOT NULL,
    body TEXT NOT NULL CHECK (char_length(body) BETWEEN 1 AND 2000),
    sent_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (conversation_id, sequence),
    UNIQUE (conversation_id, sender_username, client_message_id)
);
