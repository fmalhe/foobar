package com.foobar.rewrite;

import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class UseRestTemplateUriTemplateTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new UseRestTemplateUriTemplate())
                .parser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()));
    }

    @Test
    void rewritesConcatenationAcrossHttpMethodsAndQueryParams() {
        rewriteRun(
                java(
                        """
                        import org.springframework.web.client.RestTemplate;

                        public class ConcatClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public ConcatClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getBalance(String walletId) {
                                return restTemplate.getForObject(baseUrl + "/api/v1/wallets/" + walletId + "/balance", String.class);
                            }

                            public String listTransactions(String walletId, String currency, int limit) {
                                return restTemplate.getForEntity(
                                        baseUrl + "/api/v1/wallets/" + walletId + "/transactions?currency=" + currency + "&limit=" + limit,
                                        String.class
                                ).getBody();
                            }

                            public String createHold(String walletId, Object req) {
                                return restTemplate.postForObject(baseUrl + "/api/v1/wallets/" + walletId + "/holds", req, String.class);
                            }

                            public void releaseHold(String walletId, String holdId) {
                                restTemplate.delete(baseUrl + "/api/v1/wallets/" + walletId + "/holds/" + holdId);
                            }
                        }
                        """,
                        """
                        import org.springframework.web.client.RestTemplate;

                        public class ConcatClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public ConcatClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getBalance(String walletId) {
                                return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/balance", String.class, walletId);
                            }

                            public String listTransactions(String walletId, String currency, int limit) {
                                return restTemplate.getForEntity(
                                        baseUrl + "/api/v1/wallets/{walletId}/transactions?currency={currency}&limit={limit}",
                                        String.class, walletId, currency, limit
                                ).getBody();
                            }

                            public String createHold(String walletId, Object req) {
                                return restTemplate.postForObject(baseUrl + "/api/v1/wallets/{walletId}/holds", req, String.class, walletId);
                            }

                            public void releaseHold(String walletId, String holdId) {
                                restTemplate.delete(baseUrl + "/api/v1/wallets/{walletId}/holds/{holdId}", walletId, holdId);
                            }
                        }
                        """
                )
        );
    }

    @Test
    void rewritesStringFormatAndFormattedAcrossPutAndExchange() {
        rewriteRun(
                java(
                        """
                        import org.springframework.http.HttpEntity;
                        import org.springframework.http.HttpMethod;
                        import org.springframework.web.client.RestTemplate;

                        public class FormatClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public FormatClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getTransfer(String walletId, String transferId) {
                                return restTemplate.getForObject(
                                        String.format("%s/api/v1/wallets/%s/transfers/%s", baseUrl, walletId, transferId),
                                        String.class
                                );
                            }

                            public void updateNote(String walletId, String transferId, String channel, Object req) {
                                restTemplate.put(
                                        "%s/api/v1/wallets/%s/transfers/%s/note?channel=%s".formatted(baseUrl, walletId, transferId, channel),
                                        req
                                );
                            }

                            public String payout(String walletId, String beneficiaryId, String priority, Object req) {
                                return restTemplate.exchange(
                                        String.format("%s/api/v1/wallets/%s/beneficiaries/%s/payouts?priority=%s", baseUrl, walletId, beneficiaryId, priority),
                                        HttpMethod.POST,
                                        new HttpEntity<>(req),
                                        String.class
                                ).getBody();
                            }
                        }
                        """,
                        """
                        import org.springframework.http.HttpEntity;
                        import org.springframework.http.HttpMethod;
                        import org.springframework.web.client.RestTemplate;

                        public class FormatClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public FormatClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getTransfer(String walletId, String transferId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/{walletId}/transfers/{transferId}",
                                        String.class, walletId, transferId
                                );
                            }

                            public void updateNote(String walletId, String transferId, String channel, Object req) {
                                restTemplate.put(
                                        baseUrl + "/api/v1/wallets/{walletId}/transfers/{transferId}/note?channel={channel}",
                                        req, walletId, transferId, channel
                                );
                            }

                            public String payout(String walletId, String beneficiaryId, String priority, Object req) {
                                return restTemplate.exchange(
                                        baseUrl + "/api/v1/wallets/{walletId}/beneficiaries/{beneficiaryId}/payouts?priority={priority}",
                                        HttpMethod.POST,
                                        new HttpEntity<>(req),
                                        String.class, walletId, beneficiaryId, priority
                                ).getBody();
                            }
                        }
                        """
                )
        );
    }

    @Test
    void rewritesSimpleUriComponentsBuilderAndLocalConcatAndRemovesUnusedImport() {
        rewriteRun(
                java(
                        """
                        import org.springframework.web.client.RestTemplate;
                        import org.springframework.web.util.UriComponentsBuilder;

                        public class StatementClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public StatementClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getMonthly(String walletId, String month, String label) {
                                String url = UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets/{walletId}/statements")
                                        .queryParam("month", month)
                                        .queryParam("label", label)
                                        .buildAndExpand(walletId)
                                        .toUriString();
                                return restTemplate.getForObject(url, String.class);
                            }

                            public String exportStatement(String walletId, String format, Object req) {
                                String url = baseUrl + "/api/v1/wallets/" + walletId + "/statements/export?format=" + format;
                                return restTemplate.postForEntity(url, req, String.class).getBody();
                            }
                        }
                        """,
                        """
                        import org.springframework.web.client.RestTemplate;

                        public class StatementClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public StatementClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getMonthly(String walletId, String month, String label) {
                                return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/statements?month={month}&label={label}", String.class, walletId, month, label);
                            }

                            public String exportStatement(String walletId, String format, Object req) {
                                return restTemplate.postForEntity(baseUrl + "/api/v1/wallets/{walletId}/statements/export?format={format}", req, String.class, walletId, format).getBody();
                            }
                        }
                        """
                )
        );
    }

    @Test
    void leavesCompliantUriTemplatesUntouched() {
        rewriteRun(
                java(
                        """
                        import java.util.Map;
                        import org.springframework.web.client.RestTemplate;

                        public class CompliantClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public CompliantClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String getKyc(String walletId) {
                                return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/kyc", String.class, walletId);
                            }

                            public String checkLimit(String walletId, String currency) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/{walletId}/limits?currency={currency}",
                                        String.class,
                                        Map.of("walletId", walletId, "currency", currency)
                                );
                            }
                        }
                        """
                )
        );
    }

    @Test
    void flagsUnsafePatternsAndIsIdempotentOnReparse() {
        String expected = """
                import java.net.URI;
                import java.net.URLEncoder;
                import java.nio.charset.StandardCharsets;
                import org.springframework.http.HttpEntity;
                import org.springframework.http.HttpMethod;
                import org.springframework.web.client.RestTemplate;
                import org.springframework.web.util.UriComponentsBuilder;

                public class UnsafeClient {
                    private final RestTemplate restTemplate;
                    private final String baseUrl;

                    public UnsafeClient(RestTemplate restTemplate, String baseUrl) {
                        this.restTemplate = restTemplate;
                        this.baseUrl = baseUrl;
                    }

                    public String searchAudit(String walletId, String query, String status) {
                        UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl)
                                .path("/api/v1/wallets/{walletId}/audit/search")
                                .queryParam("q", query);
                        if (status != null) {
                            builder.queryParam("status", status);
                        }
                        URI uri = builder.buildAndExpand(walletId).encode().toUri();
                        return /*~~(REVIEW[RestTemplate]: Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics (recorded as uri="none"); migrate manually to a String URI template)~~>*/restTemplate.exchange(uri, HttpMethod.GET, HttpEntity.EMPTY, String.class).getBody();
                    }

                    public String paddedSeq(String walletId, int sequence) {
                        return /*~~(REVIEW[RestTemplate]: Unsupported format specifier (%06d) in URL; migrate manually)~~>*/restTemplate.getForObject(
                                String.format("%s/api/v1/wallets/%s/audit/%06d", baseUrl, walletId, sequence),
                                String.class
                        );
                    }

                    public String encoded(String walletId) {
                        return /*~~(REVIEW[RestTemplate]: URLEncoder.encode / UriUtils.encode in URL risks double-encoding with URI templates; migrate manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + URLEncoder.encode(walletId, StandardCharsets.UTF_8),
                                String.class
                        );
                    }

                    public String encodedBuilder(String walletId) {
                        return /*~~(REVIEW[RestTemplate]: UriComponentsBuilder uses encode()/conditional/unsupported operations; migrate manually)~~>*/restTemplate.getForObject(
                                UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets/{walletId}/statements")
                                        .encode()
                                        .buildAndExpand(walletId)
                                        .toUriString(),
                                String.class
                        );
                    }

                    public String dynamicSuffix(String walletId, String suffix) {
                        return /*~~(REVIEW[RestTemplate]: Dynamic URL segment is not a standalone path/query value; review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + walletId + suffix,
                                String.class
                        );
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import java.net.URI;
                        import java.net.URLEncoder;
                        import java.nio.charset.StandardCharsets;
                        import org.springframework.http.HttpEntity;
                        import org.springframework.http.HttpMethod;
                        import org.springframework.web.client.RestTemplate;
                        import org.springframework.web.util.UriComponentsBuilder;

                        public class UnsafeClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public UnsafeClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String searchAudit(String walletId, String query, String status) {
                                UriComponentsBuilder builder = UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets/{walletId}/audit/search")
                                        .queryParam("q", query);
                                if (status != null) {
                                    builder.queryParam("status", status);
                                }
                                URI uri = builder.buildAndExpand(walletId).encode().toUri();
                                return restTemplate.exchange(uri, HttpMethod.GET, HttpEntity.EMPTY, String.class).getBody();
                            }

                            public String paddedSeq(String walletId, int sequence) {
                                return restTemplate.getForObject(
                                        String.format("%s/api/v1/wallets/%s/audit/%06d", baseUrl, walletId, sequence),
                                        String.class
                                );
                            }

                            public String encoded(String walletId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + URLEncoder.encode(walletId, StandardCharsets.UTF_8),
                                        String.class
                                );
                            }

                            public String encodedBuilder(String walletId) {
                                return restTemplate.getForObject(
                                        UriComponentsBuilder.fromUriString(baseUrl)
                                                .path("/api/v1/wallets/{walletId}/statements")
                                                .encode()
                                                .buildAndExpand(walletId)
                                                .toUriString(),
                                        String.class
                                );
                            }

                            public String dynamicSuffix(String walletId, String suffix) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + walletId + suffix,
                                        String.class
                                );
                            }
                        }
                        """,
                        expected
                )
        );

        // Verify on-disk re-parse idempotency
        rewriteRun(java(expected));
    }

    @Test
    void coversOverloadMatrixForExecuteExchangeAndRequestEntity() {
        String expected = """
                import org.springframework.core.ParameterizedTypeReference;
                import org.springframework.http.HttpEntity;
                import org.springframework.http.HttpMethod;
                import org.springframework.http.RequestEntity;
                import org.springframework.web.client.RestTemplate;

                import java.net.URI;
                import java.util.List;

                public class OverloadMatrixClient {
                    private final RestTemplate restTemplate;
                    private final String baseUrl;

                    public OverloadMatrixClient(RestTemplate restTemplate, String baseUrl) {
                        this.restTemplate = restTemplate;
                        this.baseUrl = baseUrl;
                    }

                    public String executeCall(String walletId) {
                        return restTemplate.execute(
                                baseUrl + "/api/v1/wallets/{walletId}/execute",
                                HttpMethod.POST,
                                req -> {},
                                res -> "ok", walletId
                        );
                    }

                    public List<String> exchangeParameterized(String walletId) {
                        return restTemplate.exchange(
                                baseUrl + "/api/v1/wallets/{walletId}/items",
                                HttpMethod.GET,
                                HttpEntity.EMPTY,
                                new ParameterizedTypeReference<List<String>>() {}, walletId
                        ).getBody();
                    }

                    public String exchangeRequestEntity(String walletId) {
                        RequestEntity<Void> req = RequestEntity.get(URI.create(baseUrl + "/api/v1/wallets/" + walletId)).build();
                        return /*~~(REVIEW[RestTemplate]: Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics (recorded as uri="none"); migrate manually to a String URI template)~~>*/restTemplate.exchange(req, String.class).getBody();
                    }

                    public URI postLocation(String walletId, Object body) {
                        return restTemplate.postForLocation(baseUrl + "/api/v1/wallets/{walletId}/events", body, walletId);
                    }

                    public Object headHeaders(String walletId) {
                        return restTemplate.headForHeaders(baseUrl + "/api/v1/wallets/{walletId}", walletId);
                    }

                    public Object optionsAllow(String walletId) {
                        return restTemplate.optionsForAllow(baseUrl + "/api/v1/wallets/{walletId}", walletId);
                    }

                    public String patchObject(String walletId, Object body) {
                        return restTemplate.patchForObject(baseUrl + "/api/v1/wallets/{walletId}", body, String.class, walletId);
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.core.ParameterizedTypeReference;
                        import org.springframework.http.HttpEntity;
                        import org.springframework.http.HttpMethod;
                        import org.springframework.http.RequestEntity;
                        import org.springframework.web.client.RestTemplate;

                        import java.net.URI;
                        import java.util.List;

                        public class OverloadMatrixClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public OverloadMatrixClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String executeCall(String walletId) {
                                return restTemplate.execute(
                                        baseUrl + "/api/v1/wallets/" + walletId + "/execute",
                                        HttpMethod.POST,
                                        req -> {},
                                        res -> "ok"
                                );
                            }

                            public List<String> exchangeParameterized(String walletId) {
                                return restTemplate.exchange(
                                        baseUrl + "/api/v1/wallets/" + walletId + "/items",
                                        HttpMethod.GET,
                                        HttpEntity.EMPTY,
                                        new ParameterizedTypeReference<List<String>>() {}
                                ).getBody();
                            }

                            public String exchangeRequestEntity(String walletId) {
                                RequestEntity<Void> req = RequestEntity.get(URI.create(baseUrl + "/api/v1/wallets/" + walletId)).build();
                                return restTemplate.exchange(req, String.class).getBody();
                            }

                            public URI postLocation(String walletId, Object body) {
                                return restTemplate.postForLocation(baseUrl + "/api/v1/wallets/" + walletId + "/events", body);
                            }

                            public Object headHeaders(String walletId) {
                                return restTemplate.headForHeaders(baseUrl + "/api/v1/wallets/" + walletId);
                            }

                            public Object optionsAllow(String walletId) {
                                return restTemplate.optionsForAllow(baseUrl + "/api/v1/wallets/" + walletId);
                            }

                            public String patchObject(String walletId, Object body) {
                                return restTemplate.patchForObject(baseUrl + "/api/v1/wallets/" + walletId, body, String.class);
                            }
                        }
                        """,
                        expected
                )
        );

        rewriteRun(java(expected));
    }

    @Test
    void coversEdgeCasesForRepeatedQueryKeysNestedParensExternalFieldAndUnsafeFragmentsOrCollections() {
        String expected = """
                import org.springframework.web.client.RestTemplate;
                import org.springframework.web.util.UriComponentsBuilder;

                import java.util.List;

                public class EdgeCaseClient {
                    private final RestTemplate restTemplate;
                    private final String baseUrl;
                    private final String defaultWalletId;

                    public EdgeCaseClient(RestTemplate restTemplate, String baseUrl, String defaultWalletId) {
                        this.restTemplate = restTemplate;
                        this.baseUrl = baseUrl;
                        this.defaultWalletId = defaultWalletId;
                    }

                    public String nestedParens(String walletId) {
                        return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/balance", String.class, walletId);
                    }

                    public String repeatedQueryKeys(String walletId, String tag1, String tag2) {
                        return restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/{walletId}/tx?tag={tag}&tag={tag2}",
                                String.class, walletId, tag1, tag2
                        );
                    }

                    public String externalField( ) {
                        return restTemplate.getForObject(
                                this.baseUrl + "/api/v1/wallets/{defaultWalletId}/balance",
                                String.class, this.defaultWalletId
                        );
                    }

                    public String withFragment(String walletId) {
                        return /*~~(REVIEW[RestTemplate]: UriComponentsBuilder uses encode()/conditional/unsupported operations; migrate manually)~~>*/restTemplate.getForObject(
                                UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets/{walletId}")
                                        .fragment("section")
                                        .buildAndExpand(walletId)
                                        .toUriString(),
                                String.class
                        );
                    }

                    public String withCollectionQueryParam(String walletId, List<String> tags) {
                        return /*~~(REVIEW[RestTemplate]: UriComponentsBuilder queryParam uses Collection/array/encoder; migrate manually)~~>*/restTemplate.getForObject(
                                UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets/{walletId}")
                                        .queryParam("tag", tags)
                                        .buildAndExpand(walletId)
                                        .toUriString(),
                                String.class
                        );
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.web.client.RestTemplate;
                        import org.springframework.web.util.UriComponentsBuilder;

                        import java.util.List;

                        public class EdgeCaseClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;
                            private final String defaultWalletId;

                            public EdgeCaseClient(RestTemplate restTemplate, String baseUrl, String defaultWalletId) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                                this.defaultWalletId = defaultWalletId;
                            }

                            public String nestedParens(String walletId) {
                                return restTemplate.getForObject(((baseUrl) + "/api/v1/wallets/" + (walletId) + "/balance"), String.class);
                            }

                            public String repeatedQueryKeys(String walletId, String tag1, String tag2) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + walletId + "/tx?tag=" + tag1 + "&tag=" + tag2,
                                        String.class
                                );
                            }

                            public String externalField( ) {
                                return restTemplate.getForObject(
                                        this.baseUrl + "/api/v1/wallets/" + this.defaultWalletId + "/balance",
                                        String.class
                                );
                            }

                            public String withFragment(String walletId) {
                                return restTemplate.getForObject(
                                        UriComponentsBuilder.fromUriString(baseUrl)
                                                .path("/api/v1/wallets/{walletId}")
                                                .fragment("section")
                                                .buildAndExpand(walletId)
                                                .toUriString(),
                                        String.class
                                );
                            }

                            public String withCollectionQueryParam(String walletId, List<String> tags) {
                                return restTemplate.getForObject(
                                        UriComponentsBuilder.fromUriString(baseUrl)
                                                .path("/api/v1/wallets/{walletId}")
                                                .queryParam("tag", tags)
                                                .buildAndExpand(walletId)
                                                .toUriString(),
                                        String.class
                                );
                            }
                        }
                        """,
                        expected
                )
        );

        rewriteRun(java(expected));
    }

    @Test
    void rewritesBaseUrlPlusFormatAndFromHttpUrl() {
        rewriteRun(
                java(
                        """
                        import org.springframework.web.client.RestTemplate;
                        import org.springframework.web.util.UriComponentsBuilder;

                        public class ExtendedAutoFixClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public ExtendedAutoFixClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String basePlusFormatted(String walletId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/%s/balance".formatted(walletId),
                                        String.class
                                );
                            }

                            public String basePlusStringFormat(String walletId, String holdId) {
                                return restTemplate.getForObject(
                                        baseUrl + String.format("/api/v1/wallets/%s/holds/%s", walletId, holdId),
                                        String.class
                                );
                            }

                            @SuppressWarnings("deprecation")
                            public String fromHttpUrlChain(String walletId, String currency) {
                                String url = UriComponentsBuilder.fromHttpUrl(baseUrl)
                                        .path("/api/v1/wallets/{walletId}")
                                        .queryParam("currency", currency)
                                        .buildAndExpand(walletId)
                                        .toUriString();
                                return restTemplate.getForObject(url, String.class);
                            }
                        }
                        """,
                        """
                        import org.springframework.web.client.RestTemplate;

                        public class ExtendedAutoFixClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public ExtendedAutoFixClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String basePlusFormatted(String walletId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/{walletId}/balance",
                                        String.class, walletId
                                );
                            }

                            public String basePlusStringFormat(String walletId, String holdId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/{walletId}/holds/{holdId}",
                                        String.class, walletId, holdId
                                );
                            }

                            @SuppressWarnings("deprecation")
                            public String fromHttpUrlChain(String walletId, String currency) {
                                return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}?currency={currency}", String.class, walletId, currency);
                            }
                        }
                        """
                )
        );
    }

    @Test
    void coversAdditionalUnsafeAndOverloadEdgeCases() {
        String expected = """
                import org.springframework.core.ParameterizedTypeReference;
                import org.springframework.http.HttpMethod;
                import org.springframework.http.RequestEntity;
                import org.springframework.web.client.RestTemplate;
                import org.springframework.web.util.UriComponentsBuilder;

                import java.net.URI;
                import java.util.List;
                import java.util.Locale;
                import java.util.Map;

                public class AdditionalUnsafeClient {
                    private final RestTemplate restTemplate;
                    private final String baseUrl;

                    public AdditionalUnsafeClient(RestTemplate restTemplate, String baseUrl) {
                        this.restTemplate = restTemplate;
                        this.baseUrl = baseUrl;
                    }

                    public String localeFormat(String walletId) {
                        return /*~~(REVIEW[RestTemplate]: String.format(Locale, ...) or non-literal format pattern cannot be safely migrated; review manually)~~>*/restTemplate.getForObject(
                                String.format(Locale.ROOT, "%s/api/v1/wallets/%s", baseUrl, walletId),
                                String.class
                        );
                    }

                    public String concatFragment(String walletId) {
                        return /*~~(REVIEW[RestTemplate]: URL contains fragment ('#'); review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + walletId + "#top",
                                String.class
                        );
                    }

                    public String nullLiteral(String walletId) {
                        return /*~~(REVIEW[RestTemplate]: Null literal in URL has different semantics in URI templates; review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + walletId + "?note=" + null,
                                String.class
                        );
                    }

                    public String singleMapVararg(Map<String, Object> params) {
                        return /*~~(REVIEW[RestTemplate]: Single Map or array argument would bind to the wrong RestTemplate overload; review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + params,
                                String.class
                        );
                    }

                    public String singleArrayVararg(Object[] ids) {
                        return /*~~(REVIEW[RestTemplate]: Single Map or array argument would bind to the wrong RestTemplate overload; review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + ids,
                                String.class
                        );
                    }

                    public String ternaryOptionalParam(String walletId, boolean active) {
                        return /*~~(REVIEW[RestTemplate]: Conditional (ternary) expression in URL cannot be safely converted to a static URI template; review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + walletId + (active ? "?active=true" : ""),
                                String.class
                        );
                    }

                    public String reusedLocalUrl(String walletId) {
                        String url = baseUrl + "/api/v1/wallets/" + walletId + "/balance";
                        System.out.println(url);
                        return /*~~(REVIEW[RestTemplate]: Local URL variable is reassigned or used multiple times; review manually)~~>*/restTemplate.getForObject(url, String.class);
                    }

                    public String mixedDynamicAndExistingVararg(String walletId, String itemId) {
                        return /*~~(REVIEW[RestTemplate]: RestTemplate call mixes dynamic URL construction with existing URI variables; review manually)~~>*/restTemplate.getForObject(
                                baseUrl + "/api/v1/wallets/" + walletId + "/{itemId}",
                                String.class,
                                itemId
                        );
                    }

                    public String builderWithMapAndEncoded(String walletId) {
                        String url1 = UriComponentsBuilder.fromUriString(baseUrl)
                                .path("/api/v1/wallets/{walletId}")
                                .buildAndExpand(Map.of("walletId", walletId))
                                .toUriString();
                        String url2 = UriComponentsBuilder.fromUriString(baseUrl)
                                .path("/api/v1/wallets")
                                .build(true)
                                .toUriString();
                        return /*~~(REVIEW[RestTemplate]: UriComponentsBuilder.buildAndExpand(Map) is not auto-migrated; review manually)~~>*/restTemplate.getForObject(url1, String.class)
                                + /*~~(REVIEW[RestTemplate]: UriComponentsBuilder uses build(encoded) or unsupported arguments; migrate manually)~~>*/restTemplate.getForObject(url2, String.class);
                    }

                    public List<String> executeUriAndRequestEntityParameterized(URI uri, RequestEntity<Void> req) {
                        /*~~(REVIEW[RestTemplate]: Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics (recorded as uri="none"); migrate manually to a String URI template)~~>*/restTemplate.execute(uri, HttpMethod.GET, r -> {}, res -> null);
                        return /*~~(REVIEW[RestTemplate]: Pre-built URI/RequestEntity bypasses RestTemplate URI template metrics (recorded as uri="none"); migrate manually to a String URI template)~~>*/restTemplate.exchange(req, new ParameterizedTypeReference<List<String>>() {}).getBody();
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.core.ParameterizedTypeReference;
                        import org.springframework.http.HttpMethod;
                        import org.springframework.http.RequestEntity;
                        import org.springframework.web.client.RestTemplate;
                        import org.springframework.web.util.UriComponentsBuilder;

                        import java.net.URI;
                        import java.util.List;
                        import java.util.Locale;
                        import java.util.Map;

                        public class AdditionalUnsafeClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public AdditionalUnsafeClient(RestTemplate restTemplate, String baseUrl) {
                                this.restTemplate = restTemplate;
                                this.baseUrl = baseUrl;
                            }

                            public String localeFormat(String walletId) {
                                return restTemplate.getForObject(
                                        String.format(Locale.ROOT, "%s/api/v1/wallets/%s", baseUrl, walletId),
                                        String.class
                                );
                            }

                            public String concatFragment(String walletId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + walletId + "#top",
                                        String.class
                                );
                            }

                            public String nullLiteral(String walletId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + walletId + "?note=" + null,
                                        String.class
                                );
                            }

                            public String singleMapVararg(Map<String, Object> params) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + params,
                                        String.class
                                );
                            }

                            public String singleArrayVararg(Object[] ids) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + ids,
                                        String.class
                                );
                            }

                            public String ternaryOptionalParam(String walletId, boolean active) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + walletId + (active ? "?active=true" : ""),
                                        String.class
                                );
                            }

                            public String reusedLocalUrl(String walletId) {
                                String url = baseUrl + "/api/v1/wallets/" + walletId + "/balance";
                                System.out.println(url);
                                return restTemplate.getForObject(url, String.class);
                            }

                            public String mixedDynamicAndExistingVararg(String walletId, String itemId) {
                                return restTemplate.getForObject(
                                        baseUrl + "/api/v1/wallets/" + walletId + "/{itemId}",
                                        String.class,
                                        itemId
                                );
                            }

                            public String builderWithMapAndEncoded(String walletId) {
                                String url1 = UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets/{walletId}")
                                        .buildAndExpand(Map.of("walletId", walletId))
                                        .toUriString();
                                String url2 = UriComponentsBuilder.fromUriString(baseUrl)
                                        .path("/api/v1/wallets")
                                        .build(true)
                                        .toUriString();
                                return restTemplate.getForObject(url1, String.class)
                                        + restTemplate.getForObject(url2, String.class);
                            }

                            public List<String> executeUriAndRequestEntityParameterized(URI uri, RequestEntity<Void> req) {
                                restTemplate.execute(uri, HttpMethod.GET, r -> {}, res -> null);
                                return restTemplate.exchange(req, new ParameterizedTypeReference<List<String>>() {}).getBody();
                            }
                        }
                        """,
                        expected
                )
        );

        rewriteRun(java(expected));
    }
}
