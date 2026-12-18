CREATE TABLE sentinel_installation (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    installation_id varchar(48) NOT NULL
);

CREATE TABLE reference_scope (
    index_id varchar(40) NOT NULL,
    scope varchar(16) NOT NULL CHECK (scope IN ('SYNTHETIC', 'AUTHORITATIVE')),
    source_id varchar(48) NOT NULL,
    PRIMARY KEY (index_id, scope)
);

CREATE TABLE reference_import (
    id uuid PRIMARY KEY,
    artifact_name varchar(120),
    expected_sha256 varchar(64),
    actual_sha256 varchar(64),
    received_at timestamptz(6) NOT NULL,
    stage varchar(24) NOT NULL CHECK (stage IN
        ('STAGED', 'VALIDATED', 'PENDING_VISIBILITY', 'ACCEPTED', 'REJECTED')),
    index_id varchar(40),
    scope varchar(16),
    source_id varchar(48),
    source_version varchar(120),
    edition_id uuid,
    outcome varchar(40),
    submitted_records integer CHECK (submitted_records >= 0),
    rejected_records integer CHECK (rejected_records >= 0),
    issue_count integer CHECK (issue_count >= 0),
    report jsonb
);

CREATE TABLE reference_import_transition (
    position bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    import_id uuid NOT NULL REFERENCES reference_import(id),
    stage varchar(24) NOT NULL CHECK (stage IN
        ('STAGED', 'VALIDATED', 'PENDING_VISIBILITY', 'ACCEPTED', 'REJECTED')),
    occurred_at timestamptz(6) NOT NULL,
    outcome varchar(40),
    UNIQUE (import_id, stage)
);

CREATE INDEX reference_import_conflicts ON reference_import (edition_id, id)
    WHERE outcome = 'SOURCE_VERSION_CONFLICT';

CREATE TABLE reference_edition (
    id uuid PRIMARY KEY,
    index_id varchar(40) NOT NULL,
    scope varchar(16) NOT NULL,
    source_version varchar(120) NOT NULL,
    generation bigint NOT NULL CHECK (generation > 0),
    predecessor_id uuid REFERENCES reference_edition(id),
    import_id uuid NOT NULL UNIQUE REFERENCES reference_import(id),
    sha256 varchar(64) NOT NULL CHECK (sha256 ~ '^[a-f0-9]{64}$'),
    received_at timestamptz(6) NOT NULL,
    known_at timestamptz(6),
    approved_until timestamptz(6),
    abandoned_at timestamptz(6),
    manifest jsonb NOT NULL,
    FOREIGN KEY (index_id, scope) REFERENCES reference_scope (index_id, scope),
    UNIQUE (index_id, scope, source_version),
    UNIQUE (index_id, scope, generation),
    CHECK (known_at IS NULL OR (known_at >= received_at AND abandoned_at IS NULL))
);

CREATE INDEX reference_edition_as_of ON reference_edition (index_id, scope, known_at DESC)
    WHERE known_at IS NOT NULL;
CREATE UNIQUE INDEX reference_edition_pending ON reference_edition (index_id, scope) WHERE known_at IS NULL AND abandoned_at IS NULL;
ALTER TABLE reference_import ADD FOREIGN KEY (edition_id) REFERENCES reference_edition(id);

CREATE TABLE reference_identity (
    index_id varchar(40) NOT NULL,
    scope varchar(16) NOT NULL,
    identity_kind varchar(16) NOT NULL,
    canonical_id varchar(40) NOT NULL,
    binding varchar(120) NOT NULL,
    FOREIGN KEY (index_id, scope) REFERENCES reference_scope (index_id, scope),
    PRIMARY KEY (index_id, scope, identity_kind, canonical_id)
);

