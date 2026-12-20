package com.zerored.sentinel.forecast;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;

final class LaneCipher {
    static final String WRAPPER="SNT-LANE-C-SEALED-1";
    private final ObjectMapper json;
    private final String topic;
    private final String recipient;
    private final SecretKeySpec secret;
    private final String keyId;
    private final SecureRandom random=new SecureRandom();

    LaneCipher(ObjectMapper json,String topic,String recipient,Path path) throws java.io.IOException {
        this.json=json;
        this.topic=topic;
        this.recipient=recipient;
        byte[] key;
        try (var stream=Files.newInputStream(path)) { key=stream.readNBytes(33); }
        require(key.length==32);
        keyId=ForecastCatalog.digest(key);
        secret=new SecretKeySpec(key,"AES");
        java.util.Arrays.fill(key,(byte)0);
    }

    String keyId() { return keyId; }

    byte[] seal(JsonNode e) {
        String id=ForecastCatalog.field(e,"eventId");
        byte[] nonce=new byte[12];
        random.nextBytes(nonce);
        byte[] value=crypt(Cipher.ENCRYPT_MODE,nonce,id,json.writeValueAsBytes(e));
        return json.writeValueAsBytes(json.createObjectNode().put("schema",WRAPPER).put("recipient",recipient)
                .put("eventId",id).put("keyId",keyId).put("nonce",Base64.getEncoder().encodeToString(nonce))
                .put("ciphertext",Base64.getEncoder().encodeToString(value)));
    }

    JsonNode open(byte[] bytes) {
        require(bytes.length<=1_000_000);
        var frame=json.readTree(bytes);
        require(Set.of("schema","recipient","eventId","keyId","nonce","ciphertext").equals(Set.copyOf(frame.propertyNames()))
                && WRAPPER.equals(ForecastCatalog.field(frame,"schema")) && recipient.equals(ForecastCatalog.field(frame,"recipient"))
                && keyId.equals(ForecastCatalog.field(frame,"keyId")));
        String id=ForecastCatalog.field(frame,"eventId");
        byte[] nonce=Base64.getDecoder().decode(ForecastCatalog.field(frame,"nonce"));
        require(nonce.length==12 && id.matches("[0-9a-f]{64}"));
        var body=json.readTree(crypt(Cipher.DECRYPT_MODE,nonce,id,
                Base64.getDecoder().decode(ForecastCatalog.field(frame,"ciphertext"))));
        require(id.equals(ForecastCatalog.field(body,"eventId")));
        LaneEvent.validate(json,body,recipient);
        return body;
    }

    private byte[] crypt(int mode,byte[] nonce,String id,byte[] body) {
        try {
            var cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode,secret,new GCMParameterSpec(128,nonce));
            cipher.updateAAD(String.join("/",WRAPPER,topic,recipient,keyId,id).getBytes(StandardCharsets.UTF_8));
            return cipher.doFinal(body);
        } catch (GeneralSecurityException refused) {
            throw new IllegalArgumentException("LANE_RECIPIENT_AUTHORITY");
        }
    }
}
