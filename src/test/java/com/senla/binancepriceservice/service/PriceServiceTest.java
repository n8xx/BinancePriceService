package com.senla.binancepriceservice.service;

import com.senla.binancepriceservice.config.BinanceProperties;
import com.senla.binancepriceservice.config.TrendProperties;
import com.senla.binancepriceservice.dto.PeriodAveragePriceResponse;
import com.senla.binancepriceservice.dto.PricePageResponse;
import com.senla.binancepriceservice.dto.PriceResponse;
import com.senla.binancepriceservice.dto.Trend;
import com.senla.binancepriceservice.dto.TrendResponse;
import com.senla.binancepriceservice.entity.PriceSnapshot;
import com.senla.binancepriceservice.exception.InvalidPriceRangeException;
import com.senla.binancepriceservice.exception.PriceNotFoundException;
import com.senla.binancepriceservice.repository.PricePoint;
import com.senla.binancepriceservice.repository.PriceSnapshotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PriceServiceTest {

    private static final String SYMBOL = "BNBUSDT";
    private static final Instant FROM = Instant.parse("2026-09-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-09-30T00:00:00Z");

    @Mock
    private PriceSnapshotRepository repository;

    private PriceService service;

    @BeforeEach
    void setUp() {
        BinanceProperties binanceProperties = new BinanceProperties(
                "https://api.binance.com", "/api/v3/avgPrice", SYMBOL,
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30));
        // a real calculator: it is a pure function, so mocking it would only hide how the service uses it
        TrendCalculator trendCalculator = new TrendCalculator(new TrendProperties(new BigDecimal("0.5")));
        service = new PriceService(repository, binanceProperties, trendCalculator);
    }

    private static PriceSnapshot snapshot(String price, String fetchedAt) {
        Instant time = Instant.parse(fetchedAt);
        return new PriceSnapshot(SYMBOL, new BigDecimal(price), time.toEpochMilli(), time);
    }

    @Nested
    class LatestPrice {

        @Test
        void returnsLatestSnapshot() {
            when(repository.findFirstBySymbolOrderByFetchedAtDescIdDesc(SYMBOL))
                    .thenReturn(Optional.of(snapshot("612.34000000", "2026-09-10T12:00:30Z")));

            PriceResponse response = service.getLatestPrice();

            assertThat(response.symbol()).isEqualTo(SYMBOL);
            assertThat(response.price()).isEqualByComparingTo("612.34");
            assertThat(response.fetchedAt()).isEqualTo(Instant.parse("2026-09-10T12:00:30Z"));
        }

        @Test
        void throwsNotFoundWhenNothingSaved() {
            when(repository.findFirstBySymbolOrderByFetchedAtDescIdDesc(SYMBOL)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> service.getLatestPrice())
                    .isInstanceOf(PriceNotFoundException.class)
                    .hasMessageContaining(SYMBOL);
        }
    }

    @Nested
    class AveragePrice {

        @Test
        void returnsAverageRoundedToPriceScale() {
            when(repository.findAveragePrice(SYMBOL, FROM, TO)).thenReturn(new BigDecimal("600.123456785"));

            PeriodAveragePriceResponse response = service.getAveragePrice(FROM, TO);

            assertThat(response.averagePrice()).isEqualTo(new BigDecimal("600.12345679"));
            assertThat(response.averagePrice().scale()).isEqualTo(PriceService.PRICE_SCALE);
        }

        @Test
        void throwsNotFoundWhenRangeHasNoPrices() {
            when(repository.findAveragePrice(SYMBOL, FROM, TO)).thenReturn(null);

            assertThatThrownBy(() -> service.getAveragePrice(FROM, TO))
                    .isInstanceOf(PriceNotFoundException.class);
        }

        @Test
        void rejectsInvalidRangeWithoutQuerying() {
            assertThatThrownBy(() -> service.getAveragePrice(TO, FROM))
                    .isInstanceOf(InvalidPriceRangeException.class);
            verifyNoInteractions(repository);
        }
    }

    @Nested
    class Prices {

        @Test
        void mapsPageAndRequestsChronologicalOrder() {
            List<PriceSnapshot> content = List.of(
                    snapshot("600.00000000", "2026-09-01T00:00:00Z"),
                    snapshot("601.00000000", "2026-09-01T00:00:30Z"));
            Page<PriceSnapshot> page = new PageImpl<>(content, PageRequest.of(0, 2), 5);
            when(repository.findBySymbolAndFetchedAtGreaterThanEqualAndFetchedAtLessThan(
                    eq(SYMBOL), eq(FROM), eq(TO), any(Pageable.class))).thenReturn(page);

            PricePageResponse response = service.getPrices(FROM, TO, 0, 2);

            assertThat(response.items()).extracting(PriceResponse::price)
                    .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                    .containsExactly(new BigDecimal("600"), new BigDecimal("601"));
            assertThat(response.page()).isZero();
            assertThat(response.size()).isEqualTo(2);
            assertThat(response.totalElements()).isEqualTo(5);
            assertThat(response.hasNext()).isTrue();

            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            verify(repository).findBySymbolAndFetchedAtGreaterThanEqualAndFetchedAtLessThan(
                    eq(SYMBOL), eq(FROM), eq(TO), pageable.capture());
            assertThat(pageable.getValue().getPageNumber()).isZero();
            assertThat(pageable.getValue().getPageSize()).isEqualTo(2);
            assertThat(pageable.getValue().getSort()).isEqualTo(Sort.by("fetchedAt", "id"));
        }

        @Test
        void returnsEmptyPageWithoutError() {
            when(repository.findBySymbolAndFetchedAtGreaterThanEqualAndFetchedAtLessThan(
                    eq(SYMBOL), eq(FROM), eq(TO), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(), PageRequest.of(3, 20), 0));

            PricePageResponse response = service.getPrices(FROM, TO, 3, 20);

            assertThat(response.items()).isEmpty();
            assertThat(response.page()).isEqualTo(3);
            assertThat(response.totalElements()).isZero();
            assertThat(response.hasNext()).isFalse();
        }

        @Test
        void rejectsEqualFromAndTo() {
            assertThatThrownBy(() -> service.getPrices(FROM, FROM, 0, 20))
                    .isInstanceOf(InvalidPriceRangeException.class);
            verifyNoInteractions(repository);
        }

        @Test
        void rejectsMissingBound() {
            assertThatThrownBy(() -> service.getPrices(null, TO, 0, 20))
                    .isInstanceOf(InvalidPriceRangeException.class);
            assertThatThrownBy(() -> service.getPrices(FROM, null, 0, 20))
                    .isInstanceOf(InvalidPriceRangeException.class);
            verifyNoInteractions(repository);
        }
    }

    // The regression itself is tested in TrendCalculatorTest; here only the service's part of the job.
    @Nested
    class TrendOfRange {

        private static PricePoint point(String price, String fetchedAt) {
            return new PricePoint(Instant.parse(fetchedAt), new BigDecimal(price));
        }

        @Test
        void returnsTrendOfRepositoryPointsForRequestedRange() {
            when(repository.findPricePoints(SYMBOL, FROM, TO)).thenReturn(List.of(
                    point("100", "2026-09-01T00:00:00Z"),
                    point("105", "2026-09-15T00:00:00Z"),
                    point("110", "2026-09-29T00:00:00Z")));

            TrendResponse response = service.getTrend(FROM, TO);

            assertThat(response.symbol()).isEqualTo(SYMBOL);
            assertThat(response.startDate()).isEqualTo(FROM);
            assertThat(response.endDate()).isEqualTo(TO);
            assertThat(response.trend()).isEqualTo(Trend.UPWARD);
        }

        @Test
        void singleReadingIsFlat() {
            when(repository.findPricePoints(SYMBOL, FROM, TO))
                    .thenReturn(List.of(point("100", "2026-09-15T00:00:00Z")));

            assertThat(service.getTrend(FROM, TO).trend()).isEqualTo(Trend.FLAT);
        }

        @Test
        void throwsNotFoundWhenRangeHasNoPrices() {
            when(repository.findPricePoints(SYMBOL, FROM, TO)).thenReturn(List.of());

            assertThatThrownBy(() -> service.getTrend(FROM, TO))
                    .isInstanceOf(PriceNotFoundException.class)
                    .hasMessageContaining(SYMBOL);
        }

        @Test
        void rejectsInvalidRangeWithoutQuerying() {
            assertThatThrownBy(() -> service.getTrend(TO, FROM))
                    .isInstanceOf(InvalidPriceRangeException.class);
            verifyNoInteractions(repository);
        }
    }
}
