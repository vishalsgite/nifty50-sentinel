package com.zerored.sentinel.forecast;

import java.time.Instant;
import java.util.List;

import com.zerored.sentinel.market.MarketCalendar.Window;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

/** Compact accounting for the complete approved cohort and registered horizon set. */
final class ProspectiveSchedule {
    enum Failure { WITHHELD, SOURCE_UNAVAILABLE, AUTHORITY_UNAVAILABLE, QUEUE_UNAVAILABLE, RUNTIME_UNAVAILABLE }
    record Slot(Instant decision, Window session) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String table;
    private final String model;
    private final String grant;

    ProspectiveSchedule(JdbcTemplate jdbc,TransactionTemplate tx,String schema,String model,String grant) {
        this.jdbc=jdbc;
        this.tx=tx;
        this.table=schema+".prospective_decision";
        this.model=model;
        this.grant=grant;
    }

    void enroll(List<Slot> slots, Instant expiry, String calendar, List<String> horizons) {
        tx.executeWithoutResult(status -> {
            for (var slot:slots) jdbc.update("""
                    INSERT INTO %s(model_id,decision,grant_digest,calendar_sha256,session_start,session_end,approval_expiry,horizons)
                    SELECT ?,?,?,?,?,?,?,string_to_array(?,',') WHERE ? >= clock_timestamp()
                    ON CONFLICT(model_id,decision) DO NOTHING
                    """.formatted(table),model,sql(slot.decision()),grant,calendar,sql(slot.session().from()),
                    sql(slot.session().to()),sql(expiry),String.join(",",horizons),sql(slot.decision()));
        });
    }

    boolean enrolled() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM "+table+
                " WHERE model_id=? AND grant_digest=?)",Boolean.class,model,grant));
    }

    // The SQL clock gates admission and throttles retries even with concurrent scheduler instances.
    Instant begin(Instant decision) {
        return jdbc.query("""
                UPDATE %s SET attempted_at=clock_timestamp(),attempt_active=true
                WHERE model_id=? AND decision=? AND grant_digest=? AND disposition='SCHEDULED'
                  AND clock_timestamp()>=decision+interval '125 milliseconds'
                  AND clock_timestamp()<least(approval_expiry,decision+interval '20 seconds')
                  AND (attempted_at IS NULL OR attempted_at<=clock_timestamp()-
                       CASE WHEN attempt_active THEN interval '10 seconds' ELSE interval '1 second' END)
                RETURNING attempted_at
                """.formatted(table),(rs,i)->ProspectiveEvidence.time(rs,"attempted_at"),model,sql(decision),grant)
                .stream().findFirst().orElse(null);
    }

    void failed(Instant decision, Instant attempt, Failure reason) {
        jdbc.update("""
                UPDATE %s SET last_failure=?,attempt_active=false WHERE model_id=? AND decision=? AND grant_digest=?
                  AND disposition='SCHEDULED' AND attempted_at=?
                """.formatted(table),reason.name(),model,sql(decision),grant,sql(attempt));
    }

    boolean freeze(Instant decision,Instant attempt,String cut,Runnable publish) {
        return Boolean.TRUE.equals(tx.execute(status -> {
            if (jdbc.queryForList("""
                    SELECT 1 FROM %s WHERE model_id=? AND decision=? AND grant_digest=? AND disposition='SCHEDULED'
                      AND attempted_at=? AND attempt_active
                      AND clock_timestamp()<least(approval_expiry,decision+interval '30 seconds')
                    FOR UPDATE
                    """.formatted(table),Integer.class,model,sql(decision),grant,sql(attempt)).isEmpty()) return false;
            publish.run();
            int changed=jdbc.update("""
                    UPDATE %s SET disposition='FROZEN',attempt_active=false,finalized_at=clock_timestamp(),cut_id=?
                    WHERE model_id=? AND decision=?
                      AND clock_timestamp()<least(approval_expiry,decision+interval '30 seconds')
                    """.formatted(table),cut,model,sql(decision));
            // A cut and all its horizon jobs are atomic with the schedule record.
            if (changed!=1) status.setRollbackOnly();
            return changed==1;
        }));
    }

    void reconcile() {
        jdbc.update("""
                WITH due AS (
                    SELECT model_id,decision FROM %1$s WHERE disposition='SCHEDULED' AND decision<=clock_timestamp()
                      AND clock_timestamp()>=least(approval_expiry,decision+interval '30 seconds')
                    ORDER BY decision,model_id LIMIT 64 FOR UPDATE SKIP LOCKED
                )
                UPDATE %1$s s SET finalized_at=clock_timestamp(),attempt_active=false,disposition=
                    CASE WHEN s.approval_expiry<=s.decision+interval '30 seconds'
                          AND s.approval_expiry<=clock_timestamp() THEN 'AUTHORITY_UNAVAILABLE'
                         WHEN s.attempt_active THEN 'RUNTIME_UNAVAILABLE'
                         WHEN s.last_failure IS NOT NULL THEN s.last_failure
                         WHEN s.attempted_at IS NULL THEN 'MISSED_DEADLINE'
                         ELSE 'RUNTIME_UNAVAILABLE' END
                FROM due WHERE s.model_id=due.model_id AND s.decision=due.decision
                """.formatted(table));
    }
}
