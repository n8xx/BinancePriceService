package com.senla.binancepriceservice.controller;

import com.senla.binancepriceservice.TestcontainersConfiguration;
import com.senla.binancepriceservice.entity.PriceSnapshot;
import com.senla.binancepriceservice.repository.PriceSnapshotRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole read path: HTTP request → controller → service → repository → PostgreSQL (Testcontainers,
 * Liquibase schema) → JSON. Nothing is mocked. Readings are inserted directly, standing in for the scheduler.
 */
@SpringBootTest(properties = "binance.polling.enabled=false")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PriceApiIntegrationTest {

    private static final String SYMBOL = "BNBUSDT";
    private static final Instant DAY_START = Instant.parse("2026-09-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private PriceSnapshotRepository repository;

    private long closeTime = 1;

    @AfterEach
    void cleanUp() {
        repository.deleteAll();
    }

    private void save(String symbol, String price, Instant fetchedAt) {
        repository.save(new PriceSnapshot(symbol, new BigDecimal(price), closeTime++, fetchedAt));
    }

    /** One reading every 30 seconds starting at {@link #DAY_START}. */
    private void savePolls(String... prices) {
        for (int i = 0; i < prices.length; i++) {
            save(SYMBOL, prices[i], DAY_START.plusSeconds(30L * i));
        }
    }

    @Test
    void latestReturnsNewestReading() throws Exception {
        savePolls("600.00000000", "601.50000000", "612.34000000");

        mockMvc.perform(get("/api/v1/prices/latest"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value(SYMBOL))
                .andExpect(jsonPath("$.fetchedAt").value("2026-09-01T00:01:00Z"))
                .andExpect(content().string(containsString("\"price\":612.34000000")));
    }

    @Test
    void latestIsNotFoundWhenNothingSaved() throws Exception {
        mockMvc.perform(get("/api/v1/prices/latest"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail", containsString(SYMBOL)));
    }

    @Test
    void averageIsExactAndExcludesReadingAtTo() throws Exception {
        savePolls("100.00000001", "100.00000002", "999.00000000");
        save("BTCUSDT", "50000.00000000", DAY_START);

        // 'to' is the time of the third reading, so only the first two count: 100.000000015 → 100.00000002
        mockMvc.perform(get("/api/v1/prices/average")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-09-01T00:01:00Z"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"averagePrice\":100.00000002")));
    }

    @Test
    void averageIsNotFoundForEmptyRange() throws Exception {
        savePolls("100");

        mockMvc.perform(get("/api/v1/prices/average")
                        .param("from", "2026-10-01T00:00:00Z")
                        .param("to", "2026-11-01T00:00:00Z"))
                .andExpect(status().isNotFound());
    }

    @Test
    void pricesArePagedOldestFirst() throws Exception {
        savePolls("100", "101", "102", "103", "104");

        mockMvc.perform(get("/api/v1/prices")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-09-02T00:00:00Z")
                        .param("page", "1")
                        .param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].price").value(102))
                .andExpect(jsonPath("$.items[0].fetchedAt").value("2026-09-01T00:01:00Z"))
                .andExpect(jsonPath("$.items[1].price").value(103))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.totalElements").value(5))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    void pricesReturnEmptyPageForEmptyRange() throws Exception {
        mockMvc.perform(get("/api/v1/prices")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-09-02T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void trendIsCalculatedFromStoredReadings() throws Exception {
        savePolls("100", "101", "102", "103");

        mockMvc.perform(get("/api/v1/prices/trend")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-09-02T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value(SYMBOL))
                .andExpect(jsonPath("$.start_date").value("2026-09-01T00:00:00Z"))
                .andExpect(jsonPath("$.end_date").value("2026-09-02T00:00:00Z"))
                .andExpect(jsonPath("$.trend").value("UPWARD"));
    }

    @Test
    void trendIgnoresSpikeAtTheEnd() throws Exception {
        savePolls("100", "100", "100", "100", "100.6");

        mockMvc.perform(get("/api/v1/prices/trend")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-09-02T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.trend").value("FLAT"));
    }

    @Test
    void reversedRangeIsBadRequest() throws Exception {
        mockMvc.perform(get("/api/v1/prices/trend")
                        .param("from", "2026-09-02T00:00:00Z")
                        .param("to", "2026-09-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("must be before")));
    }
}
