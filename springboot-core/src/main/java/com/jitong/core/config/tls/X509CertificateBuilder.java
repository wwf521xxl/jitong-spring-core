package com.jitong.core.config.tls;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import javax.security.auth.x500.X500Principal;

/**
 * 纯 JDK 的最小 X.509 v3 证书生成器。
 *
 * <p>不引 BouncyCastle，是为了让 {@code eclipse-temurin:21-jre-alpine} 这种只有 JRE 的镜像也能现场生成证书；
 * 也不调 {@code keytool}，因为多数 JRE 镜像并不带它。这里只实现本项目用到的两类证书：自签根 CA、
 * 由该 CA 签发的服务器证书。
 */
final class X509CertificateBuilder {

    private static final String SIGNATURE_ALGORITHM = "SHA256withRSA";
    private static final String SIGNATURE_OID = "1.2.840.113549.1.1.11";
    private static final SecureRandom RANDOM = new SecureRandom();

    private X509CertificateBuilder() {
    }

    static X509Certificate selfSignedCa(KeyPair keyPair, String commonName, Instant notBefore, Instant notAfter) {
        X500Principal name = new X500Principal("CN=" + commonName + ",O=Jitong Local");
        byte[] tbs = tbs(name.getEncoded(), name.getEncoded(), keyPair.getPublic(), notBefore, notAfter,
                List.of(
                        basicConstraints(true, 0),
                        keyUsage(new byte[] {(byte) 0x06}, 1),
                        subjectKeyIdentifier(keyPair.getPublic())));
        return sign(tbs, keyPair.getPrivate(), keyPair.getPublic());
    }

    static X509Certificate signServer(KeyPair keyPair, X509Certificate ca, PrivateKey caPrivateKey,
            String commonName, Collection<String> dnsNames, Collection<byte[]> ipAddresses,
            Instant notBefore, Instant notAfter) {
        X500Principal subject = new X500Principal("CN=" + commonName + ",O=Jitong Local");
        byte[] tbs = tbs(ca.getSubjectX500Principal().getEncoded(), subject.getEncoded(), keyPair.getPublic(),
                notBefore, notAfter,
                List.of(
                        basicConstraints(false, -1),
                        keyUsage(new byte[] {(byte) 0xA0}, 5),
                        extKeyUsageServerAuth(),
                        subjectAltName(dnsNames, ipAddresses),
                        subjectKeyIdentifier(keyPair.getPublic()),
                        authorityKeyIdentifier(keyIdentifier(ca.getPublicKey()))));
        X509Certificate certificate = sign(tbs, caPrivateKey, ca.getPublicKey());
        if (!certificate.getIssuerX500Principal().equals(ca.getSubjectX500Principal())) {
            throw new IllegalStateException("服务器证书签发者与 CA 不一致");
        }
        return certificate;
    }

    // ---------------------------------------------------------------- TBS

    private static byte[] tbs(byte[] issuer, byte[] subject, PublicKey publicKey,
            Instant notBefore, Instant notAfter, List<byte[]> extensions) {
        byte[] algorithm = seq(oid(SIGNATURE_OID), derNull());
        byte[] version = explicit(0, integer(BigInteger.valueOf(2)));
        BigInteger serial = new BigInteger(64, RANDOM).abs().add(BigInteger.ONE);
        byte[] validity = seq(time(notBefore), time(notAfter));
        byte[] extensionsBlock = explicit(3, seq(extensions.toArray(new byte[0][])));
        return seq(version, integer(serial), algorithm, issuer, validity, subject,
                publicKey.getEncoded(), extensionsBlock);
    }

