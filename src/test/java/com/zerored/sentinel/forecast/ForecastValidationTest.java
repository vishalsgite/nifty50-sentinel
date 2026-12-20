package com.zerored.sentinel.forecast;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="sentinel.forecast.probe", matches=".+")
class ForecastValidationTest {
    private JsonNode load() throws Exception {
        return new JsonMapper().readTree(Files.readAllBytes(Path.of(System.getProperty("sentinel.forecast.probe"))));
    }

    private void validate(JsonNode input,JsonNode response) throws Exception {
        var catalog=ForecastCatalog.load(new JsonMapper(),Path.of(input.path("directory").asString()),
                input.path("pin").asString(),java.util.Set.of("M1"));
        ForecastValidation.validate(response,input.path("request"),input.path("card"),
                input.path("model").path("selected").path("M1").asString(),
                catalog.proofs().get(input.path("card").path("id").asString()),input.path("model").path("blend").path("M1"));
    }

    private void mutation(Consumer<ObjectNode> change) throws Exception {
        var input=load();
        validate(input,input.path("response"));
        JsonNode altered=input.path("response").deepCopy();
        change.accept((ObjectNode)altered.path("result"));
        assertThrows(IllegalArgumentException.class,() -> validate(input,altered));
    }

    @Test void rosterSubstitution() throws Exception {
        mutation(result -> ((ObjectNode)result.path("companies").get(0))
                .put("listing","foreign-listing").put("security","foreign-security").put("issuer","foreign-issuer"));
    }

    @Test void provenanceSubstitution() throws Exception {
        for (String field : new String[]{"instrument","sourceCut","sourceGrant","sourceSchema"}) {
            mutation(result -> result.put(field,"foreign-provenance"));
        }
    }

    @Test void contributionsCancelWithinSector() throws Exception {
        mutation(result -> {
            var companies=result.path("companies");
            var first=(ObjectNode)companies.get(0);
            var second=(ObjectNode)java.util.stream.StreamSupport.stream(companies.spliterator(),false).skip(1)
                    .filter(c -> c.path("sector").equals(first.path("sector"))).findFirst().orElseThrow();
            first.put("expectedPoints",first.path("expectedPoints").asDouble()+100);
            second.put("expectedPoints",second.path("expectedPoints").asDouble()-100);
        });
    }
}
