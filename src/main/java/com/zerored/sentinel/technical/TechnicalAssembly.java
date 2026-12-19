package com.zerored.sentinel.technical;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.history.History;
import com.zerored.sentinel.history.History.Interval;
import com.zerored.sentinel.market.MarketCalendar;
import com.zerored.sentinel.market.MarketData.Observation;
import com.zerored.sentinel.market.MarketData.Phase;
import com.zerored.sentinel.reference.ReferenceData.ActionStatus;
import com.zerored.sentinel.reference.ReferenceData.Scope;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.ReferenceQuery.Status;
import com.zerored.sentinel.reference.ReferenceQueryService;
import org.springframework.jdbc.core.JdbcTemplate;

import static com.zerored.sentinel.intelligence.CalculationLedger.*;
import static com.zerored.sentinel.technical.TechnicalInputs.*;

final class TechnicalAssembly {
    private final JdbcTemplate jdbc;
    private final String prefix;
    private final ReferenceQueryService reference;
    private final MarketCalendar calendar;
    private final TechnicalSettings settings;
    private final Clock clock;
    private final tools.jackson.databind.json.JsonMapper json=ReferenceFormat.mapper();

    TechnicalAssembly(JdbcTemplate jdbc,String schema,ReferenceQueryService reference,MarketCalendar calendar,
                      TechnicalSettings settings,Clock clock) {
        this.jdbc=jdbc; prefix=schema+"."; this.reference=reference; this.calendar=calendar; this.settings=settings; this.clock=clock;
    }

    record Prefix(Series series,UUID edition,LocalDate from,Cut cut,Instant retention,int expected,
                  List<String> revisions,List<String> actions,Instant lastFrom,long generation) {}
    record Assembled(Series series,List<Bar> bars,Instant retention,Double floatShares,int expected,int withheld,
                     boolean latestComplete,UUID edition,List<String> actions,Prefix reused,List<String> revisions,
                     Instant lastFrom,long generation) {
        Prefix prefix(LocalDate from,Cut cut) {
            return new Prefix(series,edition,from,cut,retention,expected,revisions,actions,lastFrom,generation);
        }
    }
    private record Axis(LocalDate date,long session,int slot,int count,String shape,Instant end,long sequence,int comparableSessionMinutes) {}

    Assembled bars(UUID listing,Interval interval,LocalDate from,TechnicalInputs.Cut cut,Source source) {
        return bars(listing,interval,from,cut,source,null);
    }

