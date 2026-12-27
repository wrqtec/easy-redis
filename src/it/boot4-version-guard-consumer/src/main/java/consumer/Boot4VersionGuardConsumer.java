package consumer;

import io.github.easyredis.autoconfigure.boot3.UnsupportedSpringBootVersionException;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Configuration;

/** Runs automatic discovery under Boot 4 and requires an explicit easy-redis rejection. */
public final class Boot4VersionGuardConsumer {

    private Boot4VersionGuardConsumer() {
    }

    public static void main(String[] args) {
        boolean enabled = args.length == 0 || Boolean.parseBoolean(args[0]);
        try {
            new SpringApplicationBuilder(AutoDiscoveredApplication.class)
                    .web(WebApplicationType.NONE)
                    .properties("easy.redis.enabled=" + enabled)
                    .run();
            throw new AssertionError("Boot 3 auto-configuration unexpectedly started under Boot 4");
        }
        catch (Throwable failure) {
            requireVersionGuard(failure);
        }
        System.out.println("BOOT4_AUTO_DISCOVERY_REJECTED enabled=" + enabled);
    }

    static void requireVersionGuard(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof UnsupportedSpringBootVersionException) {
                String message = current.getMessage();
                if (!message.contains("Exclude easy-redis-spring-boot3-starter")
                        || !message.contains("use easy-redis-spring-boot4-starter")) {
                    throw new AssertionError("Version guard did not provide migration guidance", failure);
                }
                return;
            }
        }
        throw new AssertionError("Boot 4 was not rejected by the easy-redis version guard", failure);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class AutoDiscoveredApplication {
    }

}
