# SNT-10A result validation findings

The published Java validator at b8ee07a accepted the three independently reported mutations. The reproduction used the actual Jackson and Spring project dependencies and a response from the registered Python worker. The local response remains under the ignored var directory.

| Finding | Mutation accepted by SNT-10A |
| --- | --- |
| F-01 | One listing, security and issuer replaced with foreign identities |
| F-02 | Each of instrument, source cut, grant and source schema replaced independently |
| F-03 | Two company contributions in the same sector changed by +100 and -100 points |

The three focused tests passed in reproduction mode. The normal regression uses the same mutations and requires rejection.
