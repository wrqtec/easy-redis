package consumer;

import io.micrometer.observation.ObservationRegistry;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Supplies the observation API through a public, AOT-accessible test configuration. */
@Configuration(proxyBeanMethods = false)
public class ObservationConfiguration {

    @Bean
    public ObservationRegistry observationRegistry() {
        return ObservationRegistry.create();
    }

}
