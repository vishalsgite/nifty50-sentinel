"""Deterministic, source-indexed Sentinel inventory for the Veryathis audit."""
import argparse
import ast
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import re

JAVA = Path("src/main/java/com/zerored/sentinel")
DOCS = Path("docs")
FINANCE = "docs/snt-05/evidence/definitions.json"
FINANCE_MAP = "docs/snt-04r-05r-c.1/evidence/financial-definition-disposition.json"
RESEARCH = "docs/snt-08a/evidence/catalogue.json"
MARKET_WIRE = "docs/snt-02/market-event-v1.schema.json"
LANE_WIRE = "src/main/resources/contracts/lane-c-v1.schema.json"
TRACE = "docs/snt-04r-05r/ORIGINAL_QUANTITATIVE_SPECIFICATION_TRACEABILITY.md"
REQUIREMENTS = "docs/snt-00/FINANCIAL_PARAMETER_CATALOGUE.md"


def read(path):
    return Path(path).read_text(encoding="utf-8")


def data(path):
    return json.loads(read(path))


def family(scope, purpose, inputs, window, times, rights, contract, recipient, evidence, profile, missing, limitations):
    return dict(marketScope=scope, purpose=purpose, inputs=inputs, samplingWindow=window,
                effectiveAndKnowledgeTimes=times, authorityAndRetention=rights, outputContract=contract,
                recipient=recipient, verificationReference=evidence, profiles=profile, missingOrStale=missing,
                limitations=limitations, liveVerification="open", productionVerification="open")


