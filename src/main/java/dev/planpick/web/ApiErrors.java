package dev.planpick.web;

import dev.planpick.sns.SafeFetcher;
import dev.planpick.sns.UrlGuard;
import dev.planpick.trip.TripService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/** 오류를 화면이 그대로 보여줄 수 있는 한국어 문장으로 돌려준다. */
@RestControllerAdvice
public class ApiErrors {

    @ExceptionHandler(TripService.NotFoundException.class)
    public ResponseEntity<Map<String, String>> notFound(RuntimeException e) {
        return body(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler({IllegalArgumentException.class, UrlGuard.BlockedUrlException.class,
            SafeFetcher.FetchException.class})
    public ResponseEntity<Map<String, String>> badRequest(RuntimeException e) {
        return body(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            java.time.DateTimeException.class, org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    public ResponseEntity<Map<String, String>> malformed() {
        return body(HttpStatus.BAD_REQUEST, "입력한 날짜, 시각과 선택 항목을 확인해 주세요.");
    }

    @ExceptionHandler(dev.planpick.place.PlaceSourceException.class)
    public ResponseEntity<Map<String, String>> places(dev.planpick.place.PlaceSourceException e) {
        return body(HttpStatus.BAD_GATEWAY, e.getMessage());
    }

    @ExceptionHandler(TripService.StorageException.class)
    public ResponseEntity<Map<String, String>> storage(RuntimeException e) {
        return body(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    /** 같은 저장 요청 id 로 다른 입력이 왔다. 화면이 기존 여행 수정과 새 여행 중에서 고르게 한다. */
    @ExceptionHandler(TripService.RequestChangedException.class)
    public ResponseEntity<Map<String, String>> requestChanged(TripService.RequestChangedException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage(),
                "code", "REQUEST_CHANGED", "existingId", e.existingId()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(RuntimeException e) {
        return body(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalid(MethodArgumentNotValidException e) {
        return body(HttpStatus.BAD_REQUEST, e.getBindingResult().getFieldErrors().stream()
                .map(f -> "입력값을 확인해 주세요: " + label(f.getField()) + " " + problem(f.getCode()))
                .findFirst().orElse("입력값을 확인해 주세요."));
    }

    // 검증 라이브러리의 기본 문구는 서버 언어(영어)로 나오므로 화면에 보일 이름과 이유를 한국어로 바꾼다.
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("city", "여행지"), Map.entry("arrival", "도착 시각"), Map.entry("departure", "출발 시각"),
            Map.entry("lodgingName", "숙소 이름"), Map.entry("area", "숙소 주소"), Map.entry("lat", "위도"),
            Map.entry("lon", "경도"), Map.entry("name", "장소 이름"), Map.entry("category", "분류"),
            Map.entry("minutes", "머무는 시간"), Map.entry("dayNo", "일차"), Map.entry("placeId", "장소"),
            Map.entry("notes", "메모"), Map.entry("interests", "관심사"), Map.entry("address", "주소"),
            Map.entry("timezone", "시간대"), Map.entry("countryCode", "국가 코드"), Map.entry("entries", "일정표"));

    static String label(String field) {
        String last = field.replaceAll("\\[\\d+]", "");
        last = last.substring(last.lastIndexOf('.') + 1);
        return LABELS.getOrDefault(last, last);
    }

    static String problem(String code) {
        if (code == null) return "값을 확인해 주세요.";
        return switch (code) {
            case "NotBlank", "NotNull", "NotEmpty" -> "항목이 비어 있어요.";
            case "Size" -> "길이나 개수가 허용 범위를 넘었어요.";
            case "Min", "Max" -> "값이 허용 범위를 벗어났어요.";
            case "Pattern" -> "형식이 맞지 않아요.";
            default -> "값을 확인해 주세요.";
        };
    }

    private static ResponseEntity<Map<String, String>> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message == null ? "오류가 났습니다." : message));
    }
}