    private static X509Certificate sign(byte[] tbs, PrivateKey signingKey, PublicKey verificationKey) {
        try {
            Signature signature = Signature.getInstance(SIGNATURE_ALGORITHM);
            signature.initSign(signingKey);
            signature.update(tbs);
            byte[] signed = signature.sign();
            byte[] encoded = seq(tbs, seq(oid(SIGNATURE_OID), derNull()), bitString(signed, 0));
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(encoded));
            certificate.verify(verificationKey);
            return certificate;
        } catch (Exception ex) {
            throw new IllegalStateException("生成 X.509 证书失败：" + ex.getMessage(), ex);
        }
    }

    // ---------------------------------------------------------- extensions

    private static byte[] basicConstraints(boolean ca, int pathLength) {
        byte[] value = ca ? seq(derBoolean(true), integer(BigInteger.valueOf(pathLength))) : seq();
        return seq(oid("2.5.29.19"), derBoolean(true), octet(value));
    }

    private static byte[] keyUsage(byte[] bits, int unusedBits) {
        return seq(oid("2.5.29.15"), derBoolean(true), octet(bitString(bits, unusedBits)));
    }

    private static byte[] extKeyUsageServerAuth() {
        return seq(oid("2.5.29.37"), octet(seq(oid("1.3.6.1.5.5.7.3.1"))));
    }

    private static byte[] subjectAltName(Collection<String> dnsNames, Collection<byte[]> ipAddresses) {
        List<byte[]> names = new ArrayList<>();
        for (String dns : dnsNames) {
            names.add(tlv(0x82, dns.getBytes(StandardCharsets.US_ASCII)));
        }
        for (byte[] address : ipAddresses) {
            names.add(tlv(0x87, address));
        }
        return seq(oid("2.5.29.17"), octet(seq(names.toArray(new byte[0][]))));
    }

    private static byte[] subjectKeyIdentifier(PublicKey publicKey) {
        return seq(oid("2.5.29.14"), octet(octet(keyIdentifier(publicKey))));
    }

    private static byte[] authorityKeyIdentifier(byte[] keyIdentifier) {
        return seq(oid("2.5.29.35"), octet(seq(tlv(0x80, keyIdentifier))));
    }

    private static byte[] keyIdentifier(PublicKey publicKey) {
        try {
            return MessageDigest.getInstance("SHA-1").digest(publicKey.getEncoded());
        } catch (Exception ex) {
            throw new IllegalStateException("计算密钥标识失败", ex);
        }
    }

    // ------------------------------------------------------------- DER 基础

    private static byte[] seq(byte[]... parts) {
        return tlv(0x30, concat(parts));
    }

    private static byte[] explicit(int tagNumber, byte[] value) {
        return tlv(0xA0 | tagNumber, value);
    }

    private static byte[] integer(BigInteger value) {
        return tlv(0x02, value.toByteArray());
    }

    private static byte[] derBoolean(boolean value) {
        return tlv(0x01, new byte[] {value ? (byte) 0xFF : (byte) 0x00});
    }

    private static byte[] derNull() {
        return new byte[] {0x05, 0x00};
    }

    private static byte[] octet(byte[] value) {
        return tlv(0x04, value);
    }

    private static byte[] bitString(byte[] value, int unusedBits) {
        byte[] content = new byte[value.length + 1];
        content[0] = (byte) unusedBits;
        System.arraycopy(value, 0, content, 1, value.length);
        return tlv(0x03, content);
    }

    private static byte[] oid(String dotted) {
        String[] parts = dotted.split("\\.");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(Integer.parseInt(parts[0]) * 40 + Integer.parseInt(parts[1]));
        for (int index = 2; index < parts.length; index++) {
            writeBase128(body, Long.parseLong(parts[index]));
        }
        return tlv(0x06, body.toByteArray());
    }

    private static void writeBase128(ByteArrayOutputStream out, long value) {
        long remaining = value;
        int shift = 0;
        while (remaining > 0x7F) {
            remaining >>= 7;
            shift += 7;
        }
        while (shift > 0) {
            out.write((int) (((value >> shift) & 0x7F) | 0x80));
            shift -= 7;
        }
        out.write((int) (value & 0x7F));
    }

    private static byte[] time(Instant instant) {
        ZonedDateTime utc = instant.atZone(ZoneOffset.UTC);
        String body = String.format(Locale.ROOT, "%02d%02d%02d%02d%02dZ", utc.getMonthValue(),
                utc.getDayOfMonth(), utc.getHour(), utc.getMinute(), utc.getSecond());
        if (utc.getYear() >= 1950 && utc.getYear() <= 2049) {
            return tlv(0x17, (String.format(Locale.ROOT, "%02d", utc.getYear() % 100) + body)
                    .getBytes(StandardCharsets.US_ASCII));
        }
        return tlv(0x18, (String.format(Locale.ROOT, "%04d", utc.getYear()) + body)
                .getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] tlv(int tag, byte[] value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(value.length + 6);
        out.write(tag);
        writeLength(out, value.length);
        out.write(value, 0, value.length);
        return out.toByteArray();
    }

    private static void writeLength(ByteArrayOutputStream out, int length) {
        if (length < 0x80) {
            out.write(length);
            return;
        }
        int bytes = 0;
        int remaining = length;
        while (remaining > 0) {
            remaining >>= 8;
            bytes++;
        }
        out.write(0x80 | bytes);
        for (int index = bytes - 1; index >= 0; index--) {
            out.write((length >> (8 * index)) & 0xFF);
        }
    }

    private static byte[] concat(byte[]... parts) {
        int length = 0;
        for (byte[] part : parts) {
            length += part.length;
        }
        byte[] result = new byte[length];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, result, offset, part.length);
            offset += part.length;
        }
        return result;
    }
}
