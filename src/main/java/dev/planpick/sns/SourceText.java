package dev.planpick.sns;

/**
 * 링크에서 뽑아낸 글.
 *
 * @param platform naver_blog, youtube, instagram, web, pasted
 * @param note     사용자에게 보여줄 안내(예: 자막은 붙여넣어야 함)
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
