package dev.planpick.geo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A05: 자동 위치 검색 6건이 도는 중에 사용자가 검색을 누른 상황을 같은 모의 지연·요청 순서로 재현해
 * 개선 전(도착 순서)과 개선 후(사용자 우선)의 대기시간과 호출 수를 비교한다. 외부로 나가지 않는다.
 */
class GeoPriorityTest {
    private static final Duration SPACING = Duration.ofSeconds(1);
    private static final long FETCH_MS = 300;

    private static final class FakeProvider extends GeoClient {
        final List<Long> starts = Collections.synchronizedList(new ArrayList<>());
        final List<String> urls = Collections.synchronizedList(new ArrayList<>());

        FakeProvider(boolean prioritize) {
            super(new ObjectMapper(), SPACING, prioritize);
        }

        @Override JsonNode get(String url, String kakaoKey) throws InterruptedException {
            starts.add(System.nanoTime());
            urls.add(url);
            TimeUnit.MILLISECONDS.sleep(FETCH_MS);
            return new ObjectMapper().createObjectNode().set("features", new ObjectMapper().createArrayNode());
        }
    }

    private record Run(long userWaitMs, int calls, long minGapMs, boolean backgroundDone) {}

    private static Run scenario(boolean prioritize) throws Exception {
        FakeProvider geo = new FakeProvider(prioritize);
        CountDownLatch done = new CountDownLatch(6);
        Thread background = Thread.ofPlatform().start(() -> GeoClient.inBackground(() -> {
            for (int i = 0; i < 6; i++) {
                int n = i;
                Thread.ofPlatform().start(() -> GeoClient.inBackground(() -> {
                    try {
                        geo.photon("https://photon.test/api?q=auto-" + n);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    } finally {
                        done.countDown();
                    }
                }));
                try {
                    TimeUnit.MILLISECONDS.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }));
        background.join();
        TimeUnit.MILLISECONDS.sleep(400); // 자동 검색 첫 호출이 나간 뒤 사용자가 검색을 누른다.
        long asked = System.nanoTime();
        geo.photon("https://photon.test/api?q=user");
        long userWait = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked);
        boolean finished = done.await(15, TimeUnit.SECONDS);
        List<Long> starts = new ArrayList<>(geo.starts);
        Collections.sort(starts);
        long gap = Long.MAX_VALUE;
        for (int i = 1; i < starts.size(); i++) gap = Math.min(gap, TimeUnit.NANOSECONDS.toMillis(starts.get(i) - starts.get(i - 1)));
        return new Run(userWait, geo.urls.size(), gap, finished);
    }

    @Test
    void userSearchJumpsAheadOfQueuedBackgroundLookupsWithoutBreakingSpacing() throws Exception {
        Run before = scenario(false);
        Run after = scenario(true);
        System.out.printf("A05 before: user wait %d ms, calls %d, min gap %d ms%n", before.userWaitMs, before.calls, before.minGapMs);
        System.out.printf("A05 after:  user wait %d ms, calls %d, min gap %d ms%n", after.userWaitMs, after.calls, after.minGapMs);

        // 도착 순서대로면 앞선 자동 검색 5건을 모두 기다린다.
        assertThat(before.userWaitMs).isGreaterThan(4000);
        // 우선순위를 주면 진행 중인 호출과 1초 간격 뒤 첫 차례에 처리된다.
        assertThat(after.userWaitMs).isLessThan(SPACING.toMillis() + FETCH_MS + 300);
        // 호출 수는 같고(6 + 1), 백그라운드 작업도 끝까지 처리되며, 간격 규칙은 지킨다.
        assertThat(after.calls).isEqualTo(7).isEqualTo(before.calls);
        assertThat(after.backgroundDone).isTrue();
        assertThat(after.minGapMs).isGreaterThanOrEqualTo(SPACING.toMillis() - 5);
    }

    @Test
    void sameAddressQueuedTwiceIsFetchedOnce() throws Exception {
        FakeProvider geo = new FakeProvider(true);
        Thread a = Thread.ofPlatform().start(() -> {
            try {
                geo.photon("https://photon.test/api?q=same");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Thread b = Thread.ofPlatform().start(() -> {
            try {
                geo.photon("https://photon.test/api?q=same");
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        a.join();
        b.join();
        assertThat(geo.urls).hasSize(1);
    }
}
