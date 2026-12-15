package dev.planpick.geo;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class GeoController {
    private final GeoSearchService service;

    public GeoController(GeoSearchService service) {
        this.service = service;
    }

    @GetMapping("/api/maps/config")
    public ResponseEntity<GeoSearchService.MapConfig> mapConfig() {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(service.mapConfig());
    }

    @GetMapping("/api/geo/search")
    public List<GeoSearchService.Location> search(@RequestParam String q,
                                                   @RequestParam(defaultValue = "") String country,
                                                   @RequestParam(defaultValue = "place") String kind,
                                                   @RequestParam(required = false) Double lat,
                                                   @RequestParam(required = false) Double lon) {
        return service.search(q, country, kind, lat, lon);
    }

    @GetMapping("/api/geo/nearby")
    public List<GeoSearchService.Location> nearby(@RequestParam double lat, @RequestParam double lon,
                                                 @RequestParam(defaultValue = "") String country) {
        return service.nearby(lat, lon, country);
    }

    @ExceptionHandler(GeoSearchService.Unavailable.class)
    public ResponseEntity<Map<String, String>> unavailable() {
        if (dev.planpick.config.Offline.on()) {
            return ResponseEntity.status(503).body(Map.of("error",
                    "오프라인 모드라 위치를 검색하지 않아요. 좌표를 직접 입력하거나 장소 이름만 넣어 후보로 추가해 주세요."));
        }
        return ResponseEntity.status(503).body(Map.of("error",
                "지금 위치 검색 서비스에 연결할 수 없어요. 잠시 후 다시 검색하거나 지도에서 직접 선택해 주세요."));
    }
}
