-- Preserve earlier audit rows. Enforce the v2 accounting bound on new and changed attempts.
ALTER TABLE reference_import
    ADD CONSTRAINT reference_import_rejected_record_bound
    CHECK (rejected_records <= submitted_records) NOT VALID;
