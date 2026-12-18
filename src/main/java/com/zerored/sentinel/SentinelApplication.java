package com.zerored.sentinel;

import java.time.Clock;
import java.util.TimeZone;

import com.zerored.sentinel.config.SentinelSettings;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Profiles;

@SpringBootApplication
@EnableConfigurationProperties(SentinelSettings.class)
public class SentinelApplication {
    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        var context = SpringApplication.run(SentinelApplication.class, args);
        if (context.getEnvironment().acceptsProfiles(Profiles.of("import"))) {
            System.exit(SpringApplication.exit(context));
        }
    }

    @Bean
    Clock referenceClock() {
        return Clock.systemUTC();
    }
}
