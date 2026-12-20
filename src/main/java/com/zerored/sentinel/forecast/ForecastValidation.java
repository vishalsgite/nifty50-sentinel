package com.zerored.sentinel.forecast;

import java.util.HashMap;
import java.util.HashSet;

import tools.jackson.databind.JsonNode;

import static com.zerored.sentinel.forecast.ForecastCatalog.require;

final class ForecastValidation {
    private ForecastValidation() {}

    static void validate(JsonNode envelope,JsonNode request,JsonNode card,String selected,JsonNode proof,JsonNode blend) {
        require(request.equals(envelope.path("binding")) && envelope.path("inferenceNanos").isIntegralNumber());
        JsonNode r=envelope.path("result");
        long decision=card.path("decision").asLong();
        long session=card.path("session").asLong();
        String horizon=request.path("horizon").asString();
        int minutes=ForecastCatalog.TARGETS.get(horizon);
        long target=minutes==0?card.path("sessionEnd").asLong():decision+60_000_000L*minutes;
        require(r.path("decision").asLong()==decision && r.path("session").asLong()==session
                && r.path("end").asLong()==target && r.path("settlement").asLong()==target+120_000_000L
                && target>decision && target<=card.path("sessionEnd").asLong()
                && horizon.equals(r.path("horizon").asString()) && selected.equals(r.path("selected").asString())
                && ForecastCatalog.PROFILE.equals(r.path("profile").asString())
                && ForecastCatalog.CLASSIFICATION.equals(r.path("qualification").asString())
                && card.path("edition").equals(r.path("edition")) && "INDEX_POINTS".equals(r.path("unit").asString())
                && r.path("companies").isArray() && r.path("companies").size()==50);
        String source=switch (card.path("slot").asString()) {
            case "replay" -> "HISTORICAL_REPLAY";
            case "prospective" -> "SYNTHETIC_PROSPECTIVE";
            default -> "SYNTHETIC_FIXTURE";
        };
        require(source.equals(r.path("sourceDisposition").asString()));
        JsonNode estimates=r.path("estimates");
        require(estimates.isObject());
        boolean issued=estimates.has(selected);
        require((issued?"ISSUED":"WITHHELD").equals(r.path("indexStatus").asString())
                && (issued?r.path("indexReason").isNull():r.path("indexReason").isString()));
        for (var law:estimates) {
            double price=positive(r.path("anchor"));
            distribution(law,price,true);
        }
        ForecastBinding.validate(r,request,card,proof,blend);
        var listings=new HashSet<String>();
        var sectors=new HashMap<String,Double>();
        double contribution=0, predictedWeight=0, observedWeight=0, total=0;
        int modeled=0, observed=0;
        for (JsonNode c:r.path("companies")) {
            require(listings.add(ForecastCatalog.field(c,"listing"))
                    && !ForecastCatalog.field(c,"issuer").isBlank() && !ForecastCatalog.field(c,"security").isBlank()
                    && "INR_PER_SHARE".equals(c.path("unit").asString()) && "CASH_RAW".equals(c.path("basis").asString()));
            double w=number(c.path("originalWeight"));
            require(w>=0 && w<=1);
            total+=w;
            if (!c.path("anchor").isNull()) {
                positive(c.path("anchor"));
                var event=c.path("source");
                var publication=c.path("published");
                var durable=c.path("durableKnowledge");
                require(event.isIntegralNumber() && publication.isIntegralNumber() && durable.isIntegralNumber()
                        && decision-event.asLong()>0 && decision-event.asLong()<=5_000_000L
                        && event.asLong()<=durable.asLong() && durable.asLong()<=publication.asLong()
                        && publication.asLong()<decision && c.path("revision").isString());
                observedWeight+=w;
                observed++;
            }
            var law=c.path("distribution");
            if (law.isNull()) {
                require(c.path("reason").isString() && c.path("expectedPoints").isNull());
                continue;
            }
            require(c.path("reason").isNull());
            distribution(law,positive(c.path("anchor")),false);
            near(number(law.path("mean")),number(c.path("expectedReturn")));
            var points=number(c.path("expectedPoints"));
            contribution+=points;
            sectors.merge(ForecastCatalog.field(c,"sector"),points,Double::sum);
            predictedWeight+=w;
            modeled++;
        }
        require(modeled==r.path("modeledCount").asInt() && observed==r.path("observedCount").asInt());
        near(predictedWeight,number(r.path("predictedWeight")));
        near(observedWeight,number(r.path("observedWeight")));
        near(total-predictedWeight,number(r.path("missingPredicted")));
        near(total-observedWeight,number(r.path("missingObserved")));
        if (modeled>0) near(contribution,number(r.path("expectedCompanyPoints")));
        for (var entry:sectors.entrySet()) near(entry.getValue(),number(r.path("sectors").path(entry.getKey()).path("points")));
        if (estimates.has("bottom")) {
            require(modeled==50);
            near(contribution+number(r.path("trackingMean")),number(estimates.path("bottom").path("meanPoints")));
            near(number(r.path("dependence").path("variance")),number(estimates.path("bottom").path("variancePoints")));
        }
    }

