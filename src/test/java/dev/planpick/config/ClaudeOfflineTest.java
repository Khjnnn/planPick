package dev.planpick.config;

import com.anthropic.client.AnthropicClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.io.File;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** JVM 속성과 환경 변수를 각각 독립된 프로세스에서 설정한다. 실제 Claude 클라이언트는 생성하지 않는다. */
class ClaudeOfflineTest {
    public static class Probe {
        public static void main(String[] args) {
            ClaudeGateway gateway = new ClaudeGateway(null);
            if (gateway.available() != Boolean.parseBoolean(args[0])) System.exit(1);
        }
    }

    @Test
    void offlineEnvironmentOrPropertyOverridesCredentials() throws Exception {
        String cp = String.join(File.pathSeparator, classes(Probe.class), classes(ClaudeGateway.class),
                classes(ObjectProvider.class), classes(AnthropicClient.class));
        for (String mode : new String[]{"control", "env", "property"}) {
            var command = new ProcessBuilder(ProcessHandle.current().info().command().orElseThrow(),
                    "-cp", cp, "-Dplanpick.offline=" + ("property".equals(mode) ? "on" : "false"),
                    Probe.class.getName(), Boolean.toString("control".equals(mode)));
            command.environment().put("PLANPICK_OFFLINE", "env".equals(mode) ? "true" : "false");
            command.environment().put("ANTHROPIC_API_KEY", "dummy");
            var process = command.inheritIO().start();
            try {
                assertThat(process.waitFor(15, TimeUnit.SECONDS)).as(mode).isTrue();
                assertThat(process.exitValue()).as(mode).isZero();
            } finally {
                process.destroyForcibly();
            }
        }
    }

    private static String classes(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }
}
