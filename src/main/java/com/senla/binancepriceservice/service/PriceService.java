package com.senla.binancepriceservice.service;

import com.senla.binancepriceservice.config.BinanceProperties;
import com.senla.binancepriceservice.dto.PeriodAveragePriceResponse;
import com.senla.binancepriceservice.dto.PricePageResponse;
import com.senla.binancepriceservice.dto.PriceResponse;
import com.senla.binancepriceservice.dto.TrendResponse;
import com.senla.binancepriceservice.entity.PriceSnapshot;
import com.senla.binancepriceservice.exception.InvalidPriceRangeException;
import com.senla.binancepriceservice.exception.PriceNotFoundException;
import com.senla.binancepriceservice.repository.PricePoint;
import com.senla.binancepriceservice.repository.PriceSnapshotRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class PriceService {

    /** Same scale as the {@code symbol_prices.price} column, NUMERIC(20, 8). */
    static final int PRICE_SCALE = 8;

    private final PriceSnapshotRepository repository;
    private final String symbol;
    private final TrendCalculator trendCalculator;

    public PriceService(PriceSnapshotRepository repository,
                        BinanceProperties binanceProperties,
                        TrendCalculator trendCalculator) {
        this.repository = repository;
        this.symbol = binanceProperties.symbol();
        this.trendCalculator = trendCalculator;
    }

    public PriceResponse getLatestPrice() {
        return repository.findFirstBySymbolOrderByFetchedAtDescIdDesc(symbol)
                .map(PriceService::toResponse)
                .orElseThrow(() -> new PriceNotFoundException("No prices saved yet for symbol " + symbol));
    }

    public PeriodAveragePriceResponse getAveragePrice(Instant from, Instant to) {
        validateRange(from, to);
        BigDecimal average = repository.findAveragePrice(symbol, from, to);
        if (average == null) {
            throw noPricesInRange(from, to);
        }
        return new PeriodAveragePriceResponse(average.setScale(PRICE_SCALE, RoundingMode.HALF_UP));
    }

    public PricePageResponse getPrices(Instant from, Instant to, int page, int size) {
        validateRange(from, to);
        PageRequest pageRequest = PageRequest.of(page, size, Sort.by("fetchedAt", "id"));
        Page<PriceSnapshot> result = repository
                .findBySymbolAndFetchedAtGreaterThanEqualAndFetchedAtLessThan(symbol, from, to, pageRequest);
        return new PricePageResponse(
                result.map(PriceService::toResponse).getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.hasNext());
    }

    /**
     * Trend of all readings in {@code [from, to)}, see {@link TrendCalculator}. The response echoes the requested range.
     */
    public TrendResponse getTrend(Instant from, Instant to) {
        validateRange(from, to);
        List<PricePoint> points = repository.findPricePoints(symbol, from, to);
        if (points.isEmpty()) {
            throw noPricesInRange(from, to);
        }
        return new TrendResponse(symbol, from, to, trendCalculator.calculate(points));
    }

    private static void validateRange(Instant from, Instant to) {
        if (from == null || to == null) {
            throw new InvalidPriceRangeException("Both 'from' and 'to' must be provided");
        }
        if (!from.isBefore(to)) {
            throw new InvalidPriceRangeException("'from' (%s) must be before 'to' (%s)".formatted(from, to));
        }
    }

    private PriceNotFoundException noPricesInRange(Instant from, Instant to) {
        return new PriceNotFoundException("No prices for symbol %s in [%s, %s)".formatted(symbol, from, to));
    }

    private static PriceResponse toResponse(PriceSnapshot snapshot) {
        return new PriceResponse(snapshot.getSymbol(), snapshot.getPrice(), snapshot.getFetchedAt());
    }
}
