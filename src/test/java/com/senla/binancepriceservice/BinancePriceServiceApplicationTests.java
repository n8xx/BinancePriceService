package com.senla.binancepriceservice;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "binance.polling.enabled=false")
class BinancePriceServiceApplicationTests {

    @Test
    void contextLoads() {
    }

}
