package com.zerored.sentinel.intelligence.gmie;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/** Validates the two sealed wire formats published by the pinned GMIE revision. */
public final class GmieWire {
    static final int MAX_BYTES=262_144;
    public static final String V1="gmie-intelligence-v1";
    public static final String V2="gmie-intelligence-v2";
    private static final JsonMapper JSON=JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(LogicalType.Textual,c -> c.setCoercion(CoercionInputShape.Boolean,CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Integer,CoercionAction.Fail).setCoercion(CoercionInputShape.Float,CoercionAction.Fail))
            .build();

    private GmieWire() {}

    public enum State { AVAILABLE,DEGRADED,INCOMPATIBLE,AUTHORIZATION_DENIED,LIMIT_EXCEEDED }

    public record Evidence(String revision,String predecessor,List<String> lineage,String committed,Map<String,String> clocks) {
        public Evidence {
            text(revision,200);
            if (predecessor!=null) text(predecessor,200);
            if (committed!=null) Instant.parse(committed);
            lineage=List.copyOf(lineage);
            if (lineage.size()>256) throw new IllegalArgumentException("GMIE lineage exceeds bound");
            lineage.forEach(value -> text(value,200));
            clocks=attributes(clocks);
        }
    }

    public record Row(String family,String subject,String revision,String predecessor,String state,
                      Map<String,String> fields,List<Evidence> evidence) {
        public Row {
            identifier(family);identifier(state);text(subject,200);text(revision,200);
            if (predecessor!=null) text(predecessor,200);
            fields=attributes(fields);
            evidence=List.copyOf(evidence);
            if (evidence.size()>256) throw new IllegalArgumentException("GMIE row evidence exceeds bound");
        }
    }

    public record Frame(String schema,String mode,String audience,String recipient,String policy,String underlying,
                        String decision,String horizon,String comparison,String scope,String decisionId,String assessmentId,
                        String attempt,String generated,String expires,State state,List<Row> rows) {
        public Frame {
            rows=List.copyOf(rows);
            if (!(V1.equals(schema)&&"SYNTHETIC".equals(mode)
                    ||V2.equals(schema)&&("SYNTHETIC".equals(mode)||"OPERATIONAL".equals(mode))&&comparison==null)
                    ||!("CONSTITUENT_ENGINE".equals(audience)||"SERVICE_3".equals(audience))
                    ||!"NIFTY".equals(underlying)||state==null||rows.size()>256) {
                throw new IllegalArgumentException("Unsupported GMIE frame");
            }
            for (var value:List.of(recipient,policy,horizon,scope,decisionId,assessmentId,attempt)) identifier(value);
            var gen=Instant.parse(generated);
            var cut=Instant.parse(decision);
            boolean available=state==State.AVAILABLE||state==State.DEGRADED;
            if (gen.isBefore(cut)||comparison!=null&&!Instant.parse(comparison).isBefore(cut)
                    ||available!=(expires!=null)||expires!=null&&!gen.isBefore(Instant.parse(expires))
                    ||!available&&!rows.isEmpty()) throw new IllegalArgumentException("Invalid GMIE availability");
            if (!GmieWire.decisionId(schema,mode,audience,recipient,policy,decision,horizon,comparison,scope).equals(decisionId)
                    ||!GmieWire.assessmentId(decisionId,state,expires,rows).equals(assessmentId)) {
                throw new IllegalArgumentException("GMIE identity does not match the disclosed view");
            }
        }
    }

    public static Frame decode(byte[] wire) {
        if (wire==null||wire.length==0||wire.length>MAX_BYTES) throw new IllegalArgumentException("Invalid GMIE frame size");
        try {
            return JSON.readValue(wire,Frame.class);
        } catch (RuntimeException malformed) {
            // Decoder exceptions may include restricted upstream values.
            throw new IllegalArgumentException("Invalid GMIE response");
        }
    }

    private static Map<String,String> attributes(Map<String,String> values) {
        if (values==null||values.size()>125) throw new IllegalArgumentException("GMIE attributes exceed bound");
        values.values().forEach(value -> text(value,600));
        return Collections.unmodifiableMap(new TreeMap<>(values));
    }

    static void identifier(String value) {
        if (value==null||!value.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,119}")) {
            throw new IllegalArgumentException("Invalid GMIE identifier");
        }
    }

    private static void text(String value,int maximum) {
        if (value==null||value.codePointCount(0,value.length())>maximum) throw new IllegalArgumentException("GMIE field exceeds bound");
    }

    static String decisionId(String schema,String mode,String audience,String recipient,String policy,String decision,
                             String horizon,String comparison,String scope) {
        boolean v1=V1.equals(schema);
        var version=v1?"consumer-decision-v1":"consumer-decision-v2";
        var coordinates=new java.util.ArrayList<String>();
        if (!v1) coordinates.add(mode);
        coordinates.addAll(List.of(audience,recipient,policy,decision,horizon,comparison==null?"":comparison,scope));
        try (var bytes=new ByteArrayOutputStream();var stream=new DataOutputStream(bytes)) {
            component(stream,"gmie.source-coordinates."+version);
            stream.writeInt(coordinates.size());
            for (var coordinate:coordinates) component(stream,coordinate);
            return version+":"+digest(bytes.toByteArray());
        } catch (IOException impossible) {
            throw new IllegalStateException("Could not encode GMIE decision identity",impossible);
        }
    }

    static String assessmentId(String decision,State state,String expiry,List<Row> rows) {
        return "consumer-assessment-v1:"+digest(JSON.writeValueAsBytes(List.of(decision,state.name(),expiry==null?"":expiry,rows)));
    }

    private static void component(DataOutputStream stream,String text) throws IOException {
        var data=text.getBytes(StandardCharsets.UTF_8);
        stream.writeInt(data.length);
        stream.write(data);
    }

    private static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable",impossible);
        }
    }
}
