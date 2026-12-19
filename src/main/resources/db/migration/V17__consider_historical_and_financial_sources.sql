-- The work generation ledger stays independent from source consideration.
ALTER TABLE history_result ADD COLUMN calculation_considered_at timestamptz(6),
    ADD COLUMN calculation_disposition text CHECK (calculation_disposition IN ('QUEUED','COALESCED','EXPIRED','UNQUALIFIED'));
ALTER TABLE financial_filing ADD COLUMN calculation_considered_at timestamptz(6),
    ADD COLUMN calculation_disposition text CHECK (calculation_disposition IN ('QUEUED','COALESCED','EXPIRED','UNQUALIFIED'));

CREATE INDEX historical_calculation_consideration ON history_result(witnessed_at,window_id)
    WHERE witnessed_at IS NOT NULL AND calculation_considered_at IS NULL AND calculation_enqueued_at IS NULL;
CREATE INDEX financial_calculation_consideration ON financial_filing(source,known_at,id)
    WHERE known_at IS NOT NULL AND calculation_considered_at IS NULL AND calculation_enqueued_at IS NULL;
