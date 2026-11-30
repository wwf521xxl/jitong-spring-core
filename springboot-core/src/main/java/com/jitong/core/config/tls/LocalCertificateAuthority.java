package com.jitong.core.config.tls;

import com.jitong.core.config.JitongProperties;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * 本地 CA：第一次启动生成自签根证书，之后每次启动用同一把 CA 重签服务器证书。
 *
 * <p>这样做的原因和 Python 生产版一致：工厂没有公网域名，手机扫码又必须走 HTTPS，
 * 而换 IP 是常态。根证书固定 → 手机只需安装一次；服务器证书每启动按当前网卡重新签发 →
 * 换 IP 不用重新装证书。
 */
@Component
public class LocalCertificateAuthority {

    public static final String SERVER_ALIAS = "jitong-server";

    private static final String CA_ALIAS = "jitong-ca";
    private static final String CA_STORE_FILE = "jitong-ca.p12";
    private static final String CA_PEM_FILE = "jitong-ca.crt";
    private static final String CA_COMMON_NAME = "Jitong Local Root CA";

    private final JitongProperties properties;
    private final Path certDir;
    private final char[] storePassword;

    private PrivateKey caPrivateKey;
    private X509Certificate caCertificate;
    private X509Certificate serverCertificate;
    private KeyStore serverKeyStore;
    private List<String> lanAddresses = List.of();

    public LocalCertificateAuthority(JitongProperties properties) {
        this.properties = properties;
        this.certDir = Paths.get(properties.getDataDir(), "certs").toAbsolutePath().normalize();
        this.storePassword = properties.getTls().getKeystorePassword().toCharArray();
    }

    /**
     * 幂等初始化：CA 不存在就生成，服务器证书每次都按当前网卡重签。
     * 由 TLS 连接器在 Web 服务器启动前调用，因此这里做的都是几百毫秒的本地操作。
     */
    public synchronized void ensureInitialized() {
        if (serverKeyStore != null) {
            return;
        }
        try {
            Files.createDirectories(certDir);
            loadOrCreateCa();
            createServerIdentity();
            writeCaPem();
        } catch (Exception ex) {
            throw new IllegalStateException("本地 HTTPS 证书初始化失败：" + ex.getMessage(), ex);
        }
    }

    public X509Certificate caCertificate() {
        ensureInitialized();
        return caCertificate;
    }

    public X509Certificate serverCertificate() {
        ensureInitialized();
        return serverCertificate;
    }

    public KeyStore serverKeyStore() {
        ensureInitialized();
        return serverKeyStore;
    }

    public String keystorePassword() {
        return new String(storePassword);
    }

    /** 根证书 PEM，供手机下载安装。 */
    public String caPem() {
        ensureInitialized();
        try {
            String body = Base64.getMimeEncoder(64, new byte[] {'\n'})
                    .encodeToString(caCertificate.getEncoded());
            return "-----BEGIN CERTIFICATE-----\n" + body + "\n-----END CERTIFICATE-----\n";
        } catch (Exception ex) {
            throw new IllegalStateException("导出根证书失败", ex);
        }
    }

    public byte[] caPemBytes() {
        return caPem().getBytes(StandardCharsets.US_ASCII);
    }

    /** 当前网卡上的内网地址，用于日志里直接打印可访问的 https 地址。 */
    public List<String> lanAddresses() {
        ensureInitialized();
        return lanAddresses;
    }

    public Path certificateDirectory() {
        return certDir;
    }

    // --------------------------------------------------------------- 内部实现

    private void loadOrCreateCa() throws Exception {
        Path storePath = certDir.resolve(CA_STORE_FILE);
        if (Files.exists(storePath)) {
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(storePath)) {
                store.load(in, storePassword);
            }
            PrivateKey key = (PrivateKey) store.getKey(CA_ALIAS, storePassword);
            Certificate certificate = store.getCertificate(CA_ALIAS);
            if (key == null || !(certificate instanceof X509Certificate x509)) {
                throw new IllegalStateException("根证书文件损坏：" + storePath);
            }
            this.caPrivateKey = key;
            this.caCertificate = x509;
            return;
        }

        KeyPair pair = generateKeyPair();
        Instant now = Instant.now();
        X509Certificate certificate = X509CertificateBuilder.selfSignedCa(pair, CA_COMMON_NAME,
                now.minus(1, ChronoUnit.DAYS),
                now.plus(properties.getTls().getCaValidDays(), ChronoUnit.DAYS));

        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry(CA_ALIAS, pair.getPrivate(), storePassword, new Certificate[] {certificate});
        try (OutputStream out = Files.newOutputStream(storePath)) {
            store.store(out, storePassword);
        }
        this.caPrivateKey = pair.getPrivate();
        this.caCertificate = certificate;
    }

    private void createServerIdentity() throws Exception {
        KeyPair pair = generateKeyPair();
        List<String> dnsNames = new ArrayList<>(List.of("localhost"));
        String hostname = hostname();
        if (!hostname.isBlank() && !dnsNames.contains(hostname)) {
            dnsNames.add(hostname);
        }
        Map<String, byte[]> addresses = collectAddresses();
        lanAddresses = addresses.entrySet().stream()
                .filter(entry -> entry.getKey().contains("."))
                .map(Map.Entry::getKey)
                .toList();

        Instant now = Instant.now();
        X509Certificate certificate = X509CertificateBuilder.signServer(pair, caCertificate, caPrivateKey,
                "jitong-server", dnsNames, addresses.values(),
                now.minus(1, ChronoUnit.DAYS),
                now.plus(properties.getTls().getServerValidDays(), ChronoUnit.DAYS));

        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setKeyEntry(SERVER_ALIAS, pair.getPrivate(), storePassword,
                new Certificate[] {certificate, caCertificate});
        this.serverKeyStore = store;
        this.serverCertificate = certificate;
    }

    private void writeCaPem() throws Exception {
        Files.writeString(certDir.resolve(CA_PEM_FILE), caPem(), StandardCharsets.US_ASCII);
    }

    private Map<String, byte[]> collectAddresses() {
        Map<String, byte[]> addresses = new LinkedHashMap<>();
        try {
            putAddress(addresses, InetAddress.getLoopbackAddress());
            putAddress(addresses, InetAddress.getLocalHost());
            for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp()) {
                    continue;
                }
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (address.isMulticastAddress() || address.isLinkLocalAddress()) {
                        continue;
                    }
                    putAddress(addresses, address);
                }
            }
        } catch (Exception ex) {
            // 取不到网卡时至少保留回环地址，服务仍可在本机访问。
            putAddress(addresses, InetAddress.getLoopbackAddress());
        }
        return addresses;
    }

    private void putAddress(Map<String, byte[]> addresses, InetAddress address) {
        if (address == null || address.getAddress() == null) {
            return;
        }
        addresses.putIfAbsent(address.getHostAddress(), address.getAddress());
    }

    private String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName().toLowerCase(Locale.ROOT);
        } catch (Exception ex) {
            return "";
        }
    }

    private KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }
}
