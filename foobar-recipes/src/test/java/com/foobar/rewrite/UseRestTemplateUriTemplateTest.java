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
}
