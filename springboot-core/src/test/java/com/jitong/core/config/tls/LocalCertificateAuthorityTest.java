package com.jitong.core.config.tls;

import static org.assertj.core.api.Assertions.assertThat;

import com.jitong.core.config.JitongProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalCertificateAuthorityTest {

    @TempDir
    Path dataDir;

    private JitongProperties properties() {
        JitongProperties properties = new JitongProperties();
        properties.setDataDir(dataDir.toString());
        return properties;
    }

    @Test
    @DisplayName("首次启动生成根 CA，服务器证书由它签发，SAN 覆盖回环地址")
    void createsCaAndServerCertificate() throws Exception {
        LocalCertificateAuthority authority = new LocalCertificateAuthority(properties());
        authority.ensureInitialized();

        X509Certificate ca = authority.caCertificate();
        X509Certificate server = authority.serverCertificate();

        assertThat(ca.getBasicConstraints()).isGreaterThanOrEqualTo(0);
        assertThat(ca.getSubjectX500Principal().getName()).contains("Jitong Local Root CA");
        assertThat(ca.getIssuerX500Principal()).isEqualTo(ca.getSubjectX500Principal());
        assertThat(server.getBasicConstraints()).isEqualTo(-1);
        assertThat(server.getSubjectX500Principal().getName()).contains("jitong-server");
        server.verify(ca.getPublicKey());
        server.checkValidity();
        assertThat(hasSanEntry(server, 7, "127.0.0.1")).isTrue();
        assertThat(hasSanEntry(server, 2, "localhost")).isTrue();
        assertThat(authority.caPem())
                .startsWith("-----BEGIN CERTIFICATE-----")
                .contains("-----END CERTIFICATE-----");
        assertThat(Files.exists(dataDir.resolve("certs").resolve("jitong-ca.crt"))).isTrue();
        assertThat(Files.exists(dataDir.resolve("certs").resolve("jitong-ca.p12"))).isTrue();
    }

    @Test
    @DisplayName("重启复用同一把根 CA，服务器证书按当前网卡重签")
    void reusesCaAcrossRestarts() throws Exception {
        LocalCertificateAuthority first = new LocalCertificateAuthority(properties());
        first.ensureInitialized();
        byte[] caEncoded = first.caCertificate().getEncoded();

        LocalCertificateAuthority second = new LocalCertificateAuthority(properties());
        second.ensureInitialized();

        assertThat(second.caCertificate().getEncoded()).isEqualTo(caEncoded);
        second.serverCertificate().verify(second.caCertificate().getPublicKey());
    }

    @Test
    @DisplayName("根证书有效期长于服务器证书，换 IP 时手机不必重装")
    void caOutlivesServerCertificate() {
        LocalCertificateAuthority authority = new LocalCertificateAuthority(properties());
        authority.ensureInitialized();

        assertThat(authority.caCertificate().getNotAfter())
                .isAfter(authority.serverCertificate().getNotAfter());
    }

    private boolean hasSanEntry(X509Certificate certificate, int type, String value) throws Exception {
        for (List<?> entry : certificate.getSubjectAlternativeNames()) {
            if (Integer.valueOf(type).equals(entry.get(0)) && value.equals(entry.get(1))) {
                return true;
            }
        }
        return false;
    }
}
