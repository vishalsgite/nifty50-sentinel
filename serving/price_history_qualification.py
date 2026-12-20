"""Qualify exact-grid research history with the sealed application and synthetic journal."""
import argparse
from datetime import datetime
from decimal import Decimal
from hashlib import sha256
import json
from math import isclose
from pathlib import Path
from types import SimpleNamespace
import xml.etree.ElementTree as ET

from research.baseline.corpus import history
from research.clock import utc
from .operational_qualification import OperationalRun
from .qualification import command


ROOT = Path("src/test/java/com/zerored/sentinel/market/store")
PROBE = Path("serving/fixtures/PriceHistoryPackage.java")


def compile_fixture(out):
    out.mkdir()
    original = ROOT / "PackagedIntelligenceFixture.java"
    source = original.read_text(encoding="utf-8")
    start = '        boolean synchronizedCut=args.length==2&&"basket".equals(args[1]);'
    hook = "                var sql=seed.jdbc;"
    assert source.count(start) == source.count(hook) == 1
    source = source.replace(start, """        boolean synchronizedCut=true;""")
    source = source.replace("        boolean withGmie=synchronizedCut||args.length==2&&\"gmie\".equals(args[1]);",
                            "        boolean withGmie=false;")
    source = source.replace('Map.entry("sentinel.calculations.technical",true),Map.entry("sentinel.calculations.financial",true)',
                            'Map.entry("sentinel.calculations.technical",false),Map.entry("sentinel.calculations.financial",false)')
    source = source.replace('            if (synchronizedCut) {',
                            '            settings.put("sentinel.access.read-bearer",reader);\n'
                            '            if (synchronizedCut) {', 1)
    source = source.replace(hook, """                if (args.length==2 && "price-history".equals(args[1])) {
                    PriceHistoryPackage.exercise(files,seed,http,root,reader,operator,wire,topic,cut);
                    heartbeat.shutdownNow();
                    app.close();
                    try (var reopened=start(seed.schema,files,settings,context->{},WebApplicationType.SERVLET)) {
                        String after="http://127.0.0.1:"+reopened.getEnvironment().getRequiredProperty("local.server.port");
                        PriceHistoryPackage.reopened(files,http,after,reader,cut);
                    }
                    return;
                }
    """ + hook)
    java = out / original.name
    java.write_text(source, encoding="utf-8")
    report = next(Path("target/surefire-reports").glob("TEST-*.xml"))
    cp = ET.parse(report).find(".//property[@name='java.class.path']").get("value")
    args = out / "compilation.args"
    args.write_text('-classpath "' + cp.replace(chr(92), "/") + '"')
    command("javac", "@" + str(args), "-proc:none", "-d", str(out), str(java), str(PROBE))
    return out


def compare(view):
    decision = utc(view["decision"])
    counts = {"qualified": 0, "withheld": 0, "observations": 0, "numericComparisons": 0}
    for row in [*view["companies"], view["benchmark"]]:
        if row["disposition"] != "QUALIFIED":
            assert row["signal"] is None, row
            counts["withheld"] += 1
            continue
        admitted = row["samples"]
        assert len(admitted) == 6 and len({p["revision"] for p in admitted}) == 6
        assert all(p["status"] == "QUALIFIED"
                   and utc(p["expected"]) <= utc(p["known"]) < decision
                   and utc(p["expiry"]) > utc(view["inspectedAt"]) for p in admitted)
        identity = row["listing"] or view["index"]
        quotes = [SimpleNamespace(source=utc(p["expected"]), published=utc(p["known"]), identity=identity,
                                  value={"price": Decimal(str(p["level"]))}) for p in admitted]
        oracle = history(quotes, decision)
        actual = row["signal"]
        assert len(oracle) == 6
        values = list(zip(actual["newestFirstReturns"], (oracle[f"lag{n}"] for n in range(1, 6)), strict=True))
        assert all(isclose(a, b, rel_tol=1e-13, abs_tol=1e-15) for a, b in values + [(actual["ew"], oracle["ew"])])
        counts["qualified"] += 1
        counts["observations"] += 6
        counts["numericComparisons"] += len(oracle)
    return counts


class HistoryRun(OperationalRun):
    def environment(self, enable):
        return super().environment(enable) | {"SENTINEL_OPERATIONAL_QUALIFICATION_PRICE_HISTORY_ENABLED": "true"}

    def exercise(self):
        files = self.out / "application-fixtures"
        files.mkdir()
        override = compile_fixture(self.out / "fixture-override")
        code, log = self.child("PackagedIntelligenceFixture", files, ["price-history"], override)
        trace = log.read_text(encoding="utf-8", errors="replace")
        assert code == 0 and "SNT11A PRICE HISTORY:" in trace, trace[-5000:]
        raw = json.loads((files / "history-private.json").read_text())
        summaries = {k: compare(raw[k]) for k in ("complete", "late", "withdrawal")}
        assert [summaries[k]["qualified"] for k in summaries] == [51, 49, 49]
        assert (datetime.fromisoformat(raw["late"]["decision"]) -
                datetime.fromisoformat(raw["complete"]["decision"])).total_seconds() == 60
        evidence = {
            "scope": "Synthetic exact quote history. No model inference or recipient forecast delivery.",
            "packageSha256": sha256(Path(self.args.jar).read_bytes()).hexdigest(),
            "journalAndKafka": raw["journalAndKafka"],
            "windows": summaries,
            "restartEquivalentAfterWithdrawals": True,
            "latePacketSubstitution": "REJECTED",
            "featureVersion": raw["complete"]["version"],
            "relativeTolerance": 1e-13,
            "absoluteTolerance": 1e-15,
        }
        dest = self.out / "price-history-aggregate.json"
        dest.write_text(json.dumps(evidence, sort_keys=True, indent=2) + "\n", encoding="utf-8")
        print(dest)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("artifacts",type=Path)
    cli.add_argument("out",type=Path)
    cli.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    cli.add_argument("--image",default="timescale/timescaledb-ha:pg16")
    run = HistoryRun(cli.parse_args())
    try:
        run.database()
        run.kafka()
        run.exercise()
    finally:
        run.shutdown()


if __name__ == "__main__":
    main()
