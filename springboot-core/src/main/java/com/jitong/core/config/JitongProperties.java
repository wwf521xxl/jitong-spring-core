package com.jitong.core.config;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "jitong")
@Getter
@Setter
public class JitongProperties {

    private String dataDir = "./data";
    private int bootstrapDays = 45;
    /** 员工端首屏的报工窗口；比管理端短，避免把全厂历史发给每个人。 */
    private int employeeBootstrapDays = 7;
    private boolean showInitialAccounts = false;
    private Duration groupProcessCache = Duration.ofSeconds(60);

    private Jwt jwt = new Jwt();
    private CookieSettings cookie = new CookieSettings();
    private Seed seed = new Seed();
    private SecuritySettings security = new SecuritySettings();
    private Cors cors = new Cors();
    private Tls tls = new Tls();

    @Getter
    @Setter
    public static class Jwt {
        private String secret = "jitong-spring-dev-secret-please-override-in-production-2026";
        private String issuer = "jitong-spring-core";
        private Duration accessTtl = Duration.ofMinutes(30);
        private Duration refreshTtl = Duration.ofDays(30);
    }

    @Getter
    @Setter
    public static class CookieSettings {
        private String name = "jitong_session";
        private boolean secure = false;
        private String sameSite = "Lax";
    }

    @Getter
    @Setter
    public static class Seed {
        private boolean demo = true;
        private String adminPassword = "Admin@123456";
        private String employeePin = "123456";
    }

    @Getter
    @Setter
    public static class SecuritySettings {
        private int loginMaxAttempts = 20;
        private Duration loginWindow = Duration.ofMinutes(5);
    }

    @Getter
    @Setter
    public static class Cors {
        /** 逗号分隔；为空表示只允许同源。前端与后端分开部署时才需要配置。 */
        private String allowedOrigins = "";
    }

    @Getter
    @Setter
    public static class Tls {
        /** 本地 CA + HTTPS 连接器开关。关掉后行为与旧版一致（仅 HTTP 8080）。 */
        private boolean enabled = true;
        /** 业务页面走的 HTTPS 端口；手机扫码必须有安全上下文。 */
        private int httpsPort = 8443;
        /** HTTP 端口只保留证书下载页，其余请求 308 跳到 HTTPS。 */
        private boolean redirectHttp = true;
        /** 本地根证书有效期（天）；换 IP 只重签服务器证书，根证书不动。 */
        private int caValidDays = 3650;
        /** 服务器证书有效期（天），按行业惯例不超过 825 天。 */
        private int serverValidDays = 825;
        /** 本地证书库口令，仅保护本机磁盘上的私钥文件。 */
        private String keystorePassword = "jitong-local-ca";
    }
}
