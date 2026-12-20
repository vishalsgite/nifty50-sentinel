package com.zerored.sentinel.forecast;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static com.zerored.sentinel.forecast.LaneReferenceConsumer.env;
import static com.zerored.sentinel.forecast.ForecastCatalog.require;
import static com.zerored.sentinel.forecast.ForecastCatalog.field;

/** Exercises readback and reverse delivery using independently observed broker records. */
public final class LaneReferenceProbe {
    private LaneReferenceProbe() {}

    record LaneInput(String lane,String lineage,long featureTime,Instant known) {}

    // This pilot join returns eligibility only. These fixtures carry zero empirical training authority.
    static boolean join(JsonNode c,List<LaneInput> others,Instant delivered,Instant cutoff) {
        if (!delivered.isBefore(cutoff) || c==null || !"SYNTHETIC_FIXTURE".equals(field(c,"sourceClass")) || c.path("trainingEligible").asBoolean()
                || !"ISSUED".equals(field(c,"disposition")) || !Instant.parse(field(c,"publication")).isBefore(cutoff)) return false;
        var lanes=new java.util.HashSet<String>();
        var roots=new java.util.HashSet<String>();
        roots.add(c.path("lineage").path("inputRevision").asString());
        roots.add(c.path("lineage").path("sourceGrant").asString());
        for (var row:others) {
            if (!row.known().isBefore(cutoff) || row.featureTime()>c.path("decision").asLong()
                    || !lanes.add(row.lane()) || !roots.add(row.lineage())) return false;
        }
        return lanes.equals(java.util.Set.of("A","B"));
    }

    public static void main(String[] args) throws Exception {
        var json=new JsonMapper();
        String recipient=env("RECIPIENT");
        String id=args[0];
        try (var db=DriverManager.getConnection(env("DB"),"postgres",env("DB_PASSWORD"))) {
            LaneReferenceJournal original=new LaneReferenceJournal(db,json,"lane_ref",recipient);
            var rows=new ArrayList<JsonNode>();
            Instant forecastKnowledge=null;
            try (var query=db.prepareStatement("""
                    SELECT payload,knowledge FROM lane_ref.entry WHERE forecast_id=?::uuid ORDER BY revision DESC
                    """)) {
                query.setString(1,id);
                try(var rs=query.executeQuery()) {
                    while(rs.next()) {
                        var record=json.readTree(rs.getString(1));
                        rows.add(record);
                        if ("FORECAST".equals(field(record,"kind"))) forecastKnowledge=rs.getObject(2,java.time.OffsetDateTime.class).toInstant();
                    }
                }
            }
            db.commit();
            var delivery=rows.stream().filter(e->"FORECAST".equals(field(e,"kind"))).findFirst().orElseThrow();
            var featureCut=forecastKnowledge.plusNanos(1_000_000);
            Instant before=forecastKnowledge.minusNanos(1000);
            Instant now=Instant.now();
            require(original.forecast(id,"SYNTHETIC_FIXTURE",before,before)==null);
            require(original.forecast(id,"HISTORICAL_REPLAY",featureCut,before)==null);
            // A matured forecast and later invalidation coexist. Outcome head belongs to a separate stream.
            require(rows.stream().anyMatch(e->"INVALIDATION".equals(field(e,"kind"))));
            require(original.forecast(id,"SYNTHETIC_FIXTURE",now,now)==null);
            var afterExpiry=Instant.parse(field(delivery,"expiresAt")).plusSeconds(1);
            require(original.forecast(id,"SYNTHETIC_FIXTURE",featureCut,afterExpiry)==null);
            var settlement=original.outcome(id,"NIFTY_50",now,now);
            require(settlement!=null && "MISSING".equals(field(settlement,"disposition")));
            var reverse=new LaneReferenceJournal(db,json,"lane_ref_reverse",recipient);
            for (var record:rows) {
                if (!"FORECAST".equals(field(record,"kind"))) reverse.receive(record);
            }
            var orphanCut=Instant.now().plusSeconds(1);
            require(reverse.outcome(id,"NIFTY_50",orphanCut,orphanCut)==null);
            reverse.receive(delivery);
            reverse.receive(delivery);
            var later=Instant.now().plusSeconds(1);
            require(reverse.forecast(id,"SYNTHETIC_FIXTURE",later,later)==null);
            long decision=delivery.path("decision").asLong();
            var a=new LaneInput("A","independent-market",decision-1,before);
            var b=new LaneInput("B","independent-analytics",decision-2,before);
            require(join(delivery,List.of(a,b),forecastKnowledge,featureCut));
            require(!join(delivery,List.of(a,new LaneInput("B","late",decision,featureCut)),forecastKnowledge,featureCut));
            require(!join(delivery,List.of(a,new LaneInput("B",a.lineage(),decision,before)),forecastKnowledge,featureCut));
            require(!join(delivery,List.of(a,new LaneInput("B","future-feature",decision+1,before)),forecastKnowledge,featureCut));
            require(!join(delivery,List.of(a,new LaneInput("B",field(delivery.path("lineage"),"inputRevision"),decision,before)),forecastKnowledge,featureCut));
            var incompatible=(tools.jackson.databind.node.ObjectNode)delivery.deepCopy();
            incompatible.put("schema","unrecognized");
            try { reverse.receive(incompatible); throw new AssertionError("SCHEMA_ACCEPTED"); }
            catch (IllegalArgumentException rejected) { /* Expected rejection before custody. */ }
            System.out.println("strict_clock reverse_order dedup scope expiry independent_join shared_lineage outcome_correction incompatible_schema");
        }
    }
}
