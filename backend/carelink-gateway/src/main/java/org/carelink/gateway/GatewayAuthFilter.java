package org.carelink.gateway;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import org.carelink.common.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.client.loadbalancer.LoadBalanced;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** All protected routes use the same live session and role checks, including after logout. */
@Component
public class GatewayAuthFilter implements GlobalFilter, Ordered {
    private final WebClient identity;
    private final ObjectMapper json;

    public GatewayAuthFilter(@LoadBalanced WebClient.Builder discovery,
                             @Value("${carelink.yu-uri}") String yu, ObjectMapper json) {
        this.json = json;
        this.identity = yu.startsWith("lb://")
                ? discovery.baseUrl("http://" + yu.substring(5)).build()
                : WebClient.create(yu);
    }

    @Override
    public int getOrder() { return -100; }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        var request = exchange.getRequest();
        String path = request.getURI().getRawPath();
        String trace = Trace.accept(request.getHeaders().getFirst(Trace.HEADER));
        exchange.getResponse().getHeaders().set(Trace.HEADER, trace);
        if (path.contains("..") || path.contains("//") || path.contains(";")
                || path.matches("(?i).*%(2e|2f|5c|25|3b).*")) {
            return fail(exchange, ErrorCode.INVALID, trace);
        }
        var clean = request.mutate().headers(h -> {
            for (var name : List.copyOf(h.keySet())) {
                String key = name.toLowerCase(java.util.Locale.ROOT);
                if (key.startsWith("x-") && !key.equals("x-request-id")) h.remove(name);
            }
            h.set(Trace.HEADER, trace);
        }).build();
        var next = exchange.mutate().request(clean).build();
        boolean open = request.getMethod() == HttpMethod.POST &&
                (path.equals("/api/v1/auth/register") || path.equals("/api/v1/auth/login"));
        var auth = request.getHeaders().getOrEmpty(HttpHeaders.AUTHORIZATION);
        Mono<Integer> check;
        if (open) {
            check = Mono.just(200);
        } else if (auth.size() != 1 || !auth.getFirst().startsWith("Bearer ")) {
            return fail(exchange, ErrorCode.UNAUTHORIZED, trace);
        } else if (path.equals("/api/v1/auth/me") && request.getMethod() == HttpMethod.GET) {
            // Forward the validation endpoint itself only once.
            check = Mono.just(200);
        } else {
            check = identity.get().uri("/api/v1/auth/me")
                    .header(HttpHeaders.AUTHORIZATION, auth.getFirst()).header(Trace.HEADER, trace)
                    .exchangeToMono(r -> Mono.just(r.statusCode().value()))
                    .timeout(Duration.ofSeconds(4)).onErrorReturn(503);
        }
        return check.flatMap(status -> switch (status) {
            case 200 -> chain.filter(next);
            case 401 -> fail(exchange, ErrorCode.UNAUTHORIZED, trace);
            case 403 -> fail(exchange, ErrorCode.FORBIDDEN, trace);
            default -> fail(exchange, ErrorCode.UNAVAILABLE, trace);
        }).onErrorResume(e -> exchange.getResponse().isCommitted()
                ? Mono.error(e) : fail(exchange, ErrorCode.UNAVAILABLE, trace));
    }

    private Mono<Void> fail(ServerWebExchange ex, ErrorCode error, String trace) {
        var response = ex.getResponse();
        response.setRawStatusCode(error.status());
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            var bytes = json.writeValueAsBytes(Result.error(error, trace));
            return response.writeWith(Mono.just(response.bufferFactory().wrap(bytes)));
        } catch (JsonProcessingException e) {
            return Mono.error(e);
        }
    }
}
