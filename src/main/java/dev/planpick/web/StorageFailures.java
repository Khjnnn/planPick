package dev.planpick.web;

import dev.planpick.trip.Views;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

import java.util.Map;

/**
 * 변경 요청을 처리했지만 저장 폴더에 쓰지 못했으면 200 대신 503 으로 알린다.
 * 본문에 안내(error)와 메모리의 현재 여행(trip)을 함께 넣어 화면이 다시 저장하거나 백업을 받게 한다.
 * 조회(GET)는 그대로 200 을 주고 여행의 storage 상태로 저장 안 됨을 표시한다.
 */
@RestControllerAdvice
public class StorageFailures implements ResponseBodyAdvice<Object> {

    @Override
    public boolean supports(MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return Views.TripView.class.isAssignableFrom(returnType.getParameterType());
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter returnType, MediaType contentType,
                                  Class<? extends HttpMessageConverter<?>> converterType,
                                  ServerHttpRequest request, ServerHttpResponse response) {
        if (body instanceof Views.TripView view && !HttpMethod.GET.equals(request.getMethod())
                && view.storage() != null && "FAILED".equals(view.storage().state())) {
            response.setStatusCode(HttpStatus.SERVICE_UNAVAILABLE);
            return Map.of("error", view.storage().message(), "code", "SAVE_FAILED", "trip", view);
        }
        return body;
    }
}
