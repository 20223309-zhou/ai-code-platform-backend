package com.ai.codeplatform.utils;

import cn.hutool.core.util.StrUtil;
import com.ai.codeplatform.exception.BusinessException;
import com.ai.codeplatform.exception.ErrorCode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * 用户可填 Base URL 的出站地址校验（SSRF 防护）。
 *
 * 模型列表拉取、连通性测试都由后端代为请求用户填写的地址。
 * 只做字符串前缀匹配（如 host.startsWith("10.")）会被以下方式绕过：
 * {@code http://127.0.0.1.nip.io}、{@code http://2130706433}、{@code http://[::1]}、
 * {@code http://169.254.169.254}。这里统一先解析 DNS 再按 InetAddress 类型判定，
 * 并拒绝 URL 内嵌账号密码（userinfo）。
 *
 * 注意：校验与实际建连之间仍存在 DNS Rebinding 窗口；调用方必须
 * {@code Redirect.NEVER} 不跟随重定向（或每跳重校验），并限制响应体大小与超时。
 */
public final class OutboundUrlGuard {

    private OutboundUrlGuard() {
    }

    /**
     * 校验用户填写的 Base URL：协议白名单 + 主机可解析 + 解析结果必须全部是公网地址。
     *
     * @param rawBaseUrl 用户输入
     * @param allowHttp  是否允许 http（仅本地开发配置开启，生产必须只允许 https）
     * @return 校验通过的 URI（尚未做路径规范化，交给 {@link #normalizeBaseUrl(URI)}）
     */
    public static URI validateBaseUrl(String rawBaseUrl, boolean allowHttp) {
        if (StrUtil.isBlank(rawBaseUrl)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 不能为空");
        }
        String raw = rawBaseUrl.trim();
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 格式无效");
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 必须以 https:// 开头");
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"https".equals(lowerScheme)) {
            if (!("http".equals(lowerScheme) && allowHttp)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 必须使用 https 协议");
            }
        }
        if (uri.getUserInfo() != null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 不能包含用户名或密码");
        }
        String host = uri.getHost();
        if (StrUtil.isBlank(host)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 缺少主机名");
        }
        if (uri.getPort() == 0 || uri.getPort() > 65535) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 端口无效");
        }
        assertPublicHost(host);
        return uri;
    }

    /**
     * 规范化 Base URL：去掉查询串 / 锚点与末尾斜杠；路径为空或根路径时补 {@code /v1}。
     * 之后的请求统一拼 {@code /models}、{@code /chat/completions}。
     */
    public static String normalizeBaseUrl(URI uri) {
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        int port = uri.getPort();
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        if (path.isEmpty()) {
            path = "/v1";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(scheme).append("://").append(host);
        if (port > 0) {
            sb.append(':').append(port);
        }
        sb.append(path);
        return sb.toString();
    }

    /**
     * 解析域名并逐个校验，任一解析结果落在内网 / 保留段就拒绝。
     */
    public static void assertPublicHost(String host) {
        String normalizedHost = host;
        if (normalizedHost.startsWith("[") && normalizedHost.endsWith("]")) {
            normalizedHost = normalizedHost.substring(1, normalizedHost.length() - 1);
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(normalizedHost);
        } catch (UnknownHostException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "Base URL 主机名无法解析：" + host);
        }
        for (InetAddress address : addresses) {
            if (isForbiddenAddress(address)) {
                throw new BusinessException(ErrorCode.PARAMS_ERROR, "不允许访问内网或保留地址");
            }
        }
    }

    public static boolean isForbiddenAddress(InetAddress address) {
        if (address.isLoopbackAddress() || address.isAnyLocalAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] ip = address.getAddress();
        if (ip.length == 4) {
            return isForbiddenIpv4(ip, 0);
        }
        if (ip.length == 16) {
            // IPv4-mapped（::ffff:a.b.c.d）
            boolean mapped = true;
            for (int i = 0; i < 10; i++) {
                if (ip[i] != 0) {
                    mapped = false;
                    break;
                }
            }
            if (mapped && (ip[10] & 0xFF) == 0xFF && (ip[11] & 0xFF) == 0xFF) {
                return isForbiddenIpv4(ip, 12);
            }
            // fc00::/7 唯一本地地址
            if ((ip[0] & 0xFE) == 0xFC) {
                return true;
            }
            // 2001:db8::/32 文档示例段
            return (ip[0] & 0xFF) == 0x20 && (ip[1] & 0xFF) == 0x01
                    && (ip[2] & 0xFF) == 0x0D && (ip[3] & 0xFF) == 0xB8;
        }
        // 未知地址长度，保守拒绝
        return true;
    }

    /**
     * isSiteLocalAddress / isLinkLocalAddress 已覆盖 10/8、172.16/12、192.168/16、169.254/16，
     * 这里补它漏掉的几段。
     */
    private static boolean isForbiddenIpv4(byte[] ip, int offset) {
        int b0 = ip[offset] & 0xFF;
        int b1 = ip[offset + 1] & 0xFF;
        int b2 = ip[offset + 2] & 0xFF;

        if (b0 == 0) {
            return true;                                    // 0.0.0.0/8
        }
        if (b0 == 100 && b1 >= 64 && b1 <= 127) {
            return true;                                    // 100.64/10 运营商级 NAT
        }
        if (b0 == 192 && b1 == 0 && b2 == 0) {
            return true;                                    // 192.0.0.0/24
        }
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true;                                    // 198.18/15 基准测试段
        }
        if (b0 >= 240) {
            return true;                                    // 240/4 保留 + 广播
        }
        return false;
    }

    /**
     * 有上限地读取响应体，防止超大响应把堆打爆。
     */
    public static byte[] readAtMost(InputStream in, int maxBytes) throws IOException {
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, 16 * 1024));
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while (total < maxBytes && (read = stream.read(buffer)) != -1) {
                int readable = Math.min(read, maxBytes - total);
                out.write(buffer, 0, readable);
                total += readable;
            }
            return out.toByteArray();
        }
    }
}
