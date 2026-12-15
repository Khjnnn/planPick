package dev.planpick.sns;

import dev.planpick.config.Offline;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** UrlGuard 를 거친 주소만, 크기와 시간을 제한해서 가져온다. 리다이렉트는 직접 따라가며 매번 검사한다. */
public class SafeFetcher {

    static final int MAX_BYTES = 2 * 1024 * 1024;
    static final int MAX_REDIRECTS = 3;
    static final String OFFLINE = "오프라인 모드라 링크를 열지 않았어요. 제목·설명·자막이나 캡션을 붙여넣으면 이어서 진행할 수 있어요.";
    static final String USER_AGENT = "PlanPickBot/0.1 (+portfolio demo)";
    private static final Pattern CHARSET = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);

    private final UrlGuard guard;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public SafeFetcher(UrlGuard guard) {
        this.guard = guard;
    }

    public Page fetch(String url) {
        if (Offline.on()) {
            throw new FetchException(OFFLINE);
        }
        URI uri = guard.check(url);
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            try {
                HttpResponse<InputStream> res = http.send(HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(10))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept-Language", "ko-KR,ko;q=0.9")
                        .GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                int code = res.statusCode();
                if (code >= 300 && code < 400) {
                    String location = res.headers().firstValue("location").orElse(null);
                    res.body().close();
                    if (location == null) {
                        throw new FetchException("리다이렉트 주소가 없습니다.");
                    }
                    uri = guard.check(uri.resolve(location).toString());
                    continue;
                }
                if (code != 200) {
                    res.body().close();
                    throw new FetchException(statusReason(code) + " (HTTP " + code + ") 글을 복사해 붙여넣으면 계속할 수 있어요.");
                }
                String contentType = res.headers().firstValue("content-type").orElse("text/html");
                byte[] body = readCapped(res.body());
                return new Page(uri.toString(), contentType, new String(body, charset(contentType)));
            } catch (IOException e) {
                throw new FetchException("페이지에 연결하지 못했어요(" + e.getClass().getSimpleName()
                        + "). 네트워크가 막혔거나 사이트가 응답하지 않아요. 글을 복사해 붙여넣으면 계속할 수 있어요.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new FetchException("요청이 중단되었습니다.");
            }
        }
        throw new FetchException("리다이렉트가 너무 많습니다.");
    }

    private static byte[] readCapped(InputStream in) throws IOException {
        try (in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (out.size() + n > MAX_BYTES) {
                    out.write(buf, 0, MAX_BYTES - out.size());
                    break;
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static Charset charset(String contentType) {
        Matcher m = CHARSET.matcher(contentType.toLowerCase(Locale.ROOT));
        if (m.find()) {
            try {
                return Charset.forName(m.group(1));
            } catch (Exception ignored) {
                // 모르는 문자셋이면 UTF-8 로 읽는다.
            }
        }
        return StandardCharsets.UTF_8;
    }

    public record Page(String url, String contentType, String body) {
    }

    /** 사이트가 거절한 이유를 사용자 말로 바꾼다. 로그인·지역·요청 수 제한은 붙여넣기로 이어갈 수 있다. */
    static String statusReason(int code) {
        return switch (code) {
            case 401, 403 -> "로그인이 필요하거나 이 서버의 접근을 막은 페이지예요.";
            case 404, 410 -> "페이지가 없거나 삭제됐어요.";
            case 429 -> "사이트가 잠시 요청을 막았어요.";
            default -> code >= 500 ? "사이트에서 오류가 났어요." : "페이지를 가져오지 못했어요.";
        };
    }

    public static class FetchException extends RuntimeException {
        public FetchException(String message) {
            super(message);
        }
    }
}
