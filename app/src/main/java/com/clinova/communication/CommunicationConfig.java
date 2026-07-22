package com.clinova.communication;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the default {@link MessageProvider} (ADR-0018 §1). {@code @ConditionalOnMissingBean} is used
 * here on a {@code @Bean} method — its supported form — so a real provider (added later behind a
 * {@code @ConditionalOnProperty}/profile gate, reading env credentials) supersedes this logging stub
 * with no code change in any caller.
 */
@Configuration
public class CommunicationConfig {

    @Bean
    @ConditionalOnMissingBean(MessageProvider.class)
    MessageProvider loggingMessageProvider() {
        return new LoggingMessageProvider();
    }
}
