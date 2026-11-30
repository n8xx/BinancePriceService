package com.senla.binancepriceservice.service;

import com.senla.binancepriceservice.client.BinanceClient;
import com.senla.binancepriceservice.config.BinanceProperties;
import com.senla.binancepriceservice.dto.BinanceAvgPriceResponse;
import com.senla.binancepriceservice.repository.PriceSnapshotRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Fetches the current average price from Binance and stores it as one reading.
 */
@Service
public class PriceFetchService {

    private static final Logger log = LoggerFactory.getLogger(PriceFetchService.class);

    private final BinanceClient binanceClient;
    private final PriceSnapshotRepository repository;
    private final Clock clock;
    private final String symbol;

    public PriceFetchService(BinanceClient binanceClient,
                             PriceSnapshotRepository repository,
                             Clock clock,
                             BinanceProperties binanceProperties) {
        this.binanceClient = binanceClient;
        this.repository = repository;
        this.clock = clock;
        this.symbol = binanceProperties.symbol();
    }

    /**
     * @return {@code true} if a new reading was saved, {@code false} if Binance returned a reading
     *         that is already stored (same {@code closeTime})
     * @throws com.senla.binancepriceservice.exception.BinanceClientException if the Binance call fails;
     *         nothing is saved then
     */
    @Transactional
    public boolean fetchAndSave() {
        BinanceAvgPriceResponse response = binanceClient.getAveragePrice(symbol);
        // seconds only, so the stored value matches the API format YYYY-MM-DDTHH:mm:ssZ
        Instant fetchedAt = Instant.now(clock).truncatedTo(ChronoUnit.SECONDS);

        boolean saved = repository.insertIfAbsent(symbol, response.price(), response.closeTime(), fetchedAt) == 1;
        if (saved) {
            log.info("Saved {} price {} (closeTime={})", symbol, response.price(), response.closeTime());
        } else {
            log.debug("Skipped {} reading with closeTime={}: already stored", symbol, response.closeTime());
        }
        return saved;
    }
}
