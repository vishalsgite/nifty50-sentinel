package com.zerored.sentinel.financial;

import java.time.Instant;

import com.zerored.sentinel.reference.ReferenceFormat;

import static org.assertj.core.api.Assertions.assertThat;

public final class FinancialLoadSeed {
    private FinancialLoadSeed() {}

    public static java.util.UUID submit(FinancialStore store,FinancialFacts.Filing filing,Instant expires) {
        var accepted=store.submit(ReferenceFormat.mapper().writeValueAsBytes(filing),expires,ignored->{});
        assertThat(accepted.status()).isEqualTo("ADMITTED");
        return accepted.id();
    }
}
