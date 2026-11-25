package consumer;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class Boot2Consumer {
    public static void main(String[] args) {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Boot2Consumer.class)
                .web(WebApplicationType.NONE)
                .properties("spring.main.banner-mode=off", "easy.redis.mode=standalone",
                        "easy.redis.nodes=127.0.0.1:6379")
                .run()) {
            if (context == null) {
                throw new IllegalStateException("Context did not start");
            }
            // client beans are lazy, so the definition must exist without any Redis connection
            if (!context.containsBean("easyRedisClient")) {
                throw new IllegalStateException("easyRedisClient bean definition missing");
            }
        }
    }
}
