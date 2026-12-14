package dev.planpick.sns;

/**
 * 링크에서 뽑아낸 글.
 *
 * @param platform naver_blog, youtube, instagram, web, pasted
 * @param note     사용자에게 보여줄 안내(예: 자막 읽기 결과, 붙여넣기 안내)
 */
public record SourceText(String url, String platform, String title, String text, String note) {

    /** Claude 에 보내는 글 길이 상한. */
    public static final int MAX_CHARS = 20_000;

    public SourceText {
        title = title == null ? "" : title.trim();
        text = text == null ? "" : text.trim();
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        note = note == null ? "" : note;
    }
}
