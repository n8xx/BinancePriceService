package com.senla.binancepriceservice.service;

import com.senla.binancepriceservice.config.TrendProperties;
import com.senla.binancepriceservice.dto.Trend;
import com.senla.binancepriceservice.repository.PricePoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class TrendCalculatorTest {

    private static final Instant START = Instant.parse("2026-09-01T00:00:00Z");
    private static final long POLL_SECONDS = 30;

    private final TrendCalculator calculator = calculatorWithThreshold("0.5");

    private static TrendCalculator calculatorWithThreshold(String percent) {
        return new TrendCalculator(new TrendProperties(new BigDecimal(percent)));
    }

    /** Readings taken every 30 seconds, like the scheduler does. */
    private static List<PricePoint> everyPoll(String... prices) {
        List<PricePoint> points = new ArrayList<>();
        for (int i = 0; i < prices.length; i++) {
            points.add(new PricePoint(START.plusSeconds(i * POLL_SECONDS), new BigDecimal(prices[i])));
        }
        return points;
    }

    // With two readings the line goes through both, so the change is (last - first) / mean * 100.
    // Mean 100 makes the threshold exactly 0.5 in price.
    @ParameterizedTest(name = "{0} -> {1} is {2}")
    @CsvSource({
            "99.74,  100.26, UPWARD",
            "99.75,  100.25, FLAT",
            "100,    100,    FLAT",
            "100.25, 99.75,  FLAT",
            "100.26, 99.74,  DOWNWARD"
    })
    void twoReadingsAreComparedWithInclusiveThreshold(String first, String last, Trend expected) {
        assertThat(calculator.calculate(everyPoll(first, last))).isEqualTo(expected);
    }

    @Test
    void steadyGrowthIsUpward() {
        assertThat(calculator.calculate(everyPoll("100", "101", "102", "103"))).isEqualTo(Trend.UPWARD);
    }

    @Test
    void steadyDeclineIsDownward() {
        assertThat(calculator.calculate(everyPoll("103", "102", "101", "100"))).isEqualTo(Trend.DOWNWARD);
    }

    @Test
    void singleSpikeAtTheEndDoesNotDecideTrend() {
        // First vs last would be +0.6% (UPWARD). The regression line rises only about 0.48% of the mean.
        List<PricePoint> points = everyPoll("100", "100", "100", "100", "100.6");

        assertThat(calculator.calculate(points)).isEqualTo(Trend.FLAT);
    }

    @Test
    void noiseAroundConstantPriceIsFlat() {
        assertThat(calculator.calculate(everyPoll("100.2", "99.8", "100.1", "99.9", "100.2", "99.8")))
                .isEqualTo(Trend.FLAT);
    }

    @Test
    void usesRealTimestampsNotPositions() {
        // The price jumps in the first 30 seconds, then stays flat for an hour (with a polling gap).
        // Treating readings as evenly spaced (x = 0, 1, 2, 3) gives a line rising ~0.89% of the mean: UPWARD.
        // With real timestamps the flat hour dominates and the line rises only ~0.34%: FLAT.
        List<PricePoint> points = List.of(
                new PricePoint(START, new BigDecimal("100")),
                new PricePoint(START.plusSeconds(30), new BigDecimal("101")),
                new PricePoint(START.plusSeconds(60), new BigDecimal("101")),
                new PricePoint(START.plusSeconds(3660), new BigDecimal("101")));

        assertThat(calculator.calculate(points)).isEqualTo(Trend.FLAT);
        // the line does rise, which a lower threshold shows
        assertThat(calculatorWithThreshold("0.3").calculate(points)).isEqualTo(Trend.UPWARD);
    }

    @Test
    void orderOfPointsDoesNotMatter() {
        List<PricePoint> points = everyPoll("100", "100.4", "100.1", "101", "100.9", "101.5");
        List<PricePoint> shuffled = new ArrayList<>(points);
        Collections.shuffle(shuffled, new Random(42));

        assertThat(calculator.calculate(shuffled)).isEqualTo(calculator.calculate(points)).isEqualTo(Trend.UPWARD);
    }

    @Test
    void noReadingsOrOneReadingIsFlat() {
        assertThat(calculator.calculate(List.of())).isEqualTo(Trend.FLAT);
        assertThat(calculator.calculate(everyPoll("612.34"))).isEqualTo(Trend.FLAT);
    }

    @Test
    void readingsWithTheSameTimestampAreFlat() {
        List<PricePoint> points = List.of(
                new PricePoint(START, new BigDecimal("100")),
                new PricePoint(START, new BigDecimal("200")));

        assertThat(calculator.calculate(points)).isEqualTo(Trend.FLAT);
    }

    @Test
    void zeroThresholdReportsAnyChange() {
        TrendCalculator strict = calculatorWithThreshold("0");

        assertThat(strict.calculate(everyPoll("612.34000000", "612.34000001"))).isEqualTo(Trend.UPWARD);
        assertThat(strict.calculate(everyPoll("612.34000001", "612.34000000"))).isEqualTo(Trend.DOWNWARD);
        assertThat(strict.calculate(everyPoll("612.34", "612.34"))).isEqualTo(Trend.FLAT);
    }

    @Test
    void handlesOneMonthOfReadings() {
        // 30 days of 30-second polls with realistic 8-digit prices, rising 1% in total
        int count = 30 * 24 * 60 * 2;
        BigDecimal start = new BigDecimal("612.34567890");
        BigDecimal step = start.multiply(new BigDecimal("0.01")).divide(BigDecimal.valueOf(count), 8, RoundingMode.HALF_UP);
        List<PricePoint> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            points.add(new PricePoint(START.plusSeconds(i * POLL_SECONDS), start.add(step.multiply(BigDecimal.valueOf(i)))));
        }

        assertThat(calculator.calculate(points)).isEqualTo(Trend.UPWARD);
        assertThat(calculatorWithThreshold("1.1").calculate(points)).isEqualTo(Trend.FLAT);
    }
}
