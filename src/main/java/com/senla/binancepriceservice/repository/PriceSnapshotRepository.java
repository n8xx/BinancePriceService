package com.senla.binancepriceservice.repository;

import com.senla.binancepriceservice.entity.PriceSnapshot;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@SuppressWarnings("SqlResolve")
public interface PriceSnapshotRepository extends JpaRepository<PriceSnapshot, Long> {

    Optional<PriceSnapshot> findFirstBySymbolOrderByFetchedAtDescIdDesc(String symbol);

    Page<PriceSnapshot> findBySymbolAndFetchedAtGreaterThanEqualAndFetchedAtLessThan(
            String symbol, Instant from, Instant to, Pageable pageable);

    /**
     * All readings in {@code [from, to)} as lightweight points for the trend regression.
     * No ORDER BY: the regression does not depend on the order of the points.
     */
    @Query("""
            SELECT new com.senla.binancepriceservice.repository.PricePoint(p.fetchedAt, p.price)
            FROM PriceSnapshot p
            WHERE p.symbol = :symbol
              AND p.fetchedAt >= :from
              AND p.fetchedAt < :to
            """)
    List<PricePoint> findPricePoints(@Param("symbol") String symbol,
                                     @Param("from") Instant from,
                                     @Param("to") Instant to);

    /**
     * Native query on purpose: JPQL AVG returns Double, while PostgreSQL AVG over NUMERIC returns NUMERIC,
     * which maps to BigDecimal without losing precision. Returns null when the range has no rows.
     */
    @Query(value = """
            SELECT AVG(price)
            FROM symbol_prices
            WHERE symbol = :symbol
              AND fetched_at >= :from
              AND fetched_at < :to
            """, nativeQuery = true)
    BigDecimal findAveragePrice(@Param("symbol") String symbol,
                                @Param("from") Instant from,
                                @Param("to") Instant to);

    /**
     * Saves a reading unless the same Binance reading ({@code symbol + binance_close_time}) is already stored.
     * {@code ON CONFLICT DO NOTHING} is atomic in PostgreSQL, so it is safe even if two polls race, and unlike
     * catching a constraint violation it does not fail the transaction or log an error.
     *
     * @return 1 if the row was inserted, 0 if it was a duplicate
     */
    @Modifying
    @Query(value = """
            INSERT INTO symbol_prices (symbol, price, binance_close_time, fetched_at)
            VALUES (:symbol, :price, :closeTime, :fetchedAt)
            ON CONFLICT (symbol, binance_close_time) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(@Param("symbol") String symbol,
                       @Param("price") BigDecimal price,
                       @Param("closeTime") long closeTime,
                       @Param("fetchedAt") Instant fetchedAt);
}
