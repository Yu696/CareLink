package org.carelink.yu.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.carelink.yu.auth.ServiceCredentials;
import java.util.List;
import org.carelink.common.*;
import org.carelink.yu.auth.AuthService;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }

    @Bean
    SecurityFilterChain security(HttpSecurity http, AuthService auth, ObjectMapper json,
                                 ServiceCredentials credentials) throws Exception {
        var filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws IOException, ServletException {
                String trace = Trace.accept(request.getHeader(Trace.HEADER));
                response.setHeader(Trace.HEADER, trace);
                try (var ignored = MDC.putCloseable("traceId", trace)) {
                    try {
                        authenticate(request);
                    } catch (BusinessException e) {
                        write(json, response, e.code());
                        return;
                    } catch (org.springframework.dao.DataAccessException e) {
                        write(json, response, ErrorCode.UNAVAILABLE);
                        return;
                    }
                    chain.doFilter(request, response);
                }
            }

            private void authenticate(HttpServletRequest req) {
                var path = req.getServletPath();
                if (path.isEmpty()) path = req.getRequestURI();
                if (path.startsWith("/internal/")) {
                    var caller = credentials.authenticate(req);
                    var service = UsernamePasswordAuthenticationToken.authenticated(caller, null,
                            List.of(new SimpleGrantedAuthority("SERVICE_" + caller.name())));
                    SecurityContextHolder.getContext().setAuthentication(service);
                } else if (req.getHeader("Authorization") != null
                        && !path.equals("/api/v1/auth/login") && !path.equals("/api/v1/auth/register")) {
                    var user = auth.authenticate(req.getHeader("Authorization"));
                    var authorities = user.roles().stream()
                            .map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList();
                    SecurityContextHolder.getContext().setAuthentication(
                            UsernamePasswordAuthenticationToken.authenticated(user, null, authorities));
                }
            }
        };
        return http.csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .addFilterBefore(filter, UsernamePasswordAuthenticationFilter.class)
                .authorizeHttpRequests(r -> r
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register").permitAll()
                        .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.POST, "/internal/v1/files").hasAnyAuthority("SERVICE_SHEN", "SERVICE_LI")
                        .requestMatchers(HttpMethod.GET, "/internal/v1/files/*").hasAnyAuthority("SERVICE_SHEN", "SERVICE_LI")
                        .requestMatchers("/internal/v1/files/**", "/internal/v1/nurses/**").hasAuthority("SERVICE_SHEN")
                        .requestMatchers(HttpMethod.GET, "/internal/v1/users/*",
                                "/internal/v1/departments", "/internal/v1/departments/*",
                                "/internal/v1/doctors/*", "/internal/v1/doctors/by-user/*",
                                "/internal/v1/nurses", "/internal/v1/nurses/*", "/internal/v1/nurses/by-user/*",
                                "/internal/v1/pay/orders/*")
                        .hasAnyAuthority("SERVICE_SHEN", "SERVICE_LI")
                        .requestMatchers(HttpMethod.POST, "/internal/v1/auth/exchange", "/internal/v1/auth/logout",
                                "/internal/v1/doctors/search",
                                "/internal/v1/pay/orders", "/internal/v1/pay/orders/*/close",
                                "/internal/v1/pay/refunds")
                        .hasAnyAuthority("SERVICE_SHEN", "SERVICE_LI")
                        .requestMatchers("/internal/v1/patients/**", "/internal/v1/notifications/**",
                                "/internal/v1/registration/**", "/internal/v1/ai/**").hasAnyAuthority("SERVICE_SHEN", "SERVICE_LI")
                        .requestMatchers(HttpMethod.GET, "/internal/v1/auth/me").hasAnyAuthority("SERVICE_SHEN", "SERVICE_LI")
                        .requestMatchers("/internal/**").denyAll()
                        .requestMatchers("/api/v1/users/**", "/api/v1/roles/**").hasRole("ADMIN")
                        .requestMatchers("/api/v1/**").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(h -> h
                        .authenticationEntryPoint((req, res, e) -> write(json, res, ErrorCode.UNAUTHORIZED))
                        .accessDeniedHandler((req, res, e) -> write(json, res, ErrorCode.FORBIDDEN)))
                .build();
    }

    private static void write(ObjectMapper mapper, HttpServletResponse response, ErrorCode error) throws IOException {
        response.setStatus(error.status());
        response.setContentType("application/json;charset=UTF-8");
        mapper.writeValue(response.getOutputStream(), Result.error(error, MDC.get("traceId")));
    }
}
