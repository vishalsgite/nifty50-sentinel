package com.zerored.sentinel.basket;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import com.zerored.sentinel.intelligence.gmie.CompanyIntelligence.*;
import com.zerored.sentinel.reference.ReferenceData.WeightReference;
import com.zerored.sentinel.technical.TechnicalController.IndexAnchor;

/** Retained synthetic observed interval. A later input cut requires its own immutable revision. */
public record BasketState(String version,Mode profile,UUID companyRevision,Instant companyKnownAt,Cut cut,
                          Instant start,UUID edition,String referenceHash,String taxonomy,String taxonomyVersion,
                          String calendarHash,WeightReference weightAuthority,Settings policy,Instant retainUntil,
                          IndexAnchor indexStart,IndexAnchor indexEnd,Long startSkewMillis,Long endSkewMillis,
                          Map<String,Population> coverage,Map<String,Participation> trends,List<Lineage> inputs,BasketMath.Result attribution,
                          Dependence.Matrix dependence,List<UUID> panelRevisions,String enrichment,String use,String volumeWindow) {
    public enum Mode { MARKET_ONLY, FINANCIAL, GMIE_SYNTHETIC }
    public record Request(Mode profile,UUID companyRevision,Instant start,UUID predecessor) {}
    public record Settings(BasketMath.Policy math,int maxAgeSeconds,int window,int minimum,String methodology) {}
    public record Participation(int available,int positive,int negative,int flat,BigDecimal availableWeight,
                                BigDecimal positiveWeight,BigDecimal negativeWeight,BigDecimal flatWeight) {}
    public record Lineage(UUID company,UUID issuer,UUID security,String isin,UUID listing,String sector,
                          Price start,Price end,String startStatus,String endStatus,
                          Map<String,Feature> technical,List<Feature> financial,TargetUse direct,TargetUse sectorUse) {}
}
