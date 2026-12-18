package com.zerored.sentinel.reference.importing;

import com.zerored.sentinel.config.SentinelSettings;
import com.zerored.sentinel.reference.ImportOutcome;
import com.zerored.sentinel.reference.ReferenceFormat;
import com.zerored.sentinel.reference.store.ReferenceReadStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("import")
class ReferenceImportCommand implements ApplicationRunner, ExitCodeGenerator {
    private final SentinelSettings.Imports options;
    private final LocalReferenceImport importer;
    private final ReferenceReadStore store;
    private int exitCode;

    ReferenceImportCommand(SentinelSettings settings, LocalReferenceImport importer, ReferenceReadStore store) {
        options = settings.imports();
        this.importer = importer;
        this.store = store;
    }

    @Override
    public void run(ApplicationArguments args) {
        var auditIds = args.getOptionValues("audit");
        var json = ReferenceFormat.mapper();
        if (auditIds != null) {
            if (auditIds.size() != 1 || !ReferenceFormat.matches(auditIds.getFirst(),
                    "[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
                throw new IllegalArgumentException("Supply one lowercase canonical import UUID with --audit=<UUID>");
            }
            var audit = store.audit(java.util.UUID.fromString(auditIds.getFirst()));
            System.out.println(json.writeValueAsString(audit.orElse(null)));
            exitCode = audit.isPresent() ? 0 : 2;
            return;
        }
        ImportOutcome result = importer.run(options.file(), options.sha256());
        System.out.println(json.writeValueAsString(result));
        exitCode = switch (result.disposition()) {
            case ACCEPTED, RECOVERED, ALREADY_ACCEPTED -> 0;
            case REJECTED -> 2;
            case RETRY_REQUIRED -> 3;
        };
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }
}