    Assembled bars(UUID listing,Interval interval,LocalDate from,Cut cut,Source source,Prefix previous) {
        var day=LocalDate.ofInstant(cut.market(),History.EXCHANGE_ZONE);
        if (from==null||from.isAfter(day)||from.isBefore(day.minusDays(366))) throw new IllegalArgumentException("Invalid technical date range");
        var identity=reference.listing(reference.cut(Scope.SYNTHETIC,cut.market().minusNanos(1000),cut.knowledge()),listing);
        if (identity.status()!=Status.AVAILABLE || !listing.equals(identity.data().listingId())
                || !listing.equals(identity.data().member().primaryListing().id())
                || identity.data().member().primaryListing().status()!=com.zerored.sentinel.reference.ReferenceData.ListingStatus.ACTIVE) throw new IllegalArgumentException("Listing authority unavailable at the technical cut");
        var member=identity.data().member();
        var series=new Series(member.companyId(),member.securityId(),listing,interval,source,
                Basis.CASH_RAW,source==Source.LIVE_SNAPSHOT_BAR?"kite-raw-snapshots":"kite-fixture-unadjusted",
                settings.calendarSha256());
        var actions=reference.actions(reference.cut(Scope.SYNTHETIC,cut.market(),cut.knowledge()),member.securityId());
        var breaks=new java.util.HashSet<LocalDate>();
        if (actions.status()!=Status.AVAILABLE) throw new IllegalArgumentException("Corporate-action authority unavailable");
        var heads=new HashMap<UUID,com.zerored.sentinel.reference.ReferenceData.CorporateAction>();
        for(var action:actions.data()) {
            if (action.publishedThrough().isBefore(cut.knowledge())) heads.merge(action.id(),action,
                    (a,b)->a.revision()>b.revision()?a:b);
        }
        for(var action:heads.values()) {
            if (action.status()!=ActionStatus.WITHDRAWN) {
                if (action.effectiveAt()!=null) breaks.add(LocalDate.ofInstant(action.effectiveAt(),History.EXCHANGE_ZONE));
                else if(action.exDate()!=null) breaks.add(action.exDate());
            }
        }
        var axis=axis(from,day,interval,identity.membership().calendar(),cut,breaks);
        var actionProof=heads.values().stream().filter(action -> {
            var date=action.effectiveAt()==null?action.exDate():LocalDate.ofInstant(action.effectiveAt(),History.EXCHANGE_ZONE);
            return date==null||!date.isBefore(from)&&!date.isAfter(day);
        }).map(action -> "action/"+action.id()+"/"+action.revision()+"/"+action.status()).sorted().toList();
        var edition=identity.provenance().editionId();
        long generation=source==Source.LIVE_SNAPSHOT_BAR&&!interval.daily()?jdbc.queryForObject("""
                SELECT COALESCE((SELECT generation FROM %1$stechnical_candle_progress
                    WHERE security_id=? AND minutes=?),0)
                """.formatted(prefix),Long.class,series.security(),(int)interval.duration().toMinutes()):0L;
        var retained=source==Source.LIVE_SNAPSHOT_BAR&&previous!=null
                && previous.series().equals(series)&&previous.edition().equals(edition)
                && previous.from().equals(from)&&previous.actions().equals(actionProof)
                && previous.cut().market().isBefore(cut.market())&&previous.cut().knowledge().isBefore(cut.knowledge())
                && previous.retention().isAfter(clock.instant())
                && axis.values().stream().filter(a -> !a.end().isAfter(previous.cut().market())).count()==previous.expected()
                && !prefixChanged(series,from,previous,cut)&&!prefixWithdrawn(series,from,previous.cut(),cut)
                ? previous : null;
        var first=retained==null?from.atStartOfDay(History.EXCHANGE_ZONE).toInstant():retained.cut().market();
        var rows=source==Source.LIVE_SNAPSHOT_BAR
                ? liveRows(listing,member.securityId(),interval,first,cut)
                : historicalRows(listing,member.securityId(),interval,from,day,cut);
        if (rows.size()>settings.maximumBars()) throw new IllegalArgumentException("Technical input exceeds configured bound");
        var output=new ArrayList<Bar>();
        Instant expires=settings.fixtureExpiresAt();
        if (identity.provenance().approvalExpiresAt()!=null && identity.provenance().approvalExpiresAt().isBefore(expires)) {
            expires=identity.provenance().approvalExpiresAt();
        }
        for (var row:rows) {
            var position=axis.get(row.from());
            if (position==null||!position.end().equals(row.to())||!"COMPLETE".equals(row.disposition())||row.candle()==null) continue;
            Bar bar;
            if (source==Source.LIVE_SNAPSHOT_BAR) {
                if (!identity.provenance().editionId().equals(row.edition())) continue;
                var value=json.readValue(row.candle(),com.zerored.sentinel.market.CandleMath.Candle.class);
                var proof=identity.membership().calendar();
                if (!value.intervalElapsed()||!proof.id().equals(value.session().calendarId())
                        ||!proof.version().equals(value.session().calendarVersion())
                        ||!proof.evidence().equals(value.session().evidence())) continue;
                bar=new Bar(row.id(),series,row.edition(),row.from(),row.to(),row.available(),position.sequence(),
                        position.date(),position.session(),position.shape(),position.slot(),position.count(),
                        value.openPaise()/100.0,value.highPaise()/100.0,value.lowPaise()/100.0,value.closePaise()/100.0,
                        value.exactVolume(),true,position.comparableSessionMinutes());
            } else {
                if (!settings.calendarSha256().equals(row.calendar())) continue;
                var value=json.readValue(row.candle(),History.Candle.class).values();
                bar=new Bar(row.id(),series,row.edition(),row.from(),row.to(),row.available(),position.sequence(),
                        position.date(),position.session(),position.shape(),position.slot(),position.count(),
                        value.open().doubleValue(),value.high().doubleValue(),value.low().doubleValue(),value.close().doubleValue(),
                        value.volume(),true,position.comparableSessionMinutes());
            }
            output.add(bar);
            if(row.expires().isBefore(expires))expires=row.expires();
        }
        var revisions=new ArrayList<String>();
        if (retained!=null) {
            revisions.addAll(retained.revisions());
            if (retained.retention().isBefore(expires)) expires=retained.retention();
        }
        for (var bar:output) revisions.add(bar.revision());
        if (revisions.size()>settings.maximumBars()) throw new IllegalArgumentException("Technical input exceeds configured bound");
        Double quantity=null;
        if(member.position()!=null&&member.position().sharesOutstanding()!=null&&member.position().investibleWeightFactor()!=null) {
            quantity=member.position().sharesOutstanding().multiply(member.position().investibleWeightFactor()).doubleValue();
        }
        var expectedLatest = axis.entrySet().stream().filter(e -> e.getValue().date().equals(day))
                .map(java.util.Map.Entry::getKey).max(Instant::compareTo).orElse(null);
        var lastFrom=output.isEmpty()?retained==null?null:retained.lastFrom():output.getLast().from();
        boolean latestComplete = lastFrom!=null&&lastFrom.equals(expectedLatest);
        return new Assembled(series,List.copyOf(output),expires,quantity,axis.size(),axis.size()-revisions.size(),
                latestComplete,edition,actionProof,retained,List.copyOf(revisions),lastFrom,generation);
    }

