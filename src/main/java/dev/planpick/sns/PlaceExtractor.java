package dev.planpick.sns;

/** 글에서 장소 후보를 뽑는다. Claude 구현과 오프라인 사전 매칭 구현이 있다. */
public interface PlaceExtractor {

    ExtractedPlaces extract(SourceText source, String city);

    String name();
}
