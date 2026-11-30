package com.senla.binancepriceservice.controller;

import com.senla.binancepriceservice.dto.PeriodAveragePriceResponse;
import com.senla.binancepriceservice.dto.PricePageResponse;
import com.senla.binancepriceservice.dto.PriceResponse;
import com.senla.binancepriceservice.dto.Trend;
import com.senla.binancepriceservice.dto.TrendResponse;
import com.senla.binancepriceservice.exception.InvalidPriceRangeException;
import com.senla.binancepriceservice.exception.PriceNotFoundException;
import com.senla.binancepriceservice.service.PriceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web layer only: URL and parameter binding, JSON format, validation and error mapping.
 * The service is mocked; the full stack is covered by {@code PriceApiIntegrationTest}.
 */
@WebMvcTest(PriceController.class)
class PriceControllerTest {

    private static final String SYMBOL = "BNBUSDT";
    private static final Instant FROM = Instant.parse("2026-09-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-01T00:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PriceService priceService;

    @Test
    void latestPriceHasSecondPrecisionUtcDate() throws Exception {
        when(priceService.getLatestPrice()).thenReturn(
                new PriceResponse(SYMBOL, new BigDecimal("612.34000000"), Instant.parse("2026-09-10T12:00:30Z")));

        mockMvc.perform(get("/api/v1/prices/latest"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.symbol").value(SYMBOL))
                .andExpect(jsonPath("$.fetchedAt").value("2026-09-10T12:00:30Z"))
                // a JSON number with all 8 digits, not a string and not a rounded double
                .andExpect(content().string(containsString("\"price\":612.34000000")));
    }

    @Test
    void averageParsesIsoInstants() throws Exception {
        when(priceService.getAveragePrice(FROM, TO))
                .thenReturn(new PeriodAveragePriceResponse(new BigDecimal("605.12345679")));

        mockMvc.perform(get("/api/v1/prices/average")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-10-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"averagePrice\":605.12345679")));
    }

    @Test
    void pricesUseDefaultPaging() throws Exception {
        when(priceService.getPrices(FROM, TO, 0, 20))
                .thenReturn(new PricePageResponse(List.of(), 0, 20, 0, false));

        mockMvc.perform(get("/api/v1/prices")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-10-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.hasNext").value(false));

        verify(priceService).getPrices(FROM, TO, 0, 20);
    }

    @Test
    void pricesPassRequestedPage() throws Exception {
        when(priceService.getPrices(FROM, TO, 3, 100))
                .thenReturn(new PricePageResponse(List.of(), 3, 100, 0, false));

        mockMvc.perform(get("/api/v1/prices")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-10-01T00:00:00Z")
                        .param("page", "3")
                        .param("size", "100"))
                .andExpect(status().isOk());

        verify(priceService).getPrices(FROM, TO, 3, 100);
    }

    @Test
    void trendUsesSnakeCaseDates() throws Exception {
        when(priceService.getTrend(FROM, TO)).thenReturn(new TrendResponse(SYMBOL, FROM, TO, Trend.UPWARD));

        mockMvc.perform(get("/api/v1/prices/trend")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-10-01T00:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.symbol").value(SYMBOL))
                .andExpect(jsonPath("$.start_date").value("2026-09-01T00:00:00Z"))
                .andExpect(jsonPath("$.end_date").value("2026-10-01T00:00:00Z"))
                .andExpect(jsonPath("$.trend").value("UPWARD"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/prices/average", "/api/v1/prices", "/api/v1/prices/trend"})
    void missingRangeIsBadRequest(String path) throws Exception {
        mockMvc.perform(get(path).param("from", "2026-09-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON));

        verifyNoInteractions(priceService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-09-01", "2026-09-01T00:00:00", "yesterday"})
    void dateThatIsNotAnInstantIsBadRequest(String from) throws Exception {
        mockMvc.perform(get("/api/v1/prices/average")
                        .param("from", from)
                        .param("to", "2026-10-01T00:00:00Z"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(priceService);
    }

    @ParameterizedTest
    @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=abc"})
    void invalidPagingIsBadRequest(String paging) throws Exception {
        String[] param = paging.split("=");

        mockMvc.perform(get("/api/v1/prices")
                        .param("from", "2026-09-01T00:00:00Z")
                        .param("to", "2026-10-01T00:00:00Z")
                        .param(param[0], param[1]))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(priceService);
    }

    @Test
    void invalidRangeFromServiceIsBadRequestWithMessage() throws Exception {
        when(priceService.getTrend(any(), any()))
                .thenThrow(new InvalidPriceRangeException("'from' must be before 'to'"));

        mockMvc.perform(get("/api/v1/prices/trend")
                        .param("from", "2026-10-01T00:00:00Z")
                        .param("to", "2026-09-01T00:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("'from' must be before 'to'"));
    }

    @Test
    void noDataIsNotFoundWithMessage() throws Exception {
        when(priceService.getLatestPrice()).thenThrow(new PriceNotFoundException("No prices saved yet for symbol BNBUSDT"));

        mockMvc.perform(get("/api/v1/prices/latest"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.detail").value("No prices saved yet for symbol BNBUSDT"));
    }
}
