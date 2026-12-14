package dev.planpick.sns;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 플랫폼별로 글 본문을 읽는다.
 * <ul>
 *   <li>네이버 블로그: 본문이 iframe 안에 있어 PostView 주소로 바꿔 읽는다.</li>
 *   <li>유튜브: API 키가 있으면 Data API 로 제목과 설명란을, 없으면 페이지 메타 태그를 읽는다.
 *       남의 영상 자막은 공식 API 로 받을 수 없어서 사용자가 붙여넣게 한다.</li>
 *   <li>인스타그램: 로그인 없이 보이는 og:description 만 읽고, 부족하면 캡션을 붙여넣게 한다.</li>
 * </ul>
 */
public class SourceReader {

    private static final Pattern NAVER_PATH = Pattern.compile("^/([A-Za-z0-9_-]+)/(\\d+)");
    private static final Pattern YT_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");

    private final SafeFetcher fetcher;
    private final ObjectMapper mapper;
    private final String youtubeApiKey;

    public SourceReader(SafeFetcher fetcher, ObjectMapper mapper, String youtubeApiKey) {
        this.fetcher = fetcher;
        this.mapper = mapper;
        this.youtubeApiKey = youtubeApiKey == null ? "" : youtubeApiKey;
    }

    public SourceText read(String url, String pastedText) {
        String pasted = pastedText == null ? "" : pastedText.trim();
        if ((url == null || url.isBlank()) && !pasted.isEmpty()) {
            return new SourceText("", "pasted", "붙여넣은 글", pasted, "");
        }
        URI uri = URI.create(url.trim());
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        SourceText base;
        if (host.endsWith("blog.naver.com")) {
            base = naverBlog(uri);
        } else if (youtubeId(uri).isPresent()) {
            base = youtube(uri, youtubeId(uri).get());
        } else if (host.endsWith("instagram.com")) {
            base = instagram(uri);
        } else {
            base = generic(uri);
        }
        if (pasted.isEmpty()) {
            return base;
        }
        return new SourceText(base.url(), base.platform(), base.title(),
                base.text() + "\n\n[사용자가 붙여넣은 내용]\n" + pasted, "");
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
        String path = uri.getPath() == null ? "" : uri.getPath();
        String id = null;
        if (host.equals("youtu.be")) {
            id = path.replaceFirst("^/", "");
        } else if (host.endsWith("youtube.com")) {
            if (path.startsWith("/watch")) {
                id = param(uri.getQuery() == null ? "" : uri.getQuery(), "v");
            } else if (path.startsWith("/shorts/") || path.startsWith("/live/") || path.startsWith("/embed/")) {
                id = path.split("/")[2];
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

    private SourceText youtube(URI uri, String id) {
        String note = "영상 속 말(자막)은 공식 API 로 가져올 수 없어요. 설명란에 장소가 없으면 자막이나 메모를 붙여넣어 주세요.";
        if (!youtubeApiKey.isBlank()) {
            String api = "https://www.googleapis.com/youtube/v3/videos?part=snippet&id=" + id
                    + "&key=" + URLEncoder.encode(youtubeApiKey, StandardCharsets.UTF_8);
            try {
                JsonNode item = mapper.readTree(fetcher.fetch(api).body()).path("items").path(0).path("snippet");
                if (!item.isMissingNode()) {
                    return new SourceText(uri.toString(), "youtube", item.path("title").asText(),
                            item.path("description").asText(), note);
                }
            } catch (Exception e) {
                // 키가 틀렸거나 할당량을 넘으면 페이지 메타 태그로 넘어간다.
            }
        }
        Document doc = Jsoup.parse(fetcher.fetch("https://www.youtube.com/watch?v=" + id).body());
        return new SourceText(uri.toString(), "youtube", meta(doc, "og:title"), meta(doc, "og:description"),
                note + " (API 키가 없어서 설명란 앞부분만 읽었어요.)");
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
