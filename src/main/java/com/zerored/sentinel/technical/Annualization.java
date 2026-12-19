
package com.zerored.sentinel.technical;

import com.zerored.sentinel.reference.ReferenceFormat;

/** Explicit fixture scaling convention for a comparable regular continuous session. */
public record Annualization(String edition,int sessionsPerYear,int regularSessionMinutes) {
    public Annualization {
        if (!ReferenceFormat.matches(edition,"fixture-[A-Za-z0-9_.-]{1,60}")
                ||sessionsPerYear<1||sessionsPerYear>366||regularSessionMinutes<1||regularSessionMinutes>1440) {
            throw new IllegalArgumentException("Invalid synthetic annualization convention");
        }
    }
}
