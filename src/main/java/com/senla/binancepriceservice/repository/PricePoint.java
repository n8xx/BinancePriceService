package com.senla.binancepriceservice.repository;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Only the two columns the trend calculation needs, so a range query does not load full entities.
 */
public record PricePoint(Instant fetchedAt, BigDecimal price) {
}