FAMILIES = {
    "reference": family("Effective NIFTY 50 cash securities", "Resolve constituent and exposure identity",
        "Effective reference edition, publisher, NSE cash listing/ISIN, weights and action authority",
        "Effective half-open reference interval", "Effective market interval and independently admitted publication/knowledge bounds",
        "Retain only the approved reference edition, source rights and derived grants",
        "docs/snt-01/REFERENCE_IMPORT.md", "Sentinel reference and analytical consumers",
        "docs/snt-01/TEST_EVIDENCE.md", "Synthetic reference and entitled observational design",
        "Withhold conflicting, stale, unentitled or incomplete mapping; explicit qualification and coverage",
        "Authoritative all-50 mappings, dated exposures, calendar, and actions require evidence"),
    "market": family("Effective NSE cash FULL snapshots, separately scoped index", "Ingest witnessed market data",
        "Approved session, effective identity, cash packet, independent receipt and journal",
        "Snapshot or documented completed candle window", "Exchange or trade source bound, receipt and post-commit visibility, session and reference",
        "Producer/source grant, isolated fixture route, explicit retention and downstream entitlement",
        "docs/snt-02/MARKET_CONTRACTS.md", "Sentinel journal, technical engine and approved market observer",
        "docs/snt-02r/VERIFICATION.md", "Synthetic wire fixture and gated acquisition design",
        "Reject disallowed mode, identity, clock or invalid payload; nullable and stale status where applicable",
        "Retail snapshots cannot prove exact total-market trades, hidden orders or aggressor flow"),
    "history": family("Qualified supported NSE cash history", "Serve aligned historical observations",
        "Authorized historical source, effective membership, adjustment edition, clock, journal",
        "Requested completed candle interval and cut",
        "Market candle bounds, original source availability where proved, distinct durable knowledge time",
        "Source grant and versioned history retention",
        "docs/snt-03/VERIFICATION.md", "Sentinel history, analytical and research consumers",
        "docs/snt-03/VERIFICATION.md", "Synthetic and explicitly retrospective proxy",
        "Withhold absent, stale, revised or incompatible basis; preserve gaps",
        "Former-member coverage, entitled acquisition and original historical availability remain open"),
    "technical": family("Qualified NSE cash or independent price-index candles, cash book where applicable",
        "Compute versioned market measures", "Causal bars, eligible prior sessions, source book or independent benchmark",
        "Definition/window and compatible interval in emitted Result; Windows defaults in TechnicalInputs",
        "Completed exclusive cut, source identity, observation bounds, knowledge and named session",
        "Intersection of retained source grants, calendar and adjustment basis",
        "docs/snt-04/INPUT_AND_ELIGIBILITY_CONTRACT.md", "Sentinel analytics and selected research/operational predictors",
        "docs/snt-04/INDEPENDENT_ORACLE_VERIFICATION.md", "Synthetic numerical/operational fixture; research",
        "Typed reason for missing, stale, incomplete or incompatible input",
        "Warm-up, annualization rights, multi-session production recovery and analytical freshness gates"),
    "financial": family("Issuer filings with exact sector and accounting scope; matched cash listing for price-sensitive values",
        "Admit reported facts or calculate issuer and valuation metrics", "Versioned filing facts, period, applicable currency, accounting and share basis, and eligible price/expectation where required",
        "Filed period/release, qualified current quote or comparable history per definition",
        "Distinguish fiscal effective period, release and independently known filing revision",
        "Retain approved filing/fact lineage and inherited valuation/right-of-use limits",
        "docs/snt-05/OUTPUT_AND_EXPLAINABILITY_CONTRACT.md", "Factual company intelligence and research with a separate grant",
        "docs/snt-04r-05r-c.1/evidence/financial-definition-disposition.json", "Synthetic filings; contextual operational output",
        "Typed unavailable for stale filing, absent or incompatible denominator, unsupported scope or missing price",
        "Live filings, historical rights, independent per-issuer template coverage and predictive enrichment remain open"),
    "gmie": family("Bound company/sector and named global index context",
        "Preserve upstream intelligence, evidence and coverage without inventing sentiment",
        "Pinned GMIE v1/v2 response and sealed plan, bound target, issuer/sector and recipient",
        "Approved refresh and decision/horizon, independent upstream effective market/calendar",
        "Source clocks and revision bounds; exclusive receipt/commit before decision",
        "Source/plan/recipient rights, expiry, local disclosure permission and retention",
        "docs/snt-06/WIRE_CONTRACT_AND_COHORT_ASSEMBLY.md", "Sentinel company and sector contextual consumers",
        "docs/snt-06r/POINT_IN_TIME_AND_AUTHORITY_VERIFICATION.md", "Schema-faithful synthetic fixture",
        "Explicit stale, denied, conflict, unavailable or no-news states; no injected value",
        "Actual pinned package/live peer adoption and predictive enrichment remain open"),
    "basket": family("Effective NIFTY 50 cohort, company and sector context, independent index benchmark",
        "Calculate aligned attribution, breadth, selection weights and dependence",
        "Qualified constituent/raw or compatible prices, independent NIFTY, reference, tier, exposures and aligned windows",
        "Coherent start/end cut, declared period and exact constituent evidence",
        "Effective membership/basis, source/benchmark clocks, publication and durable knowledge",
        "Intersection of retained input and result recipient rights",
        "docs/snt-07/BASKET_STATE_CONTRACT.md", "Sentinel context, selected model inputs and audit consumers",
        "docs/snt-07/evidence/oracle.json", "Synthetic corporate actions and observed basket profiles",
        "Withhold unavailable tier or alignment; keep incomplete coverage and original weight",
        "Entitled current exposure and paired independent NIFTY sessions remain open"),
    "forecast": family("Effective 50 cash companies, sectors and independent NIFTY 50",
        "Produce or transport a bound distribution, lifecycle record or explanation",
        "Frozen exact schema, SNT09B-R fitted parameters, known cut, eligible anchors, weights and retention",
        "M1/M3/M5/M10/M15/M25/M30/M60/remaining continuous session; separate outcome maturity",
        "Cut and target are distinct from actual assembly, job, SQL publication and independent Lane C knowledge",
        "Immutable registered artifact, source, installation and recipient grants with correction and expiry",
        "docs/snt-10b/EVENT_AND_AUTHORITY_CONTRACT.md", "Private forecast reader and entitled Lane C reference consumer",
        "docs/snt-11a-r/QUALIFICATION.md", "Research, historical replay and gated SYNTHETIC_PROSPECTIVE",
        "Typed withhold, explicit coverage, terminal schedule disposition, invalidation or rejected evidence",
        "Predictive skill, live feature compatibility, entitlement, actual Feature Engineering and production capacity remain open"),
    "research": family("Declared company, sector and index analytical population",
        "Describe point-in-time analytical input, label or diagnostic in the research contract",
        "SNT-08A causal evidence registry and allowed source/proof by named feature",
        "Versioned per-feature lookback and exact cut",
        "Exclusive availability; evaluation labels separated until post-endpoint maturity",
        "Research population rights and expiry",
        "docs/snt-08a/DATASET_MANIFEST_AND_SCHEMA.md", "Private Sentinel research pipeline",
        "docs/snt-08a/DATA_LEAKAGE_VERIFICATION.md", "Historical/research or qualified synthetic fixtures by feature",
        "Explicit missing indicator and eligibility; no unsupported imputation",
        "A catalogue declaration does not prove implementation or activation in a serving model"),
    "declared": family("See original scope and separately owned requirements",
        "Preserve the controlling parameter or quantitative requirement",
        "Original SNT-00 research specification or owner trace row",
        "As specified in source",
        "Original authority conditions apply",
        "Rights recorded by original trace and external gate",
        REQUIREMENTS, "VYT-E2E-01 audit",
        TRACE, "Declaration or separately qualified evidence",
        "Follow original parameter and release gates",
        "Declared rows and implementation records are separate inventories. No inferred equivalence"),
}


