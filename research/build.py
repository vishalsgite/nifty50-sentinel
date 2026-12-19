"""Run from the repository root with python -m research.build."""
import argparse
from collections import Counter
from pathlib import Path
import platform
import hashlib
from .basket import project, IDENTITY, visible, GRIDS
from .catalogue import catalogue, allow
from .clock import Contract, M, INDEX, PROFILES, HORIZONS, utc, digest, encode
from .fixture import DAYS, fixture, load, universe, tape
from .features import join
from .labels import freeze, settle, Protocol
from .folds import Plan, schedule, assign, fit
from .store import seal, read

NOW = utc("2026-12-29T00:00:00Z")
RIGHTS = Contract("INVENTED_RESEARCH_V1", utc("2027-03-01T00:00:00Z"))


def source_pin():
    paths = list(Path("research").glob("*.py"))+list(Path("src").rglob("*.java"))
    return digest({p.as_posix(): hashlib.sha256(p.read_bytes().replace(b"\r\n", b"\n")).hexdigest()
                   for p in sorted(paths)})


def assemble(profile="MARKET_ONLY", rights=RIGHTS, now=NOW):
    rights.require(now)
    first = fixture(DAYS[0])
    definitions = {d["key"]: d for d in first["definitions"]}
    schema = catalogue(first, load("target/snt05-definitions.json"))
    columns = allow(schema, profile)
    inputs, features, evaluation, audit, snapshots = {}, {}, {}, {}, {}
    sessions, records, obligations = [], [], set()
    expiry = rights.expires
    financial = load("target/snt05-vectors.json")[0]["values"] if profile == "FINANCIAL" else {}
    for day, date in enumerate(DAYS):
        source = fixture(date)
        r = source["revision"]
        state = r["state"]
        if state["profile"] != "MARKET_ONLY":
            raise ValueError("BASE_PROFILE")
        end = utc(state["cut"]["market"])
        t = end+M
        if visible([r], t) is None:
            raise ValueError("LATE_SYNTHETIC_INPUT")
        status, panel = project(r, t, now, source["calculations"], definitions)
        if status != "AVAILABLE":
            raise ValueError(status)
        expiry = min(expiry, utc(state["retainUntil"]))
        members = universe(state)
        sessions.append(members[0].start)
        if set(panel) != {m.listing for m in members} or len(set(m.company for m in members)) != 51:
            raise ValueError("COHORT_CONFLICT")
        missing = {}
        for x in state["inputs"]:
            for frame, f in x["technical"].items():
                for cell in source["calculations"][f["revision"]]:
                    name = GRIDS[frame]+"."+cell["definition"]["key"]
                    if cell["window"] is not None:
                        name += "/"+str(cell["window"])
                    if name in columns and cell["value"] is None:
                        missing.setdefault(f["revision"], {})[name] = cell["reason"]

        lineage = dict(edition=state["edition"], calendar=state["calendarHash"], start=utc(state["start"]),
                       revision=r["id"], members={x["listing"]: tuple(x[k] for k in IDENTITY) for x in state["inputs"]})
        snapshots[r["id"]] = dict(hash=digest(source), publication=r["available"], company=state["companyRevision"],
                                   companyKnown=state["companyKnownAt"], cut=state["cut"], decision=t,
                                   edition=state["edition"], reference=state["referenceHash"], calendar=state["calendarHash"],
                                   weight=state["weightAuthority"], coverage=state["coverage"], policy=state["policy"], missing=missing,
                                   index=state["indexEnd"]["revision"], technical={x["listing"]: x["technical"] for x in state["inputs"]})
        for i, m in enumerate(members):
            events = tape(m, t, i, day, expiry, profile, financial)
            if m.listing != INDEX and state["inputs"][i]["end"]["paise"] != events[2].value["close"]*100:
                raise ValueError("BAR_BASIS_CONFLICT")
            expiry = min(expiry, *(e.expires for e in events))
            inputs[digest(m)] = dict(member=m, tapeHash=digest(events), revisions=[
                dict(id=e.revision, prior=e.predecessor, source=e.source, exchange=e.exchange, received=e.received,
                     durable=e.durable, published=e.published, expires=e.expires, kind=e.kind) for e in events])
            for h in HORIZONS:
                obligation = (t, m.listing, h)
                if obligation in obligations:
                    raise ValueError("DUPLICATE_OBLIGATION")
                obligations.add(obligation)
                a = freeze(m, t, h, events, now)
                key = a.key
                values, reasons, sources = join(a, events, now, profile, columns, panel, lineage)
                features[key] = values
                label = settle(a, events, now)
                evaluation[key] = label
                audit[key] = dict(identity=digest(m), listing=m.listing, horizon=h, decision=t, anchor=a.quote,
                                  availability=a.status, missing=reasons, lineage=sources,
                                  mask="".join("1" if k in values else "0" for k in columns))
                records.append(dict(key=key, session=m.start, decision=t, end=a.end, status=label["status"],
                                    maturity=label["maturity"], known=max(a.quote.published if a.quote else 0, utc(r["available"]))))
    if not (len(features) == len(evaluation) == len(records) == len(obligations) == len(DAYS)*51*len(HORIZONS)):
        raise ValueError("UNRECONCILED")
    folds = []
    for plan in (Plan(), Plan(rolling=True)):
        for mapping, freezes in schedule(sessions, plan):
            assignment = assign(records, mapping, freezes)
            # Fit separately by target and entity class. Sector and common fields inherit the decision group.
            preprocessing = {}
            for h in HORIZONS:
                for scope in ("company", "index"):
                    subset = {k: v for k, v in features.items() if audit[k]["horizon"] == h
                              and (audit[k]["listing"] == INDEX) == (scope == "index")}
                    preprocessing[scope+"/"+h] = fit(subset, assignment, columns)
            folds.append(dict(plan=plan, groups=mapping, freezes=freezes, assignment=assignment, preprocessing=preprocessing))
    header = dict(applicationBaseline="d3b08e0597a8da2f17232228043b2a039a9d62d6", schema="SNT08A-1", population=rights.population, scope="synthetic correctness only",
                  grant=digest(rights), rights=rights, expires=expiry, asOf=now, profile=profile,
                  sessions=sessions, columns=columns, catalogue=digest(schema), source=source_pin(),
                  python=platform.python_version(), javaBasket="SNT07-1.1", protocol=Protocol(), horizons=HORIZONS,
                  expected=len(obligations), dispositions=Counter(x["status"] for x in records))
    # Inference metadata has no target, disposition, future hash, profile coverage or enrichment identifier.
    identifiers = {key: {name: row[name] for name in ("decision", "listing", "horizon")} for key, row in audit.items()}
    return header, dict(catalogue=schema, inputs=inputs, snapshots=snapshots, inference=features, identifiers=identifiers, audit=audit,
                        evaluation=evaluation, folds=folds, rows=records)


def run(profile, path):
    header, sections = assemble(profile)
    identity = seal(path, header, sections, RIGHTS, NOW)
    features = read(path, identity, "inference", RIGHTS, NOW)
    if digest(features) != digest(sections["inference"]):
        raise ValueError("READBACK")
    return dict(id=identity, profile=profile, observed=len(features), columns=len(header["columns"]),
                nonemptyColumns=len(set().union(*features.values())), folds=len(sections["folds"]),
                sessions=len(DAYS), classes=Counter(l.get("direction") for l in sections["evaluation"].values()),
                perHorizon=Counter(l["horizon"] for l in sections["evaluation"].values()),
                checksums={k: digest(v) for k, v in sections.items()}, code=header["source"])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--profile", choices=PROFILES, default="MARKET_ONLY")
    args = parser.parse_args()
    Path("var").mkdir(exist_ok=True)
    print(encode(run(args.profile, "var/snt08a.sqlite")).decode())
