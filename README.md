# Foobar — Automated `RestTemplate` Standardisation with OpenRewrite

Standalone Java 21 / Spring Boot 3.5 (`3.5.16`) Maven demo proving that legacy `RestTemplate` usage can be automatically migrated and enforced in CI **without adding any runtime dependencies** to the service.

## Project Structure

```text
foobar/
├── pom.xml                                  # Multi-module aggregator (Java 21)
├── foobar-recipes/                          # Standalone OpenRewrite recipe JAR (build-time only)
│   └── src/main/java/com/foobar/rewrite/
│       ├── UseRestTemplateBuilder.java      # Inject RestTemplateBuilder; flag custom/unsafe ctors
│       ├── UseRestTemplateUriTemplate.java  # Convert dynamic URLs to URI templates; flag unsafe cases
│       └── ReviewMarkers.java               # Idempotent /*~~(REVIEW[RestTemplate]: ...)~~>*/ markers
├── foobar-service/                          # Spring Boot 3.5.16 service (Actuator + Micrometer Prometheus)
│   └── src/main/java/com/foobar/wallet/client/
│       ├── WalletAccountClient.java         # Before: new RestTemplate() + string concatenation
│       ├── WalletTransferClient.java        # Before: String.format() & .formatted() (GET/PUT/exchange)
│       ├── WalletStatementClient.java       # Before: simple UriComponentsBuilder & local concatenation
│       ├── WalletComplianceClient.java      # Already compliant (untouched by recipes)
│       ├── WalletLegacyAuditClient.java     # Unsafe: conditional pre-built URI + %06d formatting
│       └── WalletWebhookClient.java         # Mixed: custom RestTemplate(factory) + URL concatenation
├── metrics/                                 # Captured Prometheus /actuator/prometheus snapshots
├── ci-regression/RegressedWalletClient.java # Fixture introducing a RestTemplate convention violation
├── scripts/verify-ci-regression.sh          # Automated CI dryRun + regression failure demo
└── .github/workflows/ci.yml                 # Enforces tests + rewrite:dryRun -DfailOnDryRunResults=true
```

### Zero Runtime Dependencies

`foobar-recipes` is configured **only** as a `<dependency>` of `rewrite-maven-plugin` in `foobar-service/pom.xml`, never in `<dependencies>`. Verifying runtime dependencies:

```bash
mvn -B -pl foobar-service dependency:tree -Dscope=runtime
```

Only `spring-boot-starter-web`, `spring-boot-starter-actuator`, and `micrometer-registry-prometheus` (plus transitive Spring/Jackson/Micrometer libraries) appear — **zero `org.openrewrite` or `foobar-recipes` artifacts**.

---

## Reproducible Commands

```bash
# 1. Build and test custom OpenRewrite recipes (installs into ~/.m2)
mvn -B -pl foobar-recipes clean install

# 2. Preview changes without modifying source files (generates foobar-service/target/rewrite/rewrite.patch)
mvn -B -pl foobar-service rewrite:dryRun

# 3. Apply recipes in-place
mvn -B -pl foobar-service rewrite:run

# 4. Verify recipe idempotency (second run yields zero diff; dryRun gate exits 0)
mvn -B -pl foobar-service rewrite:run
mvn -B -pl foobar-service rewrite:dryRun -DfailOnDryRunResults=true

# 5. Run WireMock functional/URL-encoding tests + capture Prometheus metrics
mvn -B -pl foobar-service test -Dmetrics.output=../metrics/after-full-migration-prometheus.txt

# 6. Demonstrate CI enforcement catching a deliberate regression
./scripts/verify-ci-regression.sh

# 7. Inspect migration stages via Git tags / branches
git checkout step-1-before-migration   # Baseline: 45/70 metrics recorded, 33 series, uri="none"
git checkout step-2-after-openrewrite  # Post-OpenRewrite: 65/70 recorded, 17 series, 3 REVIEW markers
git checkout step-3-after-manual-review # Fully migrated: 70/70 recorded, 15 bounded series
git checkout demo/ci-regression        # Branch where rewrite:dryRun -DfailOnDryRunResults=true FAILS
git checkout main
```

