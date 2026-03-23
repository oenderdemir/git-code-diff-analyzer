package com.example.diffanalyzer.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides top-level OpenAPI metadata for Swagger UI.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI diffAnalyzerOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Git Code Diff Analyzer API")
                        .description("Analyzes Java code changes between two Git revisions using AST and selective GumTree enrichment.")
                        .version("v1")
                        .contact(new Contact()
                                .name("Diff Analyzer")
                                .email("noreply@example.com"))
                        .license(new License()
                                .name("Internal Use")));
    }
}
