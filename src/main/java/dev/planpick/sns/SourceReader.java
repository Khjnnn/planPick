package dev.planpick.sns;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 플랫폼별로 글 본문을 읽는다.
 * <ul>
 *   <li>네이버 블로그: 본문이 iframe 안에 있어 PostView 주소로 바꿔 읽는다.</li>
 *   <li>유튜브: yt-dlp로 제목·설명과 제공되는 자막을 읽는다. 읽지 못하면 글을 붙여넣을 수 있다.</li>
 *   <li>인스타그램: 로그인 없이 보이는 og:description 만 읽고, 부족하면 캡션을 붙여넣게 한다.</li>
 * </ul>
 */
public class SourceReader {

    private static final Pattern NAVER_PATH = Pattern.compile("^/([A-Za-z0-9_-]+)/(\\d+)");
    private static final Pattern YT_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");

    private final SafeFetcher fetcher;
    private final YoutubeReader youtube;

    public SourceReader(SafeFetcher fetcher, YoutubeReader youtube) {
        this.fetcher = fetcher;
        this.youtube = youtube;
    }

    public SourceText read(String url, String pastedText) {
        String pasted = pastedText == null ? "" : pastedText.trim();
        if ((url == null || url.isBlank()) && !pasted.isEmpty()) {
            return new SourceText("", "pasted", "붙여넣은 글", pasted, "");
        }
        URI uri = URI.create(url.trim());
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        SourceText base;
        try {
            if (hostIs(host, "blog.naver.com")) {
                base = naverBlog(uri);
            } else if (youtubeId(uri).isPresent()) {
                SourceText video = youtube.read(youtubeId(uri).orElseThrow());
                base = new SourceText(uri.toString(), "youtube", video.title(), video.text(), video.note());
            } else if (hostIs(host, "instagram.com")) {
                base = instagram(uri);
            } else {
                base = generic(uri);
            }
        } catch (SafeFetcher.FetchException e) {
            if (pasted.isEmpty()) {
                throw e;
            }
            return new SourceText(uri.toString(), youtubeId(uri).isPresent() ? "youtube" : "pasted",
                    "붙여넣은 글", pasted, "링크를 읽지 못해 붙여넣은 내용으로 진행합니다.");
        }
        if (pasted.isEmpty()) {
            return base;
        }
        return new SourceText(base.url(), base.platform(), base.title(),
                "[사용자가 붙여넣은 내용]\n" + pasted + "\n\n" + base.text(), base.note());
    }

    /** blog.naver.com/{id}/{logNo} 와 m.blog.naver.com 주소를 본문이 있는 PostView 주소로 바꾼다. */
    static Optional<String> naverPostViewUrl(URI uri) {
        String path = uri.getPath() == null ? "" : uri.getPath();
        Matcher m = NAVER_PATH.matcher(path);
        if (m.find()) {
            return Optional.of("https://blog.naver.com/PostView.naver?blogId=" + m.group(1) + "&logNo=" + m.group(2));
        }
        String q = uri.getQuery() == null ? "" : uri.getQuery();
        String blogId = param(q, "blogId");
        String logNo = param(q, "logNo");
        if (blogId != null && logNo != null) {
            return Optional.of("https://blog.naver.com/PostView.naver?blogId=" + blogId + "&logNo=" + logNo);
        }
        return Optional.empty();
    }

    static Optional<String> youtubeId(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 80 && uri.getPort() != 443)) {
            return Optional.empty();
        }
        String path = uri.getPath() == null ? "" : uri.getPath();
        String id = null;
        if (host.equals("youtu.be")) {
            id = path.replaceFirst("^/", "").replaceFirst("/$", "");
        } else if (hostIs(host, "youtube.com")) {
            if (path.equals("/watch")) {
                id = param(uri.getQuery() == null ? "" : uri.getQuery(), "v");
            } else if (path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/")) {
                String[] segments = path.split("/");
                if (segments.length == 3) {
                    id = segments[2];
                }
            }
        }
        return id != null && YT_ID.matcher(id).matches() ? Optional.of(id) : Optional.empty();
    }

    private SourceText naverBlog(URI uri) {
        String target = naverPostViewUrl(uri).orElse(uri.toString());
        Document doc = Jsoup.parse(fetcher.fetch(target).body(), target);
        Element main = Optional.ofNullable(doc.selectFirst(".se-main-container"))
                .or(() -> Optional.ofNullable(doc.selectFirst("#postViewArea")))
                .orElse(doc.body());
        String title = Optional.ofNullable(doc.selectFirst(".se-title-text")).map(Element::text).orElse(doc.title());
        return new SourceText(uri.toString(), "naver_blog", title, main.wholeText().replaceAll("\\n{3,}", "\n\n"), "");
    }

    private SourceText instagram(URI uri) {
        Document doc = Jsoup.parse(fetcher.fetch(uri.toString()).body());
        String text = meta(doc, "og:description");
        return new SourceText(uri.toString(), "instagram", meta(doc, "og:title"), text,
                "인스타그램은 로그인 없이 캡션 일부만 보여요. 장소가 빠졌으면 캡션을 붙여넣어 주세요.");
    }

    private SourceText generic(URI uri) {
        SafeFetcher.Page page = fetcher.fetch(uri.toString());
        Document doc = Jsoup.parse(page.body(), page.url());
        doc.select("script, style, nav, footer, header, noscript").remove();
        Element main = Optional.ofNullable(doc.selectFirst("article")).orElse(doc.body());
        return new SourceText(uri.toString(), "web", doc.title(), main == null ? "" : main.wholeText(), "");
    }

    private static String meta(Document doc, String property) {
        Element e = doc.selectFirst("meta[property=" + property + "]");
        return e == null ? "" : e.attr("content");
    }

    private static boolean hostIs(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private static String param(String query, String name) {
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).equals(name)) {
                return part.substring(eq + 1);
            }
        }
        return null;
    }
}
