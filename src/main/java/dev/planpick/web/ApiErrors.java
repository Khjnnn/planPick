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

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(RuntimeException e) {
        return body(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalid(MethodArgumentNotValidException e) {
        return body(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요: " + e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage()).findFirst().orElse(""));
    }

    private static ResponseEntity<Map<String, String>> body(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message == null ? "오류가 났습니다." : message));
    }
}
