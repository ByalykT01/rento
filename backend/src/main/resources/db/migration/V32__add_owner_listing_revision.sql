ALTER TABLE listings ADD COLUMN revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0);
