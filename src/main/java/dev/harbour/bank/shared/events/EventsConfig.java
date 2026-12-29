package dev.harbour.bank.shared.events;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(EventsProperties.class)
public class EventsConfig {

    @Bean
    LowBalanceRule lowBalanceRule(EventsProperties properties) {
        return new LowBalanceRule(properties.lowBalanceThreshold());
    }
}
