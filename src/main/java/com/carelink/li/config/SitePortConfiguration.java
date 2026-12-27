package com.carelink.li.config;

import com.carelink.li.service.SiteAuthService;
import org.apache.catalina.connector.Connector;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 同一应用进程监听两个站点端口，但通过端口边界拦截器隔离页面和业务接口。
 */
@Configuration
public class SitePortConfiguration implements WebMvcConfigurer {

    private final int pharmacyPort;
    private final int examPort;
    private final SiteAuthService siteAuthService;

    public SitePortConfiguration(@Value("${server.port:8081}") int pharmacyPort,
                                 @Value("${carelink.site.exam-port:8082}") int examPort,
                                 SiteAuthService siteAuthService) {
        if (!validPort(pharmacyPort) || !validPort(examPort)) {
            throw new IllegalStateException("药房端口和检查检验端口必须是 1~65535 之间的有效端口");
        }
        if (pharmacyPort == examPort) {
            throw new IllegalStateException("药房端口和检查检验端口不能相同: " + pharmacyPort);
        }
        this.pharmacyPort = pharmacyPort;
        this.examPort = examPort;
        this.siteAuthService = siteAuthService;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new SiteBoundaryInterceptor(pharmacyPort, examPort))
                .addPathPatterns("/**").order(10);
        registry.addInterceptor(new SiteApiAuthInterceptor(siteAuthService, this))
                .addPathPatterns("/**").order(15);
        registry.addInterceptor(new SiteLoginInterceptor(siteAuthService, this))
                .addPathPatterns("/**").order(20);
    }

    /** 返回监听端口对应的功能端；非站点端口返回 null。 */
    public String siteForPort(int port) {
        if (port == pharmacyPort) return SiteAuthService.PHARMACY;
        if (port == examPort) return SiteAuthService.EXAM;
        return null;
    }

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> examPortConnectorCustomizer() {
        return factory -> {
            Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
            connector.setPort(examPort);
            factory.addAdditionalTomcatConnectors(connector);
        };
    }

    private static boolean validPort(int port) {
        return port >= 1 && port <= 65535;
    }
}
