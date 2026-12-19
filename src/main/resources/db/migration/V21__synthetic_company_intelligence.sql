CREATE TABLE gmie_fixture_grant (
    plan_id uuid NOT NULL,
    binding text NOT NULL CHECK (binding ~ '^[0-9a-f]{64}$'),
    rights_reference text NOT NULL,
    expires_at timestamptz(6) NOT NULL,
    revoked_at timestamptz(6),
    PRIMARY KEY (plan_id,binding)
);

CREATE UNIQUE INDEX gmie_fixture_one_active_binding ON gmie_fixture_grant(plan_id) WHERE revoked_at IS NULL;

CREATE TABLE gmie_fixture_request (
    id uuid PRIMARY KEY,
    plan_id uuid NOT NULL,
    binding text NOT NULL,
    decision_at timestamptz(6) NOT NULL,
    horizon integer NOT NULL CHECK (horizon IN (1,3,5,10,15,25)),
    expires_at timestamptz(6) NOT NULL,
    due_at timestamptz(6) NOT NULL DEFAULT clock_timestamp(),
    status text NOT NULL DEFAULT 'READY',
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    fence uuid,
    lease_until timestamptz(6),
    assessment_id text,
    received_at timestamptz(6),
    available_at timestamptz(6),
    FOREIGN KEY (plan_id,binding) REFERENCES gmie_fixture_grant,
    UNIQUE (plan_id,binding,decision_at,horizon),
    CHECK ((fence IS NULL)=(lease_until IS NULL)),
    CHECK (decision_at<expires_at)
);
CREATE INDEX gmie_fixture_ready ON gmie_fixture_request(plan_id,binding,due_at) WHERE status='READY';
CREATE INDEX gmie_fixture_pending_witness ON gmie_fixture_request(due_at) WHERE status='STORED';
CREATE INDEX gmie_fixture_request_expiry ON gmie_fixture_request(expires_at);
CREATE INDEX gmie_fixture_request_cut ON gmie_fixture_request(plan_id,binding,horizon,decision_at DESC,available_at);

CREATE TABLE gmie_fixture_assessment (
    plan_id uuid NOT NULL,
    binding text NOT NULL,
    assessment_id text NOT NULL,
    decision_id text NOT NULL,
    payload text NOT NULL CHECK (octet_length(payload)<=262144),
    expires_at timestamptz(6) NOT NULL,
    PRIMARY KEY (plan_id,binding,assessment_id),
    FOREIGN KEY (plan_id,binding) REFERENCES gmie_fixture_grant
);
CREATE INDEX gmie_fixture_assessment_expiry ON gmie_fixture_assessment(expires_at);

CREATE TABLE company_fixture_revision (
    id uuid PRIMARY KEY,
    profile text NOT NULL CHECK (profile IN ('MARKET_ONLY','GMIE_SYNTHETIC')),
    market_cut timestamptz(6) NOT NULL,
    knowledge_cut timestamptz(6) NOT NULL,
    horizon text NOT NULL,
    reference_edition uuid NOT NULL,
    predecessor uuid,
    payload text NOT NULL CHECK (octet_length(payload)<=2097152),
    retain_until timestamptz(6) NOT NULL,
    available_at timestamptz(6),
    UNIQUE (profile,market_cut,knowledge_cut,horizon),
    CHECK (market_cut<=knowledge_cut)
);
CREATE INDEX company_fixture_expiry ON company_fixture_revision(retain_until);
CREATE INDEX company_fixture_chain ON company_fixture_revision(profile,market_cut,horizon,knowledge_cut DESC);

CREATE INDEX calculation_company_cut ON calculation_revision(family,subject,market_cut DESC,variant)
    WHERE known_at IS NOT NULL;
CREATE INDEX gmie_fixture_assessment_lineage ON gmie_fixture_assessment
    USING GIN ((payload::jsonb->'rows') jsonb_path_ops);
