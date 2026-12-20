package com.zerored.sentinel.forecast;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

record ForecastCatalog(JsonNode model, Map<String,JsonNode> cuts, Set<String> horizons, Map<String,JsonNode> proofs) {
    static final String PROTOCOL = "SNT10A-1";
    static final String PROFILE = "MARKET_ONLY";
    static final String CLASSIFICATION = "PRIVATE_SYNTHETIC";
    static final Map<String,Integer> TARGETS = Map.of("M1",1,"M3",3,"M5",5,"M10",10,"M15",15,
            "M25",25,"M30",30,"M60",60,"REMAINING_SESSION",0);

    static ForecastCatalog load(ObjectMapper json, Path directory, String expected, Set<String> horizons) throws IOException {
        require(TARGETS.keySet().containsAll(horizons) && !horizons.isEmpty());
        require(expected.matches("[0-9a-f]{64}"));
        byte[] data;
        try (var stream = Files.newInputStream(directory.resolve("catalog.json"))) {
            data = stream.readNBytes(1_048_577);
        }
        require(data.length <= 1_048_576 && expected.equals(digest(data)));
        JsonNode catalog = json.readTree(data);
        JsonNode model = catalog.path("model");
        require(PROTOCOL.equals(field(catalog,"version")) && PROFILE.equals(field(model,"profile"))
                && CLASSIFICATION.equals(field(model,"approval")) && "model".equals(field(model,"slot")));
        card(model);
        for (String horizon : horizons) {
            require(TARGETS.containsKey(horizon) && !field(model.path("selected"),horizon).isBlank());
        }
        var cuts = new LinkedHashMap<String,JsonNode>();
        var proofs = new LinkedHashMap<String,JsonNode>();
        require(catalog.path("cuts").isArray() && catalog.path("cuts").size() <= 4);
        for (var cut : catalog.path("cuts")) {
            card(cut);
            require("SYNTHETIC_FIXTURE".equals(field(cut,"kind"))
                    && field(cut,"edition").equals(field(model,"reference"))
                    && field(cut,"sourceSchema").equals(field(model,"schema"))
                    && cut.path("decision").isIntegralNumber() && cut.path("session").isIntegralNumber()
                    && cut.path("decision").asLong() > cut.path("session").asLong());
            String id=field(cut,"id");
            require(cuts.putIfAbsent(id,cut)==null);
            String slot=field(cut,"slot");
            require(Set.of("complete","partial","partial-direct","replay").contains(slot));
            byte[] bytes;
            try (var stream=Files.newInputStream(directory.resolve(slot+".json"))) {
                bytes=stream.readNBytes(2_097_153);
            }
            require(bytes.length<=2_097_152 && digest(bytes).equals(id));
            var source=json.readTree(bytes);
            var proof=source.path("proof");
            require("SNT10A-SOURCE-2".equals(field(source,"version"))
                    && cut.path("grant").equals(source.path("grant"))
                    && "SNT10A-R-PROOF-1".equals(field(proof,"version"))
                    && proof.path("companies").isArray() && proof.path("companies").size()==50
                    && source.path("cut").path("decision").equals(cut.path("decision"))
                    && source.path("cut").path("session").equals(cut.path("session"))
                    && source.path("cut").path("edition").equals(cut.path("edition")));
            proofs.put(id,proof);
        }
        require(!cuts.isEmpty());
        return new ForecastCatalog(model, Map.copyOf(cuts),Set.copyOf(horizons),Map.copyOf(proofs));
    }

    private static void card(JsonNode card) {
        require(field(card,"id").matches("[0-9a-f]{64}") && Instant.parse(field(card,"published"))
                .isBefore(Instant.parse(field(card,"expires"))));
    }

    JsonNode cut(String id) {
        JsonNode cut = id == null ? null : cuts.get(id);
        if (cut == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"UNKNOWN_CUT");
        return cut;
    }

    String modelId() { return field(model,"id"); }

    static String field(JsonNode node, String key) {
        JsonNode value = node.path(key);
        require(value.isString() && !value.asString().isBlank());
        return value.asString();
    }

    static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("INVALID_FORECAST_CONTRACT");
    }

    static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
