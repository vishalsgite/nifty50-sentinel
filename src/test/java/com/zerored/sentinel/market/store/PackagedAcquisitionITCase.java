package com.zerored.sentinel.market.store;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class PackagedAcquisitionITCase {
    @TempDir Path files;

    @Test
    void bootsTheSealedApplicationWithOnlyIsolatedFixtureAdapters() throws Exception {
        verifyPackage(PackagedAcquisitionFixture.class, "SNT02R PACKAGED 50+50 committed", 120);
    }

    @Test
    void calculatesFromPackagedAcquisitionAndFinancialIntake() throws Exception {
        verifyPackage(PackagedIntelligenceFixture.class, "SNT04R/SNT05R PACKAGED", 240);
    }

    @Test
    void assemblesCompanyIntelligenceDuringIsolatedAcquisitionAndRepair() throws Exception {
        verifyPackage(PackagedIntelligenceFixture.class,"SNT06R PACKAGED",360,"gmie");
    }

    @Test
    void measuresOneCoherentCurrentAllFiftyDecisionCut() throws Exception {
        verifyPackage(PackagedIntelligenceFixture.class,"SNT04RC1 DECISION",160,"coherent");
    }

    @Test
    void measuresACurrentAllFiftyCutWithACompletePriorSyntheticSession() throws Exception {
        verifyPackage(PackagedIntelligenceFixture.class,"SNT04RC1 DECISION",200,"warmed");
    }

    @Test
    void packagedWorkerRecoversACommittedResultAfterHardStopBeforeAcknowledgement() throws Exception {
        try (var seed=new MarketQaSupport(files)) {
            var ledger=seed.context.getBean(com.zerored.sentinel.intelligence.CalculationLedger.class);
            var now=ledger.databaseNow();
            var subject=java.util.UUID.randomUUID();
            var source=java.util.UUID.randomUUID();
            var schema=seed.schema;
            seed.jdbc.update("INSERT INTO "+schema+".calculation_dispatch_grant (kind,until_at,cadence_seconds) VALUES ('HISTORY',?,1)",ledger.sql(now.plusSeconds(180)));
            seed.jdbc.query("SELECT "+schema+".enqueue_fixture_calculation('HISTORY',?,'MINUTE',?,?,?)",rs->{},
                    subject,ledger.sql(now.minusSeconds(1)),source,ledger.sql(now.plusSeconds(180)));
            var first=files.resolve("calculation-interrupted.log");
            var interrupted=launch(CalculationRecoveryChild.class,first,schema,"stop-after-persist");
            try {
                long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(60);
                while (interrupted.isAlive()&&System.nanoTime()<limit
                        && (!Files.exists(first)||!Files.readString(first).contains("persisted calculation before work acknowledgement"))) {
                    Thread.sleep(150);
                }
                assertThat(Files.readString(first)).contains("persisted calculation before work acknowledgement");
                assertThat(seed.jdbc.queryForObject("SELECT count(*) FROM "+schema+".calculation_work WHERE fence IS NOT NULL",Integer.class)).isOne();
                assertThat(seed.jdbc.queryForObject("SELECT count(*) FROM "+schema+".calculation_revision WHERE known_at IS NULL",Integer.class)).isOne();
            } finally {
                if (interrupted.isAlive()) interrupted.destroyForcibly();
                assertThat(interrupted.waitFor(20,TimeUnit.SECONDS)).isTrue();
            }
            var resumed=files.resolve("calculation-resumed.log");
            var recovery=launch(CalculationRecoveryChild.class,resumed,schema,"resume");
            try {
                assertThat(recovery.waitFor(90,TimeUnit.SECONDS)).isTrue();
                assertThat(recovery.exitValue()).describedAs(Files.readString(resumed)).isZero();
                assertThat(seed.jdbc.queryForObject("SELECT count(*) FROM "+schema+".calculation_work",Integer.class)).isZero();
                assertThat(seed.jdbc.queryForObject("SELECT count(*) FROM "+schema+".calculation_revision WHERE known_at IS NOT NULL",Integer.class)).isOne();
                System.out.println("SNT04R PACKAGED hard stop after calculation persistence: one witnessed revision, one acknowledged work identity");
            } finally {
                if (recovery.isAlive()) recovery.destroyForcibly();
            }
        }
    }

    @Test
    void synchronizedCompanyBasket() throws Exception {
        verifyPackage(PackagedIntelligenceFixture.class,"SNT07 BASKET",600,"basket");
    }

    private void verifyPackage(Class<?> main, String success, int timeout,String... extra) throws Exception {
        var trace = files.resolve("fixture.log");
        var fixture = launch(main,trace,extra);
        try {
            assertThat(fixture.waitFor(timeout, TimeUnit.SECONDS)).isTrue();
            var traceText = Files.readString(trace);
            assertThat(fixture.exitValue()).describedAs(traceText).isZero();
            assertThat(traceText).contains(success);
            System.out.println(traceText.lines().filter(line -> line.startsWith(success)).findFirst().orElseThrow());
            traceText.lines().filter(line -> line.startsWith("SNT07 ALIGNED")||line.startsWith("SNT04RC1 CHANGE ")||line.startsWith("C3 PREPARED ")||line.startsWith("C3 BENCHMARK "))
                    .forEach(System.out::println);
        } finally {
            if (fixture.isAlive()) fixture.destroyForcibly();
        }
    }

    private Process launch(Class<?> main,Path trace,String... extra) throws Exception {
        var jar = Path.of("target", "nifty50-sentinel-0.1.0-SNAPSHOT.jar").toAbsolutePath();
        assertThat(jar).isRegularFile();
        var qaClasses = Path.of(PackagedAcquisitionFixture.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var assertionLibrary = Path.of(Assertions.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var executable = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        var args=new java.util.ArrayList<>(java.util.List.of(executable.toString(),"-Duser.timezone=UTC",
                "-Dloader.path="+qaClasses+","+assertionLibrary,"-Dloader.main="+main.getName(),"-cp",jar.toString(),
                "org.springframework.boot.loader.launch.PropertiesLauncher",files.toString()));
        args.addAll(java.util.List.of(extra));
        return new ProcessBuilder(args).redirectErrorStream(true).redirectOutput(trace.toFile()).start();
    }
}
