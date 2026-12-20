package com.zerored.sentinel.forecast;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import tools.jackson.databind.JsonNode;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;
import static com.zerored.sentinel.forecast.ForecastValidation.near;
import static com.zerored.sentinel.forecast.ForecastValidation.number;
import static com.zerored.sentinel.forecast.ForecastValidation.positive;

final class ForecastBinding {
    private static final Set<String> SOURCE_FIELDS=Set.of("instrument","basis","anchor","indexRevision",
            "indexObservation","syntheticReplayClock","inputs","referenceDigest","featureSchema","status");
    private static final Set<String> COMPANY_FIELDS=Set.of("listing","issuer","security","company","isin","sector",
            "basis","anchor","revision","originalWeight","featureRevision","featureWindow","featurePublished",
            "bookRevision","bookStatus","bookPublished","bookExpiry","source","exchange","received","published",
            "sourceExpiry","durableKnowledge","observed5m","missing","reason");

    private ForecastBinding() {}

    static void validate(JsonNode r,JsonNode request,JsonNode card,JsonNode proof,JsonNode blend) {
        require(r.path("sourceCut").equals(request.path("cut")) && r.path("sourceGrant").equals(card.path("grant"))
                && r.path("sourceSchema").equals(card.path("sourceSchema")) && r.path("weightEdition").equals(card.path("edition")));
        match(r,proof,SOURCE_FIELDS);
        var estimates=r.path("estimates");
        var names=new HashSet<String>();
        proof.path("estimates").forEach(v -> names.add(v.asString()));
        require(names.equals(Set.copyOf(estimates.propertyNames())));
        if (!estimates.has(r.path("selected").asString())) require(r.path("indexReason").equals(proof.path("status")));

        var expected=new HashMap<String,JsonNode>();
        for (var member:proof.path("companies")) {
            require(expected.put(ForecastCatalog.field(member,"listing"),member)==null);
        }
        var sector=new HashMap<String,Sector>();
        boolean priced=proof.path("companies").valueStream().allMatch(c -> c.path("anchor").isNumber());
        double divisor=positive(proof.path("divisor"));
        double reconstructed=priced?proof.path("companies").valueStream()
                .mapToDouble(c -> exposure(c,divisor)).sum():0;
        var observed=new HashSet<String>();
        double total=0;
        int modeled=0;
        for (var company:r.path("companies")) {
            String listing=ForecastCatalog.field(company,"listing");
            var member=expected.get(listing);
            require(member!=null && observed.add(listing));
            match(company,member,COMPANY_FIELDS);
            var group=sector.computeIfAbsent(ForecastCatalog.field(member,"sector"),key -> new Sector());
            group.members++;
            if (priced) near(number(company.path("effectiveWeight")),exposure(member,divisor)/reconstructed);
            else require(company.path("effectiveWeight").isNull());
            if (member.path("reason").isNull()) {
                require(company.path("distribution").isObject());
                double points=exposure(member,divisor)*number(company.path("expectedReturn"));
                near(points,number(company.path("expectedPoints")));
                group.points+=points;
                group.weight+=number(member.path("originalWeight"));
                group.modeled++;
                total+=points;
                modeled++;
            } else {
                require(company.path("distribution").isNull() && company.path("expectedPoints").isNull()
                        && company.path("expectedReturn").isNull());
            }
        }
        require(observed.equals(expected.keySet()) && Set.copyOf(r.path("sectors").propertyNames()).equals(sector.keySet()));
        if (priced) near(reconstructed,number(r.path("reconstructed")));
        else require(r.path("reconstructed").isNull());
        if (priced && r.path("anchor").isNumber()) near(number(r.path("levelResidual")),number(r.path("anchor"))-reconstructed);
        else require(r.path("levelResidual").isNull());
        sector.forEach((key,value) -> {
            JsonNode metrics=r.path("sectors").path(key);
            require(value.members==metrics.path("members").asInt() && value.modeled==metrics.path("modeled").asInt());
            near(value.weight,number(metrics.path("covered")));
            if (value.modeled>0) near(value.points,number(metrics.path("points")));
            else require(metrics.path("points").isNull());
        });
        if (modeled>0) near(total,number(r.path("expectedCompanyPoints")));
        else require(r.path("expectedCompanyPoints").isNull());
        if (estimates.has("bottom")) {
            validateBlend(r,estimates,blend,total);
        } else require(r.path("trackingMean").isNull() && r.path("unallocatedBridge").isEmpty());
    }

    private static double exposure(JsonNode member,double divisor) {
        return positive(member.path("anchor"))*positive(member.path("shares"))/divisor;
    }

    private static void validateBlend(JsonNode r,JsonNode estimates,JsonNode blend,double contribution) {
        double tracking=number(blend.path("trackingMean"));
        near(tracking,number(r.path("trackingMean")));
        var bottom=estimates.path("bottom");
        var direct=estimates.path(ForecastCatalog.field(blend,"reference"));
        var hybrid=estimates.path("hybrid");
        near(contribution+tracking,number(bottom.path("meanPoints")));
        near(contribution+tracking,number(estimates.path("product").path("meanPoints")));
        var bridge=r.path("unallocatedBridge");
        require(Set.copyOf(bridge.propertyNames()).equals(Set.copyOf(estimates.propertyNames())));
        for (String key:estimates.propertyNames()) near(number(bridge.path(key)),number(estimates.path(key).path("meanPoints"))-contribution);
        double mass=number(blend.path("mass"));
        require(mass==.25 || mass==.5 || mass==.75);
        double bottomMean=number(bottom.path("meanPoints"));
        double directMean=number(direct.path("meanPoints"));
        near(number(hybrid.path("meanPoints")),mass*bottomMean+(1-mass)*directMean);
        for (int i=0;i<3;i++) near(number(hybrid.path("probabilities").get(i)),
                mass*number(bottom.path("probabilities").get(i))+(1-mass)*number(direct.path("probabilities").get(i)));
        double difference=bottomMean-directMean;
        near(number(hybrid.path("variancePoints")),mass*number(bottom.path("variancePoints"))
                +(1-mass)*number(direct.path("variancePoints"))+mass*(1-mass)*difference*difference);
    }

    private static void match(JsonNode actual,JsonNode expected,Set<String> fields) {
        for (String field:fields) {
            var a=actual.path(field);
            var e=expected.path(field);
            boolean matches=a.isNumber() && e.isNumber()?Double.compare(a.asDouble(),e.asDouble())==0:a.equals(e);
            if (!matches || e.isMissingNode()) throw new IllegalArgumentException("FORECAST_BINDING_"+field);
        }
    }

    private static final class Sector {
        int members;
        int modeled;
        double weight;
        double points;
    }
}
