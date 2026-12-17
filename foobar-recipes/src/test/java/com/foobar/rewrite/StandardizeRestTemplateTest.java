package com.foobar.rewrite;

import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class StandardizeRestTemplateTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("com.foobar.rewrite.StandardizeRestTemplate")
                .parser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()));
    }

    @Test
    void runsCompositeRecipeEndToEndAndIsIdempotentOnReparse() {
        String expectedAccount = """
                import org.springframework.beans.factory.annotation.Value;
                import org.springframework.boot.web.client.RestTemplateBuilder;
                import org.springframework.stereotype.Component;
                import org.springframework.web.client.RestTemplate;

                @Component
                public class AccountClient {
                    private final RestTemplate restTemplate;
                    private final String baseUrl;

                    public AccountClient(@Value("${wallet.api.base-url}") String baseUrl, RestTemplateBuilder restTemplateBuilder) {
                        this.baseUrl = baseUrl;
                        this.restTemplate = restTemplateBuilder.build();
                    }

                    public String getBalance(String walletId) {
                        return restTemplate.getForObject(baseUrl + "/api/v1/wallets/{walletId}/balance", String.class, walletId);
                    }
                }
                """;

        String expectedWebhook = """
                import org.springframework.http.client.SimpleClientHttpRequestFactory;
                import org.springframework.stereotype.Component;
                import org.springframework.web.client.RestTemplate;

                @Component
                public class WebhookClient {
                    private final RestTemplate restTemplate;
                    private final String baseUrl;

                    public WebhookClient(String baseUrl) {
                        this.baseUrl = baseUrl;
                        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                        this.restTemplate = /*~~(REVIEW[RestTemplate]: Custom RestTemplate(...) constructor bypasses Spring Boot instrumentation; migrate manually using RestTemplateBuilder)~~>*/new RestTemplate(factory);
                    }

                    public String registerWebhook(String walletId, Object body) {
                        return restTemplate.postForObject(baseUrl + "/api/v1/wallets/{walletId}/webhooks", body, String.class, walletId);
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.beans.factory.annotation.Value;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class AccountClient {
                            private final RestTemplate restTemplate = new RestTemplate();
                            private final String baseUrl;

                            public AccountClient(@Value("${wallet.api.base-url}") String baseUrl) {
                                this.baseUrl = baseUrl;
                            }

                            public String getBalance(String walletId) {
                                return restTemplate.getForObject(baseUrl + "/api/v1/wallets/" + walletId + "/balance", String.class);
                            }
                        }
                        """,
                        expectedAccount
                ),
                java(
                        """
                        import org.springframework.http.client.SimpleClientHttpRequestFactory;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class WebhookClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public WebhookClient(String baseUrl) {
                                this.baseUrl = baseUrl;
                                SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                                this.restTemplate = new RestTemplate(factory);
                            }

                            public String registerWebhook(String walletId, Object body) {
                                return restTemplate.postForObject(baseUrl + "/api/v1/wallets/" + walletId + "/webhooks", body, String.class);
                            }
                        }
                        """,
                        expectedWebhook
                )
        );

        // Verify second-pass re-parse idempotency
        rewriteRun(java(expectedAccount), java(expectedWebhook));
    }
}
