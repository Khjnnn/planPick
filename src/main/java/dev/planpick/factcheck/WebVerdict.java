package dev.planpick.factcheck;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.ArrayList;
import java.util.List;

/** 웹 검색으로 본 영업 상태. Claude 구조화 출력의 모양이다. */
public class WebVerdict {

    public enum Status {
        OPEN, CLOSED, MOVED, UNKNOWN
    }

    @JsonPropertyDescription("검색 결과로 본 영업 상태. 근거가 약하면 UNKNOWN")
    public Status status = Status.UNKNOWN;

    @JsonPropertyDescription("판단 근거를 한두 문장으로. 언제 자료인지 함께")
    public String evidence = "";

    @JsonPropertyDescription("정기 휴무나 영업시간 정보가 보이면 그대로. 없으면 빈 문자열")
    public String regularHoliday = "";

    @JsonPropertyDescription("근거로 쓴 웹 페이지 주소")
    public List<String> sources = new ArrayList<>();
}
