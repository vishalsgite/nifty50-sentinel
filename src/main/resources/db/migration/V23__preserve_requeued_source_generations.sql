-- Deleting a completed work row does not retire its source identity. A later
-- withdrawal can enqueue the same source, cut and variant with a fresh default 1.
CREATE FUNCTION preserve_source_generation() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE last_generation bigint;
BEGIN
    IF TG_OP='UPDATE' AND NEW.generation=OLD.generation AND NEW.source_id=OLD.source_id
       AND (NEW.fence IS NULL OR OLD.first_claimed_at IS NOT NULL) THEN
        RETURN NEW;
    END IF;
    -- Exact prefix of the existing outcome primary key. Recheck at first claim
    -- in case a conflicting completion committed while the INSERT was waiting.
    SELECT generation INTO last_generation FROM calculation_work_outcome
    WHERE kind=NEW.kind AND subject=NEW.subject AND variant=NEW.variant
        AND market_cut=NEW.market_cut AND source_id=NEW.source_id
    ORDER BY generation DESC LIMIT 1;
    IF last_generation >= NEW.generation THEN
        NEW.generation=last_generation+1;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER calculation_requeued_generation
BEFORE INSERT OR UPDATE OF generation,source_id,fence ON calculation_work
FOR EACH ROW EXECUTE FUNCTION preserve_source_generation();
