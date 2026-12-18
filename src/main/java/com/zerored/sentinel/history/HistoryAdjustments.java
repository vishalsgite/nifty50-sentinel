package com.zerored.sentinel.history;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData.ActionKind;
import com.zerored.sentinel.reference.ReferenceData.ActionStatus;
import com.zerored.sentinel.reference.ReferenceData.CorporateAction;

import static com.zerored.sentinel.history.History.*;

final class HistoryAdjustments {
    static final String POLICY = "SNT03-PIT-1";
    private static final MathContext OUTPUT = MathContext.DECIMAL128;

    private HistoryAdjustments() {}

    record ValuesWithBasis(BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close, BigDecimal volume) {}
    record ActionRef(UUID id, int revision, Instant effectiveAt, String evidence) {}
    record Projection(String policy, String eligibility, String reason, Instant anchor,
                      UUID actionEdition, List<ActionRef> actions, ValuesWithBasis values) {}
    record CashReturn(String policy, String eligibility, String reason, UUID fromRevision, UUID toRevision,
                      UUID actionEdition, List<ActionRef> actions, BigDecimal value) {}

    static Projection splitAdjusted(Revision row, List<CorporateAction> all, UUID edition, Instant anchor, Instant cut) {
        if (row.basis() != Basis.UNADJUSTED) return withheld(edition, anchor, "SOURCE_PRICE_BASIS_NOT_UNADJUSTED", List.of());
        if (edition == null) return withheld(null, anchor, "ACTION_AUTHORITY_UNAVAILABLE", List.of());
        if (anchor.isAfter(cut) || anchor.isBefore(row.bucketTo())) {
            return withheld(edition, anchor, "ANCHOR_OUTSIDE_CAUSAL_RANGE", List.of());
        }
        BigDecimal oldShares = BigDecimal.ONE;
        BigDecimal newShares = BigDecimal.ONE;
        var lineage = new ArrayList<ActionRef>();
        for (var action : known(all, row.security(), cut)) {
            var effective = effective(action);
            if (action.kind() == ActionKind.DIVIDEND || administrative(action.kind())) continue;
            if (effective == null) return withheld(edition,anchor,"ACTION_DATE_UNRESOLVED",List.of(link(action)));
            if (!effective.isAfter(row.bucketFrom()) || effective.isAfter(anchor)) continue;
            lineage.add(link(action));
            if (action.status() != ActionStatus.EFFECTIVE || action.effectiveAt() == null) {
                return withheld(edition, anchor, "ACTION_EFFECTIVENESS_UNRESOLVED", lineage);
            }
            if (effective.isBefore(row.bucketTo())) return withheld(edition, anchor, "ACTION_INSIDE_CANDLE", lineage);
            var terms = action.terms();
            if (!shareChange(action.kind())) return withheld(edition, anchor, "UNSUPPORTED_" + action.kind(), lineage);
            if (terms == null || !positive(terms.oldShares()) || !positive(terms.newShares())) {
                return withheld(edition, anchor, "MISSING_SHARE_TERMS", lineage);
            }
            oldShares = oldShares.multiply(terms.oldShares());
            newShares = newShares.multiply(postShares(action));
        }
        var v = row.candle().values();
        return new Projection(POLICY, "SYNTHETIC_FIXTURE", null, anchor, edition, List.copyOf(lineage),
                new ValuesWithBasis(scale(v.open(),oldShares,newShares),scale(v.high(),oldShares,newShares),
                        scale(v.low(),oldShares,newShares),scale(v.close(),oldShares,newShares),
                        scale(BigDecimal.valueOf(v.volume()),newShares,oldShares)));
    }

