package com.jitong.core.config.tls;

import com.jitong.core.config.JitongProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * HTTP 只放行"装证书"需要的那几个路径，其余一律 308 到 HTTPS。
 *
 * <p>为什么不在 HTTP 上继续提供业务页面：手机浏览器只有在安全上下文里才给摄像头权限，
 * 员工扫码必须走 HTTPS；如果 HTTP 也能用，现场就会一直用错地址，问题只在扫码时才暴露。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class HttpsRedirectFilter extends OncePerRequestFilter {

    private static final Set<String> PLAIN_HTTP_PATHS =
            Set.of("/ca.html", "/ca.crt", "/api/ca", "/api/health", "/favicon.ico");

    private final JitongProperties properties;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        JitongProperties.Tls tls = properties.getTls();
        if (!tls.isEnabled() || !tls.isRedirectHttp() || request.isSecure()) {
            filterChain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI();
        if (PLAIN_HTTP_PATHS.contains(path)) {
            filterChain.doFilter(request, response);
            return;
        }
        if ("/".equals(path)) {
            response.setStatus(HttpServletResponse.SC_FOUND);
            response.setHeader(HttpHeaders.LOCATION, "/ca.html");
            return;
        }

        StringBuilder location = new StringBuilder("https://").append(request.getServerName());
        if (tls.getHttpsPort() != 443) {
            location.append(':').append(tls.getHttpsPort());
        }
        location.append(path);
        if (request.getQueryString() != null && !request.getQueryString().isBlank()) {
            location.append('?').append(request.getQueryString());
        }
        // 308 保留原方法与请求体，避免 POST 报工被重定向成 GET。
        response.setStatus(308);
        response.setHeader(HttpHeaders.LOCATION, location.toString());
    }
}
