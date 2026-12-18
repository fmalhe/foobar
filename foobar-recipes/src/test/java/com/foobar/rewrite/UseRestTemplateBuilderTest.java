package com.foobar.rewrite;

import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class UseRestTemplateBuilderTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new UseRestTemplateBuilder())
                .parser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()));
    }

    @Test
    void replacesFieldInitializerAndCreatesConstructor() {
        rewriteRun(
                java(
                        """
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class SimpleWalletClient {
                            private final RestTemplate restTemplate = new RestTemplate();

                            public String ping() {
                                return restTemplate.getForObject("/health", String.class);
                            }
                        }
                        """,
                        """
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class SimpleWalletClient {
                            private final RestTemplate restTemplate;

                            public SimpleWalletClient(RestTemplateBuilder restTemplateBuilder) {
                                this.restTemplate = restTemplateBuilder.build();
                            }

                            public String ping() {
                                return restTemplate.getForObject("/health", String.class);
                            }
                        }
                        """
                )
        );
    }

    @Test
    void preservesExistingConstructorParameterAnnotations() {
        rewriteRun(
                java(
                        """
                        import org.springframework.beans.factory.annotation.Value;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class WalletAccountClient {
                            private final RestTemplate restTemplate = new RestTemplate();
                            private final String baseUrl;

                            public WalletAccountClient(@Value("${wallet.api.base-url}") String baseUrl) {
                                this.baseUrl = baseUrl;
                            }
                        }
                        """,
                        """
                        import org.springframework.beans.factory.annotation.Value;
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class WalletAccountClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public WalletAccountClient(@Value("${wallet.api.base-url}") String baseUrl, RestTemplateBuilder restTemplateBuilder) {
                                this.baseUrl = baseUrl;
                                this.restTemplate = restTemplateBuilder.build();
                            }
                        }
                        """
                )
        );
    }

    @Test
    void replacesConstructorAssignment() {
        rewriteRun(
                java(
                        """
                        import org.springframework.stereotype.Service;
                        import org.springframework.web.client.RestTemplate;

                        @Service
                        public class WalletCtorClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public WalletCtorClient(String baseUrl) {
                                this.baseUrl = baseUrl;
                                this.restTemplate = new RestTemplate();
                            }
                        }
                        """,
                        """
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.stereotype.Service;
                        import org.springframework.web.client.RestTemplate;

                        @Service
                        public class WalletCtorClient {
                            private final RestTemplate restTemplate;
                            private final String baseUrl;

                            public WalletCtorClient(String baseUrl, RestTemplateBuilder restTemplateBuilder) {
                                this.baseUrl = baseUrl;
                                this.restTemplate = restTemplateBuilder.build();
                            }
                        }
                        """
                )
        );
    }

    @Test
    void injectsBuilderIntoBeanFactoryMethod() {
        rewriteRun(
                java(
                        """
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.web.client.RestTemplate;

                        @Configuration
                        public class RestConfig {
                            @Bean
                            public RestTemplate walletRestTemplate() {
                                return new RestTemplate();
                            }
                        }
                        """,
                        """
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.web.client.RestTemplate;

                        @Configuration
                        public class RestConfig {
                            @Bean
                            public RestTemplate walletRestTemplate(RestTemplateBuilder restTemplateBuilder) {
                                return restTemplateBuilder.build();
                            }
                        }
                        """
                )
        );
    }

    @Test
    void leavesAlreadyCompliantBuilderUsageUntouched() {
        rewriteRun(
                java(
                        """
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class CompliantClient {
                            private final RestTemplate restTemplate;

                            public CompliantClient(RestTemplateBuilder restTemplateBuilder) {
                                this.restTemplate = restTemplateBuilder.build();
                            }
                        }
                        """
                )
        );
    }

    @Test
    void flagsCustomConstructorAndNonSpringClassAndIsIdempotentOnReparse() {
        String expectedCustom = """
                import org.springframework.http.client.SimpleClientHttpRequestFactory;
                import org.springframework.stereotype.Component;
                import org.springframework.web.client.RestTemplate;

                @Component
                public class WalletWebhookClient {
                    private final RestTemplate restTemplate;

                    public WalletWebhookClient() {
                        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                        this.restTemplate = /*~~(REVIEW[RestTemplate]: Custom RestTemplate(...) constructor bypasses Spring Boot instrumentation; migrate manually using RestTemplateBuilder)~~>*/new RestTemplate(factory);
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.http.client.SimpleClientHttpRequestFactory;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class WalletWebhookClient {
                            private final RestTemplate restTemplate;

                            public WalletWebhookClient() {
                                SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
                                this.restTemplate = new RestTemplate(factory);
                            }
                        }
                        """,
                        expectedCustom
                )
        );

        // Re-parse marked output from text to simulate a second `mvn rewrite:run`
        rewriteRun(java(expectedCustom));

        String expectedNonSpring = """
                import org.springframework.web.client.RestTemplate;

                public class NonSpringHelper {
                    private final RestTemplate restTemplate = /*~~(REVIEW[RestTemplate]: Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually)~~>*/new RestTemplate();
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.web.client.RestTemplate;

                        public class NonSpringHelper {
                            private final RestTemplate restTemplate = new RestTemplate();
                        }
                        """,
                        expectedNonSpring
                )
        );

        rewriteRun(java(expectedNonSpring));
    }

    @Test
    void flagsMultipleConstructorsAndMutatedRestTemplateFields() {
        String expectedMultiCtor = """
                import org.springframework.stereotype.Component;
                import org.springframework.web.client.RestTemplate;

                @Component
                public class MultiCtorClient {
                    private final RestTemplate restTemplate = /*~~(REVIEW[RestTemplate]: Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually)~~>*/new RestTemplate();
                    private final String baseUrl;

                    public MultiCtorClient() {
                        this("http://localhost:8080");
                    }

                    public MultiCtorClient(String baseUrl) {
                        this.baseUrl = baseUrl;
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class MultiCtorClient {
                            private final RestTemplate restTemplate = new RestTemplate();
                            private final String baseUrl;

                            public MultiCtorClient() {
                                this("http://localhost:8080");
                            }

                            public MultiCtorClient(String baseUrl) {
                                this.baseUrl = baseUrl;
                            }
                        }
                        """,
                        expectedMultiCtor
                )
        );
        rewriteRun(java(expectedMultiCtor));

        String expectedMutated = """
                import org.springframework.stereotype.Component;
                import org.springframework.web.client.DefaultResponseErrorHandler;
                import org.springframework.web.client.RestTemplate;

                @Component
                public class MutatedClient {
                    private final RestTemplate restTemplate;

                    public MutatedClient() {
                        this.restTemplate = /*~~(REVIEW[RestTemplate]: Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually)~~>*/new RestTemplate();
                        this.restTemplate.setErrorHandler(new DefaultResponseErrorHandler());
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.DefaultResponseErrorHandler;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class MutatedClient {
                            private final RestTemplate restTemplate;

                            public MutatedClient() {
                                this.restTemplate = new RestTemplate();
                                this.restTemplate.setErrorHandler(new DefaultResponseErrorHandler());
                            }
                        }
                        """,
                        expectedMutated
                )
        );
        rewriteRun(java(expectedMutated));
    }

    @Test
    void coversCustomStereotypeBeanVariantsStaticFieldAndExistingBuilderParam() {
        // 1. Reuses existing RestTemplateBuilder constructor parameter instead of adding a duplicate
        rewriteRun(
                java(
                        """
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class DualClient {
                            private final RestTemplate primary;
                            private final RestTemplate secondary = new RestTemplate();

                            public DualClient(RestTemplateBuilder builder) {
                                this.primary = builder.build();
                            }
                        }
                        """,
                        """
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Component
                        public class DualClient {
                            private final RestTemplate primary;
                            private final RestTemplate secondary;

                            public DualClient(RestTemplateBuilder builder) {
                                this.primary = builder.build();
                                this.secondary = builder.build();
                            }
                        }
                        """
                )
        );

        // 2. @Bean method with existing parameter preserves annotations and appends RestTemplateBuilder
        rewriteRun(
                java(
                        """
                        import org.springframework.beans.factory.annotation.Value;
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.web.client.RestTemplate;

                        @Configuration
                        public class BeanVariantsConfig {
                            @Bean
                            public RestTemplate simpleBean(@Value("${wallet.api.base-url}") String baseUrl) {
                                return new RestTemplate();
                            }
                        }
                        """,
                        """
                        import org.springframework.beans.factory.annotation.Value;
                        import org.springframework.boot.web.client.RestTemplateBuilder;
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.web.client.RestTemplate;

                        @Configuration
                        public class BeanVariantsConfig {
                            @Bean
                            public RestTemplate simpleBean(@Value("${wallet.api.base-url}") String baseUrl, RestTemplateBuilder restTemplateBuilder) {
                                return restTemplateBuilder.build();
                            }
                        }
                        """
                )
        );

        // 3. Conservatively flags custom stereotype, static field, and mutated @Bean local variable
        String expectedFlagged = """
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.stereotype.Component;
                import org.springframework.web.client.RestTemplate;

                @Retention(RetentionPolicy.RUNTIME)
                @Component
                @interface CustomWalletStereotype {}

                @CustomWalletStereotype
                class CustomStereotypeClient {
                    private final RestTemplate restTemplate = /*~~(REVIEW[RestTemplate]: Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually)~~>*/new RestTemplate();
                }

                @Configuration
                class ConservativeCasesConfig {
                    private static final RestTemplate SHARED = /*~~(REVIEW[RestTemplate]: Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually)~~>*/new RestTemplate();

                    @Bean
                    public RestTemplate customizedBean() {
                        RestTemplate rt = /*~~(REVIEW[RestTemplate]: Direct new RestTemplate() bypasses Spring Boot Micrometer instrumentation; inject RestTemplateBuilder manually)~~>*/new RestTemplate();
                        rt.getInterceptors().add((req, body, exec) -> exec.execute(req, body));
                        return rt;
                    }
                }
                """;

        rewriteRun(
                java(
                        """
                        import java.lang.annotation.Retention;
                        import java.lang.annotation.RetentionPolicy;
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        import org.springframework.stereotype.Component;
                        import org.springframework.web.client.RestTemplate;

                        @Retention(RetentionPolicy.RUNTIME)
                        @Component
                        @interface CustomWalletStereotype {}

                        @CustomWalletStereotype
                        class CustomStereotypeClient {
                            private final RestTemplate restTemplate = new RestTemplate();
                        }

                        @Configuration
                        class ConservativeCasesConfig {
                            private static final RestTemplate SHARED = new RestTemplate();

                            @Bean
                            public RestTemplate customizedBean() {
                                RestTemplate rt = new RestTemplate();
                                rt.getInterceptors().add((req, body, exec) -> exec.execute(req, body));
                                return rt;
                            }
                        }
                        """,
                        expectedFlagged
                )
        );

        rewriteRun(java(expectedFlagged));
    }
}
