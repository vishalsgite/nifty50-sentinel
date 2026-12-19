package com.zerored.sentinel.intelligence.gmie;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;

/** Explicit isolated consumer. There is no application startup or market-data binding. */
public final class GmieFixtureClient implements AutoCloseable {
    private static final Set<Integer> UPSTREAM_MINUTES=Set.of(1,3,5,10,15,25);
    private static final String PATH="/v1/operational/constituents/intelligence";
    private static final Set<String> V1_TARGET_ROWS=Set.of("COMPANY","SECTOR","COMPANY_COVERAGE","SECTOR_COVERAGE",
            "COMPANY_NEWS","SECTOR_NEWS","COMPANY_FINDING","SECTOR_FINDING");
    private static final Set<String> V1_CONTEXT=Set.of("COMPANY_NEWS","RELATIONSHIP_NEWS","SECTOR_NEWS",
            "MACRO","GLOBAL_MARKET","SURPRISE","SESSION");
    private static final Set<String> ELIGIBLE_QUOTES=Set.of("QUALIFIED","CORRECTED");
    private final URI endpoint;
    private final Duration deadline;
    private final HttpClient client;
    private final Semaphore permits;
    private final Clock clock;

    public enum Status { RECEIVED,UNSUPPORTED_HORIZON,EXPIRED,REJECTED_REQUEST,DENIED,THROTTLED,UNAVAILABLE,
        DEADLINE,INTERRUPTED,MALFORMED,INCOMPATIBLE,FIXTURE_LIMIT }
    public enum Target { COMPANY,SECTOR }

    /** Installation assertion linking the opaque sealed cell to its exact upstream instrument. */
    public record QuoteAuthority(String dataset,String instrument,String definition,String unit,String basis,
                                 String calendar,String role,Duration maximumAge,Set<Integer> minutes,
                                 boolean numericAllowed) {
        public QuoteAuthority {
            for (var value:List.of(dataset,instrument,definition,unit,basis,calendar)) GmieWire.identifier(value);
            minutes=Set.copyOf(minutes);
            if (!"CURRENT_MARKET".equals(role)||maximumAge==null||maximumAge.isZero()||maximumAge.isNegative()
                    ||maximumAge.compareTo(Duration.ofDays(1))>0||minutes.isEmpty()||!UPSTREAM_MINUTES.containsAll(minutes)) {
                throw new IllegalArgumentException("Invalid sealed GMIE quote authority");
            }
        }
    }

    public record Plan(UUID id,String schema,String recipient,String policy,String scope,Set<Integer> minutes,
                       Map<String,Target> targets,Map<String,QuoteAuthority> quoteCells,Instant expires) {
        public Plan {
            Objects.requireNonNull(id);Objects.requireNonNull(expires);
            GmieWire.identifier(recipient);GmieWire.identifier(policy);GmieWire.identifier(scope);
            minutes=Set.copyOf(minutes);targets=Map.copyOf(targets);quoteCells=Map.copyOf(quoteCells);
            if (minutes.isEmpty()||!UPSTREAM_MINUTES.containsAll(minutes)||targets.size()>32||quoteCells.size()>32
                    ||!(GmieWire.V1.equals(schema)&&!targets.isEmpty()&&quoteCells.isEmpty()
                         ||GmieWire.V2.equals(schema)&&targets.isEmpty()&&!quoteCells.isEmpty()
                            &&UUID.fromString(scope).toString().equals(scope))) {
                throw new IllegalArgumentException("Incompatible isolated GMIE plan");
            }
            targets.keySet().forEach(GmieFixtureClient::targetLabel);
            for (var cell:quoteCells.entrySet()) {
                GmieWire.identifier(cell.getKey());
                if (!minutes.containsAll(cell.getValue().minutes())) throw new IllegalArgumentException("Quote horizon outside plan");
            }
        }
    }

    public record Request(Plan plan,Instant decision,int minutes,String attempt) {
        public Request { Objects.requireNonNull(plan);Objects.requireNonNull(decision);GmieWire.identifier(attempt); }
    }

