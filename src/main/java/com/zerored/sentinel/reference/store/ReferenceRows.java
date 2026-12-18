package com.zerored.sentinel.reference.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.Manifest;
import com.zerored.sentinel.reference.ReferenceEdition;
import com.zerored.sentinel.reference.ReferenceFormat;

final class ReferenceRows {
    static final String EDITION = """
            id,generation,predecessor_id,import_id,sha256,received_at,known_at,approved_until,abandoned_at,manifest
            """;
    private static final tools.jackson.databind.json.JsonMapper JSON = ReferenceFormat.mapper();

    private ReferenceRows() {}

    static ReferenceEdition edition(ResultSet rs, int ignored) throws SQLException {
        return new ReferenceEdition(rs.getObject("id", UUID.class), rs.getLong("generation"),
                rs.getObject("predecessor_id", UUID.class), rs.getObject("import_id", UUID.class),
                rs.getString("sha256"), time(rs, "received_at"), time(rs, "known_at"), time(rs, "approved_until"),
                time(rs, "abandoned_at"), read(rs.getString("manifest"), Manifest.class));
    }

    static OffsetDateTime sql(Instant time) {
        return time == null ? null : time.atOffset(ZoneOffset.UTC);
    }

    static Instant time(ResultSet rs, String column) throws SQLException {
        var value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static String json(Object data) {
        return JSON.writeValueAsString(data);
    }

    static <T> T read(String value, Class<T> type) {
        return value == null ? null : JSON.readValue(value, type);
    }
}
