package com.senla.binancepriceservice.controller;

import com.senla.binancepriceservice.dto.PeriodAveragePriceResponse;
import com.senla.binancepriceservice.dto.PricePageResponse;
import com.senla.binancepriceservice.dto.PriceResponse;
import com.senla.binancepriceservice.dto.TrendResponse;
import com.senla.binancepriceservice.service.PriceService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * Read-only API over the stored readings. {@code from} and {@code to} are ISO-8601 instants
 * (e.g. {@code 2026-09-01T00:00:00Z}) and form the half-open interval {@code [from, to)}.
 * Constraint annotations on parameters are checked by Spring MVC's built-in method validation.
 */
@RestController
@RequestMapping("/api/v1/prices")
public class PriceController {

    static final int MAX_PAGE_SIZE = 100;

    private final PriceService priceService;

    public PriceController(PriceService priceService) {
        this.priceService = priceService;
    }

    @GetMapping("/latest")
    public PriceResponse getLatestPrice() {
        return priceService.getLatestPrice();
    }

    @GetMapping("/average")
    public PeriodAveragePriceResponse getAveragePrice(@RequestParam Instant from,
                                                      @RequestParam Instant to) {
        return priceService.getAveragePrice(from, to);
    }

    @GetMapping
    public PricePageResponse getPrices(@RequestParam Instant from,
                                       @RequestParam Instant to,
                                       @RequestParam(defaultValue = "0") @Min(0) int page,
                                       @RequestParam(defaultValue = "20") @Min(1) @Max(MAX_PAGE_SIZE) int size) {
        return priceService.getPrices(from, to, page, size);
    }

    @GetMapping("/trend")
    public TrendResponse getTrend(@RequestParam Instant from,
                                  @RequestParam Instant to) {
        return priceService.getTrend(from, to);
    }
}
