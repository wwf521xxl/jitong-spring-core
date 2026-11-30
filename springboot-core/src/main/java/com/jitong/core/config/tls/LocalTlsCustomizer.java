package com.jitong.core.config.tls;

import com.jitong.core.config.JitongProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.catalina.connector.Connector;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 在主 HTTP 端口之外，再挂一个 HTTPS 连接器。
 *
 * <p>保留 HTTP 的原因不是"兼容旧习惯"：手机第一次连服务器时还不信任本地 CA，
 * 必须先能通过明文 HTTP 把根证书下载下来。业务页面本身只走 HTTPS。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocalTlsCustomizer implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {

    private final JitongProperties properties;
    private final LocalCertificateAuthority authority;
    private final Environment environment;

    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        if (!properties.getTls().isEnabled()) {
            log.info("本地 HTTPS 未启用（jitong.tls.enabled=false），仅提供 HTTP");
            return;
        }
        authority.ensureInitialized();

        Connector connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
        connector.setPort(properties.getTls().getHttpsPort());
        connector.setSecure(true);
        connector.setScheme("https");
        // 只 addSslHostConfig 不够：协议处理器还必须打开 SSLEnabled，否则这个端口会退化成明文 HTTP。
        connector.setProperty("SSLEnabled", "true");

        SSLHostConfig hostConfig = new SSLHostConfig();
        hostConfig.setProtocols("+TLSv1.2,+TLSv1.3");

        SSLHostConfigCertificate certificate =
                new SSLHostConfigCertificate(hostConfig, SSLHostConfigCertificate.Type.RSA);
        certificate.setCertificateKeystore(authority.serverKeyStore());
        certificate.setCertificateKeyAlias(LocalCertificateAuthority.SERVER_ALIAS);
        certificate.setCertificateKeystorePassword(authority.keystorePassword());
        certificate.setCertificateKeyPassword(authority.keystorePassword());
        hostConfig.addCertificate(certificate);

        connector.addSslHostConfig(hostConfig);
        factory.addAdditionalTomcatConnectors(connector);

        log.info("本地 HTTPS 已启用，证书目录：{}", authority.certificateDirectory());
        log.info("根证书下载：http://<本机IP>:{}/ca.crt ，手机安装后访问 https://<本机IP>:{}/",
                environment.getProperty("server.port", "8080"), properties.getTls().getHttpsPort());
        for (String address : authority.lanAddresses()) {
            log.info("内网访问：https://{}:{}/", address, properties.getTls().getHttpsPort());
        }
    }
}
