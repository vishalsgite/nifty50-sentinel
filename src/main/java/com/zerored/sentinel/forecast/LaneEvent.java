package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.zerored.sentinel.forecast.ForecastCatalog.field;
import static com.zerored.sentinel.forecast.ForecastCatalog.require;

final class LaneEvent {
    static final String VERSION="SNT-LANE-C-1";
    static final Set<String> KINDS=Set.of("FORECAST","INVALIDATION","OUTCOME");
    static final Set<String> SOURCE_CLASSES=Set.of("SYNTHETIC_FIXTURE","HISTORICAL_REPLAY","SYNTHETIC_PROSPECTIVE");
    static final Set<String> CLOSURES=Set.of("SOURCE_REVOKED","MODEL_REVOKED","GRANT_EXPIRED","SUPERSEDED");
    private static final Set<String> HEAD=Set.of("schema","eventId","kind","revision","forecastId","predecessor","recipient",
            "horizon","profile","decision","target","publication","recorded","expiresAt","sourceClass","model","cut",
            "digest","disposition","forecastJson","outcome","lineage","outOfFold","trainingEligible");

    private LaneEvent() {}

    static String id(String recipient,String job,String revisionKey) {
        return ForecastCatalog.digest((recipient+"/"+job+"/"+revisionKey).getBytes(StandardCharsets.UTF_8));
    }

    static JsonNode validate(ObjectMapper json,JsonNode e,String recipient) {
        require(e.isObject() && HEAD.equals(Set.copyOf(e.propertyNames())));
        require(VERSION.equals(field(e,"schema")) && recipient.equals(field(e,"recipient"))
                && KINDS.contains(field(e,"kind")) && SOURCE_CLASSES.contains(field(e,"sourceClass"))
                && ForecastCatalog.TARGETS.containsKey(field(e,"horizon"))
                && ForecastCatalog.PROFILE.equals(field(e,"profile"))
                && e.path("outOfFold").isBoolean() && !e.path("outOfFold").asBoolean()
                && e.path("trainingEligible").isBoolean() && !e.path("trainingEligible").asBoolean()
                && e.path("revision").isIntegralNumber() && e.path("revision").asLong()>0);
        String job=field(e,"forecastId");
        require(UUID.fromString(job).toString().equals(job));
        if (!e.path("predecessor").isNull()) UUID.fromString(field(e,"predecessor"));
        for (String digest:Set.of("eventId","model","cut","digest")) require(field(e,digest).matches("[0-9a-f]{64}"));
        require(e.path("decision").isIntegralNumber() && e.path("target").isIntegralNumber());
        long decision=e.path("decision").asLong();
        long target=e.path("target").asLong();
        int minutes=ForecastCatalog.TARGETS.get(field(e,"horizon"));
        require(decision>0 && target>decision && (minutes==0 || target-decision==minutes*60_000_000L));
        Instant publication=Instant.parse(field(e,"publication"));
        Instant recorded=Instant.parse(field(e,"recorded"));
        require(!recorded.isBefore(publication) && recorded.isBefore(Instant.parse(field(e,"expiresAt"))));
        if ("FORECAST".equals(field(e,"kind")) && "SYNTHETIC_PROSPECTIVE".equals(field(e,"sourceClass"))) {
            require(!publication.isBefore(ProspectiveEvidence.fromMicros(decision))
                    && publication.isBefore(ProspectiveEvidence.fromMicros(target)));
        }
        switch (field(e,"kind")) {
            case "FORECAST" -> {
                require(id(recipient,job,"forecast").equals(field(e,"eventId")) && e.path("outcome").isNull());
                String forecast=field(e,"forecastJson");
                require(ForecastCatalog.digest(forecast.getBytes(StandardCharsets.UTF_8)).equals(field(e,"digest")));
                var body=json.readTree(forecast);
                var lineage=e.path("lineage");
                require(Set.copyOf(lineage.propertyNames()).equals(Set.of("training","calibration","modelRegistration","featureSchema",
                        "reference","inputRevision","sourceGrant")));
                for (String key:lineage.propertyNames()) require(field(lineage,key).matches("[0-9a-f]{64}"));
                require(lineage.path("featureSchema").equals(body.path("featureSchema"))
                        && lineage.path("inputRevision").equals(body.path("inputs")) && lineage.path("reference").equals(body.path("edition"))
                        && lineage.path("sourceGrant").equals(body.path("sourceGrant")));
                require(body.path("indexStatus").equals(e.path("disposition"))
                        && Set.of("ISSUED","WITHHELD").contains(field(e,"disposition"))
                        && body.path("sourceDisposition").equals(e.path("sourceClass"))
                        && body.path("sourceCut").equals(e.path("cut")) && body.path("end").equals(e.path("target"))
                        && body.path("decision").equals(e.path("decision")) && body.path("horizon").equals(e.path("horizon"))
                        && body.path("profile").equals(e.path("profile"))
                        && body.path("companies").isArray() && body.path("companies").size()==50
                        && body.path("estimates").has(field(body,"selected"))=="ISSUED".equals(field(e,"disposition")));
                return body;
            }
            case "INVALIDATION" -> require(e.path("forecastJson").isNull() && e.path("outcome").isNull() && e.path("lineage").isNull()
                    && CLOSURES.contains(field(e,"disposition")) && id(recipient,job,"closed").equals(field(e,"eventId")));
            case "OUTCOME" -> {
                var o=e.path("outcome");
                String revision=field(o,"revision");
                require(e.path("forecastJson").isNull() && e.path("lineage").isNull() && Set.of("MATURE","MISSING","UNQUALIFIED").contains(field(e,"disposition"))
                        && revision.matches("[0-9a-f]{64}") && o.path("observedAsOf").isIntegralNumber()
                        && o.path("observedAsOf").asLong()>target+120_000_000L
                        && id(recipient,job,"outcome:"+field(o,"subject")+":"+revision).equals(field(e,"eventId")));
                if (!o.path("predecessor").isNull()) require(field(o,"predecessor").matches("[0-9a-f]{64}"));
            }
            default -> throw new IllegalArgumentException("LANE_KIND");
        }
        return null;
    }
}
