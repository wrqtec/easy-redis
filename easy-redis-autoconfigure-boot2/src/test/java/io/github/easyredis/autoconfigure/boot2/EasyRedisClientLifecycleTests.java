/*
 * Copyright 2026 easy-redis contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.easyredis.autoconfigure.boot2;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.lifecycle.ShutdownPhase;
import io.github.easyredis.core.lifecycle.ShutdownReport;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.web.context.WebServerGracefulShutdownLifecycle;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link EasyRedisClientLifecycle} (ER-144): phase alignment with the web
 * graceful-shutdown lifecycle, closing already-created clients with the ER-133
 * coordinator order, idempotency, and never creating a client just to close it.
 *
 * @author Easy Redis contributors
 */
class EasyRedisClientLifecycleTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(
			AutoConfigurations.of(EasyRedisAutoConfiguration.class, EasyRedisJacksonConfiguration.class));

	@Test
	void phaseStopsAfterWebGracefulShutdown() {
		// Spring stops lifecycles in descending phase order, so our phase must be below
		// WebServerGracefulShutdownLifecycle's to keep Redis alive while in-flight web
		// requests drain. Boot 2.7 uses Integer.MAX_VALUE there, Boot 3.x uses
		// Integer.MAX_VALUE - 1024; we sit 1024 below either.
		assertThat(EasyRedisClientLifecycle.PHASE)
			.isEqualTo(WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE - 1024)
			.isLessThan(WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE);
	}

	@Test
	void lifecycleIsRunningAfterContextStart() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379").run(context -> {
			EasyRedisClientLifecycle lifecycle = context.getBean(EasyRedisClientLifecycle.class);
			assertThat(lifecycle.isAutoStartup()).isTrue();
			assertThat(lifecycle.isRunning()).isTrue();
			assertThat(lifecycle.getPhase()).isEqualTo(EasyRedisClientLifecycle.PHASE);
		});
	}

	@Test
	void stopClosesCreatedClientWithShutdownCoordinatorBeforeCallback() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399").run(context -> {
			// connections are established on first use, so creating the client
			// against an unreachable Redis is safe
			EasyRedisClient client = context.getBean("easyRedisClient", EasyRedisClient.class);
			DefaultEasyRedisClient impl = (DefaultEasyRedisClient) client;
			EasyRedisClientLifecycle lifecycle = context.getBean(EasyRedisClientLifecycle.class);
			AtomicBoolean callbackRan = new AtomicBoolean();
			lifecycle.stop(() -> callbackRan.set(true));
			assertThat(callbackRan).isTrue();
			assertThat(lifecycle.isRunning()).isFalse();
			assertThat(impl.isClosed()).isTrue();
			// ER-133 order regression: ingress must stop before resources release
			ShutdownReport report = impl.shutdownReport();
			assertThat(report).isNotNull();
			List<ShutdownPhase> phases = new ArrayList<>(report.getPhaseDurations().keySet());
			assertThat(phases.indexOf(ShutdownPhase.STOP_ACCEPTING))
				.isLessThan(phases.indexOf(ShutdownPhase.RELEASE_RESOURCES));
			assertThat(report.getTotalDuration()).isGreaterThanOrEqualTo(Duration.ZERO);
		});
	}

	@Test
	void repeatedStopIsIdempotent() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399").run(context -> {
			DefaultEasyRedisClient client = (DefaultEasyRedisClient) context.getBean("easyRedisClient",
					EasyRedisClient.class);
			EasyRedisClientLifecycle lifecycle = context.getBean(EasyRedisClientLifecycle.class);
			lifecycle.stop(() -> {
			});
			assertThat(client.isClosed()).isTrue();
			// a second stop (e.g. FactoryBean.destroy() during context close) must
			// neither fail nor double-close
			lifecycle.stop(() -> {
			});
			assertThat(client.isClosed()).isTrue();
			assertThat(client.shutdownReport()).isNotNull();
		});
	}

	@Test
	void stopWithoutMaterializedClientDoesNotCreateIt() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399").run(context -> {
			EasyRedisClientLifecycle lifecycle = context.getBean(EasyRedisClientLifecycle.class);
			AtomicBoolean callbackRan = new AtomicBoolean();
			lifecycle.stop(() -> callbackRan.set(true));
			assertThat(callbackRan).isTrue();
			EasyRedisClientFactoryBean factoryBean = context
				.getBean(BeanFactory.FACTORY_BEAN_PREFIX + "easyRedisClient", EasyRedisClientFactoryBean.class);
			assertThat(factoryBean.isCreated()).isFalse();
		});
	}

}
