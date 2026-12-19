package com.zerored.sentinel.technical;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.intelligence.CalculationDispatch.Work;
import com.zerored.sentinel.intelligence.CalculationLedger;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

final class TechnicalStateStore {
    private static final int MAX_BYTES=4_194_304;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final CalculationLedger ledger;
    private final String schema;
    private final tools.jackson.databind.json.JsonMapper json=ReferenceFormat.mapper();

    TechnicalStateStore(JdbcTemplate jdbc,PlatformTransactionManager transactions,CalculationLedger ledger,String schema) {
        this.jdbc=jdbc;
        this.tx=new TransactionTemplate(transactions);
        this.tx.setTimeout(15);
        this.ledger=ledger;
        this.schema=schema+".";
    }

    record Saved(TechnicalAssembly.Prefix prefix,TechnicalEngine.Checkpoint state) {}
    record Loaded(Saved saved,Duration age) {}

    Loaded load(UUID listing,Interval interval,String policy,TechnicalInputs.Cut cut) {
        var rows=jdbc.query("""
                SELECT c.body,c.recorded_at,clock_timestamp() AS observed
                FROM %1$stechnical_live_checkpoint c
                JOIN %1$scalculation_revision r ON r.id=c.result_id
                JOIN %1$scalculation_dispatch_grant g ON g.kind='LIVE' AND g.grant_id=c.dispatch_grant_id
                WHERE c.listing=? AND c.candle_interval=? AND c.policy=?
                    AND c.market_cut<? AND c.input_cut<? AND r.known_at<?
                    AND c.retain_until>clock_timestamp() AND r.retain_until>clock_timestamp()
                    AND r.invalidated_at IS NULL AND g.until_at>clock_timestamp()
                """.formatted(schema),(rs,i)-> new Loaded(json.readValue(rs.getString(1),Saved.class),
                    Duration.between(rs.getObject(2,OffsetDateTime.class),rs.getObject(3,OffsetDateTime.class))),
                listing,interval.name(),policy,sql(cut.market()),sql(cut.knowledge()),sql(cut.knowledge()));
        return rows.isEmpty()?null:rows.getFirst();
    }

    UUID append(CalculationLedger.Draft draft,Work work,String policy,Saved state) {
        byte[] encoded=json.writeValueAsBytes(state);
        if (encoded.length>MAX_BYTES) return ledger.appendOperational(draft,work);
        String body=new String(encoded,java.nio.charset.StandardCharsets.UTF_8);
        return tx.execute(ignored -> {
            var id=ledger.appendOperational(draft,work);
            // The ledger holds the exact work row and grant through this transaction.
            jdbc.update("""
                    INSERT INTO %1$stechnical_live_checkpoint AS old
                        (listing,candle_interval,market_cut,input_cut,retain_until,result_id,dispatch_grant_id,policy,body)
                    SELECT ?,?,?,?,?,?,w.lease_grant_id,?,? FROM %1$scalculation_work w
                    WHERE w.kind='LIVE' AND w.subject=? AND w.variant=? AND w.market_cut=? AND w.generation=? AND w.fence=?
                    ON CONFLICT (listing,candle_interval) DO UPDATE SET
                       market_cut=excluded.market_cut,input_cut=excluded.input_cut,recorded_at=excluded.recorded_at,
                       retain_until=excluded.retain_until,result_id=excluded.result_id,
                       dispatch_grant_id=excluded.dispatch_grant_id,policy=excluded.policy,body=excluded.body
                    WHERE (old.market_cut,old.input_cut)<(excluded.market_cut,excluded.input_cut)
                    """.formatted(schema),work.subject(),state.prefix().series().interval().name(),sql(draft.marketCut()),
                    sql(draft.inputCut()),sql(draft.retainUntil()),id,policy,body,work.subject(),work.variant(),
                    sql(work.market()),work.generation(),work.fence());
            return id;
        });
    }

    void expire() {
        jdbc.update("""
                DELETE FROM %1$stechnical_live_checkpoint WHERE ctid IN (
                    SELECT ctid FROM %1$stechnical_live_checkpoint WHERE retain_until<=clock_timestamp()
                    ORDER BY retain_until LIMIT 64 FOR UPDATE SKIP LOCKED)
                """.formatted(schema));
    }
}