    public record Receipt(Plan plan,GmieWire.Frame frame,Instant receivedAt) {
        public boolean visibleAt(Instant knowledgeCut) {
            return receivedAt.isBefore(knowledgeCut)&&knowledgeCut.isBefore(plan.expires())
                    &&knowledgeCut.isBefore(Instant.parse(frame.expires()));
        }

        public boolean matches(Request request) {
            return plan.equals(request.plan())&&matchesFrame(request,frame,receivedAt)
                    &&frame.expires()!=null&&!Instant.parse(frame.expires()).isAfter(plan.expires())
                    &&receivedAt.isBefore(Instant.parse(frame.expires()))&&qualifiedRows(plan,frame,request.minutes());
        }

        // A read received after its requested decision cannot qualify at that decision.
        public boolean availableAtRequestedCut() { return visibleAt(Instant.parse(frame.decision())); }
    }

    public record Result(Status status,Receipt receipt,Instant retryNotBefore) {}

    public GmieFixtureClient(URI origin,SSLContext trust,Clock clock,Duration deadline,int concurrency) {
        if (origin==null||!"https".equalsIgnoreCase(origin.getScheme())||origin.getUserInfo()!=null||origin.getFragment()!=null
                ||origin.getRawQuery()!=null||!("".equals(origin.getRawPath())||"/".equals(origin.getRawPath()))
                ||!("127.0.0.1".equals(origin.getHost())||"[::1]".equals(origin.getHost()))
                ||origin.getPort()<1||origin.getPort()>65535||concurrency<1||concurrency>4
                ||deadline==null||deadline.compareTo(Duration.ofMillis(50))<0||deadline.compareTo(Duration.ofSeconds(30))>0) {
            throw new IllegalArgumentException("Isolated GMIE requires a bounded loopback HTTPS origin");
        }
        this.endpoint=origin.resolve(PATH);
        this.deadline=deadline;
        this.clock=Objects.requireNonNull(clock);
        permits=new Semaphore(concurrency,true);
        client=HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).sslContext(Objects.requireNonNull(trust)).connectTimeout(deadline)
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    public Result collect(Request request,String bearer) {
        Objects.requireNonNull(request);
        if (!request.plan().minutes().contains(request.minutes())) return result(Status.UNSUPPORTED_HORIZON);
        var now=clock.instant();
        if (request.decision().isAfter(now)) return result(Status.REJECTED_REQUEST);
        if (!now.isBefore(request.plan().expires())) return result(Status.EXPIRED);
        if (bearer==null||!bearer.matches("[A-Za-z0-9_-]{43,128}")) return result(Status.DENIED);
        if (!permits.tryAcquire()) return result(Status.FIXTURE_LIMIT);
        CompletableFuture<HttpResponse<byte[]>> call=null;
        try {
            var query="schema="+request.plan().schema()+"&plan="+request.plan().id()
                    +"&decision="+URLEncoder.encode(request.decision().toString(),StandardCharsets.UTF_8)
                    +"&horizon="+request.minutes()+"&attempt="+URLEncoder.encode(request.attempt(),StandardCharsets.UTF_8);
            if (query.length()>1024) return result(Status.REJECTED_REQUEST);
            var http=HttpRequest.newBuilder(URI.create(endpoint.toASCIIString()+"?"+query)).timeout(deadline)
                    .header("Authorization","Bearer "+bearer).header("Accept","application/json").GET().build();
            call=client.sendAsync(http,ignored -> new LimitedBody());
            var response=call.get(deadline.toNanos(),TimeUnit.NANOSECONDS);
            var received=clock.instant();
            if (response.statusCode()!=200) return switch (response.statusCode()) {
                case 400 -> result(Status.REJECTED_REQUEST);
                case 401,403 -> result(Status.DENIED);
                case 429 -> new Result(Status.THROTTLED,null,retryAfter(response,received));
                default -> result(Status.UNAVAILABLE);
            };
            var type=response.headers().firstValue("Content-Type").orElse("").split(";",2)[0].strip();
            return type.equalsIgnoreCase("application/json")?accept(request,response.body(),received):result(Status.MALFORMED);
        } catch (TimeoutException expired) {
            if (call!=null) call.cancel(true);
            return result(Status.DEADLINE);
        } catch (InterruptedException stop) {
            if (call!=null) call.cancel(true);
            Thread.currentThread().interrupt();
            return result(Status.INTERRUPTED);
        } catch (ExecutionException failure) {
            return result(failure.getCause() instanceof SizeLimit?Status.MALFORMED:
                    failure.getCause() instanceof java.net.http.HttpTimeoutException?Status.DEADLINE:Status.UNAVAILABLE);
        } finally {
            permits.release();
        }
    }

