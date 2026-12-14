package dev.planpick.trip;

import dev.planpick.domain.GeoPoint;
import dev.planpick.place.PlaceProvider;
import dev.planpick.route.Distance;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.DateTimeException;
import java.time.ZoneId;

/** 장소 목록의 지원 범위와 무관하게 여행지의 중심점과 시간대를 보관한다. */
public record Destination(@NotBlank @Pattern(regexp = "[A-Z]{2}") String countryCode,
                          @NotBlank @Size(max = 80) String timezone, @NotNull Double lat, @NotNull Double lon) {

    static Destination fromCatalog(String city, PlaceProvider places) {
        GeoPoint point = places.cityCenter(city)
                .orElseThrow(() -> new IllegalArgumentException("여행지를 검색해 도시와 시간대를 선택해 주세요."));
        return new Destination("KR", "Asia/Seoul", point.lat(), point.lon());
    }

    ZoneId zone() {
        try {
            return ZoneId.of(timezone);
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("여행지의 시간대를 다시 선택해 주세요.");
        }
    }

    boolean domestic() {
        return "KR".equals(countryCode);
    }

    GeoPoint center() {
        return point(lat, lon);
    }

    static GeoPoint point(double lat, double lon) {
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
            throw new IllegalArgumentException("위도와 경도 범위를 확인해 주세요.");
        }
        return new GeoPoint(lat, lon);
    }

    static GeoPoint checkedPoint(GeoPoint center, double lat, double lon, boolean confirmed) {
        GeoPoint point = point(lat, lon);
        double km = Distance.km(center, point);
        if (km > 100 && !confirmed) {
            throw new IllegalArgumentException("기준 위치와 약 " + Math.round(km)
                    + "km 떨어져 있어요. 지도에서 위치를 확인한 뒤 다시 저장해 주세요.");
        }
        return point;
    }
}
