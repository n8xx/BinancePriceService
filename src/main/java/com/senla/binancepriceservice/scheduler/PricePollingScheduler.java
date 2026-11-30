package com.senla.binancepriceservice.scheduler;

import com.senla.binancepriceservice.exception.BinanceClientException;
import com.senla.binancepriceservice.service.PriceFetchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls Binance every {@code binance.api.poll-interval} (env {@code BINANCE_POLL_INTERVAL}, ISO-8601, e.g. PT30S).
 *
 * <p>{@code fixedDelay}, not {@code fixedRate}: the next run starts a full interval after the previous one
 * finished, so a slow Binance response can never make runs overlap or pile up.
 *
 * <p>A failed run is logged and skipped; the next run simply tries again. There is no immediate retry,
 * which also respects Binance rate limits after HTTP 429/418.
 */
@Component
public class PricePollingScheduler {

    private static final Logger log = LoggerFactory.getLogger(PricePollingScheduler.class);

    private final PriceFetchService priceFetchService;

    public PricePollingScheduler(PriceFetchService priceFetchService) {
        this.priceFetchService = priceFetchService;
    }

    @Scheduled(fixedDelayString = "${binance.api.poll-interval}")
    public void poll() {
        try {
            priceFetchService.fetchAndSave();
        } catch (BinanceClientException e) {
            log.warn("Binance poll failed, will retry on the next run: {}", e.getMessage());
        } catch (RuntimeException e) {
            // e.g. the database is unavailable; still keep the schedule alive
            log.error("Unexpected error while polling Binance, will retry on the next run", e);
        }
    }
}