CREATE TABLE reference_slice (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    edition_id uuid NOT NULL REFERENCES reference_edition(id),
    effective_from timestamptz(6) NOT NULL,
    effective_to timestamptz(6),
    exception_evidence varchar(120),
    calendar jsonb NOT NULL,
    taxonomy jsonb NOT NULL,
    weights jsonb NOT NULL,
    member_count integer NOT NULL CHECK (member_count BETWEEN 1 AND 250),
    weight_coverage jsonb NOT NULL,
    UNIQUE (edition_id, effective_from),
    CHECK (effective_to IS NULL OR effective_from < effective_to)
);

CREATE TABLE reference_member (
    slice_id bigint NOT NULL REFERENCES reference_slice(id),
    company_id uuid NOT NULL,
    issuer_id uuid NOT NULL,
    security_id uuid NOT NULL,
    isin varchar(12) NOT NULL CHECK (isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$'),
    sector_id varchar(120) NOT NULL,
    body jsonb NOT NULL,
    weight_fraction numeric(38,18) GENERATED ALWAYS AS ((body #>> '{position,fraction}')::numeric) STORED,
    outstanding_shares numeric(20,0) GENERATED ALWAYS AS ((body #>> '{position,sharesOutstanding}')::numeric) STORED,
    investible_weight_factor numeric(38,18) GENERATED ALWAYS AS ((body #>> '{position,investibleWeightFactor}')::numeric) STORED,
    adjusted_shares numeric(38,18) GENERATED ALWAYS AS ((body #>> '{position,adjustedShares}')::numeric) STORED,
    PRIMARY KEY (slice_id, company_id),
    UNIQUE (slice_id, issuer_id),
    UNIQUE (slice_id, security_id),
    UNIQUE (slice_id, isin),
    CHECK (weight_fraction BETWEEN 0 AND 1),
    CHECK (outstanding_shares > 0),
    CHECK (investible_weight_factor BETWEEN 0 AND 1),
    CHECK (adjusted_shares >= 0),
    CHECK (weight_fraction IS NOT DISTINCT FROM (body #>> '{position,fraction}')::numeric),
    CHECK (outstanding_shares IS NOT DISTINCT FROM (body #>> '{position,sharesOutstanding}')::numeric),
    CHECK (investible_weight_factor IS NOT DISTINCT FROM (body #>> '{position,investibleWeightFactor}')::numeric),
    CHECK (adjusted_shares IS NOT DISTINCT FROM (body #>> '{position,adjustedShares}')::numeric)
);
CREATE INDEX reference_member_sector ON reference_member (slice_id, sector_id, company_id);

CREATE TABLE reference_listing (
    slice_id bigint NOT NULL,
    listing_id uuid NOT NULL,
    company_id uuid NOT NULL,
    FOREIGN KEY (slice_id, company_id) REFERENCES reference_member (slice_id, company_id),
    PRIMARY KEY (slice_id, listing_id)
);

CREATE TABLE reference_symbol (
    slice_id bigint NOT NULL,
    exchange varchar(20) NOT NULL,
    segment varchar(20) NOT NULL,
    series varchar(20) NOT NULL,
    symbol varchar(40) NOT NULL,
    listing_id uuid NOT NULL,
    FOREIGN KEY (slice_id, listing_id) REFERENCES reference_listing (slice_id, listing_id),
    PRIMARY KEY (slice_id, exchange, segment, series, symbol)
);

CREATE TABLE reference_token (
    slice_id bigint NOT NULL,
    provider varchar(20) NOT NULL,
    provider_token varchar(64) NOT NULL,
    listing_id uuid NOT NULL,
    FOREIGN KEY (slice_id, listing_id) REFERENCES reference_listing (slice_id, listing_id),
    PRIMARY KEY (slice_id, provider, provider_token)
);

CREATE TABLE reference_action (
    edition_id uuid NOT NULL REFERENCES reference_edition(id),
    action_id uuid NOT NULL,
    revision integer NOT NULL CHECK (revision > 0),
    security_id uuid NOT NULL,
    effective_at timestamptz(6),
    body jsonb NOT NULL,
    PRIMARY KEY (edition_id, action_id, revision)
);
CREATE INDEX reference_action_security ON reference_action (edition_id, security_id, action_id, revision);
