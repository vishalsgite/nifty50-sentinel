package com.zerored.sentinel.technical;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.reference.ReferenceFormat;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.instant;
import static com.zerored.sentinel.intelligence.CalculationLedger.sql;

final class BenchmarkStore {
    record Input(Interval interval,Instant marketAt,int revision,UUID predecessor,BigDecimal indexPoints) {}
    record Policy(String source,UUID authority,String index,String calendar,Instant fixtureExpiresAt) {
        Policy {
            if (source!=null&&(!ReferenceFormat.matches(source,"synthetic-[A-Za-z0-9_.-]{1,60}")||authority==null)) {
                throw new IllegalArgumentException("Benchmark needs a scoped synthetic source and authority");
            }
        }
    }
    record Point(UUID id,int revision,UUID predecessor,Instant marketAt,Instant available,
                 Instant retainUntil,BigDecimal indexPoints) {}
    record Comparison(Policy policy,TechnicalInputs.Cut cut,RelativeMath.Fit fit,List<String> currentInputs) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String table;
    private final Policy policy;

    BenchmarkStore(JdbcTemplate jdbc,PlatformTransactionManager transactions,String schema,Policy policy) {
        this.jdbc=jdbc;
        this.tx=new TransactionTemplate(transactions);
        tx.setTimeout(10);
        table=schema+".technical_benchmark_observation";
        this.policy=policy;
    }

