package com.senla.binancepriceservice.service;

import com.senla.binancepriceservice.config.TrendProperties;
import com.senla.binancepriceservice.dto.Trend;
import com.senla.binancepriceservice.repository.PricePoint;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Classifies a price series with a least-squares linear regression of price over time.
 *
 * <p>The fitted line's change between the earliest and the latest reading, in percent of the mean price,
 * is compared with the configured threshold. A change within the threshold (inclusive) is FLAT.
 *
 * <p>Everything is computed in exact {@link BigDecimal} arithmetic. The formula is rearranged so that
 * there is no division at all, which avoids choosing a rounding scale.
 */
@Component
public class TrendCalculator {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final BigDecimal flatThresholdPercent;

    public TrendCalculator(TrendProperties trendProperties) {
        this.flatThresholdPercent = trendProperties.flatThresholdPercent();
    }

    /**
     * @param points readings in any order; fewer than two readings, or readings that all share
     *               one timestamp, have no measurable change and are FLAT
     */
    public Trend calculate(List<PricePoint> points) {
        if (points.size() < 2) {
            return Trend.FLAT;
        }

        // x = milliseconds since the first point in the list. Any origin gives the same slope,
        // and small x values keep the sums of squares small.
        Instant origin = points.getFirst().fetchedAt();
        BigDecimal sumX = BigDecimal.ZERO;
        BigDecimal sumY = BigDecimal.ZERO;
        BigDecimal sumXY = BigDecimal.ZERO;
        BigDecimal sumXX = BigDecimal.ZERO;
        long minX = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE;

        for (PricePoint point : points) {
            long millis = Duration.between(origin, point.fetchedAt()).toMillis();
            BigDecimal x = BigDecimal.valueOf(millis);
            BigDecimal y = point.price();
            sumX = sumX.add(x);
            sumY = sumY.add(y);
            sumXY = sumXY.add(x.multiply(y));
            sumXX = sumXX.add(x.multiply(x));
            minX = Math.min(minX, millis);
            maxX = Math.max(maxX, millis);
        }

        BigDecimal n = BigDecimal.valueOf(points.size());
        // slope = (n*sumXY - sumX*sumY) / (n*sumXX - sumX^2)
        BigDecimal slopeNumerator = n.multiply(sumXY).subtract(sumX.multiply(sumY));
        BigDecimal slopeDenominator = n.multiply(sumXX).subtract(sumX.multiply(sumX));
        if (slopeDenominator.signum() == 0 || sumY.signum() <= 0) {
            return Trend.FLAT;
        }

        // changePercent = slope * span / meanPrice * 100, where meanPrice = sumY / n.
        // Both denominators (slopeDenominator and sumY) are positive here, so
        //   changePercent > threshold  <=>  slopeNumerator * span * n * 100 > threshold * slopeDenominator * sumY
        BigDecimal span = BigDecimal.valueOf(maxX - minX);
        BigDecimal change = slopeNumerator.multiply(span).multiply(n).multiply(ONE_HUNDRED);
        BigDecimal threshold = flatThresholdPercent.multiply(slopeDenominator).multiply(sumY);

        if (change.compareTo(threshold) > 0) {
            return Trend.UPWARD;
        }
        if (change.compareTo(threshold.negate()) < 0) {
            return Trend.DOWNWARD;
        }
        return Trend.FLAT;
    }
}
