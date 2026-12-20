package com.zerored.sentinel.forecast;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class ForecastExplainability {
    private ForecastExplainability() {}

    static JsonNode project(ObjectMapper json,ForecastStore store,UUID id,String subject) {
        JsonNode view=store.read(id,true,null);
        JsonNode result=view.path("result");
        var output=json.createObjectNode().put("schema","SNT-FORECAST-EXPLAIN-1")
                .put("attribution","ARITHMETIC_INDEX_CONTRIBUTION")
                .put("causalAttribution","UNAVAILABLE")
                .put("featureDisclosure","ADMITTED_INPUT_LINEAGE")
                .put("sourceDisposition",result.path("sourceDisposition").asString())
                .put("id",id.toString());
        for (String key:new String[]{"cut","model","horizon","publishedAt","resultDigest","qualification"}) output.set(key,view.path(key));
        for (String key:new String[]{"decision","end","session","syntheticReplayClock","sourceSchema",
                "featureSchema","sourceGrant","edition","weightEdition","indexObservation","inputs"}) {
            if (result.has(key)) output.set(key,result.path(key));
        }
        var availability=output.putObject("evidenceAvailability");
        availability.put("financial","UNAVAILABLE").put("valuation","UNAVAILABLE").put("newsSentiment","UNAVAILABLE")
                .put("priorReferencePrice","UNAVAILABLE").put("observedOutcomeValue","UNAVAILABLE");
        if (subject==null || subject.equals(result.path("instrument").asString())) {
            var index=result.path("instrument");
            output.put("view","INDEX").set("result",result);
            JsonNode selected=result.path("estimates").path(result.path("selected").asString());
            if (selected.isMissingNode()) output.putNull("selectedForecast");
            else output.set("selectedForecast",selected);
            output.set("outcomeDisposition",store.read(id,true,index.asString()).path("outcome"));
            return output;
        }
        if (result.path("sectors").has(subject)) {
            output.put("view","SECTOR").set("coverage",result.path("sectors").path(subject));
            var names=output.putArray("contributors");
            result.path("companies").forEach(row -> {
                if (subject.equals(row.path("sector").asString())) names.add(row);
            });
            return output;
        }
        for (var row:result.path("companies")) {
            if (subject.equals(row.path("listing").asString())) {
                output.put("view","COMPANY").set("result",row);
                output.set("outcomeDisposition",store.read(id,true,subject).path("outcome"));
                return output;
            }
        }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND,"UNKNOWN_FORECAST_SUBJECT");
    }
}
