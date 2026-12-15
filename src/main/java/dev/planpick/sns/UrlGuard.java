package dev.planpick.sns;

import dev.planpick.config.Offline;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * 사용자가 준 링크를 서버가 대신 열기 전에 확인한다(SSRF 방어).
 * http, https 와 기본 포트만 허용하고, 사설망, 루프백, 링크 로컬, 멀티캐스트 주소로 가는 요청은 막는다.
 * 리다이렉트마다 다시 검사해서 공개 주소에서 내부 주소로 튀는 경우도 막는다.
 */
public class UrlGuard {

    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final Resolver resolver;

    public UrlGuard() {
        this(InetAddress::getAllByName);
    }

    public UrlGuard(Resolver resolver) {
        this.resolver = resolver;
    }

    public URI check(String raw) {
        URI uri;
        try {
            uri = URI.create(raw.trim());
        } catch (IllegalArgumentException e) {
            throw new BlockedUrlException("주소 형식이 올바르지 않습니다.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new BlockedUrlException("http 또는 https 주소만 열 수 있습니다.");
        }
        if (uri.getUserInfo() != null) {
            throw new BlockedUrlException("사용자 정보가 들어간 주소는 열지 않습니다.");
        }
        int port = uri.getPort();
        if (port != -1 && port != 80 && port != 443) {
            throw new BlockedUrlException("기본 포트(80, 443)만 허용합니다.");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new BlockedUrlException("호스트가 없는 주소입니다.");
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (h.equals("localhost") || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".internal")) {
            throw new BlockedUrlException("내부 주소는 열 수 없습니다.");
        }
        if (Offline.on()) {
            // DNS 조회도 외부 접속 시도라서 오프라인에서는 하지 않는다.
            throw new BlockedUrlException("오프라인 모드라 주소를 확인하지 않았어요.");
        }
        InetAddress[] addresses;
        try {
            addresses = resolver.resolve(host);
        } catch (UnknownHostException e) {
            throw new BlockedUrlException(host + " 서버 주소를 확인하지 못했어요. 주소가 틀렸거나 네트워크가 막혔을 수 "
                    + "있어요. 글을 복사해 붙여넣으면 계속할 수 있어요.");
        }
        for (InetAddress a : addresses) {
            if (isInternal(a)) {
                throw new BlockedUrlException("내부망 주소로 연결되는 링크는 열 수 없습니다.");
            }
        }
        return uri;
    }

    static boolean isInternal(InetAddress a) {
        if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                || a.isMulticastAddress()) {
            return true;
        }
        byte[] b = a.getAddress();
        if (b.length == 4) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            // 100.64.0.0/10 (CGNAT), 0.0.0.0/8, 169.254/16(링크 로컬, 클라우드 메타데이터)
            return (first == 100 && second >= 64 && second <= 127) || first == 0 || (first == 169 && second == 254);
        }
        // IPv6 고유 로컬 주소 fc00::/7
        return (b[0] & 0xfe) == 0xfc;
    }

    public static class BlockedUrlException extends RuntimeException {
        public BlockedUrlException(String message) {
            super(message);
        }
    }
}
