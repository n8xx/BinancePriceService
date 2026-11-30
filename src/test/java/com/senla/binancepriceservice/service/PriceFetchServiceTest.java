package com.senla.binancepriceservice.service;

import com.senla.binancepriceservice.client.BinanceClient;
import com.senla.binancepriceservice.config.BinanceProperties;
import com.senla.binancepriceservice.dto.BinanceAvgPriceResponse;
import com.senla.binancepriceservice.exception.BinanceClientException;
import com.senla.binancepriceservice.repository.PriceSnapshotRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PriceFetchServiceTest {

    private static final String SYMBOL = "BNBUSDT";
    private static final BigDecimal PRICE = new BigDecimal("612.34567890");
    private static final long CLOSE_TIME = 1_788_000_000_000L;

    @Mock
    private BinanceClient binanceClient;

    @Mock
    private PriceSnapshotRepository repository;

    private PriceFetchService service;

    @BeforeEach
    void setUp() {
        BinanceProperties properties = new BinanceProperties(
                "https://api.binance.com", "/api/v3/avgPrice", SYMBOL,
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(30));
        // a time with milliseconds, to check that they are cut off
        Clock clock = Clock.fixed(Instant.parse("2026-09-10T12:00:30.987Z"), ZoneOffset.UTC);
        service = new PriceFetchService(binanceClient, repository, clock, properties);
    }

    @Test
    void savesReadingWithFetchTimeTruncatedToSeconds() {
        when(binanceClient.getAveragePrice(SYMBOL)).thenReturn(new BinanceAvgPriceResponse(5, PRICE, CLOSE_TIME));
        when(repository.insertIfAbsent(SYMBOL, PRICE, CLOSE_TIME, Instant.parse("2026-09-10T12:00:30Z"))).thenReturn(1);

        assertThat(service.fetchAndSave()).isTrue();

        verify(repository).insertIfAbsent(SYMBOL, PRICE, CLOSE_TIME, Instant.parse("2026-09-10T12:00:30Z"));
    }

    @Test
    void reportsDuplicateReadingAsNotSaved() {
        when(binanceClient.getAveragePrice(SYMBOL)).thenReturn(new BinanceAvgPriceResponse(5, PRICE, CLOSE_TIME));
        when(repository.insertIfAbsent(SYMBOL, PRICE, CLOSE_TIME, Instant.parse("2026-09-10T12:00:30Z"))).thenReturn(0);

        assertThat(service.fetchAndSave()).isFalse();
    }

    @Test
    void savesNothingWhenBinanceFails() {
        when(binanceClient.getAveragePrice(SYMBOL)).thenThrow(new BinanceClientException("Binance returned HTTP 503"));

        assertThatThrownBy(() -> service.fetchAndSave()).isInstanceOf(BinanceClientException.class);

        verifyNoInteractions(repository);
    }
}