def title(name):
    return re.sub(r"(?<=[a-z0-9])(?=[A-Z])", " ", name).replace("_", " ").replace(".", " ")


def members(signature):
    depth=start=0
    for i,ch in enumerate(signature):
        if ch=="<":
            depth+=1
        elif ch==">":
            depth-=1
        elif ch=="," and depth==0:
            yield signature[start:i].strip()
            start=i+1
    yield signature[start:].strip()


class Inventory:
    def __init__(self):
        self.entries = {}
        self.sources = set()

    def read(self, file):
        self.sources.add(Path(file).as_posix())
        return read(file)

    def add(self, group, key, where, algorithm, kind="implemented", synthetic="family_evidence_only", **extra):
        assert key not in self.entries, key
        self.entries[key] = dict(id=key, family=group, purpose=title(key.rsplit("/", 1)[-1]),
                                 implementation=where, formulaOrAlgorithm=algorithm,
                                 units=None, status=kind, syntheticVerification=synthetic, **{"role": "factual_context"})
        self.entries[key].update(extra)

    def technical(self):
        source=JAVA/"technical/TechnicalMetric.java"
        enum=self.read(source).split("public enum TechnicalMetric",1)[1].split("public final Definition",1)[0]
        matches=re.findall(r'(\w+)\(("(?:[^"\\]|\\.)*"),\s*("(?:[^"\\]|\\.)*")(?:,\s*(\w+))?(?:,\s*"([^"]+)")?\)',enum)
        assert len(matches)>=100
        verified={"rsi","sma_distance","momentum","realized_variance","range_position","interval_volume","spread","imbalance_one"}
        for key,method,unit,nature,version in matches:
            self.add("technical","technical/"+key.lower(),source.as_posix()+"#"+key,json.loads(method),
                     units=json.loads(unit),nature=nature or "DERIVED",definitionVersion=version or "SNT04-2",
                     samplingWindow="Applicable interval and configured result.window, or source/session scope named by the formula",
                     **(dict(syntheticVerification="independent_scoped_case",verificationReference="docs/snt-11a-r/QUALIFICATION.md")
                        if key.lower() in verified else {}))

    def finance(self):
        definitions=json.loads(self.read(FINANCE))
        evidence=json.loads(self.read(FINANCE_MAP))["definitions"]
        earlier=json.loads(self.read("docs/snt-05/evidence/catalogue.json"))
        assert set(definitions)==set(evidence)
        for key,value in definitions.items():
            e=evidence[key]
            section=e["registeredFamily"]
            formula=value["formula"]
            newer=e.get("currentEvidence",{})
            status="declared_without_qualified_implementation" if section=="unimplemented" and not newer.get("implementation") else "implemented"
            qualified=newer.get("classification")=="Retained scoped independent comparison"
            method=newer.get("implementation") or earlier["methods"].get(section)
            if not method:
                method="FinancialMath / SectorMath / ValuationMath; later operational extension"
            self.add("financial","financial/output/"+key,method,formula,kind=status,
                     synthetic="independent_scoped_case" if qualified else "scoped_definition_disposition",
                     units=value["unit"],nature=value["nature"],definitionVersion=value["version"],
                     samplingWindow="Applicable filing period, TTM/comparison, or price/event window in the definition and accounting scope",
                     disposition=newer or e["retainedFixtureDisposition"])
        file=JAVA/"financial/FinancialFacts.java"
        source=self.read(file)
        fields=source.split("public enum Code {",1)[1].split(";",1)[0]
        for enum in re.findall(r"\b[A-Z][A-Z0-9_]*\b",fields):
            name=enum.lower()
            matched=definitions.get("reported_"+name,{})
            self.add("financial","financial/reported/"+name,file.as_posix()+"#Code."+enum,
                     "Match reported concept; validate dimension and convert qualified units via Unit.normalize",
                     units=matched.get("unit"),role="source_fact",
                     dimensionReference=file.as_posix()+"#Code.dimension",
                     samplingWindow="Fiscal period/balance instant/event, according to source Kind and applicable statement basis")

    def research(self):
        for key, v in json.loads(self.read(RESEARCH)).items():
            self.add("research","research/schema/"+key,RESEARCH,v["definition"],units=v["unit"],
                     kind="declared_research_field",marketScope=v["scope"],profiles=v["family"],
                     samplingWindow=v["lookback"],effectiveAndKnowledgeTimes=v["cutoff"],
                     inputs=v["proof"],role={"input":"research_candidate","label":"evaluation_label",
                                             "audit":"audit_metadata"}.get(v["role"],v["role"]),
                     missingOrStale=v["missing"],definitionVersion=v["sourceVersion"])
        source=(JAVA/"forecast/ProspectiveFeatures.java").as_posix()
        text=self.read(source)
        market=re.search(r'MARKET=List\.of\((.*?)\);',text,re.S).group(1)
        extra=re.search(r'COLUMNS=.*?List\.of\((.*?)\)\)\.flatMap',text,re.S).group(1)
        fields=lambda s:re.findall(r'"([^"]+)"',s)
        assert len(fields(market))==8 and len(fields(extra))==18
        for field in fields(market)+fields(extra):
            for subject in (["index","company"] if field in fields(market) else ["company"]):
                window,units,method=PREDICTORS[field]
                self.add("forecast",f"predictor/{subject}/{field}",source,method,
                         synthetic="independent_scoped_case",role="operational_synthetic_predictor",marketScope=subject,
                         samplingWindow=window,units=units,definitionVersion="SNT11AR-SYNTHETIC-1",
                         verificationReference="docs/snt-11a-r/QUALIFICATION.md")
        company=json.loads(self.read("constituent/protocol.json"))
        for group in ("references","candidates"):
            for name in company[group]:
                self.add("forecast",f"model/research-company/{name}","constituent/protocol.json",
                         "Constituent research estimator or named reference, qualified only on the registered research population",
                         kind="research_only_model_variant",role="model",units="fraction / INR per share")
        choices=self.read("indexlab/protocol.json")
        for out in json.loads(choices)["direct"]:
            self.add("forecast","model/index/"+out,"indexlab/models.py#direct_params",
                     "Frozen causal direct candidate. Serving uses the separately registered horizon selection",
                     kind="research_model_with_synthetic_serving_support",role="model",units="fraction / index points")
        for out in ("bottom","product","hybrid","company_pooled"):
            self.add("forecast","model/"+out,"indexlab/models.py#Engine",
                     "Frozen conditional laws, selected calibrated hybrid and explicit dependence/independence roles",
                     kind="research_model_with_synthetic_serving_support",role="model",units="fraction / INR per share / points")

    def contracts(self):
        for source in sorted(JAVA.rglob("*.java")):
            group=source.relative_to(JAVA).parts[0]
            group={"intelligence":"gmie","basket":"basket"}.get(group,group)
            if group not in FAMILIES or group in {"declared","research"}:
                continue
            text=self.read(source)
            for record,args in re.findall(r'\brecord\s+(\w+)\s*\(([^()]*)\)',text,re.S):
                for raw in members(args):
                    words=raw.strip().rsplit(None,1)
                    if not words:
                        continue
                    assert len(words)==2, (source,record,raw)
                    datatype,key=words
                    self.add(group,f"record/{source.stem}.{record}/{key}",source.as_posix()+"#"+record,
                             "Declared record member; containing producer/validator owns its meaning and admissibility",
                             kind="declared_contract_member",valueType=datatype,units=unit(key,datatype),
                             role="context_or_lineage")
            prefix=re.search(r'@RequestMapping\((?:path\s*=\s*)?"([^"]+)"',text)
            for verb,path in re.findall(r'@(?:org\.springframework\.web\.bind\.annotation\.)?(Get|Post|Delete)Mapping(?:\("([^"]+)"\))?',text) if "Controller" in source.stem else []:
                route=(prefix.group(1) if prefix else "")+path
                if route:
                    self.add(group,f"route/{verb.upper()}{route}",source.as_posix(),
                             "Controller route with its actual local bearer, fixture and scope checks",
                             kind="implemented_route",units="HTTP")
        schema=json.loads(self.read(MARKET_WIRE))
        for label,shape in {"event":schema,**schema["$defs"]}.items():
            for field,rule in shape.get("properties",{}).items():
                self.add("market",f"wire/market-event-v1/{label}/{field}",MARKET_WIRE+"#"+label,
                         "Versioned normalized snapshot or receipt field, mapped by decoder and publisher",
                         shape=rule,required=field in shape.get("required",()),units=unit(field,rule.get("type","")),
                         role="source_fact_or_lineage")
        lane=json.loads(self.read(LANE_WIRE))
        for name,shape in lane["properties"].items():
            self.add("forecast",f"wire/lane-c-v1/{name}",LANE_WIRE,
                     FORECAST_MATH.get(name,"Declared Lane C envelope field; compare against the runtime LaneEvent validator"),
                     units=unit(name,shape.get("type","")),role=output_role(name),shape=shape)
        lifecycle="src/main/resources/db/migration/V29__prospective_decision_dispositions.sql"
        declaration=self.read(lifecycle).split("CREATE TABLE prospective_decision (",1)[1].split("PRIMARY KEY",1)[0]
        for name,datatype in re.findall(r"^    (\w+) (text\[\]|text|timestamptz|smallint|boolean)",declaration,re.M):
            self.add("forecast",f"storage/prospective_decision/{name}",lifecycle,
                     "Scheduled slot identity, admission timing or durable terminal outcome",
                     units=unit(name,datatype),valueType=datatype,role="audit_metadata",
                     verificationReference="docs/snt-11a-f/MISSED_DECISIONS.md",synthetic="independent_scoped_case")
        for file in ("LaneEvent","LaneOutbox","ForecastController","ForecastExplainability","ForecastStore",
                     "OperationalProjection","ProspectiveAssembly","ProspectivePipeline"):
            source=(JAVA/f"forecast/{file}.java").as_posix()
            text=self.read(source)
            keys=set(re.findall(r'\.(?:put|putNull|putObject|putArray|set)\("([\w.:-]+)"',text))
            if file=="LaneEvent":
                keys.update(re.findall(r'"([\w.]+)"',text.split("HEAD=Set.of(",1)[1].split(");",1)[0]))
            for key in sorted(keys):
                self.add("forecast",f"field/{file}/{key}",source,
                         FORECAST_MATH.get(key,"Named output field or proof coordinate defined by the linked producer and validator"),
                         units=unit(key,""),role=output_role(key))
        for source, functions in PYTHON_OUTPUTS.items():
            text=self.read(source)
            tree=ast.parse(text)
            for node in ast.walk(tree):
                if not isinstance(node,ast.FunctionDef) or node.name not in functions:
                    continue
                keys=set()
                for expr in ast.walk(node):
                    if isinstance(expr,ast.Call) and ((isinstance(expr.func,ast.Name) and expr.func.id=="dict")
                            or (isinstance(expr.func,ast.Attribute) and expr.func.attr=="update")):
                        keys.update(x.arg for x in expr.keywords if x.arg)
                    if isinstance(expr,ast.Dict):
                        keys.update(k.value for k in expr.keys if isinstance(k,ast.Constant) and isinstance(k.value,str))
                for key in sorted(keys):
                    self.add("forecast",f"field/{Path(source).stem}.{node.name}/{key}",source+"#"+node.name,
                             FORECAST_MATH.get(key,"Named emitted field or component of the cited output calculation"),
                             units=unit(key,""),role=output_role(key))
        text=self.read(JAVA/"intelligence/gmie/GmieFixtureClient.java")
        fields=set(re.findall(r'(?:fields|clocks)\(\)\.get\("([\w.:-]+)"',text))
        fields.update(re.findall(r'(?:fields|clocks)\.get\("([\w.:-]+)"',text))
        for key in sorted(fields|GMIE_CONTEXT):
            self.add("gmie","context/gmie/"+key,"docs/snt-06/INTELLIGENCE_PARAMETER_CATALOGUE.md",
                     "Opaque upstream field or explicit covariate; preserve published taxonomy, roles and available clocks",
                     units=unit(key,""),role="factual_context")

    def declarations(self):
        for line in self.read(TRACE).splitlines():
            if not re.match(r"\| (?:Q-\d|SNT00-)",line):
                continue
            key,page,purpose,owner,status,link=[p.strip() for p in line.strip("|").split("|",5)]
            self.add("declared","requirement/trace/"+key,TRACE,link,kind="declared_requirement",purpose=purpose,
                     owner=owner,section=page,reportedTraceDisposition=status)
        section,columns="",[]
        for line in self.read(REQUIREMENTS).splitlines():
            match=re.match(r"## ([A-Z])\.",line)
            if match:
                section=match.group(1)
            if not section or not line.startswith("| ") or line.startswith("| ---"):
                continue
            fields=[p.strip() for p in line.strip("|").split("|")]
            if fields[0] in {"Parameter and type","Parameter/type","Metric/type","Template","Event or parameter and kind"}:
                columns=fields
                continue
            assert len(fields)==len(columns),(section,fields)
            name,formula=fields[:2]
            key=re.sub("[^a-z0-9]+","-",name.lower()).strip("-")
            status="declared_unavailable_for_cash" if name.startswith("OI,") else "declared_requirement"
            clock=fields[2] if len(fields)>=4 else FAMILIES["declared"]["effectiveAndKnowledgeTimes"]
            quality=fields[3] if len(fields)==5 else fields[2]
            self.add("declared",f"requirement/snt00/{section}/{key}",REQUIREMENTS,formula,kind=status,
                     purpose=fields[-1],effectiveAndKnowledgeTimes=clock,missingOrStale=quality,
                     units=None,unitsReference="Exact units in this row's formula or upstream definition",
                     sourceColumns=dict(zip(columns,fields,strict=True)))

    def build(self):
        self.technical()
        self.finance()
        self.research()
        self.contracts()
        self.declarations()
        return dict(version="SNT11AF-inventory-1",families=FAMILIES,
                    interpretation="Merge family defaults first, then per-entry overrides. Null unit means no separately classified unit; see the declaration. Family-level evidence is scoped and does not claim a per-field oracle.",
                    counts=dict(sorted(Counter(row["family"] for row in self.entries.values()).items())),
                    contractDrift=[dict(contract=LANE_WIRE,field="sourceClass",runtimeClass="SYNTHETIC_PROSPECTIVE",
                                        disposition="RUNTIME_FIXTURE_VERIFIED_SCHEMA_ENUM_RECONCILIATION_OPEN")],
                    sourceSha256={p:sha256(Path(p).read_bytes().replace(b"\r\n",b"\n")).hexdigest()
                                  for p in sorted(self.sources)},
                    entries=[self.entries[k] for k in sorted(self.entries)])


