package com.zerored.sentinel.reference.api;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;

import com.zerored.sentinel.reference.ReferenceData;
import com.zerored.sentinel.reference.ReferenceQuery;
import com.zerored.sentinel.reference.ReferenceQueryService;
import com.zerored.sentinel.reference.store.ReferenceReadStore.Identity;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import static com.zerored.sentinel.reference.ReferenceData.*;
import static com.zerored.sentinel.reference.ReferenceFormat.*;
import static com.zerored.sentinel.reference.ReferenceQuery.*;

@RestController
@RequestMapping(path = "/api/v1/reference", produces = MediaType.APPLICATION_JSON_VALUE)
class ReferenceController {
    record CutParameters(Scope scope, String effectiveAt, String knownBefore) {}
    record ErrorBody(int schemaVersion, String code) {}

    private final ReferenceQueryService service;

    ReferenceController(ReferenceQueryService service) {
        this.service = service;
    }

    @GetMapping("/universe")
    Response<List<Member>> universe(@ModelAttribute CutParameters at) {
        return service.universe(cut(at));
    }

    @GetMapping("/companies/{id}")
    Response<Member> company(@PathVariable UUID id, @ModelAttribute CutParameters at) {
        return service.member(cut(at), Identity.COMPANY, id);
    }

    @GetMapping("/issuers/{id}")
    Response<Member> issuer(@PathVariable UUID id, @ModelAttribute CutParameters at) {
        return service.member(cut(at), Identity.ISSUER, id);
    }

    @GetMapping("/securities/{id}")
    Response<Member> security(@PathVariable UUID id, @ModelAttribute CutParameters at) {
        return service.member(cut(at), Identity.SECURITY, id);
    }

    @GetMapping("/securities")
    Response<Member> isin(@RequestParam String isin, @ModelAttribute CutParameters at) {
        return service.member(cut(at), Identity.ISIN, require(isin, "[A-Z]{2}[A-Z0-9]{9}[0-9]"));
    }

    @GetMapping("/listings/{id}")
    Response<ListingMatch> listing(@PathVariable UUID id, @ModelAttribute CutParameters at) {
        return service.listing(cut(at), id);
    }

    @GetMapping("/symbols")
    Response<ListingMatch> symbol(@RequestParam String exchange, @RequestParam String segment,
                                  @RequestParam String series, @RequestParam String symbol,
                                  @ModelAttribute CutParameters at) {
        return service.symbol(cut(at), require(exchange, CODE), require(segment, CODE),
                require(series, CODE), require(symbol, SYMBOL));
    }

    @GetMapping("/mappings")
    Response<ListingMatch> mapping(@RequestParam String provider, @RequestParam String token,
                                   @ModelAttribute CutParameters at) {
        return service.mapping(cut(at), require(provider, CODE), require(token, TOKEN));
    }

    @GetMapping("/sectors/{sectorId}")
    Response<SectorView> sector(@PathVariable String sectorId, @ModelAttribute CutParameters at) {
        return service.sector(cut(at), require(sectorId, "[A-Za-z0-9][A-Za-z0-9._-]{0,119}"));
    }

    @GetMapping("/weights")
    Response<WeightView> weights(@ModelAttribute CutParameters at) {
        return service.weights(cut(at));
    }

    @GetMapping("/actions")
    Response<List<CorporateAction>> actions(@RequestParam(required = false) UUID securityId,
                                             @ModelAttribute CutParameters at) {
        return service.actions(cut(at), securityId);
    }

    @GetMapping("/lineage")
    Response<List<Provenance>> lineage(@RequestParam(defaultValue = "20") int limit, @ModelAttribute CutParameters at) {
        return service.lineage(cut(at), limit);
    }

    @ExceptionHandler({IllegalArgumentException.class, DateTimeParseException.class, ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class, org.springframework.web.bind.MethodArgumentNotValidException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorBody invalid() {
        return new ErrorBody(ReferenceData.SCHEMA_VERSION, "INVALID_REFERENCE_QUERY");
    }

    private Cut cut(CutParameters at) {
        return service.cut(at.scope(), parse(at.effectiveAt()), parse(at.knownBefore()));
    }

    private static Instant parse(String input) {
        if (input == null) return null;
        if (!input.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-5][0-9]"
                + "(?:[.][0-9]{1,6})?(?:Z|[+-][0-9]{2}:[0-9]{2})")) {
            throw new IllegalArgumentException("Cut times require ISO instants to microseconds");
        }
        return Instant.parse(input);
    }

    private static String require(String value, String pattern) {
        if (!matches(value, pattern)) throw new IllegalArgumentException("Invalid reference lookup key");
        return value;
    }
}