    private record InputRow(String id,UUID edition,Instant from,Instant to,Instant available,Instant expires,
                            String disposition,String calendar,String candle) {}

    int reconcileHistoryObligations() {
        return jdbc.update("""
                WITH health AS MATERIALIZED (
                    SELECT clock_timestamp() AS observed
                    FROM %1$scalculation_dispatch_grant WHERE kind='HISTORY' AND until_at>clock_timestamp() FOR SHARE
                ), pending AS MATERIALIZED (
                    SELECT r.window_id,r.retain_until,r.witnessed_at,r.disposition
                    FROM %1$shistory_result r JOIN %1$shistory_window w ON w.id=r.window_id CROSS JOIN health
                    WHERE r.witnessed_at IS NOT NULL AND r.calculation_considered_at IS NULL
                      AND r.calculation_enqueued_at IS NULL
                      AND (w.intent->>'provider'='kite-fixture' OR EXISTS (
                           SELECT 1 FROM %1$shistory_revision v JOIN %1$sreference_edition e ON e.id=v.reference_edition
                           WHERE v.result_id=r.window_id AND e.scope='SYNTHETIC' AND v.provider='kite-fixture'))
                    ORDER BY r.witnessed_at,r.window_id LIMIT 32 FOR UPDATE OF r SKIP LOCKED
                ), windows AS (
                    SELECT p.window_id,p.retain_until,p.witnessed_at,v.listing_id,v.candle_interval,
                        min(v.bucket_to) AS first_cut,max(v.bucket_to) AS cut
                    FROM pending p JOIN %1$shistory_revision v ON v.result_id=p.window_id
                    JOIN %1$sreference_edition e ON e.id=v.reference_edition CROSS JOIN health
                    WHERE p.disposition='COMPLETE' AND p.retain_until>health.observed
                      AND e.scope='SYNTHETIC' AND (e.approved_until IS NULL OR e.approved_until>health.observed)
                      AND v.provider='kite-fixture' AND v.basis='UNADJUSTED'
                    GROUP BY p.window_id,p.retain_until,p.witnessed_at,v.listing_id,v.candle_interval
                ), newest AS (
                    SELECT DISTINCT ON (listing_id,candle_interval,cut) *,
                        min(first_cut) OVER (PARTITION BY listing_id,candle_interval,cut) AS dirty_from
                    FROM windows ORDER BY listing_id,candle_interval,cut,witnessed_at DESC,window_id DESC
                ), queued AS (
                    INSERT INTO %1$scalculation_work AS work(kind,subject,variant,market_cut,source_id,retain_until,available_at,
                        source_available_at,dirty_from)
                    SELECT 'HISTORY',n.listing_id,n.candle_interval,n.cut,n.window_id,n.retain_until,GREATEST(n.cut,health.observed),
                        n.witnessed_at,n.dirty_from
                    FROM newest n CROSS JOIN health ORDER BY n.listing_id,n.candle_interval,n.cut
                    ON CONFLICT (kind,subject,variant,market_cut) DO UPDATE SET
                        source_id=CASE WHEN (COALESCE(work.source_available_at,'-infinity'),work.source_id)
                            < (EXCLUDED.source_available_at,EXCLUDED.source_id) THEN EXCLUDED.source_id ELSE work.source_id END,
                        source_available_at=GREATEST(work.source_available_at,EXCLUDED.source_available_at),
                        dirty_from=LEAST(work.dirty_from,EXCLUDED.dirty_from),retain_until=LEAST(work.retain_until,EXCLUDED.retain_until),
                        generation=work.generation+1,generation_seen_at=EXCLUDED.generation_seen_at,
                        available_at=EXCLUDED.available_at,first_claimed_at=NULL,attempts=0,terminal=NULL
                    WHERE EXCLUDED.dirty_from<COALESCE(work.dirty_from,work.market_cut)
                        OR (COALESCE(work.source_available_at,'-infinity'),work.source_id)
                            < (EXCLUDED.source_available_at,EXCLUDED.source_id)
                    RETURNING source_id
                )
                UPDATE %1$shistory_result r SET calculation_considered_at=health.observed,
                    calculation_enqueued_at=CASE WHEN EXISTS (SELECT 1 FROM windows w WHERE w.window_id=r.window_id)
                        THEN health.observed ELSE NULL END,
                    calculation_disposition=CASE WHEN r.retain_until<=health.observed THEN 'EXPIRED'
                        WHEN EXISTS (SELECT 1 FROM queued q WHERE q.source_id=r.window_id) THEN 'QUEUED'
                        WHEN EXISTS (SELECT 1 FROM windows w WHERE w.window_id=r.window_id) THEN 'COALESCED'
                        ELSE 'UNQUALIFIED' END
                FROM pending CROSS JOIN health WHERE r.window_id=pending.window_id
                """.formatted(prefix));
    }

