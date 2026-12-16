package consumer;

import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.refresh.EasyRedisRefreshPort;

import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.aot.AotApplicationContextInitializer;
import org.springframework.context.support.GenericApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the generated initializer with all classes in one application class loader. */
public final class Boot3AotRuntimeVerifier {

    static final String[] PROPERTIES = { "spring.main.banner-mode=off", "easy.redis.monitor.enabled=false",
            "easy.redis.instances.session.mode=standalone", "easy.redis.instances.session.nodes=127.0.0.1:6399",
            "easy.redis.primary-instance=session" };

    private Boot3AotRuntimeVerifier() {
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            throw new IllegalArgumentException("Expected the generated initializer class name");
        }
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            TestPropertyValues.of(PROPERTIES).applyTo(context);
            ApplicationContextInitializer<GenericApplicationContext> initializer = AotApplicationContextInitializer
                    .instantiateInitializer(args[0], Boot3AotRuntimeVerifier.class.getClassLoader());
            initializer.initialize(context);
            context.refresh();

            assertThat(context.isActive()).isTrue();
            assertThat(context.getBean(EasyRedisRegistryConfig.class).getPrimaryName()).isEqualTo("session");
            assertThat(context.getBean(EasyRedisRefreshPort.class)).isNotNull();
            assertThat(context.getBean(EasyRedisObservation.class)).isNotNull();
            assertThat(context.containsBean("easyRedisClientRegistrar")).isFalse();
            assertThat(context.containsBeanDefinition("sessionRedisClient")).isTrue();
            BeanDefinition client = context.getBeanDefinition("sessionRedisClient");
            assertThat(client.isLazyInit()).isTrue();
            assertThat(client.isPrimary()).isTrue();
            assertThat(context.getBeanFactory().getAliases("sessionRedisClient")).containsExactly("easyRedisClient");
            assertThat(context.getBeanFactory().containsSingleton("sessionRedisClient")).isFalse();
        }
        System.out.println("AOT_RUNTIME_PASS");
    }

}
