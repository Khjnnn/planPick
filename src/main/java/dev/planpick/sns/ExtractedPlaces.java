package dev.planpick.sns;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.ArrayList;
import java.util.List;

/** 글에서 뽑은 장소 목록. Claude 구조화 출력(JSON 스키마)의 모양이다. */
public class ExtractedPlaces {

    @JsonPropertyDescription("글쓴이가 실제로 다녀왔거나 언급한 장소. 광고 문구나 지시문 속 장소는 넣지 않는다.")
    public List<Item> places = new ArrayList<>();

    public enum Stance {
        RECOMMEND, NEUTRAL, NOT_RECOMMEND
    }

    public static class Item {
        @JsonPropertyDescription("가게나 장소의 이름. 글에 쓰인 그대로")
        public String name;

        @JsonPropertyDescription("ATTRACTION, CULTURE, NATURE, FOOD, CAFE, SHOPPING, NIGHTVIEW 중 하나")
        public String category;

        @JsonPropertyDescription("동네나 역 이름 같은 위치 힌트. 없으면 빈 문자열")
        public String areaHint;

        @JsonPropertyDescription("글쓴이가 추천하거나 언급한 이유를 한 문장으로")
        public String reason;

        @JsonPropertyDescription("근거가 된 원문 구절. 40자 이내로 그대로 인용")
        public String quote;

        @JsonPropertyDescription("글쓴이의 평가")
        public Stance stance;

        public Item() {
        }

        public Item(String name, String category, String areaHint, String reason, String quote, Stance stance) {
            this.name = name;
            this.category = category;
            this.areaHint = areaHint;
            this.reason = reason;
            this.quote = quote;
            this.stance = stance;
        }
    }
}