    private static void distribution(JsonNode law,double price,boolean index) {
        var probs=law.path("probabilities");
        var quantiles=law.path("quantiles");
        var levels=law.path(index?"levels":"priceQuantiles");
        require(probs.isArray() && probs.size()==3 && quantiles.isArray() && quantiles.size()==5
                && levels.isArray() && levels.size()==5);
        double mass=0;
        for (var p:probs) {
            double v=number(p);
            require(v>=0 && v<=1);
            mass+=v;
        }
        near(mass,1);
        double mean=number(law.path(index?"meanReturn":"mean"));
        double move=number(law.path(index?"meanPoints":"expectedChange"));
        double meanPrice=positive(law.path(index?"meanLevel":"meanPrice"));
        near(move,price*mean);
        near(meanPrice,price+move);
        near(positive(law.path(index?"medianLevel":"medianPrice")),number(levels.get(2)));
        require(number(law.path(index?"expectedAbsolutePoints":"expectedAbsoluteMove"))+1e-8>=Math.abs(move));
        double band=positive(law.path(index?"bandPoints":"band"))/(index?price:1);
        double down=number(probs.get(0)), maxNonUp=1-number(probs.get(2));
        double previous=-1;
        double[] ranks={.05,.10,.50,.90,.95};
        for (int i=0;i<ranks.length;i++) {
            double q=number(quantiles.get(i));
            require(q>-1 && q>=previous);
            if (q < -band-1e-12) require(ranks[i]<=down+1e-12);
            if (q > -band+1e-12) require(ranks[i]>down-1e-12);
            if (q > band+1e-12) require(ranks[i]>maxNonUp-1e-12);
            if (q < band-1e-12) require(ranks[i]<=maxNonUp+1e-12);
            near(positive(levels.get(i)),price*(1+q));
            previous=q;
        }
        if (index) {
            require(number(law.path("variancePoints"))>=0);
            near(positive(law.path("central80").get(0)),number(levels.get(1)));
            near(positive(law.path("central80").get(1)),number(levels.get(3)));
            near(positive(law.path("central90").get(0)),number(levels.get(0)));
            near(positive(law.path("central90").get(1)),number(levels.get(4)));
        } else {
            near(number(law.path("median")),number(quantiles.get(2)));
            near(number(law.path("width80")),number(levels.get(3))-number(levels.get(1)));
            near(number(law.path("width90")),number(levels.get(4))-number(levels.get(0)));
        }
    }

    static double number(JsonNode n) {
        require(n!=null && n.isNumber() && Double.isFinite(n.asDouble()));
        return n.asDouble();
    }

    static double positive(JsonNode node) {
        double x=number(node);
        require(x>0);
        return x;
    }

    static void near(double a,double b) {
        require(Math.abs(a-b)<=Math.max(1e-8,1e-10*Math.max(Math.abs(a),Math.abs(b))));
    }
}
