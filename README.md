# Binance Price Service

A Spring Boot service that polls the Binance [`GET /api/v3/avgPrice`](https://developers.binance.com/docs/binance-spot-api-docs/rest-api/market-data-endpoints#current-average-price)
endpoint on a schedule (default pair `BNBUSDT`), stores every reading in PostgreSQL and exposes the data over REST:
the latest price, the average price for a period, a paged list of readings and the price trend.

## Tech stack

Java 21, Spring Boot 3.5 (Web, Data JPA, Validation, Actuator), PostgreSQL 15, Liquibase,
JUnit 5, Mockito, AssertJ, Awaitility, Testcontainers, WireMock, GitHub Actions.

## Requirements

- Docker with Docker Compose: enough to run the service
- JDK 21: only to run the tests (the Maven wrapper `./mvnw` downloads Maven itself)

## Running (Docker Compose)

```bash
cp .env.example .env          # then set DB_PASSWORD
docker compose up -d --build
```

This builds the application image and starts two containers:

- `binance-db`: PostgreSQL 15, data kept in the `pgdata` volume, published on host port `5433`;
- `binance-app`: the service on `http://localhost:8080`. It waits until the database passes its health check,
  then Liquibase creates or updates the schema and the scheduler starts polling Binance.

Check that it is up and saving prices:

```bash
curl http://localhost:8080/actuator/health      # {"status":"UP"}
docker compose logs app | grep Saved            # ... Saved BNBUSDT price 548.53255226 (closeTime=...)
curl http://localhost:8080/api/v1/prices/latest
```

Useful commands:

```bash
docker compose logs -f app       # follow the application log
docker compose up -d --build app # rebuild and restart after code changes
docker compose down              # stop everything, keep the data
docker compose down -v           # stop everything and delete the data
```

## Environment variables

Set them in `.env`; Docker Compose reads it from the project directory and passes the values to the containers.

| Variable | Default | Description |
|---|---|---|
| `DB_NAME` | — (required) | Database created by the PostgreSQL container and used by the app |
| `DB_USER` | — (required) | Database user |
| `DB_PASSWORD` | — (required) | Database password |
| `BINANCE_API_BASE_URL` | `https://api.binance.com` | Binance REST base URL |
| `BINANCE_SYMBOL` | `BNBUSDT` | Trading pair that is polled and served |
| `BINANCE_POLL_INTERVAL` | `PT30S` | Polling interval, ISO-8601 duration (`PT30S`, `PT1M`, ...) |
| `TREND_FLAT_THRESHOLD_PERCENT` | `0.5` | Trend change, in % of the mean price, up to which (inclusive) the trend is `FLAT` |

The app connects to the database at `db:5432` inside the compose network; compose builds that URL from `DB_NAME`.
Binance connect / read timeouts (5 s / 10 s) are set in `application.yaml`.

## API

All endpoints are under `/api/v1/prices` and return JSON.

**Dates.** `from` and `to` are ISO-8601 instants in UTC, e.g. `2026-09-01T00:00:00Z`.
The interval is half-open, `[from, to)`: a reading exactly at `from` is included, one exactly at `to` is not,
so consecutive periods never count a reading twice. Use `Z` rather than `+03:00`: an unencoded `+` in a URL
turns into a space. Response dates use the format `YYYY-MM-DDTHH:mm:ssZ` in UTC.

**Prices** are decimals with up to 8 fractional digits (`NUMERIC(20, 8)` in the database), handled as
`BigDecimal` end to end and returned as JSON numbers.

### 1. Latest price

```bash
curl "http://localhost:8080/api/v1/prices/latest"
```

```json
{ "symbol": "BNBUSDT", "price": 612.34000000, "fetchedAt": "2026-09-10T12:00:30Z" }
```

`fetchedAt` is the time the reading was received from Binance.

### 2. Average price for a period

```bash
curl "http://localhost:8080/api/v1/prices/average?from=2026-09-01T00:00:00Z&to=2026-10-01T00:00:00Z"
```

```json
{ "averagePrice": 605.12345679 }
```

The arithmetic mean of all stored readings in `[from, to)`, rounded to 8 digits (half up).
Each reading is itself Binance's 5-minute average price, so this is an average of averages, not a volume-weighted price.
It is computed in PostgreSQL over `NUMERIC`, so no precision is lost to `double`.

### 3. Readings for a period, paged

```bash
curl "http://localhost:8080/api/v1/prices?from=2026-09-01T00:00:00Z&to=2026-10-01T00:00:00Z&page=0&size=20"
```

```json
{
  "items": [
    { "symbol": "BNBUSDT", "price": 600.00000000, "fetchedAt": "2026-09-01T00:00:00Z" }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 135,
  "hasNext": true
}
```

Readings are sorted from oldest to newest. `page` starts at 0 (default 0); `size` is 1–100 (default 20).

### 4. Trend for a period

```bash
curl "http://localhost:8080/api/v1/prices/trend?from=2026-09-01T00:00:00Z&to=2026-10-01T00:00:00Z"
```

```json
{ "symbol": "BNBUSDT", "start_date": "2026-09-01T00:00:00Z", "end_date": "2026-10-01T00:00:00Z", "trend": "UPWARD" }
```

`trend` is one of `UPWARD`, `DOWNWARD`, `FLAT`. `start_date` and `end_date` echo the requested range.

How it is calculated:

1. Take every reading in `[from, to)` and fit a straight line through them with least-squares linear regression
   (x = reading time, y = price). Using all readings means one spike at the start or end cannot decide the trend,
   and using real timestamps means gaps in polling do not distort it.
2. Take the line's change between the earliest and the latest reading, in percent of the mean price.
3. If that change is above `TREND_FLAT_THRESHOLD_PERCENT` the trend is `UPWARD`, below minus the threshold it is
   `DOWNWARD`, otherwise `FLAT` (the boundary counts as `FLAT`). A single reading has no change, so it is `FLAT`.

The calculation uses exact `BigDecimal` arithmetic and is rearranged so it needs no division and no rounding.

### Errors

| Status | When |
|---|---|
| `400 Bad Request` | `from` or `to` is missing or not a valid instant (e.g. `2026-09-01` without time and `Z`), `from` is not before `to`, `page < 0`, or `size` is outside 1–100 |
| `404 Not Found` | No readings saved yet (latest), or no readings in the range (average, trend) |

An empty range in the paged list is not an error: it returns `items: []` and `totalElements: 0`.

Errors use the standard problem-details format (`application/problem+json`, RFC 9457):

```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "'from' (2026-09-02T00:00:00Z) must be before 'to' (2026-09-01T00:00:00Z)",
  "instance": "/api/v1/prices/trend"
}
```

## Polling and failure handling

- The scheduler requests the average price for `BINANCE_SYMBOL` and saves one reading, then waits
  `BINANCE_POLL_INTERVAL` before the next run (fixed delay, so runs never overlap even if Binance is slow).
- `fetchedAt` is the time the reading was received, in UTC, truncated to whole seconds.
- A failed call (timeout, network error, HTTP 4xx/5xx, invalid body) is logged as one warning line with the reason
  and that run is skipped; nothing is written. Any other error (e.g. the database is down) is logged as an error
  with its stack trace. The schedule keeps going and the next run tries again. Examples:

  ```
  WARN  Binance poll failed, will retry on the next run: Binance returned HTTP 429 for symbol BNBUSDT: {"code":-1003,"msg":"Too many requests."}
  WARN  Binance poll failed, will retry on the next run: Failed to call Binance for symbol BNBUSDT: SocketTimeoutException: Read timed out
  ```
- **Rate limits:** `avgPrice` costs 2 request-weight units out of Binance's 6000 per minute; polling every 30 seconds uses 4.
  On HTTP 429 (too many requests) or 418 (IP banned after ignoring 429s) the service does not retry immediately,
  it waits for the next scheduled run.
- **No duplicates:** Binance returns the same `closeTime` when there were no new trades since the previous poll.
  The insert is `INSERT ... ON CONFLICT (symbol, binance_close_time) DO NOTHING`, backed by a unique constraint,
  so a repeated reading is skipped atomically, even if two inserts race.

## Tests

```bash
./mvnw verify
```

Docker must be running: the integration tests start PostgreSQL with Testcontainers.

| Test | Type | What it checks |
|---|---|---|
| `TrendCalculatorTest` | unit | Regression trend: threshold boundaries, spikes, noise, polling gaps, edge cases, one month of data |
| `PriceServiceTest` | unit (mocked repository) | Range validation, rounding, page mapping, not-found cases |
| `PriceControllerTest` | web slice (`@WebMvcTest`, mocked service) | URLs, parameter parsing and defaults, JSON format, 400/404 mapping |
| `PriceApiIntegrationTest` | integration (Testcontainers, nothing mocked) | All four endpoints from HTTP to PostgreSQL and back |
| `BinanceClientTest` | integration (WireMock) | Parsing, HTTP 400/418/429/5xx, timeouts, invalid bodies |
| `PriceFetchServiceTest` | unit | Saves the reading with time truncated to seconds, reports duplicates, saves nothing on failure |
| `PricePollingSchedulerTest` | unit | A Binance or database failure never escapes a run; the next run still happens |
| `PricePollingIntegrationTest` | integration (WireMock + Testcontainers) | The real schedule: Binance answers 503, 429, then the same reading repeatedly; polling continues and the reading is stored once |
| `PriceSnapshotRepositoryTest` | integration (Testcontainers) | Real SQL: half-open ranges, symbol filter, exact `BigDecimal` average, ordering, paging, insert that skips duplicates |
| `BinancePriceServiceApplicationTests` | integration (Testcontainers) | Application context starts, Liquibase schema matches the entities |

GitHub Actions runs `./mvnw -B verify` on every pull request to `main` and every push to `main`.

## Project structure

```
src/main/java/com/senla/binancepriceservice
├── client       BinanceClient: calls Binance, turns HTTP/network failures into BinanceClientException
├── config       @ConfigurationProperties records, RestClient, Clock and scheduling configuration
├── controller   PriceController (REST API) and ApiExceptionHandler (errors → problem details)
├── dto          REST responses (*Response) and the Binance response (Binance*)
├── entity       PriceSnapshot, one stored reading
├── exception    Application exceptions
├── repository   Spring Data repository and the PricePoint projection
├── scheduler    PricePollingScheduler: polls Binance on a fixed delay
└── service      PriceService (read use cases), TrendCalculator (trend maths), PriceFetchService (fetch + save)
src/main/resources/db/changelog   Liquibase migrations
```
