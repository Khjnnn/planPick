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
 *   <li>인스타그램: 공개 게시물의 메타데이터와 공개 임베드에서 캡션을 읽는다.</li>
 * </ul>
 */
public class SourceReader {

    private static final Pattern NAVER_PATH = Pattern.compile("^/([A-Za-z0-9_-]+)/(\\d+)");
    private static final Pattern YT_ID = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern INSTAGRAM_POST = Pattern.compile(
            "^/(?:[\\w.]+/)?(reel|reels|p|tv)/([\\w-]{1,64})/?$");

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
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException e) {
            if (pasted.isEmpty()) {
                throw new SafeFetcher.FetchException("주소 형식이 올바르지 않습니다. 링크를 확인해 주세요.");
            }
            return new SourceText("", "pasted", "붙여넣은 글", pasted, "주소를 읽지 못해 붙여넣은 내용으로 진행합니다.");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        SourceText base;
        try {
            if (hostIs(host, "blog.naver.com")) {
                base = naverBlog(uri);
            } else if (youtubeId(uri).isPresent()) {
                SourceText video = youtube.read(youtubeId(uri).orElseThrow());
                base = new SourceText(uri.toString(), "youtube", video.title(), video.text(), video.note(), video.captions());
            } else if (hostIs(host, "instagram.com")) {
                base = instagram(uri);
            } else {
                base = generic(uri);
            }
        } catch (SafeFetcher.FetchException | UrlGuard.BlockedUrlException e) {
            if (pasted.isEmpty()) {
                throw e;
            }
            String platform = youtubeId(uri).isPresent() ? "youtube"
                    : hostIs(host, "instagram.com") ? "instagram" : "pasted";
            return new SourceText(e instanceof UrlGuard.BlockedUrlException ? "" : uri.toString(), platform,
                    "붙여넣은 글", pasted, "링크를 읽지 못해 붙여넣은 내용으로 진행합니다.");
        }
        if (pasted.isEmpty()) {
            return base;
        }
        return new SourceText(base.url(), base.platform(), base.title(),
                "[사용자가 붙여넣은 내용]\n" + pasted + "\n\n" + base.text(), base.note(), base.captions());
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
        if (!isWebUrl(uri)) {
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
        Matcher path = INSTAGRAM_POST.matcher(uri.getRawPath());
        if (!isWebUrl(uri) || !path.matches()) {
            throw new SafeFetcher.FetchException("인스타그램 게시물이나 릴스의 공개 링크를 입력하거나 캡션을 붙여넣어 주세요.");
        }
        String type = "reels".equals(path.group(1)) ? "reel" : path.group(1);
        String url = "https://www.instagram.com/" + type + "/" + path.group(2) + "/";
        SafeFetcher.Page page = fetcher.fetch(url);
        if (page.url().contains("/accounts/login")) {
            throw new SafeFetcher.FetchException("로그인이 필요한 게시물이라 읽을 수 없어요. 캡션을 붙여넣으면 이어서 진행할 수 있어요.");
        }
        Document doc = Jsoup.parse(page.body());
        String caption = "";
        for (Element meta : doc.select("meta[property=og:description], meta[name=description], meta[property=og:title]")) {
            String value = caption(meta.attr("content"), "og:title".equals(meta.attr("property")));
            if (value.length() > caption.length()) {
                caption = value;
            }
        }
        if (caption.isBlank() || truncated(caption)) {
            try {
                Document embed = Jsoup.parse(fetcher.fetch(url + "embed/captioned/").body());
                Element block = embed.selectFirst(".Caption");
                if (block != null) {
                    block.select(".CaptionUsername, .CaptionComments, script, style").remove();
                    String full = block.wholeText().strip();
                    if (full.length() > caption.length()) {
                        caption = full;
                    }
                }
            } catch (SafeFetcher.FetchException ignored) {
                // 보이는 메타데이터만이라도 사용한다.
            }
        }
        if (caption.isBlank()) {
            throw new SafeFetcher.FetchException("인스타그램 공개 캡션을 읽지 못했어요. 삭제됐거나 로그인한 사람에게만 보이는 게시물일 수 있어요. 캡션을 붙여넣으면 이어서 진행할 수 있어요.");
        }
        caption = caption.replace('\u2028', '\n').replace('\u2029', '\n');
        String firstLine = caption.lines().findFirst().orElseThrow();
        String title = firstLine.length() <= 80 ? firstLine : firstLine.substring(0, 79) + "…";
        return new SourceText(url, "instagram", title, caption, truncated(caption)
                ? "공개 캡션을 일부 읽었습니다. 장소가 빠졌으면 캡션을 붙여넣어 주세요."
                : "인스타그램 공개 캡션을 읽었습니다.");
    }

    private static String caption(String value, boolean title) {
        String text = value.strip();
        // 일본어로 표시된 Instagram은 캡션 뒤에 통계·게시자 정보를 붙인다.
        if (text.startsWith("「") && text.contains("」 - ") && text.contains("いいね")) {
            return text.substring(1, text.lastIndexOf("」 - ")).strip();
        }
        // 통계, 계정명, 작성일 다음의 인용문이 실제 캡션이다. 줄바꿈은 주소와 영업시간 구분에 쓰인다.
        int quote = text.indexOf(": \"");
        if (quote >= 0 && quote < 300 && text.substring(0, quote).matches("(?i).*(likes?|comments?|댓글|좋아요|instagram).*")) {
            return text.substring(quote + 3).replaceFirst("\"\\.?$", "").strip();
        }
        if (title || text.matches("(?is)^(?:log in|sign up|join instagram|create an account|instagram에 로그인|로그인하여).*")) {
            return "";
        }
        return text;
    }

    private static boolean truncated(String value) {
        return value.endsWith("…") || value.endsWith("...");
    }

    private SourceText generic(URI uri) {
        SafeFetcher.Page page = fetcher.fetch(uri.toString());
        Document doc = Jsoup.parse(page.body(), page.url());
        doc.select("script, style, nav, footer, header, noscript").remove();
        Element main = Optional.ofNullable(doc.selectFirst("article")).orElse(doc.body());
        return new SourceText(uri.toString(), "web", doc.title(), main == null ? "" : main.wholeText(), "");
    }

    private static boolean isWebUrl(URI uri) {
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 80 || uri.getPort() == 443);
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
