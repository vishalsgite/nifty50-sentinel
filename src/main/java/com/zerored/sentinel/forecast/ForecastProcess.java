package com.zerored.sentinel.forecast;

import java.io.BufferedInputStream;
import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

final class ForecastProcess implements AutoCloseable {
    private final Path python;
    private final Path code;
    private final Path artifacts;
    private final String pin;
    private final Duration timeout;
    private final ObjectMapper json;
    private final java.util.concurrent.ExecutorService reader = Executors.newVirtualThreadPerTaskExecutor();
    private final boolean prospective;
    private volatile Process process;
    private BufferedInputStream incoming;
    private BufferedWriter outgoing;

    ForecastProcess(Path python, Path code, Path artifacts, String pin, Duration timeout, ObjectMapper json, boolean prospective) {
        this.python=python;
        this.code=code;
        this.artifacts=artifacts;
        this.pin=pin;
        this.timeout=timeout;
        this.json=json;
        this.prospective=prospective;
    }

    long warm() throws IOException, InterruptedException, TimeoutException {
        if (process != null && process.isAlive()) return -1;
        stop();
        var builder = new ProcessBuilder(python.toString(), "-s", "-E", "-m", "serving.worker", artifacts.toString(),pin)
                .directory(code.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD);
        if (prospective) builder.command().add("--prospective");
        var environment = builder.environment();
        environment.keySet().removeIf(key -> !(key.equalsIgnoreCase("SystemRoot") || key.equalsIgnoreCase("WINDIR")
                || key.equalsIgnoreCase("PATH") || key.equalsIgnoreCase("TEMP") || key.equalsIgnoreCase("TMP")
                || key.equalsIgnoreCase("LD_LIBRARY_PATH")));
        environment.put("OPENBLAS_NUM_THREADS","1");
        environment.put("OMP_NUM_THREADS","1");
        process = builder.start();
        incoming = new BufferedInputStream(process.getInputStream());
        outgoing = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(),StandardCharsets.UTF_8));
        JsonNode greeting = response();
        ForecastCatalog.require(pin.equals(ForecastCatalog.field(greeting,"ready")));
        return greeting.path("loadingNanos").asLong();
    }

    JsonNode invoke(JsonNode request) throws IOException, InterruptedException, TimeoutException {
        outgoing.write(json.writeValueAsString(request));
        outgoing.newLine();
        outgoing.flush();
        return response();
    }

    private JsonNode response() throws IOException, InterruptedException, TimeoutException {
        var source = incoming;
        var pending = reader.submit(() -> {
            var line = new ByteArrayOutputStream();
            for (int b; (b=source.read())!=-1;) {
                if (b=='\n') return line.toByteArray();
                if (line.size()==2_097_152) throw new IOException("WORKER_RESPONSE_LIMIT");
                line.write(b);
            }
            throw new IOException("WORKER_EXITED");
        });
        try {
            return json.readTree(pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS));
        } catch (ExecutionException failure) {
            throw new IOException("WORKER_PROTOCOL",failure);
        } finally {
            if (!pending.isDone()) pending.cancel(true);
        }
    }

    void stop() {
        Process child = process;
        process = null;
        if (child != null) {
            child.descendants().forEach(ProcessHandle::destroyForcibly);
            child.destroyForcibly();
        }
    }

    @Override public void close() { stop(); reader.shutdownNow(); }
}
