package com.zerored.sentinel.intelligence;

import java.util.UUID;

import com.zerored.sentinel.config.SentinelSettings;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Repository
@DependsOnDatabaseInitialization
public class SourceWithdrawals {
    public enum Kind { MARKET,HISTORY }

    private final JdbcTemplate jdbc;
    private final String schema;

    public SourceWithdrawals(JdbcTemplate jdbc,SentinelSettings settings) {
        this.jdbc=jdbc;schema=settings.storage().schema()+".";
    }

    public boolean withdraw(Kind kind,UUID id) {
        String input=switch (kind) {
            case MARKET -> """
                    SELECT x.id,o.retain_until FROM %1$smarket_outbox x JOIN %1$smarket_observation o
                        ON o.id=x.id AND o.received_at=x.received_at
                    WHERE x.id=? AND x.scope='SYNTHETIC' AND o.scope='SYNTHETIC' AND x.durable_seen_at IS NOT NULL
                    """.formatted(schema);
            case HISTORY -> """
                    SELECT r.window_id,r.retain_until FROM %1$shistory_result r
                    WHERE r.window_id=? AND r.witnessed_at IS NOT NULL AND EXISTS (
                        SELECT 1 FROM %1$shistory_revision v JOIN %1$sreference_edition e ON e.id=v.reference_edition
                        WHERE v.result_id=r.window_id AND v.provider='kite-fixture' AND e.scope='SYNTHETIC')
                    """.formatted(schema);
        };
        int inserted=jdbc.update("""
                INSERT INTO %1$sanalytical_source_withdrawal(source_kind,source_id,retain_until)
                SELECT ?,target.* FROM (%2$s) target WHERE target.retain_until>clock_timestamp()
                ON CONFLICT DO NOTHING
                """.formatted(schema,input),kind.name(),id);
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            jdbc.update("UPDATE "+schema+"analytical_source_withdrawal SET available_at=clock_timestamp()"+
                    " WHERE source_kind=? AND source_id=? AND available_at IS NULL",kind.name(),id);
        }
        return inserted==1||Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM "+schema+"analytical_source_withdrawal WHERE source_kind=? AND source_id=?)",
                Boolean.class,kind.name(),id));
    }

    public int reconcile(String lane) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            jdbc.update("""
                    WITH pending AS (
                        SELECT source_kind,source_id FROM %1$sanalytical_source_withdrawal WHERE available_at IS NULL
                        ORDER BY witnessed_at,source_kind,source_id LIMIT 32 FOR UPDATE SKIP LOCKED
                    )
                    UPDATE %1$sanalytical_source_withdrawal w SET available_at=clock_timestamp() FROM pending
                    WHERE (w.source_kind,w.source_id)=(pending.source_kind,pending.source_id)
                    """.formatted(schema));
        }
        return jdbc.queryForObject("SELECT "+schema+"reconcile_analytical_withdrawal(?)",Integer.class,lane);
    }
}
