package org.carelink.gateway;

import java.util.List;
import org.carelink.common.Trace;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.context.annotation.Bean;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsWebFilter;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import org.springframework.web.reactive.function.client.WebClient;

@SpringBootApplication
public class GatewayApplication {
    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }

    @Bean
    @LoadBalanced
    WebClient.Builder discoveryClient() { return WebClient.builder(); }

    @Bean
    CorsWebFilter cors(@Value("${carelink.web-origin}") String origin) {
        var policy = new CorsConfiguration();
        policy.setAllowedOrigins(List.of(origin));
        policy.setAllowedHeaders(List.of("Authorization", "Content-Type", Trace.HEADER, "Idempotency-Key"));
        policy.setAllowedMethods(List.of("GET","POST","PUT","DELETE","PATCH","OPTIONS"));
        policy.setExposedHeaders(List.of(Trace.HEADER));
        var paths = new UrlBasedCorsConfigurationSource();
        paths.registerCorsConfiguration("/api/**", policy);
        return new CorsWebFilter(paths);
    }
}
