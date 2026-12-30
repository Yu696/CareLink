package org.carelink.gateway;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutesTest {
    private static final HttpServer[] servers = new HttpServer[3];
    @LocalServerPort int port;
    WebTestClient web;

    @BeforeEach
    void connect() {
        web = WebTestClient.bindToServer().baseUrl("http://127.0.0.1:" + port).build();
    }

    @DynamicPropertySource
    static void routes(DynamicPropertyRegistry properties) throws Exception {
        int index = 0;
        for (String group : new String[]{"yu", "shen", "li"}) {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            servers[index++] = server;
            server.createContext("/", ex -> {
                var headers = ex.getRequestHeaders();
                if (ex.getRequestURI().getPath().equals("/api/v1/auth/me")
                        && !"Bearer valid".equals(headers.getFirst("Authorization"))) {
                    ex.sendResponseHeaders(401, -1);
                } else {
                    String body = group + ":" + headers.getFirst("X-User-Id") + ":" + headers.getFirst("X-Service-Token");
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(200, bytes.length);
                    ex.getResponseBody().write(bytes);
                }
                ex.close();
            });
            server.start();
            properties.add("carelink."+group+"-uri", () -> "http://127.0.0.1:" + server.getAddress().getPort());
        }
    }

    @AfterAll
    static void stop() { for (HttpServer server : servers) if (server != null) server.stop(0); }

    @Test
    void webOnlyAndNoIdentitySpoofing() {
        web.get().uri("/internal/v1/users/1").exchange().expectStatus().isNotFound();
        web.get().uri("/api/li/v1/data").exchange().expectStatus().isUnauthorized();
        web.get().uri("/api/inpatient/v1/data").header("Authorization","Bearer invalid")
                .exchange().expectStatus().isUnauthorized();
        web.post().uri("/api/v1/auth/login").exchange().expectStatus().isOk();
        for (var pair : new String[][]{{"yu","/api/v1/data"},{"li","/api/li/v1/data"},{"shen","/api/inpatient/v1/data"}}) {
            web.get().uri(pair[1]).header("Authorization","Bearer valid").header("X-User-Id","1")
                    .header("X-Service-Token","forged").header("X-Request-Id","t42").exchange()
                    .expectStatus().isOk().expectHeader().valueEquals("X-Request-Id","t42")
                    .expectBody(String.class).isEqualTo(pair[0]+":null:null");
        }
    }

    @Test
    void corsPreflight() {
        web.options().uri("/api/v1/auth/me").header("Origin","http://127.0.0.1:5173")
                .header("Access-Control-Request-Method","GET")
                .header("Access-Control-Request-Headers","Authorization").exchange().expectStatus().isOk()
                .expectHeader().valueEquals("Access-Control-Allow-Origin","http://127.0.0.1:5173");
        web.options().uri("/api/v1/auth/me").header("Origin","https://example.invalid")
                .header("Access-Control-Request-Method","GET").exchange().expectStatus().isForbidden();
    }
}