def unit(field, datatype):
    key=field.lower()
    if key.endswith("paise"):
        return "integer paise"
    if key in {"known","source","exchange","received","published","decision","session","target","settlement","end"}:
        return "contract-specific UTC timestamp"
    if key in {"displayedquantity","lasttradequantity","cumulativevolume","aggregatebuyquantity","aggregatesellquantity"}:
        return "shares"
    if key=="displayedorders":
        return "orders"
    if "Instant" in datatype or key.endswith(("at","expires","expiry")):
        return "UTC timestamp; precision declared by contract"
    if "UUID" in datatype or key.endswith(("id","digest","sha256","revision")):
        return "identifier or digest"
    if "Duration" in datatype or key.endswith("millis"):
        return "duration; declared precision"
    if "minutes" in key:
        return "minutes"
    if key.endswith("nanos"):
        return "nanoseconds"
    if key in {"probabilities","meanreturn","expectedreturn","returns","originalweight","effectiveweight","quantiles"}:
        return "fraction"
    if key in {"meanpoints","expectedpoints","trackingmean","levelresidual","observed5m","meanlevel","levels","bandpoints"}:
        return "NIFTY points"
    if "price" in key:
        return "declared price basis; INR/share or index points"
    if "variance" in key:
        return "squared unit of admitted basis"
    if key.endswith("count"):
        return "count"
    if datatype in ("boolean","Boolean"):
        return "boolean"
    return None


