package com.senla.binancepriceservice.config;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;

/**
 * @param flatThresholdPercent change of the regression line between the first and the last reading in the range,
 *                             in percent of the mean price, up to which (inclusive) the trend is reported as FLAT
 */
@Validated
@ConfigurationProperties(prefix = "price.trend")
public record TrendProperties(@NotNull @PositiveOrZero BigDecimal flatThresholdPercent) {
}
