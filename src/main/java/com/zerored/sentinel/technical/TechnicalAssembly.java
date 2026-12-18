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

    record Assembled(Series series,List<Bar> bars,Instant retention,Double floatShares,int expected,int withheld,boolean latestComplete) {}
    private record Axis(LocalDate date,long session,int slot,int count,String shape,Instant end,long sequence) {}

    Assembled bars(UUID listing,Interval interval,LocalDate from,TechnicalInputs.Cut cut) {
        var day=LocalDate.ofInstant(cut.market(),History.EXCHANGE_ZONE);
        if (from==null||from.isAfter(day)||from.isBefore(day.minusDays(366))) throw new IllegalArgumentException("Invalid technical date range");
        var identity=reference.listing(reference.cut(Scope.SYNTHETIC,cut.market().minusNanos(1000),cut.knowledge()),listing);
        if (identity.status()!=Status.AVAILABLE) throw new IllegalArgumentException("Listing authority unavailable at the technical cut");
        var member=identity.data().member();
        var series=new Series(member.companyId(),member.securityId(),listing,interval,Source.HISTORICAL_PROXY,
                Basis.CASH_RAW,"kite-fixture-unadjusted",settings.calendarSha256());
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
        String table=prefix+"history_revision";
        var rows=jdbc.query("""
                SELECT * FROM (
                    SELECT DISTINCT ON (v.bucket_from) v.id,v.bucket_from,v.bucket_to,v.candle,v.reference_edition,
                        r.witnessed_at,r.retain_until,r.disposition,v.calendar_sha256
                    FROM %1$s v JOIN %2$shistory_result r ON r.window_id=v.result_id
                    JOIN %2$sreference_edition e ON e.id=v.reference_edition
                    WHERE v.listing_id=? AND v.security_id=? AND v.provider='kite-fixture' AND v.basis='UNADJUSTED'
                      AND v.candle_interval=? AND v.trade_date>=? AND v.trade_date<=? AND v.bucket_to<=?
                      AND r.witnessed_at<? AND e.scope='SYNTHETIC' AND e.known_at<?
                    ORDER BY v.bucket_from,v.ordinal DESC
                ) stable WHERE retain_until>clock_timestamp() ORDER BY bucket_from LIMIT ?
                """.formatted(table,prefix),(rs,i)->new InputRow(rs.getObject("id",UUID.class),rs.getObject("reference_edition",UUID.class),
                instant(rs.getObject("bucket_from",java.time.OffsetDateTime.class)),instant(rs.getObject("bucket_to",java.time.OffsetDateTime.class)),
                instant(rs.getObject("witnessed_at",java.time.OffsetDateTime.class)),instant(rs.getObject("retain_until",java.time.OffsetDateTime.class)),
                rs.getString("disposition"),rs.getString("calendar_sha256"),rs.getString("candle")),
                listing,member.securityId(),interval.name(),from,day,sql(cut.market()),sql(cut.knowledge()),sql(cut.knowledge()),settings.maximumBars()+1);
        if (rows.size()>settings.maximumBars()) throw new IllegalArgumentException("Technical history exceeds configured bound");
        var output=new ArrayList<Bar>();
        Instant expires=settings.fixtureExpiresAt();
        for (var row:rows) {
            var position=axis.get(row.from());
            if (position==null||!position.end().equals(row.to())||!settings.calendarSha256().equals(row.calendar())
                    ||!"COMPLETE".equals(row.disposition())||row.candle()==null) continue;
            var value=json.readValue(row.candle(),History.Candle.class).values();
            output.add(new Bar(row.id().toString(),series,row.edition(),row.from(),row.to(),row.available(),position.sequence(),
                    position.date(),position.session(),position.shape(),position.slot(),position.count(),value.open().doubleValue(),
                    value.high().doubleValue(),value.low().doubleValue(),value.close().doubleValue(),value.volume(),true));
            if(row.expires().isBefore(expires))expires=row.expires();
        }
        Double quantity=null;
        if(member.position()!=null&&member.position().sharesOutstanding()!=null&&member.position().investibleWeightFactor()!=null) {
            quantity=member.position().sharesOutstanding().multiply(member.position().investibleWeightFactor()).doubleValue();
        }
        var expectedLatest = axis.keySet().stream().max(Instant::compareTo).orElse(null);
        boolean latestComplete = !output.isEmpty() && output.getLast().from().equals(expectedLatest);
        return new Assembled(series,List.copyOf(output),expires,quantity,axis.size(),axis.size()-output.size(),latestComplete);
    }

    private record InputRow(UUID id,UUID edition,Instant from,Instant to,Instant available,Instant expires,
                            String disposition,String calendar,String candle) {}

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
            if(interval.daily()) {
                var end=work.getLast().to();
                for(var phase:phases) if(phase.phase()==Phase.CLOSING_AUCTION&&phase.to().isAfter(end))end=phase.to();
                if(!end.isAfter(cut.market())) index.put(work.getFirst().from(),new Axis(date,sessionNumber,0,1,"daily",end,++sequence));
            } else {
                int slot=0;
                int count=work.stream().mapToInt(w->(int)java.time.Duration.between(w.from(),w.to()).dividedBy(interval.duration())).sum();
                if(count==0) {sequence++;continue;}
                String shape="grid-"+interval.name()+"-"+Integer.toUnsignedString(work.stream()
                        .map(w->w.phase()+"/"+w.from().atZone(History.EXCHANGE_ZONE).toLocalTime()+"/"+w.to().atZone(History.EXCHANGE_ZONE).toLocalTime())
                        .toList().hashCode());
                for(var phase:work) {
                    for(var stamp=phase.from();!stamp.plus(interval.duration()).isAfter(phase.to());stamp=stamp.plus(interval.duration())) {
                        var end=stamp.plus(interval.duration());
                        if(!end.isAfter(cut.market()))index.put(stamp,new Axis(date,sessionNumber,slot,count,shape,end,++sequence));
                        slot++;
                    }
                }
            }
            if(index.size()>settings.maximumBars())throw new IllegalArgumentException("Technical calendar expansion exceeds configured bound");
        }
        return index;
    }

    List<Microstructure.Visible> observations(UUID security,Cut cut) {
        return jdbc.query("""
                SELECT o.body,x.durable_seen_at FROM %1$smarket_observation o JOIN %1$smarket_outbox x ON x.id=o.id
                WHERE o.scope='SYNTHETIC' AND o.security_id=? AND o.exchange_at>=? AND o.exchange_at<?
                  AND x.durable_seen_at<? AND o.retain_until>clock_timestamp()
                ORDER BY o.exchange_at DESC,o.received_at DESC,x.sequence DESC LIMIT 2
                """.formatted(prefix),(rs,i)->new Microstructure.Visible(json.readValue(rs.getString(1),Observation.class),
                instant(rs.getObject(2,java.time.OffsetDateTime.class))),security,
                sql(cut.market().minus(settings.bookMaxAge()).minusSeconds(2)),sql(cut.market()),sql(cut.knowledge()));
    }
}
