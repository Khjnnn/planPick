package dev.planpick.sns;

/** 검증된 유튜브 영상 ID에서 제목, 설명, 제공되는 자막을 읽는다. */
@FunctionalInterface
public interface YoutubeReader {
    SourceText read(String videoId);
}