    static Result accept(Request request,byte[] body,Instant received) {
        var plan=request.plan();
        if (!plan.minutes().contains(request.minutes())) return result(Status.UNSUPPORTED_HORIZON);
        GmieWire.Frame frame;
        try {
            frame=GmieWire.decode(body);
        } catch (IllegalArgumentException malformed) {
            return result(Status.MALFORMED);
        }
        if (!matchesFrame(request,frame,received)) return result(Status.INCOMPATIBLE);
        if (frame.state()==GmieWire.State.AUTHORIZATION_DENIED) return result(Status.DENIED);
        if (frame.expires()==null) return result(Status.UNAVAILABLE);
        var expiry=Instant.parse(frame.expires());
        if (expiry.isAfter(plan.expires())||!received.isBefore(expiry)) return result(Status.EXPIRED);
        if (!qualifiedRows(plan,frame,request.minutes())) return result(Status.INCOMPATIBLE);
        return new Result(Status.RECEIVED,new Receipt(plan,frame,received),null);
    }

    private static boolean matchesFrame(Request request,GmieWire.Frame frame,Instant received) {
        var plan=request.plan();
        return plan.minutes().contains(request.minutes())&&plan.schema().equals(frame.schema())
                &&"SYNTHETIC".equals(frame.mode())&&"CONSTITUENT_ENGINE".equals(frame.audience())
                &&plan.recipient().equals(frame.recipient())&&plan.policy().equals(frame.policy())
                &&plan.scope().equals(frame.scope())&&request.decision().toString().equals(frame.decision())
                &&request.attempt().equals(frame.attempt())&&("MINUTES:"+request.minutes()).equals(frame.horizon())
                &&!Instant.parse(frame.generated()).isAfter(received);
    }

    private static boolean qualifiedRows(Plan plan,GmieWire.Frame frame,int minutes) {
        var decision=Instant.parse(frame.decision());
        var targetRows=new java.util.HashSet<String>();
        var cells=new java.util.HashSet<String>();
        for (var row:frame.rows()) {
            if (row.evidence().stream().anyMatch(e -> e.committed()!=null&&!Instant.parse(e.committed()).isBefore(decision))) {
                return false;
            }
            if (GmieWire.V1.equals(plan.schema())) {
                if ("UNAVAILABLE".equals(row.subject())&&row.fields().isEmpty()&&row.evidence().isEmpty()
                        &&("CONSTITUENT".equals(row.family())||V1_CONTEXT.contains(row.family()))) continue;
                if (V1_TARGET_ROWS.contains(row.family())) {
                    boolean company=row.family().startsWith("COMPANY");
                    boolean main="COMPANY".equals(row.family())||"SECTOR".equals(row.family());
                    var target=row.family().endsWith("_NEWS")||row.family().endsWith("_FINDING")
                            ?row.fields().get("target"):row.subject();
                    if (target==null||plan.targets().get(target)!=(company?Target.COMPANY:Target.SECTOR)
                            ||main&&!targetRows.add(target)) return false;
                    if (row.family().endsWith("_FINDING")) {
                        var upper=row.fields().get("availability");
                        if (upper==null||!strictlyBefore(upper,decision)) return false;
                    }
                } else if (!"EXTERNAL_REFERENCE".equals(row.family())||!V1_CONTEXT.contains(row.subject())
                        ||!row.fields().isEmpty()) return false;
            } else if ("GLOBAL_CONTEXT".equals(row.family())) {
                boolean unbound="unbound-market-context".equals(row.subject())&&row.evidence().isEmpty()
                        &&row.fields().isEmpty();
                var authority=plan.quoteCells().get(row.subject());
                if (!cells.add(row.subject())||!unbound&&(authority==null||!authority.minutes().contains(minutes)
                        ||!validQuote(authority,row,decision))) return false;
            } else if (!"COVERAGE".equals(row.family())||!"unbound-intelligence-categories".equals(row.subject())
                    ||!"UNAVAILABLE".equals(row.state())||!row.evidence().isEmpty()
                    ||!row.fields().equals(Map.of("kind","COMPANY_SECTOR_RELATIONSHIP"))) return false;
        }
        return true;
    }

