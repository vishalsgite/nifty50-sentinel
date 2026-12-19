CREATE TABLE basket_fixture_revision (
    id uuid PRIMARY KEY,
    predecessor uuid UNIQUE,
    company_revision uuid NOT NULL REFERENCES company_fixture_revision(id) ON DELETE CASCADE,
    profile text NOT NULL CHECK(profile IN ('MARKET_ONLY','FINANCIAL','GMIE_SYNTHETIC')),
    horizon text NOT NULL,
    start_cut timestamptz(6) NOT NULL,
    market_cut timestamptz(6) NOT NULL,
    knowledge_cut timestamptz(6) NOT NULL,
    policy_sha256 varchar(64) NOT NULL,
    payload text NOT NULL CHECK (octet_length(payload)<=2097152),
    retain_until timestamptz(6) NOT NULL,
    available_at timestamptz(6),
    CHECK(start_cut<market_cut AND market_cut<=knowledge_cut AND knowledge_cut<retain_until),
    UNIQUE(profile,horizon,start_cut,market_cut,knowledge_cut)
);
CREATE INDEX basket_fixture_chain ON basket_fixture_revision(profile,horizon,start_cut,market_cut,knowledge_cut DESC);
CREATE INDEX basket_fixture_company ON basket_fixture_revision(company_revision);
CREATE INDEX basket_fixture_expiry ON basket_fixture_revision(retain_until);