---

## Before & After Examples

### 1. Auto-Migrated: `WalletAccountClient` (missing instrumentation + concatenation)

**Before (`step-1-before-migration`)**:
```java
@Component
public class WalletAccountClient {

    private final RestTemplate restTemplate = new RestTemplate();
    private final String baseUrl;

    public WalletAccountClient(@Value("${wallet.api.base-url}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public TransactionPage listTransactions(String walletId, String currency, int limit) {
        return restTemplate.getForEntity(
                baseUrl + "/api/v1/wallets/" + walletId + "/transactions?currency=" + currency + "&limit=" + limit,
                TransactionPage.class
        ).getBody();
    }
}
```

**After OpenRewrite (`step-2-after-openrewrite`)**:
```java
@Component
public class WalletAccountClient {

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public WalletAccountClient(@Value("${wallet.api.base-url}") String baseUrl, RestTemplateBuilder restTemplateBuilder) {
        this.baseUrl = baseUrl;
        this.restTemplate = restTemplateBuilder.build();
    }

    public TransactionPage listTransactions(String walletId, String currency, int limit) {
        return restTemplate.getForEntity(
                baseUrl + "/api/v1/wallets/{walletId}/transactions?currency={currency}&limit={limit}",
                TransactionPage.class, walletId, currency, limit
        ).getBody();
    }
}
```

### 2. Auto-Migrated: `WalletStatementClient` (`UriComponentsBuilder` + unused import cleanup)

**Before**:
```java
String url = UriComponentsBuilder.fromUriString(baseUrl)
        .path("/api/v1/wallets/{walletId}/statements")
        .queryParam("month", month)
        .queryParam("label", label)
        .buildAndExpand(walletId)
        .toUriString();
return restTemplate.getForObject(url, StatementSummary.class);
```

**After OpenRewrite**:
```java
return restTemplate.getForObject(
        baseUrl + "/api/v1/wallets/{walletId}/statements?month={month}&label={label}",
        StatementSummary.class, walletId, month, label);
```

### 3. Flagged & Manually Resolved: `WalletLegacyAuditClient` & `WalletWebhookClient`

Unsafe cases are marked with idempotent `/*~~(REVIEW[RestTemplate]: ...)~~>*/` markers instead of risking semantic changes:

**After OpenRewrite (`step-2-after-openrewrite`)**:
```java
// WalletWebhookClient.java (URL concatenation auto-fixed; custom ctor flagged)
this.restTemplate = /*~~(REVIEW[RestTemplate]: Custom RestTemplate(...) constructor bypasses Spring Boot instrumentation; migrate manually using RestTemplateBuilder)~~>*/new RestTemplate(factory);

// WalletLegacyAuditClient.java (pre-built URI and %06d zero-padding flagged)
return /*~~(REVIEW[RestTemplate]: Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics (recorded as uri="none"); migrate manually to a String URI template)~~>*/restTemplate.exchange(uri, HttpMethod.GET, HttpEntity.EMPTY, AuditSearchResult.class).getBody();
return /*~~(REVIEW[RestTemplate]: Unsupported format specifier (%06d) in URL; migrate manually)~~>*/restTemplate.getForObject(
        String.format("%s/api/v1/wallets/%s/audit/%06d", baseUrl, walletId, sequenceNumber),
        ExternalAuditRef.class
);
```

**After Manual Review (`step-3-after-manual-review`)**:
```java
// WalletWebhookClient.java — preserves custom timeouts while gaining Micrometer metrics
this.restTemplate = restTemplateBuilder.requestFactory(() -> factory).build();

// WalletLegacyAuditClient.java — explicit template branching & preserved %06d padding
String paddedSequence = "%06d".formatted(sequenceNumber);
return restTemplate.getForObject(
        baseUrl + "/api/v1/wallets/{walletId}/audit/{sequence}",
        ExternalAuditRef.class, walletId, paddedSequence);
```

