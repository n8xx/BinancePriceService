package com.senla.binancepriceservice.scheduler;

import com.senla.binancepriceservice.exception.BinanceClientException;
import com.senla.binancepriceservice.service.PriceFetchService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PricePollingSchedulerTest {

    @Mock
    private PriceFetchService priceFetchService;

    @InjectMocks
    private PricePollingScheduler scheduler;

    @Test
    void fetchesOnEveryRun() {
        scheduler.poll();
        scheduler.poll();

        verify(priceFetchService, times(2)).fetchAndSave();
    }

    @Test
    void binanceFailureDoesNotEscapeTheRun() {
        when(priceFetchService.fetchAndSave()).thenThrow(new BinanceClientException("Binance returned HTTP 429"));

        assertThatCode(() -> scheduler.poll()).doesNotThrowAnyException();
    }

    @Test
    void databaseFailureDoesNotEscapeTheRun() {
        when(priceFetchService.fetchAndSave()).thenThrow(new DataAccessResourceFailureException("connection refused"));

        assertThatCode(() -> scheduler.poll()).doesNotThrowAnyException();
    }

    @Test
    void nextRunWorksAfterAFailedOne() {
        when(priceFetchService.fetchAndSave())
                .thenThrow(new BinanceClientException("Binance returned HTTP 503"))
                .thenReturn(true);

        scheduler.poll();
        scheduler.poll();

        verify(priceFetchService, times(2)).fetchAndSave();
    }
}