    record SessionSpan(Instant from,Instant to) {}

    SessionSpan completedSpan(LocalDate day,Instant known) {
        var from=day.atStartOfDay(History.EXCHANGE_ZONE).toInstant();
        var to=day.plusDays(1).atStartOfDay(History.EXCHANGE_ZONE).toInstant();
        var work=calendar.windowsBetween(from,to).stream()
                .filter(w->w.phase()==Phase.CONTINUOUS||w.phase()==Phase.SPECIAL_CONTINUOUS).toList();
        if (work.size()!=1 || !work.getFirst().to().isBefore(known)) return null;
        return new SessionSpan(work.getFirst().from(),work.getFirst().to());
    }

    Instant historyChangedSince(UUID resultId) {
        var first=jdbc.queryForObject("SELECT min(bucket_to) FROM "+prefix+"history_revision WHERE result_id=?",
                java.time.OffsetDateTime.class,resultId);
        if (first==null) throw new IllegalArgumentException("No retained historical input for calculation");
        return instant(first);
    }

    private List<InputRow> historicalRows(UUID listing,UUID security,Interval interval,LocalDate from,LocalDate day,Cut cut) {
        String table=prefix+"history_revision";
        return jdbc.query("""
                SELECT * FROM (
                    SELECT DISTINCT ON (v.bucket_from) v.id,v.bucket_from,v.bucket_to,v.candle,v.reference_edition,
                        r.witnessed_at,least(r.retain_until,e.approved_until) AS retain_until,r.disposition,v.calendar_sha256,v.result_id
                    FROM %1$s v JOIN %2$shistory_result r ON r.window_id=v.result_id
                    JOIN %2$sreference_edition e ON e.id=v.reference_edition
                    WHERE v.listing_id=? AND v.security_id=? AND v.provider='kite-fixture' AND v.basis='UNADJUSTED'
                      AND v.candle_interval=? AND v.trade_date>=? AND v.trade_date<=? AND v.bucket_to<=?
                      AND r.witnessed_at<? AND e.scope='SYNTHETIC' AND e.known_at<?
                    ORDER BY v.bucket_from,v.ordinal DESC
                ) stable WHERE retain_until>clock_timestamp()
                    AND NOT EXISTS (SELECT 1 FROM %2$sanalytical_source_withdrawal w
                      WHERE w.source_kind='HISTORY' AND w.source_id=stable.result_id AND w.available_at<?)
                  ORDER BY bucket_from LIMIT ?
                """.formatted(table,prefix),(rs,i)->new InputRow(rs.getObject("id",UUID.class).toString(),rs.getObject("reference_edition",UUID.class),
                instant(rs.getObject("bucket_from",java.time.OffsetDateTime.class)),instant(rs.getObject("bucket_to",java.time.OffsetDateTime.class)),
                instant(rs.getObject("witnessed_at",java.time.OffsetDateTime.class)),instant(rs.getObject("retain_until",java.time.OffsetDateTime.class)),
                rs.getString("disposition"),rs.getString("calendar_sha256"),rs.getString("candle")),
                listing,security,interval.name(),from,day,sql(cut.market()),sql(cut.knowledge()),sql(cut.knowledge()),sql(cut.knowledge()),settings.maximumBars()+1);
    }