---

## Prometheus Metrics & Cardinality Comparison

Measured via `PrometheusMetricsCaptureTest` hitting WireMock across 5 wallets × 14 endpoints (**70 outbound HTTP requests**), scraping `/actuator/prometheus` `http_client_requests_seconds_count`:

| Stage | WireMock Calls | Recorded Metrics | Missing Calls | Distinct `uri` Series | `uri="none"` Series | Snapshot File |
|---|---:|---:|---:|---:|---:|---|
| **Stage 1: Before migration** | 70 | 45 | 25 (`Account` + `Webhook`) | 33 | 1 (5 calls) | [before-prometheus.txt](metrics/before-prometheus.txt) |
| **Stage 2: After OpenRewrite** | 70 | 65 | 5 (`Webhook`) | 17 | 1 (5 calls) | [after-openrewrite-prometheus.txt](metrics/after-openrewrite-prometheus.txt) |
| **Stage 3: After manual review (Batch 1, 5 wallets)** | 70 | 70 | 0 | 15 | 0 | [after-full-migration-prometheus.txt](metrics/after-full-migration-prometheus.txt) |
| **Stage 3: Batch 2 (10 distinct wallets total)** | 140 | 140 | 0 | **15 (+0)** | 0 | Verified in `PrometheusMetricsCaptureTest` |
| *Projected at N = 1,000 distinct wallets* | 14,000 | 9,000 → 14,000 | 5,000 → 0 | **6,003** → **15** | 1 → 0 | `O(N)` vs `O(1)` |

*(Why 15 series for 14 endpoints? `WalletLegacyAuditClient.searchAuditEvents` splits intentionally into `?q={q}` and `?q={q}&status={status}` based on optional `status`.)*

---

## Verification Summary

- **Functional & URL-Encoding Equivalence**: `WalletClientsFunctionalTest` remains **100% unchanged** across Stage 1, Stage 2, and Stage 3, asserting exact WireMock wire URLs including spaces (`wallet%20eu`, `Q4%20summary%20caf%C3%A9`, `mobile%20app`, `wire%20transfer`), UTF-8 (`w-caf%C3%A9`), zero-padded sequences (`000042`), and optional query parameters.
- **Recipe Idempotency**: Verified both in unit tests (two-pass `RewriteTest` including re-parsing marked comments from source text) and via CLI (`mvn -pl foobar-service rewrite:run` twice + `rewrite:dryRun -DfailOnDryRunResults=true` exiting `0`).
- **CI Regression Gate**: `.github/workflows/ci.yml` and `./scripts/verify-ci-regression.sh` enforce `mvn -B -pl foobar-service rewrite:dryRun -DfailOnDryRunResults=true`, failing the build if a developer reintroduces `new RestTemplate()` or unparameterized URL construction.

---

## Limitations & Deliberate Non-Goals

The custom recipes intentionally **flag rather than rewrite** patterns where naive automation risks changing runtime semantics or breaking builds:

1. **Custom `RestTemplate(...)` constructors** (e.g. `new RestTemplate(factory)`): Converting automatically could drop custom request factories, timeouts, or interceptors.
2. **Non-Spring classes, static fields, multi-constructor classes, and post-instantiation mutations**: Constructor injection cannot be safely inferred without changing callers.
3. **Pre-built `URI` / `RequestEntity` arguments**: Often built conditionally or with custom encoding; flagged due to `uri="none"` metrics loss.
4. **`URLEncoder.encode(...)` / `UriUtils.encode*(...)` / `.encode()`**: Converting to `{var}` URI templates would cause double percent-encoding.
5. **Non-trivial `String.format` specifiers** (`%06d`, `%.2f`, `Locale`, positional `%1$s`): `{var}` does not preserve formatting rules.
6. **Dynamic path/query suffixes** (`"/wallets/" + id + suffix`) or **conditional / multi-value `UriComponentsBuilder` chains** (`.queryParamIfPresent`, `.queryParams`, `Collection`/`Map` values) or **reused local URL variables**.
