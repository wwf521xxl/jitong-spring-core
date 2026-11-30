package com.jitong.core.system;

import com.jitong.core.config.tls.LocalCertificateAuthority;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 根证书下载。必须在未登录状态下可访问，否则手机还没法登录就先卡住了。
 */
@RestController
@RequiredArgsConstructor
public class CaCertificateController {

    private static final MediaType CERTIFICATE_TYPE =
            MediaType.parseMediaType("application/x-x509-ca-cert");

    private final LocalCertificateAuthority authority;

    @GetMapping({"/ca.crt", "/api/ca"})
    public ResponseEntity<byte[]> caCertificate() {
        return ResponseEntity.ok()
                .contentType(CERTIFICATE_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"jitong-ca.crt\"")
                .cacheControl(CacheControl.noStore())
                .body(authority.caPemBytes());
    }
}