    private boolean prefixChanged(Series series,LocalDate from,Prefix prior,Cut cut) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM %1$smarket_candle_revision
                  WHERE scope='SYNTHETIC' AND security_id=? AND minutes=?
                    AND bucket_from>=? AND bucket_from<? AND recorded_at<? AND source_cut<?
                    AND (recorded_at>=? OR source_cut>=? OR checkpoint_generation>?))
                """.formatted(prefix),Boolean.class,series.security(),(int)series.interval().duration().toMinutes(),
                sql(from.atStartOfDay(History.EXCHANGE_ZONE).toInstant()),sql(prior.cut().market()),
                sql(cut.knowledge()),sql(cut.knowledge()),sql(prior.cut().knowledge()),sql(prior.cut().knowledge()),prior.generation()));
    }

    private boolean prefixWithdrawn(Series series,LocalDate from,Cut prior,Cut cut) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM %1$sanalytical_source_withdrawal w
                    JOIN %1$smarket_outbox x ON x.id=w.source_id
                    JOIN %1$smarket_observation o ON o.id=x.id AND o.received_at=x.received_at
                    WHERE w.source_kind='MARKET' AND w.available_at<? AND o.security_id=?
                      AND o.exchange_at>=? AND o.exchange_at<?)
                """.formatted(prefix),Boolean.class,sql(cut.knowledge()),series.security(),
                sql(from.atStartOfDay(History.EXCHANGE_ZONE).toInstant()),sql(prior.market())));
    }

    private List<InputRow> liveRows(UUID listing,UUID security,Interval interval,Instant from,Cut cut) {
        if (interval.daily()) return List.of();
        return jdbc.query("""
                WITH latest AS (
                    SELECT DISTINCT ON (bucket_from) * FROM %1$smarket_candle_revision
                    WHERE scope='SYNTHETIC' AND security_id=? AND minutes=? AND bucket_from>=?
                      AND bucket_from<? AND source_cut<? AND recorded_at<?
                    ORDER BY bucket_from,revision DESC
                )
                SELECT r.bucket_from,r.revision,r.body,r.recorded_at,p.expires,p.edition
                FROM latest r CROSS JOIN LATERAL (
                    SELECT min(least(o.retain_until,e.approved_until)) AS expires,(array_agg(o.reference_edition))[1] AS edition
                    FROM jsonb_array_elements_text(r.body->'inputs') AS id(value)
                    JOIN %1$smarket_outbox x ON x.id=id.value::uuid
                    JOIN %1$smarket_observation o ON o.received_at=x.received_at AND o.id=x.id
                    JOIN %1$sreference_edition e ON e.id=o.reference_edition
                    WHERE o.body#>>'{instrument,listingId}'=?
                      AND NOT EXISTS (SELECT 1 FROM %1$sanalytical_source_withdrawal w
                        WHERE w.source_kind='MARKET' AND w.source_id=o.id AND w.available_at<?)
                    HAVING count(*)=jsonb_array_length(r.body->'inputs') AND count(DISTINCT o.reference_edition)=1
                ) p WHERE p.expires>clock_timestamp()
                ORDER BY r.bucket_from LIMIT ?
                """.formatted(prefix),(rs,i)->{
            Instant start=instant(rs.getObject("bucket_from",java.time.OffsetDateTime.class));
            return new InputRow("live/SYNTHETIC/CASH_RAW/"+security+"/"+listing+"/"+interval.name()+"/"+start+"/"+rs.getLong("revision"),
                    rs.getObject("edition",UUID.class),start,start.plus(interval.duration()),
                    instant(rs.getObject("recorded_at",java.time.OffsetDateTime.class)),
                    instant(rs.getObject("expires",java.time.OffsetDateTime.class)),"COMPLETE",null,rs.getString("body"));
        },security,(int)interval.duration().toMinutes(),sql(from),
                sql(cut.market()),sql(cut.knowledge()),sql(cut.knowledge()),listing.toString(),sql(cut.knowledge()),settings.maximumBars()+1);
    }

    private java.util.Map<Instant,Axis> axis(LocalDate from,LocalDate to,Interval interval,
                                            com.zerored.sentinel.reference.ReferenceData.CalendarReference proof,Cut cut,
                                            java.util.Set<LocalDate> breaks) {
        var index=new HashMap<Instant,Axis>();
        long sessionNumber=0,sequence=0;
        for(LocalDate date=from;!date.isAfter(to);date=date.plusDays(1)) {
            var lo=date.atStartOfDay(History.EXCHANGE_ZONE).toInstant();
            var hi=date.plusDays(1).atStartOfDay(History.EXCHANGE_ZONE).toInstant();
            if(!calendar.qualifiedFor(Scope.SYNTHETIC,proof,lo,hi,cut.knowledge(),clock.instant())) {sessionNumber+=2;sequence+=2;continue;}
            var phases=calendar.windowsBetween(lo,hi);
            var work=phases.stream().filter(w->w.phase()==Phase.CONTINUOUS||w.phase()==Phase.SPECIAL_CONTINUOUS).toList();
            if (work.isEmpty()) {
                if(phases.isEmpty()||phases.stream().noneMatch(w->w.phase()==Phase.HOLIDAY||w.phase()==Phase.CLOSED)) {
                    sessionNumber+=2;sequence+=2;
                }
                continue;
            }
            if(breaks.contains(date)) {sessionNumber+=2;sequence+=2;continue;}
            sessionNumber++;
            int comparableMinutes=0;
            if (work.size()==1 && work.getFirst().phase()==Phase.CONTINUOUS) {
                var duration=java.time.Duration.between(work.getFirst().from(),work.getFirst().to());
                if (duration.equals(java.time.Duration.ofMinutes(duration.toMinutes()))) {
                    comparableMinutes=Math.toIntExact(duration.toMinutes());
                }
            }
            if(interval.daily()) {
                var end=work.getLast().to();
                for(var phase:phases) if(phase.phase()==Phase.CLOSING_AUCTION&&phase.to().isAfter(end))end=phase.to();
                if(!end.isAfter(cut.market())) index.put(work.getFirst().from(),new Axis(date,sessionNumber,0,1,"daily",end,++sequence,comparableMinutes));
            } else {
                int slot=0;
                long gridNanos=interval.duration().toNanos();
                int count=work.stream().mapToInt(w -> (int) Math.ceilDiv(
                        java.time.Duration.between(w.from(),w.to()).toNanos(),gridNanos)).sum();
                String shape="grid-"+interval.name()+"-"+Integer.toUnsignedString(work.stream()
                        .map(w->w.phase()+"/"+w.from().atZone(History.EXCHANGE_ZONE).toLocalTime()+"/"+w.to().atZone(History.EXCHANGE_ZONE).toLocalTime())
                        .toList().hashCode());
                for(var phase:work) {
                    for(var stamp=phase.from();stamp.isBefore(phase.to());stamp=stamp.plus(interval.duration())) {
                        var end=stamp.plus(interval.duration());
                        sequence++;
                        if(!end.isAfter(phase.to())&&!end.isAfter(cut.market())) {
                            index.put(stamp,new Axis(date,sessionNumber,slot,count,shape,end,sequence,comparableMinutes));
                        }
                        slot++;
                    }
                }
            }
            if(index.size()>settings.maximumBars())throw new IllegalArgumentException("Technical calendar expansion exceeds configured bound");
        }
        return index;
    }

    List<Microstructure.Visible> observations(UUID security,UUID listing,Cut cut) {
        String listingFilter=listing==null?"":" AND o.body#>>'{instrument,listingId}'=?";
        var parameters=new java.util.ArrayList<Object>(List.of(security,
                sql(cut.market().minus(settings.bookMaxAge()).minusSeconds(2)),sql(cut.market().minusSeconds(1)),
                sql(cut.knowledge()),sql(cut.knowledge()),sql(cut.knowledge())));
        if (listing!=null) parameters.add(listing.toString());
        return jdbc.query("""
                SELECT o.body,x.durable_seen_at FROM %1$smarket_observation o JOIN %1$smarket_outbox x ON x.id=o.id
                WHERE o.scope='SYNTHETIC' AND o.security_id=? AND o.exchange_at>=? AND o.exchange_at<?
                  AND x.durable_seen_at<? AND o.retain_until>GREATEST(clock_timestamp(),?)
                  AND NOT EXISTS (SELECT 1 FROM %1$sanalytical_source_withdrawal w
                    WHERE w.source_kind='MARKET' AND w.source_id=o.id AND w.available_at<?)%2$s
                ORDER BY o.exchange_at DESC,o.received_at DESC,x.sequence DESC LIMIT 2
                """.formatted(prefix,listingFilter),(rs,i)->new Microstructure.Visible(json.readValue(rs.getString(1),Observation.class),
                instant(rs.getObject(2,java.time.OffsetDateTime.class))),parameters.toArray());
    }
}