def output_role(field):
    if field in FORECAST_MATH:
        return "forecast_value_or_explanation"
    if "outcome" in field.lower() or field=="settlement":
        return "distinct_outcome_or_maturity"
    return "context_or_lineage"


PREDICTORS = {
    **{f"lag{k}": ("six exact quotes through n", "fraction", f"Simple fractional return at reverse offset {k}") for k in range(1,6)},
    "ew": ("six exact quotes through n", "fraction", "Five simple returns, oldest seed then alpha 0.4"),
    "elapsed": ("session open to n", "minutes", "Elapsed continuous session minutes"),
    "remaining": ("n to qualified session close", "minutes", "Remaining minutes in the registered 160-minute protocol"),
    "rsi": ("14 periods inside complete opening prefix through n-1", "index 0?100", "Wilder RSI"),
    "sma_distance": ("20 closes through n-1", "fraction", "last close / mean closes - 1"),
    "momentum": ("20 intervals through n-1", "fraction", "last close / close 20 intervals earlier - 1"),
    "realized_variance": ("20 returns through n-1", "log return squared", "sum of qualified squared adjacent log returns"),
    "range_position": ("session opening through n-1", "fraction", "(close - session low) / (session high - low)"),
    "interval_volume": ("last completed interval through n-1", "shares", "Difference of compatible witnessed cumulative counters"),
    "quote.spread": ("current FULL at n", "INR/share", "best ask minus bid for qualified positive spread"),
    "quote.imbalance": ("current FULL at n", "fraction", "signed best-level displayed imbalance"),
    "indexLag": ("two qualified independent index quotes through n", "fraction", "independent index most recent simple return"),
    "indexEw": ("six index observations through n", "fraction", "independent index five-return EW"),
    "peerReturn": ("n-6 to n-1", "fraction", "qualified leave-one-out sector mean"),
    "peerBreadth": ("n-6 to n-1", "fraction", "equal signed contribution to breadth by peers"),
    "peerDispersion": ("n-6 to n-1", "fraction", "sample dispersion of qualified sector peers"),
    "relative": ("n-6 to n-1", "fraction", "own return minus qualified peer mean"),
    "peerLag": ("current admitted pair through n", "fraction", "leave-one-out peer mean of last simple return"),
    "weight": ("n-6 anchor of context window", "fraction", "original qualified exposure times price / complete aligned capitalization"),
    "points": ("n-6 to n-1", "NIFTY points", "fixed-share price difference / qualified divisor"),
    "vsIndex": ("n-6 to n-1", "fraction", "own matched return minus independently derived benchmark return"),
}
GMIE_CONTEXT={"sentiment","novelty","materiality","severity","urgency","certainty","relevance","category",
              "coverage","relationship","transmission","taxonomy","validity","assertion","definition",
              "value","unit","basis","calendar","generated","source","received","committed","predecessor"}
