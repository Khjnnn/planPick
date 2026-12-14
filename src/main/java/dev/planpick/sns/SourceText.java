package dev.planpick.sns;

import java.util.List;

/**
 * 링크에서 뽑아낸 글.
 *
 * @param platform naver_blog, youtube, instagram, web, pasted
 * @param note     사용자에게 보여줄 안내(예: 자막 읽기 결과, 붙여넣기 안내)
 */
public record SourceText(String url, String platform, String title, String text, String note, List<Cue> captions) {

    /** 자막의 시작 시각은 요약할 챕터를 판별하는 데만 쓰며 모델 입력 글자 수에 포함하지 않는다. */
    public record Cue(int second, String text) {}

    public SourceText(String url, String platform, String title, String text, String note) {
        this(url, platform, title, text, note, List.of());
    }

    /** Claude 에 보내는 글 길이 상한. */
    public static final int MAX_CHARS = 20_000;

    public SourceText {
        title = title == null ? "" : title.trim();
        // 인스타그램 앱의 유니코드 줄바꿈과 붙여넣은 자막의 보이지 않는 공백도 줄 단위로 읽는다.
        text = text == null ? "" : text.replace('\u2028', '\n').replace('\u2029', '\n').replace('\u0085', '\n')
                .replace('\u00a0', ' ').replace("\u200b", "").replace("\ufeff", "").strip();
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        note = note == null ? "" : note;
        captions = List.copyOf(captions);
    }
}
