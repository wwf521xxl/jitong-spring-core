# 11 · 本地 HTTPS 与证书链

> 对应代码：`springboot-core/src/main/java/com/jitong/core/config/tls/`
> 对应页面：`frontend/ca.html`（`/ca.html`）

## 1. 为什么非做不可

手机浏览器只有在**安全上下文**里才给摄像头权限：`https://` 或 `localhost`。
工厂没有公网域名，员工用 `http://192.168.x.x:8080` 打开时，`navigator.mediaDevices` 直接是 `undefined`，
扫码功能不是"不好用"，是**不存在**。

所以这不是安全加固，是补齐一条能用的扫码链路。

## 2. 方案：根 CA 固定 + 服务器证书每次重签

和 Python 生产版（`server/local_cert.py`）保持同一套现场经验：

| 项 | 做法 | 原因 |
| --- | --- | --- |
| 根证书 | 首次启动生成，RSA-2048，有效期 3650 天，存 `data/certs/jitong-ca.p12` | 手机只装一次 |
| 服务器证书 | **每次启动**按当前网卡重签，有效期 825 天 | 换 IP 不用重装证书，也不用重新培训员工 |
| SAN | `localhost`、主机名、`127.0.0.1`、`::1`、所有非链路本地网卡地址 | 手机用哪个 IP 都能验通 |
| 端口 | 8080 HTTP（只发证书）+ 8443 HTTPS（业务） | 第一次连接时手机还不信任 CA，必须有个明文入口 |
| HTTP 行为 | 白名单 `/ca.html` `/ca.crt` `/api/ca` `/api/health`，其余 308 到 8443 | HTTP 打开业务页会让扫码静默失效，必须挡掉 |

## 3. 代码位置

| 文件 | 作用 |
| --- | --- |
| `config/JitongProperties.java` | `jitong.tls.*`：开关、端口、有效期、证书库口令 |
| `config/tls/X509CertificateBuilder.java` | 纯 JDK 的 DER/X.509 生成（不再依赖 BouncyCastle 或 `keytool`，JRE 镜像里也能跑） |
| `config/tls/LocalCertificateAuthority.java` | 加载/生成根 CA、签发服务器证书、导出 PEM、枚举内网地址 |
| `config/tls/LocalTlsCustomizer.java` | 追加 8443 Connector，装配 `SSLHostConfig` |
| `config/tls/HttpsRedirectFilter.java` | HTTP 白名单 + 308 跳转（保留 POST 方法与请求体） |
| `system/CaCertificateController.java` | `GET /ca.crt`、`GET /api/ca`，`application/x-x509-ca-cert`，未登录可访问 |
| `frontend/ca.html` | 手机端引导页：下载 → 安装 → 打开 HTTPS |

有一个坑值得记下来：只调用 `connector.addSslHostConfig(...)` 并不会开启 TLS，
8443 会退化成明文 HTTP，客户端表现是 `SSL: WRONG_VERSION_NUMBER`。
必须同时 `connector.setProperty("SSLEnabled", "true")`。

## 4. 现场步骤（员工手机）

```text
1. 连厂内 Wi-Fi
2. 浏览器打开 http://<服务器IP>:8080/ca.html
3. 点"下载 jitong-ca.crt"
   - 安卓：设置 → 安全 → 加密与凭据 → 安装证书 → CA 证书
   - iPhone：设置 → 已下载描述文件 → 安装 → 关于本机 → 证书信任设置 → 打开完全信任
4. 打开 https://<服务器IP>:8443/ ，添加到主屏幕
```

厂长电脑同理，只是不需要装证书也能用（浏览器会提示风险，选继续访问即可）。

## 5. 验收

```bash
# 1. 单测：26 个全过，含证书链相关 3 个
cd springboot-core && ./mvnw -o test

# 2. 启动日志应包含两个端口
#    Tomcat started on ports 8080 (http), 8443 (https)

# 3. 明文只发证书
curl -s -o /dev/null -w '%{http_code}\n' http://127.0.0.1:8080/ca.crt      # 200
curl -s -o /dev/null -w '%{http_code} %{redirect_url}\n' http://127.0.0.1:8080/api/bootstrap
# 308 https://127.0.0.1:8443/api/bootstrap

# 4. 证书链能验通（用下载下来的根证书去验，不用 -k）
python tools/smoke.py        # health / login / bootstrap 全 [ok]
```

`tools/smoke.py` 现在默认走 `https://127.0.0.1:8443`，用 `springboot-core/data/certs/jitong-ca.crt` 校验；
本机排查可加 `--insecure`，但不要把它写进现场脚本。

## 6. 运维要点

- **必须备份 `data/certs/jitong-ca.p12`**：丢了以后所有手机都要重装一次根证书；
- 换 IP、换网卡、加第二块网卡：直接重启即可，服务器证书会按新地址重签；
- 关闭这套机制：`JITONG_TLS_ENABLED=false`（回到仅 HTTP 8080，扫码不可用）；
- 用 Nginx/Caddy 终止 TLS 时：把 `JITONG_TLS_ENABLED=false`，由前置代理负责证书；
- `jitong.cookie.secure` 默认 `false`：HTTPS 下也能正常带 Cookie；如果确定只走 HTTPS，建议设 `JITONG_COOKIE_SECURE=true`。

## 7. 已知限制

- iPhone 需要手动打开"完全信任"，这一步没法自动化，只能在 `ca.html` 里写清楚；
- 本地 CA 不适合公网：一旦有域名，应换成 Let's Encrypt 或企业证书，本机制只作为内网过渡；
- 没有发 HSTS：把自己签的证书钉在浏览器里，换 CA 时恢复成本很高；
- 没有做证书吊销/黑名单：单厂 50 人以内，靠服务器私钥不落地来保证；
- 证书库口令 `jitong-local-ca` 是默认值，生产请在 `.env` 里覆盖（它只保护服务器磁盘上的私钥文件）。
