package com.zerored.sentinel.intelligence.gmie;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Counts only independently installed plans. Compatible request coordinates do not prove a shared upstream snapshot. */
public final class GmieFixtureCohort {
    public enum State { QUALIFIED,DEGRADED,MISSING,DENIED,STALE,CONFLICTING,UNSUPPORTED }

    public record Coverage(int expectedCompanies,int requestedCompanies,int returnedCompanies,int qualifiedCompanies,
                           int expectedSectors,int qualifiedSectors,boolean crossPlanSnapshotProven,
                           Map<String,State> targets) {}

    private GmieFixtureCohort() {}

    public static Coverage assess(Map<String,GmieFixtureClient.Target> expected,
                                  java.util.List<GmieFixtureClient.Request> requested,
                                  Map<UUID,GmieFixtureClient.Result> replies,Instant readCut) {
        if (expected.size()>250||requested.size()>64||replies.size()>64) {
            throw new IllegalArgumentException("GMIE cohort exceeds bound");
        }
        var states=new HashMap<String,State>();
        expected.keySet().forEach(id -> states.put(id,State.MISSING));
        var plans=new HashSet<UUID>();
        var requestedCompanies=new HashSet<String>();
        var returnedCompanies=new HashSet<String>();
        var seen=new HashSet<String>();
        var first=requested.isEmpty()?null:requested.getFirst();
        for (var request:requested) {
            if (!plans.add(request.plan().id())||!first.decision().equals(request.decision())
                    ||first.minutes()!=request.minutes()||!first.plan().policy().equals(request.plan().policy())
                    ||!first.plan().schema().equals(request.plan().schema())) throw new IllegalArgumentException("Incompatible GMIE cohort cut");
            var reply=replies.get(request.plan().id());
            for (var target:request.plan().targets().entrySet()) {
                var id=target.getKey();
                if (expected.get(id)!=target.getValue()) throw new IllegalArgumentException("GMIE plan target outside effective cohort");
                if (target.getValue()==GmieFixtureClient.Target.COMPANY) requestedCompanies.add(id);
                if (!seen.add(id)) {
                    states.put(id,State.CONFLICTING);
                    continue;
                }
                states.put(id,qualify(request,reply,id,target.getValue(),readCut,returnedCompanies));
            }
        }
        if (!plans.containsAll(replies.keySet())) throw new IllegalArgumentException("Unexpected GMIE reply plan");
        int expectedCompanies=0,qualifiedCompanies=0,qualifiedSectors=0;
        for (var item:expected.entrySet()) {
            if (item.getValue()==GmieFixtureClient.Target.COMPANY) {
                expectedCompanies++;
                if (states.get(item.getKey())==State.QUALIFIED) qualifiedCompanies++;
            } else if (states.get(item.getKey())==State.QUALIFIED) qualifiedSectors++;
        }
        return new Coverage(expectedCompanies,requestedCompanies.size(),returnedCompanies.size(),qualifiedCompanies,
                expected.size()-expectedCompanies,qualifiedSectors,false,Map.copyOf(states));
    }

    private static State qualify(GmieFixtureClient.Request request,GmieFixtureClient.Result reply,String id,
                                 GmieFixtureClient.Target kind,Instant readCut,Set<String> returnedCompanies) {
        if (reply==null) return State.MISSING;
        var receipt=reply.receipt();
        if (receipt==null) return switch (reply.status()) {
            case DENIED -> State.DENIED;
            case EXPIRED -> State.STALE;
            case UNSUPPORTED_HORIZON -> State.UNSUPPORTED;
            case INCOMPATIBLE,MALFORMED -> State.CONFLICTING;
            default -> State.MISSING;
        };
        var frame=receipt.frame();
        if (!Objects.equals(receipt.plan(),request.plan())||!frame.attempt().equals(request.attempt())
                ||!frame.decision().equals(request.decision().toString())) return State.CONFLICTING;
        var match=frame.rows().stream().filter(r -> kind.name().equals(r.family())&&id.equals(r.subject())).findFirst();
        if (match.isEmpty()) return State.MISSING;
        if (kind==GmieFixtureClient.Target.COMPANY) returnedCompanies.add(id);
        if (!receipt.visibleAt(readCut)) return State.STALE;
        var row=match.orElseThrow();
        switch (row.state()) {
            case "AUTHORIZATION_DENIED" -> { return State.DENIED; }
            case "UNSUPPORTED_TAXONOMY" -> { return State.UNSUPPORTED; }
            case "SCOPE_MISMATCH","AMBIGUOUS_IDENTITY" -> { return State.CONFLICTING; }
            case "HISTORICAL_EVIDENCE_UNAVAILABLE","TEMPORALLY_UNAVAILABLE" -> { return State.STALE; }
            default -> { }
        }
        return "QUALIFIED".equals(row.state())&&"true".equals(row.fields().get("coverageSufficient"))
                &&"MEMBER".equals(row.fields().get("effectiveMembership"))
                &&"MEMBER".equals(row.fields().get("decisionMembership"))
                &&row.fields().containsKey("authorityVersion")&&!row.evidence().isEmpty()
                &&row.evidence().stream().allMatch(e -> e.committed()!=null)
                ?State.QUALIFIED:State.DEGRADED;
    }
}
