package com.senla.binancepriceservice.scheduler;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.senla.binancepriceservice.TestcontainersConfiguration;
import com.senla.binancepriceservice.entity.PriceSnapshot;
import com.senla.binancepriceservice.repository.PriceSnapshotRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The real write path with the real schedule: @Scheduled → PriceFetchService → BinanceClient → WireMock "Binance",
 * then PostgreSQL (Testcontainers). Polls every second.
 *
 * <p>Binance answers: 503, then 429, then the same reading over and over. This checks the two requirements:
 * a failed call does not stop the schedule, and a repeated reading is stored only once.
 */
@SpringBootTest(properties = "binance.api.poll-interval=PT1S")
// close the context after the class, otherwise its scheduler keeps polling a stopped WireMock during other tests
@DirtiesContext
@Import(TestcontainersConfiguration.class)
class PricePollingIntegrationTest {

    private static final String AVG_PRICE_PATH = "/api/v3/avgPrice";
    private static final String READING = """
            {"mins":5,"price":"612.34567890","closeTime":1788000000000}
            """;

    @RegisterExtension
    static WireMockExtension binance = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            // the stubs must survive into the test: the scheduler starts calling them when the context starts
            .resetOnEachTest(false)
            .build();

    @DynamicPropertySource
    static void pointClientAtWireMock(DynamicPropertyRegistry registry) {
        registry.add("binance.api.base-url", binance::baseUrl);
    }

    // Runs before the Spring context (and so the scheduler) starts
    @BeforeAll
    static void stubBinance() {
        String scenario = "Binance";
        binance.stubFor(get(urlPathEqualTo(AVG_PRICE_PATH)).inScenario(scenario)
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(503))
                .willSetStateTo("rate limited"));
        binance.stubFor(get(urlPathEqualTo(AVG_PRICE_PATH)).inScenario(scenario)
                .whenScenarioStateIs("rate limited")
                .willReturn(aResponse().withStatus(429).withBody("""
                        {"code":-1003,"msg":"Too many requests."}
                        """))
                .willSetStateTo("ok"));
        binance.stubFor(get(urlPathEqualTo(AVG_PRICE_PATH)).inScenario(scenario)
                .whenScenarioStateIs("ok")
                .willReturn(okJson(READING)));
    }

    @Autowired
    private PriceSnapshotRepository repository;

    @Test
    void keepsPollingAfterFailuresAndStoresRepeatedReadingOnce() {
        // 503 + 429 + at least 3 successful answers with the same closeTime
        await().atMost(Duration.ofSeconds(20))
                .pollInterval(Duration.ofMillis(200))
                .until(() -> binance.findAll(getRequestedFor(urlPathEqualTo(AVG_PRICE_PATH))).size() >= 5);

        List<PriceSnapshot> stored = repository.findAll();
        assertThat(stored).hasSize(1);
        PriceSnapshot snapshot = stored.get(0);
        assertThat(snapshot.getSymbol()).isEqualTo("BNBUSDT");
        assertThat(snapshot.getPrice()).isEqualByComparingTo("612.34567890");
        assertThat(snapshot.getBinanceCloseTime()).isEqualTo(1_788_000_000_000L);
        assertThat(snapshot.getFetchedAt()).isEqualTo(snapshot.getFetchedAt().truncatedTo(ChronoUnit.SECONDS));
        assertThat(snapshot.getFetchedAt()).isBefore(Instant.now());
    }
}
