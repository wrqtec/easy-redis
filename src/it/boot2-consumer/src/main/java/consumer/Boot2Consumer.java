package consumer;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class Boot2Consumer {
    public static void main(String[] args) {
        try (ConfigurableApplicationContext context = new SpringApplicationBuilder(Boot2Consumer.class)
                .web(WebApplicationType.NONE).properties("spring.main.banner-mode=off").run()) {
            if (context == null) {
                throw new IllegalStateException("Context did not start");
            }
        }
    }
}
