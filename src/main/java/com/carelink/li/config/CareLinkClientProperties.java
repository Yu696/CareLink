package com.carelink.li.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 跨组联调配置占位。基地址和 token 只从环境变量读取，未配置时对应适配器保持 503。
 */
@ConfigurationProperties(prefix = "carelink")
public class CareLinkClientProperties {

    private final Ai ai = new Ai();
    private final Shen shen = new Shen();

    public Ai getAi() {
        return ai;
    }

    public Shen getShen() {
        return shen;
    }

    public static class Ai {
        private String baseUrl = "";
        private String serviceToken = "";
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 75000;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getServiceToken() {
            return serviceToken;
        }

        public void setServiceToken(String serviceToken) {
            this.serviceToken = serviceToken;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public boolean configured() {
            return hasText(baseUrl) && hasText(serviceToken);
        }
    }

    public static class Shen {
        private String baseUrl = "";
        private String serviceToken = "";
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 15000;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getServiceToken() {
            return serviceToken;
        }

        public void setServiceToken(String serviceToken) {
            this.serviceToken = serviceToken;
        }

        public int getConnectTimeoutMs() {
            return connectTimeoutMs;
        }

        public void setConnectTimeoutMs(int connectTimeoutMs) {
            this.connectTimeoutMs = connectTimeoutMs;
        }

        public int getReadTimeoutMs() {
            return readTimeoutMs;
        }

        public void setReadTimeoutMs(int readTimeoutMs) {
            this.readTimeoutMs = readTimeoutMs;
        }

        public boolean configured() {
            return hasText(baseUrl) && hasText(serviceToken);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
