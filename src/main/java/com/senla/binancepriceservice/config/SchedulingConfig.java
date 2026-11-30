package com.senla.binancepriceservice.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns on {@code @Scheduled} polling. Tests switch it off with {@code binance.polling.enabled=false}
 * so they never call the real Binance API in the background.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "binance.polling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {
}
