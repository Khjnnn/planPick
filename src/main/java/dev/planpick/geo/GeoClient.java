package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.concurrent.TimeUnit;

/** 입력 주소와 키가 로그에 남지 않도록 공급자 오류의 본문이나 URI를 전달하지 않는다. */
@Component
class GeoClient {
    private static final Duration CACHE_TTL = Duration.ofMinutes(15);
    private final LinkedHashMap<String, Cached> photonCache = new LinkedHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;
    private long lastRequest;

    GeoClient(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    // 공개 데모는 간헐적인 검색에만 사용한다. 동시에 같은 주소를 찾아도 요청을 한 번만 보낸다.
    synchronized JsonNode photon(String url) throws IOException, InterruptedException {
        long now = System.nanoTime();
        photonCache.values().removeIf(entry -> now - entry.fetched() >= CACHE_TTL.toNanos());
        Cached hit = photonCache.get(url);
        if (hit != null) return hit.body();
        if (lastRequest != 0) TimeUnit.NANOSECONDS.sleep(TimeUnit.SECONDS.toNanos(1) - (now - lastRequest));
        lastRequest = System.nanoTime();
        JsonNode body = get(url, "");
        if (!body.path("features").isArray()) throw new IOException();
        if (photonCache.size() >= 128) photonCache.pollFirstEntry();
        photonCache.put(url, new Cached(System.nanoTime(), body));
        return body;
    }

    JsonNode get(String url, String kakaoKey) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(6))
                .header("User-Agent", "PlanPick/1.0 (https://github.com/Khjnnn/planPick)");
        if (!kakaoKey.isEmpty()) request.header("Authorization", "KakaoAK " + kakaoKey);
        HttpResponse<byte[]> response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IOException();
        JsonNode body = mapper.readTree(response.body());
        if (body == null || !body.isObject()) throw new IOException();
        return body;
    }

    private record Cached(long fetched, JsonNode body) {}
}