    static CashReturn dailyReturn(Revision from, Revision to, List<CorporateAction> all, UUID edition, Instant cut) {
        var lineage = new ArrayList<ActionRef>();
        if (edition == null || from.basis() != Basis.UNADJUSTED || to.basis() != Basis.UNADJUSTED
                || !from.security().equals(to.security()) || !from.listing().equals(to.listing())
                || from.interval() != Interval.DAILY || to.interval() != Interval.DAILY
                || !from.bucketTo().isBefore(to.bucketTo()) || to.bucketTo().isAfter(cut)) {
            return cash(from,to,edition,lineage,null,"UNQUALIFIED_DAILY_PAIR");
        }
        BigDecimal amount = BigDecimal.ZERO;
        boolean capital = false;
        for (var action : known(all,to.security(),cut)) {
            var effective = effective(action);
            if (administrative(action.kind())) continue;
            if (effective == null) return cash(from,to,edition,List.of(link(action)),null,"ACTION_DATE_UNRESOLVED");
            if (effective.isBefore(from.bucketTo()) || effective.isAfter(to.bucketTo())) continue;
            lineage.add(link(action));
            if (action.status() != ActionStatus.EFFECTIVE || action.effectiveAt() == null) {
                return cash(from,to,edition,lineage,null,"ACTION_EFFECTIVENESS_UNRESOLVED");
            }
            if (action.kind() != ActionKind.DIVIDEND) {
                capital = true;
                if (!shareChange(action.kind())) return cash(from,to,edition,lineage,null,"UNSUPPORTED_" + action.kind());
                continue;
            }
            var terms = action.terms();
            if (terms == null || terms.cashPerShare() == null || terms.cashPerShare().signum() < 0
                    || !"INR".equals(terms.currency())) {
                return cash(from,to,edition,lineage,null,"DIVIDEND_TERMS_OR_CURRENCY_UNQUALIFIED");
            }
            amount = amount.add(terms.cashPerShare());
        }
        if (capital && amount.signum() != 0) return cash(from,to,edition,lineage,null,"JOINT_DIVIDEND_AND_CAPITAL_ACTION");
        var base = splitAdjusted(from,all,edition,to.bucketTo(),cut);
        if (base.values() == null) return cash(from,to,edition,lineage,null,base.reason());
        BigDecimal result = to.candle().values().close().add(amount).divide(base.values().close(),OUTPUT).subtract(BigDecimal.ONE);
        return cash(from,to,edition,lineage,result,null);
    }

    private static List<CorporateAction> known(List<CorporateAction> all, UUID security, Instant cut) {
        var latest = new HashMap<UUID, CorporateAction>();
        for (var action : all) {
            if (security.equals(action.securityId()) && action.announcedThrough().isBefore(cut)
                    && action.publishedThrough().isBefore(cut)) {
                latest.merge(action.id(),action,(a,b) -> a.revision() > b.revision() ? a : b);
            }
        }
        return latest.values().stream().filter(action -> action.status() != ActionStatus.WITHDRAWN)
                .sorted(Comparator.comparing((CorporateAction action) -> effective(action),
                        Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(CorporateAction::id)).toList();
    }

    private static Instant effective(CorporateAction action) {
        LocalDate date = action.exDate();
        return action.effectiveAt() != null ? action.effectiveAt()
                : date == null ? null : date.atStartOfDay(EXCHANGE_ZONE).toInstant();
    }

    private static ActionRef link(CorporateAction a) { return new ActionRef(a.id(),a.revision(),a.effectiveAt(),a.evidence()); }
    private static boolean positive(BigDecimal x) { return x != null && x.signum() > 0; }
    private static boolean shareChange(ActionKind k) { return k == ActionKind.SPLIT || k == ActionKind.BONUS; }
    private static boolean administrative(ActionKind k) {
        return k == ActionKind.SYMBOL_CHANGE || k == ActionKind.INDEX_ADDITION || k == ActionKind.INDEX_REMOVAL
                || k == ActionKind.ADJUSTED_SHARES_CHANGE || k == ActionKind.FREE_FLOAT_CHANGE;
    }

    // SNT-01 BONUS.newShares denotes additional shares; SPLIT.newShares denotes total post-event shares.
    private static BigDecimal postShares(CorporateAction a) {
        return a.kind() == ActionKind.BONUS ? a.terms().oldShares().add(a.terms().newShares()) : a.terms().newShares();
    }

    private static BigDecimal scale(BigDecimal value, BigDecimal numerator, BigDecimal denominator) {
        return value.multiply(numerator).divide(denominator, OUTPUT);
    }

    private static Projection withheld(UUID edition, Instant anchor, String reason, List<ActionRef> actions) {
        return new Projection(POLICY,"WITHHELD",reason,anchor,edition,List.copyOf(actions),null);
    }

    private static CashReturn cash(Revision from, Revision to, UUID edition, List<ActionRef> actions,
                                   BigDecimal value, String reason) {
        return new CashReturn(POLICY,value == null ? "WITHHELD" : "SYNTHETIC_FIXTURE",reason,
                from.id(),to.id(),edition,List.copyOf(actions),value);
    }
}
