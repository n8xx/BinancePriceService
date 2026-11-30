package com.senla.binancepriceservice.repository;

import com.senla.binancepriceservice.TestcontainersConfiguration;
import com.senla.binancepriceservice.entity.PriceSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the repository queries against real PostgreSQL with the Liquibase schema,
 * because the service unit tests mock the repository and cannot catch a wrong query.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration.class)
class PriceSnapshotRepositoryTest {

  private static final String SYMBOL = "BNBUSDT";
  private static final String OTHER_SYMBOL = "BTCUSDT";
  private static final Instant FROM = Instant.parse("2026-09-01T00:00:00Z");
  private static final Instant TO = Instant.parse("2026-09-02T00:00:00Z");

  @Autowired private PriceSnapshotRepository repository;

  private long closeTime = 1;

  private PriceSnapshot save(String symbol, String price, Instant fetchedAt) {
    return repository.saveAndFlush(
        new PriceSnapshot(symbol, new BigDecimal(price), closeTime++, fetchedAt));
  }

  @BeforeEach
  void givenReadingsAroundTheRange() {
    save(SYMBOL, "90.00000000", FROM.minusSeconds(30)); // before the range
    save(SYMBOL, "100.00000000", FROM); // exactly at 'from': included
    save(SYMBOL, "101.00000000", FROM.plusSeconds(30));
    save(SYMBOL, "102.00000001", FROM.plusSeconds(60));
    save(SYMBOL, "200.00000000", TO); // exactly at 'to': excluded
    save(OTHER_SYMBOL, "50000.00000000", FROM.plusSeconds(30)); // another symbol inside the range
  }

  @Test
  void pricePointsAreHalfOpenRangeOfOneSymbol() {
    List<PricePoint> points = repository.findPricePoints(SYMBOL, FROM, TO);

    assertThat(points)
        .extracting(PricePoint::fetchedAt)
        .containsExactlyInAnyOrder(FROM, FROM.plusSeconds(30), FROM.plusSeconds(60));
    assertThat(points)
        .extracting(PricePoint::price)
        .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
        .containsExactlyInAnyOrder(
            new BigDecimal("100"), new BigDecimal("101"), new BigDecimal("102.00000001"));
  }

  @Test
  void pricePointsAreEmptyForRangeWithoutReadings() {
    assertThat(repository.findPricePoints(SYMBOL, TO.plusSeconds(1), TO.plusSeconds(60))).isEmpty();
  }

  @Test
  void averageIsExactBigDecimalOverHalfOpenRangeOfOneSymbol() {
    BigDecimal average = repository.findAveragePrice(SYMBOL, FROM, TO);

    // (100 + 101 + 102.00000001) / 3 = 101.00000000333..., a Double would not keep the last digits
    assertThat(average).isInstanceOf(BigDecimal.class);
    assertThat(average.setScale(8, RoundingMode.HALF_UP)).isEqualTo(new BigDecimal("101.00000000"));
    assertThat(average).isGreaterThan(new BigDecimal("101"));
  }

  @Test
  void averageIsNullForRangeWithoutReadings() {
    assertThat(repository.findAveragePrice(SYMBOL, TO.plusSeconds(1), TO.plusSeconds(60))).isNull();
  }

  @Test
  void latestIsNewestReadingOfTheSymbol() {
    PriceSnapshot latest =
        repository.findFirstBySymbolOrderByFetchedAtDescIdDesc(SYMBOL).orElseThrow();

    assertThat(latest.getFetchedAt()).isEqualTo(TO);
    assertThat(latest.getPrice()).isEqualByComparingTo("200");
  }

  @Test
  void latestPrefersHigherIdWhenTimestampsAreEqual() {
    Instant later = TO.plusSeconds(30);
    save(SYMBOL, "300.00000000", later);
    PriceSnapshot savedLast = save(SYMBOL, "301.00000000", later);

    PriceSnapshot latest =
        repository.findFirstBySymbolOrderByFetchedAtDescIdDesc(SYMBOL).orElseThrow();

    assertThat(latest.getId()).isEqualTo(savedLast.getId());
  }

  @Test
  void pageIsChronologicalWithinHalfOpenRange() {
    Page<PriceSnapshot> page =
        repository.findBySymbolAndFetchedAtGreaterThanEqualAndFetchedAtLessThan(
            SYMBOL, FROM, TO, PageRequest.of(0, 2, Sort.by("fetchedAt", "id")));

    assertThat(page.getContent())
        .extracting(PriceSnapshot::getFetchedAt)
        .containsExactly(FROM, FROM.plusSeconds(30));
    assertThat(page.getTotalElements()).isEqualTo(3);
    assertThat(page.hasNext()).isTrue();
  }

  @Test
  void insertIfAbsentStoresNewReading() {
    Instant fetchedAt = TO.plusSeconds(30);

    int inserted =
        repository.insertIfAbsent(SYMBOL, new BigDecimal("612.34567890"), 9_000L, fetchedAt);

    assertThat(inserted).isEqualTo(1);
    PriceSnapshot latest =
        repository.findFirstBySymbolOrderByFetchedAtDescIdDesc(SYMBOL).orElseThrow();
    assertThat(latest.getFetchedAt()).isEqualTo(fetchedAt);
    assertThat(latest.getPrice()).isEqualByComparingTo("612.34567890");
    assertThat(latest.getBinanceCloseTime()).isEqualTo(9_000L);
  }

  @Test
  void insertIfAbsentSkipsSameBinanceReading() {
    long before = repository.count();

    assertThat(
            repository.insertIfAbsent(SYMBOL, new BigDecimal("612.3"), 9_000L, TO.plusSeconds(30)))
        .isEqualTo(1);
    assertThat(
            repository.insertIfAbsent(SYMBOL, new BigDecimal("612.3"), 9_000L, TO.plusSeconds(60)))
        .isZero();
    // the same closeTime for another symbol is a different reading
    assertThat(
            repository.insertIfAbsent(
                OTHER_SYMBOL, new BigDecimal("50000"), 9_000L, TO.plusSeconds(60)))
        .isEqualTo(1);

    assertThat(repository.count()).isEqualTo(before + 2);
  }
}