    private static boolean validQuote(QuoteAuthority authority,GmieWire.Row row,Instant decision) {
        var fields=row.fields();
        if (fields.isEmpty()&&row.evidence().isEmpty()) return !ELIGIBLE_QUOTES.contains(row.state());
        if (!Set.of("calendarVersion","definition","role","value","unit","basis","valueState").containsAll(fields.keySet())
                ||!authority.definition().equals(fields.get("definition"))||!authority.calendar().equals(fields.get("calendarVersion"))
                ||!authority.role().equals(fields.get("role"))||row.evidence().size()!=1) {
            return false;
        }
        var evidence=row.evidence().getFirst();
        if (!row.revision().equals(evidence.revision())||!Objects.equals(row.predecessor(),evidence.predecessor())
                ||evidence.committed()==null||!evidence.clocks().keySet().equals(Set.of("source","generated","received","committed"))) {
            return false;
        }
        try {
            var source=Instant.parse(evidence.clocks().get("source"));
            var generated=Instant.parse(evidence.clocks().get("generated"));
            var received=Instant.parse(evidence.clocks().get("received"));
            var committed=Instant.parse(evidence.clocks().get("committed"));
            var visible=Instant.parse(evidence.committed());
            if (source.isAfter(generated)||generated.isAfter(received)||received.isAfter(committed)
                    ||committed.isAfter(visible)||!visible.isBefore(decision)) return false;
            if (!fields.containsKey("value")) {
                return !fields.containsKey("unit")&&!fields.containsKey("basis")
                        &&(!fields.containsKey("valueState")||"AUTHORIZATION_DENIED".equals(fields.get("valueState")));
            }
            return authority.numericAllowed()&&ELIGIBLE_QUOTES.contains(row.state())&&!fields.containsKey("valueState")
                    &&authority.unit().equals(fields.get("unit"))&&authority.basis().equals(fields.get("basis"))
                    &&!source.isBefore(decision.minus(authority.maximumAge()))
                    &&new java.math.BigDecimal(fields.get("value")).signum()>0;
        } catch (java.time.DateTimeException|NumberFormatException invalid) {
            return false;
        }
    }

    private static boolean strictlyBefore(String value,Instant cut) {
        try { return Instant.parse(value).isBefore(cut); }
        catch (java.time.DateTimeException invalid) { return false; }
    }

    private static void targetLabel(String value) {
        if (value.isBlank()||value.codePointCount(0,value.length())>200) throw new IllegalArgumentException("Invalid GMIE target");
    }

    private static Result result(Status status) { return new Result(status,null,null); }

    private static Instant retryAfter(HttpResponse<?> response,Instant received) {
        var value=response.headers().firstValue("Retry-After").orElse("").strip();
        try {
            if (value.matches("[0-9]{1,9}")) return received.plusSeconds(Long.parseLong(value));
            var delay=ZonedDateTime.parse(value,DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.US)).toInstant();
            return delay.isBefore(received)?received:delay;
        } catch (java.time.DateTimeException invalid) {
            return null;
        }
    }

    @Override public void close() { client.close(); }

    private static final class SizeLimit extends IllegalArgumentException {}

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body=new CompletableFuture<>();
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override public java.util.concurrent.CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription next) {
            subscription=next;
            subscription.request(1);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (var buffer:buffers) {
                if (buffer.remaining()>GmieWire.MAX_BYTES-bytes.size()) {
                    subscription.cancel();
                    body.completeExceptionally(new SizeLimit());
                    return;
                }
                var section=new byte[buffer.remaining()];
                buffer.get(section);
                bytes.writeBytes(section);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable error) { body.completeExceptionally(error); }
        @Override public void onComplete() { body.complete(bytes.toByteArray()); }
    }
}
