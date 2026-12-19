CREATE TABLE financial_expectation (
    id uuid PRIMARY KEY,
    source text NOT NULL CHECK (source LIKE 'synthetic-%'),
    issuer uuid NOT NULL,
    context jsonb NOT NULL,
    period jsonb NOT NULL,
    definition text NOT NULL,
    published_upper timestamptz(6) NOT NULL,
    received_at timestamptz(6) NOT NULL,
    known_at timestamptz(6),
    retain_until timestamptz(6) NOT NULL,
    withdrawn_at timestamptz(6),
    estimate numeric(38,18),
    CHECK (published_upper<=received_at AND received_at<retain_until),
    CHECK (known_at IS NULL OR known_at>=received_at)
);
CREATE INDEX financial_expectation_selection ON financial_expectation (source,issuer,definition,published_upper DESC)
    WHERE known_at IS NOT NULL;
CREATE INDEX financial_expectation_unwitnessed ON financial_expectation (received_at,id) WHERE known_at IS NULL;
