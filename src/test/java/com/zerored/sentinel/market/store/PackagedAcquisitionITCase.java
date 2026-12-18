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
        var jar = Path.of("target", "nifty50-sentinel-0.1.0-SNAPSHOT.jar").toAbsolutePath();
        assertThat(jar).isRegularFile();
        var qaClasses = Path.of(PackagedAcquisitionFixture.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var assertionLibrary = Path.of(Assertions.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java");
        var trace = files.resolve("fixture.log");
        var fixture = new ProcessBuilder(java.toString(), "-Duser.timezone=UTC",
                "-Dloader.path=" + qaClasses + "," + assertionLibrary,
                "-Dloader.main=" + PackagedAcquisitionFixture.class.getName(), "-cp", jar.toString(),
                "org.springframework.boot.loader.launch.PropertiesLauncher", files.toString())
                .redirectErrorStream(true).redirectOutput(trace.toFile()).start();
        try {
            assertThat(fixture.waitFor(90, TimeUnit.SECONDS)).isTrue();
            var traceText = Files.readString(trace);
            assertThat(fixture.exitValue()).describedAs(traceText).isZero();
            assertThat(traceText).contains("SNT02R PACKAGED 50+50 committed");
            System.out.println(traceText.lines().filter(line -> line.startsWith("SNT02R PACKAGED")).findFirst().orElseThrow());
        } finally {
            if (fixture.isAlive()) fixture.destroyForcibly();
        }
    }
}
