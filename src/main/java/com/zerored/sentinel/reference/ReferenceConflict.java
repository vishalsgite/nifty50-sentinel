package com.zerored.sentinel.reference;

import java.util.UUID;

public class ReferenceConflict extends RuntimeException {
    private final UUID affectedEdition;

    public ReferenceConflict(String code, UUID affectedEdition) {
        super(code);
        this.affectedEdition = affectedEdition;
    }

    public UUID affectedEdition() {
        return affectedEdition;
    }
}
