"""Run the automatic prospective sealed application and an independent Lane C consumer."""
import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import xml.etree.ElementTree as ET

from research.clock import encode
from .operational_qualification import OperationalRun
from .qualification import await_value, command


SOURCES = Path("src/test/java/com/zerored/sentinel/market/store")


def fixture(out):
    out.mkdir()
    original = SOURCES / "PackagedIntelligenceFixture.java"
    source = original.read_text(encoding="utf-8")
    position = '        boolean synchronizedCut=args.length==2&&"basket".equals(args[1]);'
    setup = '            if (synchronizedCut) {'
    marker = '                var sql=seed.jdbc;'
    assert source.count(position) == source.count(marker) == 1 and setup in source
    source = source.replace(position, '        boolean synchronizedCut=true;')
    source = source.replace('        boolean withGmie=synchronizedCut||args.length==2&&"gmie".equals(args[1]);',
                            '        boolean withGmie=false;')
    source = source.replace('/60+4)*60','/60+3)*60')
    source = source.replace('cut.minusSeconds(warmed?180:900)', 'cut.minusSeconds(1920)')
    source = source.replace('sessionFrom,cut.plusSeconds(5400)', 'sessionFrom,sessionFrom.plusSeconds(9600)')
    source = source.replace('Map.entry("sentinel.calculations.technical",true),Map.entry("sentinel.calculations.financial",true)',
                            'Map.entry("sentinel.calculations.technical",false),Map.entry("sentinel.calculations.financial",false)')
    source = source.replace(setup, """            settings.put("logging.level.com.zerored.sentinel.forecast.ProspectivePipeline","DEBUG");
            settings.put("sentinel.forecast.enabled",true);
            settings.put("sentinel.forecast.outbound.enabled",true);
""" + setup, 1)
    source = source.replace(marker, """                if ("prospective".equals(args[1])) {
                    ProspectivePackage.exercise(files,seed,http,root,operator,wire,topic,cut,runtime);
                    heartbeat.shutdownNow();
                    return;
                }
""" + marker)
    out_java = out / original.name
    out_java.write_text(source, encoding="utf-8")
    report = next(Path("target/surefire-reports").glob("TEST-*.xml"))
    cp = ET.parse(report).find(".//property[@name='java.class.path']").get("value")
    args = out/"compile.args"
    args.write_text('-classpath "'+cp.replace(chr(92),"/")+'"')
    seed_source=SOURCES/"MarketQaSupport.java"
    seed=seed_source.read_text(encoding="utf-8")
    line='((ObjectNode)slice.get("weights")).put("observedThrough",observation.toString())'
    assert seed.count(line)==1
    seed=seed.replace(line, '((ObjectNode)slice.get("weights")).put("divisor",500)'
                      '.put("evidence","synthetic-160-prospective-fixed-divisor").put("observedThrough",observation.toString())')
    seed_out=out/seed_source.name
    seed_out.write_text(seed,encoding="utf-8")
    command("javac", "@"+str(args), "-proc:none", "-d", str(out), str(out_java), str(seed_out),
            "serving/fixtures/ProspectivePackage.java")
    return out


class ProspectiveRun(OperationalRun):
    def environment(self, enable):
        assert enable
        base = super().environment(False)
        return base | self.extra_env | dict(
            SENTINEL_FORECAST_ENABLED="false", SENTINEL_FORECAST_OUTBOUND_ENABLED="false", SENTINEL_FORECAST_BEARER=self.bearer,
            SENTINEL_FORECAST_PYTHON=self.args.python, SENTINEL_FORECAST_CODE=str(Path.cwd()),
            SENTINEL_FORECAST_ARTIFACTS=str(self.args.artifacts.resolve()), SENTINEL_FORECAST_CATALOG_SHA256=self.pin,
            SENTINEL_FORECAST_WORKERS="2", SENTINEL_FORECAST_PROSPECTIVE_ENABLED="true",
            SENTINEL_FORECAST_PROSPECTIVE_APPROVAL=base["SENTINEL_OPERATIONAL_QUALIFICATION_APPROVAL"],
            SENTINEL_FORECAST_PROSPECTIVE_EXPIRES_AT=base["SENTINEL_OPERATIONAL_QUALIFICATION_EXPIRES_AT"],
            SENTINEL_FORECAST_PROSPECTIVE_CASH_RIGHTS="fixture-intelligence",
            SENTINEL_FORECAST_PROSPECTIVE_ELAPSED_MINUTES="32,33,34",
        )

    def exercise(self):
        self.sql("CREATE DATABASE "+self.reference)
        self.reader=self.consumer("normal")
        self.wrong=self.consumer("normal", True)
        files=self.out/"application"
        files.mkdir()
        override=fixture(self.out/"fixture-override")
        code, log=self.child("PackagedIntelligenceFixture", files, ["prospective"], override)
        content=log.read_text(encoding="utf-8",errors="replace")
        assert code==0 and "SNT11AR CUTS" in content, content[-9500:]
        raw=json.loads((files/"prospective-private.json").read_bytes())
        schema=raw["schema"]
        assert schema.startswith("sentinel_snt02_") and len(schema)==47
        # The source application stops after durable source revocation. Resume only the
        # publisher and existing forecast store against the same installed route and database.
        if self.refsql("SELECT count(*)>=54 FROM lane_ref.entry WHERE knowledge IS NOT NULL") != "t":
            self.extra_env.update(SENTINEL_DB_SCHEMA=schema,SENTINEL_INSTALLATION_ID="sentinel-snt02-fixture")
            self.launch()
        await_value(lambda:self.refsql("SELECT count(*)>=54 FROM lane_ref.entry WHERE knowledge IS NOT NULL")=="t",
                    "recipient forecast and invalidation custody after restart",40)
        received=json.loads(self.refsql("""
              SELECT coalesce(json_agg(json_build_object('known',knowledge,'kind',kind,
                       'payload',payload) ORDER BY revision),'[]'::json)
              FROM lane_ref.entry WHERE knowledge IS NOT NULL
        """))
        slots = json.loads(self.sql(f"""SELECT json_agg(json_build_object('status',d.disposition,
            'companies',d.company_subjects,'index',d.index_subjects,'horizons',cardinality(d.horizons),
            'jobs',(SELECT count(*) FROM {schema}.forecast_job j WHERE j.cut_id=d.cut_id)))
            FROM {schema}.prospective_decision d"""))
        assert slots == [dict(status="FROZEN",companies=50,index=1,horizons=9,jobs=9)] * 3, slots
        from .prospective_oracle import verify_package
        result=verify_package(raw, received, sha256(Path(self.args.jar).read_bytes()).hexdigest(),
                              self.sql(f"SELECT state||'|'||kind||'|'||count(*) FROM {schema}.forecast_lane_outbox GROUP BY state,kind"))
        return result | dict(scheduledDecisionRows=len(slots), scheduledObligations=sum(
            (s["companies"]+s["index"])*s["horizons"] for s in slots))



def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("artifacts",type=Path)
    p.add_argument("out",type=Path)
    p.add_argument("--jar",default="target/nifty50-sentinel-0.1.0-SNAPSHOT.jar")
    p.add_argument("--image",default="timescale/timescaledb-ha:pg16")
    p.add_argument("--python",default=os.sys.executable)
    args=p.parse_args()
    run=ProspectiveRun(args)
    try:
        run.database()
        run.kafka()
        result=run.exercise()
        (run.out/"prospective-aggregate.json").write_bytes(encode(result)+b"\n")
        print(result)
    finally:
        run.shutdown()


if __name__=="__main__":
    main()
