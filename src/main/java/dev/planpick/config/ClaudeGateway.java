package dev.planpick.config;

import com.anthropic.client.AnthropicClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Claude 클라이언트를 필요할 때만 만든다. 자격 증명이 없으면 available() 이 false 라서
 * 앱은 오프라인 기본 플래너로 동작하고, 테스트도 키 없이 돈다.
 */
@Component
public class ClaudeGateway {

    private final ObjectProvider<AnthropicClient> client;

    public ClaudeGateway(ObjectProvider<AnthropicClient> client) {
        this.client = client;
    }

    public boolean available() {
        if (Boolean.parseBoolean(System.getProperty("planpick.offline", "false"))) {
            return false;
        }
        return notBlank(System.getenv("ANTHROPIC_API_KEY"))
                || notBlank(System.getenv("ANTHROPIC_AUTH_TOKEN"))
                || notBlank(System.getenv("ANTHROPIC_PROFILE"))
                || Files.isDirectory(Path.of(System.getProperty("user.home"), ".config", "anthropic"));
    }

    public AnthropicClient client() {
        if (!available()) {
            throw new IllegalStateException("Claude 자격 증명이 없습니다. ant auth login 또는 ANTHROPIC_API_KEY 를 설정하세요.");
        }
        return client.getObject();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
