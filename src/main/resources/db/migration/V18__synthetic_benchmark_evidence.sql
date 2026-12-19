CREATE TABLE technical_benchmark_observation (
    id uuid PRIMARY KEY,
    source varchar(80) NOT NULL CHECK(source LIKE 'synthetic-%'),
    authority uuid NOT NULL,
    index_id varchar(40) NOT NULL,
    candle_interval text NOT NULL CHECK (candle_interval IN ('MINUTE','FIVE_MINUTES','FIFTEEN_MINUTES')),
    calendar_sha256 varchar(64) NOT NULL,
    market_at timestamptz(6) NOT NULL,
    revision integer NOT NULL CHECK (revision>0),
    predecessor uuid UNIQUE REFERENCES technical_benchmark_observation(id),
    index_points numeric(24,8) CHECK (index_points > 0),
    received_at timestamptz(6) NOT NULL,
    witnessed_at timestamptz(6),
    retain_until timestamptz(6) NOT NULL,
    UNIQUE(source,authority,index_id,candle_interval,calendar_sha256,market_at,revision),
    CHECK ((revision=1 AND predecessor IS NULL AND index_points IS NOT NULL) OR
           (revision>1 AND predecessor IS NOT NULL)),
    CHECK (market_at<=received_at AND received_at<retain_until),
    CHECK (witnessed_at IS NULL OR (received_at<=witnessed_at AND witnessed_at<retain_until))
);
