package com.codetrailforgeai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot entry point for the local, read-only repository assistant. Component scanning covers this
 * package. Chat uses Anthropic Claude and embeddings use local Ollama, selected in {@code application.yml}.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class CodeTrailForgeAiApplication {
    /**
     * Starts the embedded web server (bound to 127.0.0.1).
     *
     * @param args standard Spring Boot command-line arguments
     */
    static void main(String[] args) {
        SpringApplication.run(CodeTrailForgeAiApplication.class, args);
    }
}
