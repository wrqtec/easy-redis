package consumer;

import java.nio.file.Path;

import io.github.easyredis.autoconfigure.boot3.EasyRedisAutoConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisJacksonConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisMonitorAutoConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisObservationAutoConfiguration;
import io.github.easyredis.autoconfigure.boot3.EasyRedisRefreshAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.aot.generate.NameGenerator;
import org.springframework.aot.generate.DefaultGenerationContext;
import org.springframework.aot.generate.FileSystemGeneratedFiles;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.aot.ApplicationContextAotGenerator;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.javapoet.ClassName;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

class Boot4VersionGuardConsumerTests {

    @TempDir
    Path temporaryDirectory;

    @Test
    void everyDirectEntryPointFailsClosed() {
        Class<?>[] entryPoints = { EasyRedisAutoConfiguration.class, EasyRedisMonitorAutoConfiguration.class,
                EasyRedisJacksonConfiguration.class, EasyRedisObservationAutoConfiguration.class,
                EasyRedisRefreshAutoConfiguration.class };
        for (Class<?> entryPoint : entryPoints) {
            try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
                context.register(entryPoint);
                context.refresh();
                fail("Direct import bypassed the Boot 4 guard: " + entryPoint.getName());
            }
            catch (Throwable failure) {
                Boot4VersionGuardConsumer.requireVersionGuard(failure);
            }
        }
    }

    @Test
    void automaticDiscoveryFailsDuringAotProcessing() {
        GenericApplicationContext context = new GenericApplicationContext();
        try {
            new AnnotatedBeanDefinitionReader(context).register(Boot4VersionGuardConsumer.AutoDiscoveredApplication.class);
            DefaultGenerationContext generationContext = new DefaultGenerationContext(
                    new NameGenerator(ClassName.get("consumer", "Boot4GuardAot")),
                    new FileSystemGeneratedFiles(kind -> this.temporaryDirectory.resolve(kind.name().toLowerCase())));
            assertThatThrownBy(() -> new ApplicationContextAotGenerator().processAheadOfTime(context, generationContext))
                    .satisfies(Boot4VersionGuardConsumer::requireVersionGuard);
        }
        finally {
            context.close();
        }
    }

}