PYTHON_OUTPUTS={
    "indexlab/law.py":{"describe","project"},
    "indexlab/pipeline.py":{"explain"},
    "constituent/law.py":{"forecast"},
    "serving/worker.py":{"infer"},
    "serving/prospective.py":{"inference"},
}
FORECAST_MATH={
    "probabilities":"Coherent probabilities below, inside and above the inclusive price band",
    "quantiles":"Ordered return quantiles of the calibrated law",
    "levels":"Index point levels mapped from return quantiles using the original anchor",
    "meanPoints":"Distribution expectation of index point change",
    "expectedPoints":"Bound per-company exposure multiplied by its expected fractional return",
    "meanReturn":"Distribution expectation of fractional return",
    "effectiveWeight":"Current compatible exposure normalized against the complete observed basket",
    "originalWeight":"Reference weight without normalization of missing companies",
    "trackingMean":"Conditional tracking component from the calibrated dependence law",
    "unallocatedBridge":"Expected index points less summed accountable constituent points",
    "reconstructed":"Sum of compatible fixed-share index exposures",
    "levelResidual":"Independent index level less reconstructed level",
    "dependence":"Aligned empirical joint law and independent product comparator diagnostics",
}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("out",type=Path)
    p.add_argument("--check",action="store_true")
    args=p.parse_args()
    inventory=Inventory().build()
    # Keep each entry on its own line so additions and policy changes are independently reviewable.
    entries=inventory.pop("entries")
    body=json.dumps(inventory,indent=2,sort_keys=True,ensure_ascii=False)
    rendered=(body[:-2]+',\n  "entries": [\n'+
              ',\n'.join("    "+json.dumps(entry,sort_keys=True,ensure_ascii=False) for entry in entries)+'\n  ]\n}\n').encode()
    if args.check:
        if args.out.read_bytes()!=rendered:
            raise SystemExit("Inventory differs from its declared sources")
    else:
        args.out.write_bytes(rendered)
    print(len(entries),inventory["counts"])


if __name__=="__main__":
    main()
