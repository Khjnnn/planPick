package dev.planpick.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** application.yml 의 planpick.* 설정. 키가 없어도 앱이 뜨도록 기본값을 둔다. */
@ConfigurationProperties(prefix = "planpick")
public record PlanPickProperties(Anthropic anthropic, Places places, TourApi tourApi, Youtube youtube,
                                 Weather weather, FactCheck factCheck) {

    public PlanPickProperties {
        anthropic = anthropic == null ? new Anthropic(null, null, null, 0, 0, 0, null) : anthropic;
        places = places == null ? new Places(null) : places;
        tourApi = tourApi == null ? new TourApi(null, null) : tourApi;
        youtube = youtube == null ? new Youtube(null, 0) : youtube;
        weather = weather == null ? new Weather(null, true) : weather;
        factCheck = factCheck == null ? new FactCheck(false, 3) : factCheck;
    }

    public record Anthropic(String model, String plannerEffort, String extractorEffort, int maxTurns,
                            int maxRevisions, long maxTokens, Pricing pricing) {
        public Anthropic {
            model = model == null ? "claude-opus-5-5" : model;
            plannerEffort = plannerEffort == null ? "medium" : plannerEffort;
            extractorEffort = extractorEffort == null ? "low" : extractorEffort;
            maxTurns = maxTurns <= 0 ? 16 : maxTurns;
            maxRevisions = maxRevisions <= 0 ? 2 : maxRevisions;
            maxTokens = maxTokens <= 0 ? 16000 : maxTokens;
            pricing = pricing == null ? new Pricing(4.0, 20.0, 0.20, 5.0) : pricing;
        }
    }

    /** 100만 토큰당 달러. */
    public record Pricing(double inputPerMtok, double outputPerMtok, double cacheReadPerMtok, double cacheWritePerMtok) {
    }

    /** source: sample(내장 데모 데이터) 또는 tourapi(한국관광공사). */
    public record Places(String source) {
        public Places {
            source = source == null ? "sample" : source;
        }
    }

    public record TourApi(String serviceKey, String baseUrl) {
        public TourApi {
            serviceKey = serviceKey == null ? "" : serviceKey;
            baseUrl = baseUrl == null ? "https://apis.data.go.kr/B551011/KorService2" : baseUrl;
        }
    }

    public record Youtube(String executable, int timeoutSeconds) {
        public Youtube {
            executable = executable == null || executable.isBlank() ? "yt-dlp" : executable;
            timeoutSeconds = timeoutSeconds <= 0 ? 45 : Math.min(timeoutSeconds, 120);
        }
    }

    public record Weather(String baseUrl, boolean enabled) {
        public Weather {
            baseUrl = baseUrl == null ? "https://api.open-meteo.com/v1/forecast" : baseUrl;
        }
    }

    /** webSearch 는 Claude 웹 검색 도구로 폐업 여부를 확인한다. 검색 비용이 따로 든다. */
    public record FactCheck(boolean webSearch, int maxSearchesPerPlace) {
    }
}
