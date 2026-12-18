package com.zerored.sentinel.reference;

import java.time.Instant;

import com.zerored.sentinel.config.SentinelSettings;
import org.springframework.stereotype.Component;

import static com.zerored.sentinel.reference.ReferenceData.*;

@Component
public class ReferencePolicy {
    private final SentinelSettings.Reference settings;

    public ReferencePolicy(SentinelSettings settings) {
        this.settings = settings.reference();
    }

    public boolean allows(Manifest manifest, String sha256, Instant at) {
        if (manifest == null || manifest.sourceId() == null || !settings.indexId().equals(manifest.indexId())) {
            return false;
        }
        var source = settings.sources().get(manifest.sourceId());
        return source != null && source.scope() == manifest.scope()
                && source.authority().equals(manifest.authority()) && source.rightsVersion().equals(manifest.rightsVersion())
                && (source.expiresAt() == null || at.isBefore(source.expiresAt()))
                && (source.scope() == Scope.SYNTHETIC || manifest.sourceVersion() != null
                    && sha256.equals(source.approvedArtifacts().get(manifest.sourceVersion())));
    }

    boolean allowsException(String sourceId) {
        return settings.sources().get(sourceId).allowExceptionalMembership();
    }
}
