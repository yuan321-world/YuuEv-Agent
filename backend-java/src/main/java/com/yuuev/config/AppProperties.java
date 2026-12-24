package com.yuuev.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "yuuev")
public class AppProperties {

    private String frontendOrigin = "http://localhost:5173";
    private String pythonEngineUrl = "http://127.0.0.1:8001";
    private String internalServiceToken = "";
    private Jwt jwt = new Jwt();
    private Crypto crypto = new Crypto();
    private Guest guest = new Guest();
    private FreeProviders freeProviders = new FreeProviders();
    private Mail mail = new Mail();
    private Github github = new Github();
    private Amap amap = new Amap();
    private Storage storage = new Storage();

    @Data
    public static class Jwt {
        private String secret = "";
        private long accessExpireMinutes = 120;
        private long refreshExpireDays = 7;
    }

    @Data
    public static class Crypto {
        private String aesGcmKeyBase64 = "";
    }

    @Data
    public static class Guest {
        private int dailyLimit = 5;
        private String defaultLlmBaseUrl = "https://api.deepseek.com/v1";
        private String defaultLlmApiKey = "";
        private String defaultLlmModel = "deepseek-chat";
    }

    @Data
    public static class FreeProviders {
        private FreeProviderSpec zhipu = new FreeProviderSpec(
                "https://open.bigmodel.cn/api/paas/v4",
                "",
                "glm-4.5-flash,glm-z1-flash,glm-4.1v-thinking-flash,glm-4-flash"
        );
        private FreeProviderSpec siliconflow = new FreeProviderSpec(
                "https://api.siliconflow.cn/v1",
                "",
                ""
        );
    }

    @Data
    public static class FreeProviderSpec {
        private String baseUrl = "";
        private String apiKey = "";
        private String models = "";

        public FreeProviderSpec() {
        }

        public FreeProviderSpec(String baseUrl, String apiKey, String models) {
            this.baseUrl = baseUrl;
            this.apiKey = apiKey;
            this.models = models;
        }
    }

    @Data
    public static class Mail {
        private String fromName = "YuuEv";
        private boolean devLogOnly = false;
    }

    @Data
    public static class Github {
        private String clientId = "";
        private String clientSecret = "";
        private String redirectUri = "http://localhost:8080/api/auth/oauth/github/callback";
    }

    @Data
    public static class Amap {
        private String webApiKey = "";
        private String baseUrl = "https://restapi.amap.com";
    }

    @Data
    public static class Storage {
        private String localDir = "./storage";
    }
}
