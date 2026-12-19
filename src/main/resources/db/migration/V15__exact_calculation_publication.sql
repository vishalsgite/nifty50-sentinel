-- Result ownership survives lease expiration. A replacement grant can replay work that never completed.
ALTER TABLE calculation_revision
    ADD COLUMN dispatch_variant text,
    ADD COLUMN dispatch_market_cut timestamptz(6),
    ADD COLUMN dispatch_source_id uuid,
    ADD COLUMN dispatch_generation bigint;

CREATE INDEX calculation_unpublished_work ON calculation_revision
    (dispatch_kind,subject,dispatch_variant,dispatch_market_cut,dispatch_source_id,dispatch_generation,dispatch_grant_id)
    WHERE known_at IS NULL AND publication_abandoned_at IS NULL AND dispatch_generation IS NOT NULL;
