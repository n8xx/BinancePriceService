package com.senla.binancepriceservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

/**
 * One UTC clock for the application. Code takes the time from this bean instead of calling
 * {@code Instant.now()} directly, so tests can use {@code Clock.fixed(...)}.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
