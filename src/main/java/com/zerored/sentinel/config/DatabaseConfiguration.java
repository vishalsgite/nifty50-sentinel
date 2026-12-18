package com.zerored.sentinel.config;

import java.sql.SQLException;
import javax.sql.DataSource;

import org.springframework.boot.flyway.autoconfigure.FlywayConfigurationCustomizer;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class DatabaseConfiguration {
    @Bean
    FlywayConfigurationCustomizer sentinelMigrations(SentinelSettings settings) {
        String schema = settings.storage().schema();
        return flyway -> flyway.schemas(schema).defaultSchema(schema).cleanDisabled(true).baselineOnMigrate(false);
    }

    @Bean
    FlywayMigrationStrategy verifyDatabaseBeforeMigration(SentinelSettings settings, DataSource applicationDataSource) {
        return flyway -> {
            DataSource migrationSource = flyway.getConfiguration().getDataSource();
            verifyDatabase(migrationSource, settings.storage().database());
            if (migrationSource != applicationDataSource) {
                verifyDatabase(applicationDataSource, settings.storage().database());
            }
            flyway.migrate();
        };
    }

    private static void verifyDatabase(DataSource source, String expected) {
        try (var connection = source.getConnection();
             var query = connection.prepareStatement("SELECT current_database()");
             var result = query.executeQuery()) {
            if (!result.next() || !expected.equals(result.getString(1))) {
                throw new IllegalStateException("The PostgreSQL database must match sentinel.storage.database before Sentinel can migrate");
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Unable to confirm Sentinel database ownership before migration (SQL state "
                    + failure.getSQLState() + ")");
        }
    }
}