    UUID admit(Input input) {
        var snapped=input==null?null:input.indexPoints();
        if (input==null||policy.source()==null||input.interval()==null||input.interval().daily()
                ||!ReferenceFormat.instant(input.marketAt())||input.revision()<1
                ||input.revision()==1&&(input.predecessor()!=null||snapped==null)
                ||input.revision()>1&&input.predecessor()==null
                ||snapped!=null&&(snapped.signum()<=0||snapped.scale()>8||snapped.precision()-snapped.scale()>16)) {
            throw new IllegalArgumentException("Invalid synthetic benchmark revision");
        }
        var coordinate=policy.source()+"/"+policy.authority()+"/"+policy.index()+"/"+policy.calendar()+"/"
                +input.interval()+"/"+input.marketAt();
        var accepted=tx.execute(ignored -> {
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?,0))",rs->{},table+"/"+coordinate);
            var now=instant(jdbc.queryForObject("SELECT clock_timestamp()",OffsetDateTime.class));
            if (input.marketAt().isAfter(now)||!now.isBefore(policy.fixtureExpiresAt())) {
                throw new IllegalArgumentException("Synthetic benchmark evidence outside its clock or rights");
            }
            var id=UUID.nameUUIDFromBytes((coordinate+"/"+input.revision()).getBytes(StandardCharsets.UTF_8));
            var replay=jdbc.query("SELECT * FROM "+table+" WHERE id=?",(rs,i)->point(rs),id);
            if (!replay.isEmpty()) {
                var existing=replay.getFirst();
                boolean samePoints=snapped==null?existing.indexPoints()==null:
                        existing.indexPoints()!=null&&snapped.compareTo(existing.indexPoints())==0;
                if (!samePoints||!java.util.Objects.equals(existing.predecessor(),input.predecessor())) {
                    throw new IllegalArgumentException("Conflicting benchmark replay");
                }
                return id;
            }
            var stored=jdbc.query("""
                    SELECT * FROM %s
                    WHERE source=? AND authority=? AND index_id=? AND calendar_sha256=? AND candle_interval=? AND market_at=?
                    ORDER BY revision DESC LIMIT 1
                    """.formatted(table),(rs,i)->point(rs),policy.source(),policy.authority(),policy.index(),policy.calendar(),
                    input.interval().name(),sql(input.marketAt()));
            var previous=stored.isEmpty()?null:stored.getFirst();
            if (previous==null?input.revision()!=1:input.revision()!=previous.revision()+1
                    ||!previous.id().equals(input.predecessor())) {
                throw new IllegalArgumentException("Unordered benchmark revision");
            }
            jdbc.update("INSERT INTO "+table+"""
                    (id,source,authority,index_id,candle_interval,calendar_sha256,market_at,revision,predecessor,
                     index_points,received_at,retain_until) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)
                    """,id,policy.source(),policy.authority(),policy.index(),input.interval().name(),policy.calendar(),
                    sql(input.marketAt()),input.revision(),input.predecessor(),snapped,sql(now),sql(policy.fixtureExpiresAt()));
            return id;
        });
        // An observation must be committed before it receives its knowledge witness.
        jdbc.update("UPDATE "+table+" SET witnessed_at=clock_timestamp() WHERE id=? AND witnessed_at IS NULL "
                +"AND retain_until>clock_timestamp()",accepted);
        return accepted;
    }

    TechnicalController.IndexAnchor anchor(Instant market,Instant knowledge,int seconds) {
        if (policy.source()==null || seconds<1 || seconds>15) return null;
        // Select the revision head before inspecting value, so a withdrawal cannot revive an older level.
        return jdbc.query("""
                SELECT * FROM %s WHERE source=? AND authority=? AND index_id=? AND calendar_sha256=?
                    AND candle_interval='MINUTE' AND market_at>=? AND market_at<? AND witnessed_at<?
                ORDER BY market_at DESC,revision DESC LIMIT 1
                """.formatted(table),(rs,n)->new TechnicalController.IndexAnchor(policy.source(),policy.authority(),
                        policy.index(),policy.calendar(),rs.getObject("id",UUID.class),
                        instant(rs.getObject("market_at",OffsetDateTime.class)),
                        instant(rs.getObject("witnessed_at",OffsetDateTime.class)),
                        instant(rs.getObject("retain_until",OffsetDateTime.class)),rs.getBigDecimal("index_points")),
                policy.source(),policy.authority(),policy.index(),policy.calendar(),sql(market.minusSeconds(seconds)),
                sql(market),sql(knowledge)).stream().findFirst().orElse(null);
    }

    Comparison compare(List<TechnicalInputs.Bar> bars,Interval interval,TechnicalInputs.Cut cut,
                       TechnicalInputs.Windows windows) {
        var currentFrom=cut.market().minus(interval.duration());
        var cash=new ArrayList<RelativeMath.Return>();
        var labels=new ArrayList<String>();
        var history=bars.subList(Math.max(0,bars.size()-513),bars.size());
        String grid=interval.name();
        for (int i=1;i<history.size();i++) {
            var before=history.get(i-1);
            var after=history.get(i);
            if (!cut.admits(before)||!cut.admits(after)||before.sessionNumber()!=after.sessionNumber()
                    ||!before.to().equals(after.from())) continue;
            var known=before.available().isAfter(after.available())?before.available():after.available();
            cash.add(new RelativeMath.Return(before.revision()+"+"+after.revision(),before.to(),after.to(),known,grid,
                    policy.calendar(),after.close()/before.close()-1));
        }
        var first=cash.isEmpty()?currentFrom:cash.getFirst().from();
        var bench=returns(interval,first,cut);
        var cashCurrent=cash.stream().filter(r -> r.to().equals(cut.market())).findFirst().orElse(null);
        var benchCurrent=bench.stream().filter(r -> r.to().equals(cut.market())).findFirst().orElse(null);
        if (cashCurrent!=null) labels.add(cashCurrent.evidence());
        if (benchCurrent!=null) labels.add(benchCurrent.evidence());
        return new Comparison(policy,cut,RelativeMath.measured(cashCurrent,benchCurrent,null,cash,bench,currentFrom,cut,
                windows.minPairs(),windows.benchmarkVarianceFloor()),List.copyOf(labels));
    }

    private List<RelativeMath.Return> returns(Interval interval,Instant first,TechnicalInputs.Cut cut) {
        if (policy.source()==null||interval.daily()) return List.of();
        var selected=jdbc.query("""
                SELECT * FROM (
                    SELECT DISTINCT ON (market_at) * FROM %s
                    WHERE source=? AND authority=? AND index_id=? AND calendar_sha256=? AND candle_interval=?
                      AND market_at>=? AND market_at<=? AND witnessed_at<?
                    ORDER BY market_at,revision DESC
                ) head WHERE retain_until>clock_timestamp() AND index_points IS NOT NULL
                ORDER BY market_at LIMIT 4097
                """.formatted(table),(rs,i)->point(rs),policy.source(),policy.authority(),policy.index(),policy.calendar(),
                interval.name(),sql(first),sql(cut.market()),sql(cut.knowledge()));
        if (selected.size()>4096) throw new IllegalArgumentException("Benchmark window exceeds bound");
        var result=new ArrayList<RelativeMath.Return>();
        for (int i=1;i<selected.size();i++) {
            var a=selected.get(i-1);
            var b=selected.get(i);
            if (!a.marketAt().plus(interval.duration()).equals(b.marketAt())) continue;
            var known=a.available().isAfter(b.available())?a.available():b.available();
            result.add(new RelativeMath.Return("benchmark/"+a.id()+"/"+b.id(),a.marketAt(),b.marketAt(),known,
                    interval.name(),policy.calendar(),b.indexPoints().doubleValue()/a.indexPoints().doubleValue()-1));
        }
        return List.copyOf(result);
    }

    private static Point point(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Point(rs.getObject("id",UUID.class),rs.getInt("revision"),rs.getObject("predecessor",UUID.class),
                instant(rs.getObject("market_at",OffsetDateTime.class)),benchmarkWitness(rs),
                instant(rs.getObject("retain_until",OffsetDateTime.class)),rs.getBigDecimal("index_points"));
    }
    private static Instant benchmarkWitness(java.sql.ResultSet rs) throws java.sql.SQLException {
        var witnessed=rs.getObject("witnessed_at",OffsetDateTime.class);
        return witnessed==null?null:witnessed.toInstant();
    }
}
