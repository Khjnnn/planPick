package dev.planpick.geo;

import dev.planpick.config.Offline;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.PriorityQueue;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 입력 주소와 키가 로그에 남지 않도록 공급자 오류의 본문이나 URI를 전달하지 않는다.
 *
 * <p>Photon 공개 데모는 요청 사이 1초 간격을 지키며 한 번에 하나씩 부른다. 대기 중에는 사용자가 직접 누른 검색이
 * 백그라운드 후보 위치 검색보다 먼저 차례를 받는다. 이미 보낸 요청은 끝까지 기다리고, 간격 규칙도 그대로 지킨다.
 */
@Component
class GeoClient {
    private static final Duration CACHE_TTL = Duration.ofMinutes(15);
    private static final ThreadLocal<Boolean> BACKGROUND = ThreadLocal.withInitial(() -> false);

    private final LinkedHashMap<String, Cached> photonCache = new LinkedHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;
    private final long spacingNanos;
    private final boolean prioritize;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition turn = lock.newCondition();
    private final PriorityQueue<Ticket> waiting = new PriorityQueue<>(
            Comparator.comparingInt(Ticket::rank).thenComparingLong(Ticket::seq));
    private long lastRequest;
    private long sequence;
    private boolean busy;

    @org.springframework.beans.factory.annotation.Autowired
    GeoClient(ObjectMapper mapper) {
        this(mapper, Duration.ofSeconds(1), true);
    }

    /** 시험용: 간격과 우선순위 사용 여부를 바꿔 개선 전후를 같은 조건으로 비교한다. */
    GeoClient(ObjectMapper mapper, Duration spacing, boolean prioritize) {
        this.mapper = mapper;
        this.spacingNanos = spacing.toNanos();
        this.prioritize = prioritize;
    }

    /** 이 스레드에서 실행하는 동안의 지도 검색을 백그라운드 순서로 돌린다. */
    static void inBackground(Runnable work) {
        boolean before = BACKGROUND.get();
        BACKGROUND.set(true);
        try {
            work.run();
        } finally {
            BACKGROUND.set(before);
        }
    }

    JsonNode photon(String url) throws IOException, InterruptedException {
        Ticket ticket;
        lock.lock();
        try {
            JsonNode hit = cached(url);
            if (hit != null) return hit;
            ticket = new Ticket(prioritize && BACKGROUND.get() ? 1 : 0, sequence++);
            waiting.add(ticket);
            turn.signalAll();
            try {
                while (true) {
                    if (waiting.peek() == ticket && !busy) {
                        long wait = lastRequest == 0 ? 0 : lastRequest + spacingNanos - System.nanoTime();
                        if (wait <= 0) break;
                        turn.awaitNanos(wait);
                    } else {
                        turn.await();
                    }
                }
            } catch (InterruptedException e) {
                waiting.remove(ticket);
                turn.signalAll();
                throw e;
            }
            waiting.poll();
            // 기다리는 동안 같은 주소의 결과가 들어왔으면 다시 부르지 않는다.
            hit = cached(url);
            if (hit != null) {
                turn.signalAll();
                return hit;
            }
            busy = true;
            lastRequest = System.nanoTime();
        } finally {
            lock.unlock();
        }
        try {
            JsonNode body = get(url, "");
            if (!body.path("features").isArray()) throw new IOException();
            lock.lock();
            try {
                if (photonCache.size() >= 128) photonCache.pollFirstEntry();
                photonCache.put(url, new Cached(System.nanoTime(), body));
            } finally {
                lock.unlock();
            }
            return body;
        } finally {
            lock.lock();
            try {
                busy = false;
                turn.signalAll();
            } finally {
                lock.unlock();
            }
        }
    }

    private JsonNode cached(String url) {
        long now = System.nanoTime();
        photonCache.values().removeIf(entry -> now - entry.fetched() >= CACHE_TTL.toNanos());
        Cached hit = photonCache.get(url);
        return hit == null ? null : hit.body();
    }

    private record Ticket(int rank, long seq) {}

    JsonNode get(String url, String kakaoKey) throws IOException, InterruptedException {
        Offline.check("위치 검색");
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
