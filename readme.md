# Backend dev technical test
We want to offer a new feature to our customers showing similar products to the one they are currently seeing. To do this we agreed with our front-end applications to create a new REST API operation that will provide them the product detail of the similar products for a given one. [Here](./similarProducts.yaml) is the contract we agreed.

We already have an endpoint that provides the product Ids similar for a given one. We also have another endpoint that returns the product detail by product Id. [Here](./existingApis.yaml) is the documentation of the existing APIs.

**Create a Spring boot application that exposes the agreed REST API on port 5000.**

![Diagram](./assets/diagram.jpg "Diagram")

Note that _Test_ and _Mocks_ components are given, you must only implement _yourApp_.

## Testing and Self-evaluation
You can run the same test we will put through your application. You just need to have docker installed.

First of all, you may need to enable file sharing for the `shared` folder on your docker dashboard -> settings -> resources -> file sharing.

Then you can start the mocks and other needed infrastructure with the following command.
```
docker-compose up -d simulado influxdb grafana
```
Check that mocks are working with a sample request to [http://localhost:3001/product/1/similarids](http://localhost:3001/product/1/similarids).

To execute the test run:
```
docker-compose run --rm k6 run scripts/test.js
```
Browse [http://localhost:3000/d/Le2Ku9NMk/k6-performance-test](http://localhost:3000/d/Le2Ku9NMk/k6-performance-test) to view the results.

## Evaluation
The following topics will be considered:
- Code clarity and maintainability
- Performance
- Resilience

---

## Solution Overview & Runbook (`yourApp`)

### Architecture
The service follows a pragmatic **Hexagonal Architecture (Ports & Adapters)** on **Spring Boot 3.4 + Java 21**:

```text
com.backenddevtest.similarproducts
├── domain/                     # Pure Java core (ProductDetail record, ProductNotFoundException, ports)
├── application/                # SimilarProductsService (parallel fan-out, ordered deduplication, partial degradation)
└── infrastructure/
    ├── inbound/rest/           # SimilarProductsController, DTOs, GlobalExceptionHandler
    ├── outbound/http/          # HttpProductCatalogAdapter (pooled Apache HttpClient 5, defensive mapping)
    ├── outbound/cache/         # ResilientProductCatalogAdapter (Caffeine AsyncCache + per-item failure cooldown)
    └── config/                 # Validated @ConfigurationProperties & bean wiring
```

### Key Technical Decisions & Trade-offs
1. **Virtual Threads + Ordered Parallel Fan-out:** `spring.threads.virtual.enabled=true` combined with a dedicated `Executors.newVirtualThreadPerTaskExecutor()` inside `SimilarProductsService` fetches all similar product details concurrently without bottlenecking on `ForkJoinPool.commonPool`, reassembling results in exact upstream similarity order.
2. **Pooled HTTP Client & Strict Timeouts:** `RestClient` is backed by **Apache HttpClient 5** (`PoolConcurrencyPolicy.LAX`, `maxConnTotal = maxConnPerRoute = 600`, `connect-timeout = 1s`, `read-timeout = 2.5s`, automatic retries disabled). Upstream endpoints stalling for `5s` (`/product/1000`) or `50s` (`/product/10000`) are cut off predictably without retry amplification.
3. **Resilient Partial Degradation vs. Root `404`:**
   - Missing root product (`/product/{id}/similarids` -> `404`) propagates `ProductNotFoundException` -> HTTP `404 Not Found`.
   - Missing (`404`), failing (`5xx`), malformed, or timed-out child products are omitted gracefully so healthy recommendations are still returned with HTTP `200 OK`.
   - Boundary deserialization accepts both numeric JSON IDs (`[2,3,4]` returned by `simulado`) and string IDs (`["1","2","3"]` in `existingApis.yaml`).
4. **Stampede-Safe Caching & Failure Cooldown:** `ResilientProductCatalogAdapter` uses Caffeine `AsyncCache` (`30s` TTL) to coalesce concurrent cold-cache misses into a single upstream request per product without pinning JDK 21 carrier threads, plus a `5s` per-item failure cooldown that short-circuits repeatedly failing/timing-out products and self-heals automatically. Both can be toggled via environment variables (`CACHE_ENABLED=false`, `FAILURE_COOLDOWN=0s`).

### `k6` Load Test Results (`200 VUs`)
Measured with the provided `shared/k6/test.js` suite against `simulado`:

| Scenario | Endpoint | Requests | HTTP `200` | Avg Latency | p95 Latency | Max Latency |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: |
| **Overall** | All 5 scenarios | **16,400** | **100%** | **133.4 ms** | **123.3 ms** | **2.55 s** |
| `normal` | `/product/1/similar` | 3,999 | 100% | 14.8 ms | 41.5 ms | 177.2 ms |
| `notFound` | `/product/4/similar` | 3,993 | 100% | 11.0 ms | 27.6 ms | 53.0 ms |
| `error` | `/product/5/similar` | 3,998 | 100% | 9.9 ms | 24.6 ms | 51.3 ms |
| `slow` | `/product/2/similar` | 2,198 | 100% | 469.9 ms | 2.52 s | 2.56 s |
| `verySlow` | `/product/3/similar` | 2,199 | 100% | 458.3 ms | 2.50 s | 2.55 s |

*(Global median `p50 = 11.1 ms`, `p90 = 31.4 ms`, `0` failed requests).*

### Runbook

#### Prerequisites
- **Java 21+** (`JAVA_HOME` pointing to a JDK 21+ installation)
- **Docker & Docker Compose**

#### 1. Run Unit & Integration Tests
```bash
./mvnw clean verify
```

#### 2. Start Infrastructure & Application
```bash
docker compose up -d simulado influxdb grafana
./mvnw spring-boot:run
```
*(Note: use `docker-compose` or `docker compose` depending on your Docker installation. The service listens on `http://localhost:5000` and exposes `/actuator/health`).*

#### 3. Execute the `k6` Load Test
```bash
docker compose run --rm k6 run scripts/test.js
```

#### Optional Environment Variables
| Variable | Default | Description |
| :--- | :--- | :--- |
| `SERVER_PORT` | `5000` | HTTP server port |
| `UPSTREAM_BASE_URL` | `http://localhost:3001` | Upstream catalog base URL |
| `CACHE_ENABLED` | `true` | Enable/disable positive Caffeine cache (`30s` TTL) |
| `FAILURE_COOLDOWN` | `5s` | Per-item fast-fail cooldown after upstream `5xx`/timeout (`0s` to disable) |


