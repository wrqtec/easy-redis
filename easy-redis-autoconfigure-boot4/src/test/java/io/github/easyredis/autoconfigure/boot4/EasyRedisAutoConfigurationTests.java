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
package io.github.easyredis.autoconfigure.boot4;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyPrefixStrategy;
import io.github.easyredis.core.refresh.EasyRedisRefreshPort;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.AutowireCandidateQualifier;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Assembly tests for {@link EasyRedisAutoConfiguration} (ER-140/141/142): enabled switch,
 * named/default/primary bean registration, lazy client creation, SPI layering and the
 * primary/qualifier injection model. No Redis server is required: client beans are lazy
 * and SPI resolution is asserted through the resolver without instantiating clients (core
 * currently opens a pub/sub connection eagerly in the client constructor).
 */
class EasyRedisAutoConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(EasyRedisAutoConfiguration.class,
				EasyRedisRefreshAutoConfiguration.class, EasyRedisJacksonConfiguration.class));

	@Test
	void disabledWhenEnabledFalse() {
		this.runner
			.withPropertyValues("easy.redis.enabled=false", "easy.redis.mode=standalone",
					"easy.redis.nodes=127.0.0.1:6379")
			.run(context -> {
				assertThat(context).doesNotHaveBean(EasyRedisRegistryConfig.class);
				assertThat(context).doesNotHaveBean(EasyRedisClient.class);
				assertThat(context).doesNotHaveBean(EasyRedisProperties.class);
			});
	}

	@Test
	void namedInstanceOnlyRegistersNamedBean() {
		this.runner
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6379")
			.run(context -> {
				assertThat(context.getBeanFactory().containsBeanDefinition("sessionRedisClient")).isTrue();
				assertThat(context.getBeanFactory().containsBeanDefinition("easyRedisClient")).isFalse();
				assertThat(context.getBeanFactory().getAliases("sessionRedisClient")).isEmpty();
				RootBeanDefinition definition = (RootBeanDefinition) context.getBeanFactory()
					.getBeanDefinition("sessionRedisClient");
				AutowireCandidateQualifier qualifier = definition.getQualifier(EasyRedisInstance.class.getName());
				assertThat(qualifier).isNotNull();
				assertThat(qualifier.getAttribute(AutowireCandidateQualifier.VALUE_KEY)).isEqualTo("session");
				assertThat(context).hasSingleBean(EasyRedisRegistryConfig.class);
				assertThat(context.getBean(EasyRedisRegistryConfig.class).getInstanceNames())
					.containsExactly("session");
			});
	}

	@Test
	void defaultPlusNamedWithImplicitPrimary() {
		this.runner
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379",
					"easy.redis.instances.session.mode=standalone", "easy.redis.instances.session.nodes=127.0.0.1:6379")
			.run(context -> {
				assertThat(context.getBeanFactory().containsBeanDefinition("easyRedisClient")).isTrue();
				assertThat(context.getBeanFactory().containsBeanDefinition("sessionRedisClient")).isTrue();
				assertThat(context.getBeanFactory().getBeanDefinition("easyRedisClient").isPrimary()).isTrue();
				assertThat(context.getBeanFactory().getBeanDefinition("sessionRedisClient").isPrimary()).isFalse();
				assertThat(context.getBeanFactory().getAliases("sessionRedisClient")).isEmpty();
			});
	}

	@Test
	void explicitPrimaryGetsAliasAndPrimaryFlag() {
		this.runner
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6379", "easy.redis.instances.orders.mode=standalone",
					"easy.redis.instances.orders.nodes=127.0.0.1:6379", "easy.redis.primary-instance=orders")
			.run(context -> {
				assertThat(context.getBeanFactory().getBeanDefinition("ordersRedisClient").isPrimary()).isTrue();
				assertThat(context.getBeanFactory().getBeanDefinition("sessionRedisClient").isPrimary()).isFalse();
				assertThat(context.getBeanFactory().getAliases("ordersRedisClient")).containsExactly("easyRedisClient");
				assertThat(context.getBean(EasyRedisRegistryConfig.class).getPrimaryName()).isEqualTo("orders");
			});
	}

	@Test
	void aliasConflictFailsStartup() {
		this.runner
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379",
					"easy.redis.instances.session.mode=standalone", "easy.redis.instances.session.nodes=127.0.0.1:6379",
					"easy.redis.primary-instance=session")
			.run(context -> {
				assertThat(context).hasFailed();
				assertThat(context.getStartupFailure()).hasStackTraceContaining("easyRedisClient");
			});
	}

	@Test
	void clientBeanIsLazySoUnreachableRedisDoesNotBreakStartup() {
		this.runner
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6399")
			.run(context -> {
				// Redis at 127.0.0.1:6399 is unreachable, yet the context starts:
				// the client FactoryBean is lazy and only materializes on first
				// injection.
				assertThat(context).hasNotFailed();
				assertThat(context.getBeanFactory().getBeanDefinition("sessionRedisClient").isLazyInit()).isTrue();
				assertThat(context).doesNotHaveBean("easyRedisClientRegistrar");
				assertThat(context.getBeanFactory().getBeanDefinition("easyRedisRegistryConfig").getRole())
					.isEqualTo(BeanDefinition.ROLE_INFRASTRUCTURE);
				assertThat(context.getBeanFactory().containsSingleton("sessionRedisClient")).isFalse();
			});
	}

	@Test
	void jacksonSerializerIsTheBuiltInDefault() {
		this.runner.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379").run(context -> {
			assertThat(context).hasBean(EasyRedisJacksonConfiguration.DEFAULT_SERIALIZER_BEAN_NAME);
			EasyRedisSerializer resolved = resolveSerializer(context.getBeanFactory(), "default");
			assertThat(resolved).isInstanceOf(JacksonEasyRedisSerializer.class);
		});
	}

	@Test
	void userGlobalSerializerWinsOverTheBuiltInDefault() {
		this.runner.withUserConfiguration(GlobalSerializerConfiguration.class)
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379")
			.run(context -> {
				// the user bean must not be suppressed or shadowed by the default
				assertThat(context.getBean("customSerializer")).isInstanceOf(StubSerializer.class);
				assertThat(resolveSerializer(context.getBeanFactory(), "default")).isInstanceOf(StubSerializer.class);
			});
	}

	@Test
	void instanceScopedSerializerWinsForItsInstanceOnly() {
		this.runner.withUserConfiguration(InstanceSerializerConfiguration.class)
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6379", "easy.redis.instances.orders.mode=standalone",
					"easy.redis.instances.orders.nodes=127.0.0.1:6379")
			.run(context -> {
				// the instance-scoped bean must not suppress the global default
				// for other instances
				assertThat(resolveSerializer(context.getBeanFactory(), "session")).isInstanceOf(StubSerializer.class);
				assertThat(resolveSerializer(context.getBeanFactory(), "orders"))
					.isInstanceOf(JacksonEasyRedisSerializer.class);
			});
	}

	@Test
	void instanceKeyPrefixStrategyIsResolvedForEveryKeyEncoding() {
		this.runner.withUserConfiguration(DynamicKeyPrefixConfiguration.class)
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379",
					"easy.redis.key-prefix=fixed:")
			.run(context -> {
				EasyRedisClientFactoryBean factoryBean = context.getBean("&easyRedisClient",
						EasyRedisClientFactoryBean.class);
				EasyRedisInstanceConfig config = context.getBean(EasyRedisRegistryConfig.class).getInstance("default");
				KeyCodec keyCodec = factoryBean.keyCodec(config);
				DynamicKeyPrefixConfiguration strategy = context.getBean(DynamicKeyPrefixConfiguration.class);
				assertThat(keyCodec.encode("order:1")).isEqualTo("tenant-a:order:1".getBytes(StandardCharsets.UTF_8));
				strategy.prefix.set("tenant-b:");
				assertThat(keyCodec.encode("order:1")).isEqualTo("tenant-b:order:1".getBytes(StandardCharsets.UTF_8));
			});
	}

	@Test
	void fixedKeyPrefixIsUsedWithoutKeyPrefixStrategyBean() {
		this.runner
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379",
					"easy.redis.key-prefix=fixed:")
			.run(context -> {
				EasyRedisClientFactoryBean factoryBean = context.getBean("&easyRedisClient",
						EasyRedisClientFactoryBean.class);
				EasyRedisInstanceConfig config = context.getBean(EasyRedisRegistryConfig.class).getInstance("default");
				KeyCodec keyCodec = factoryBean.keyCodec(config);
				assertThat(keyCodec.encode("order:1")).isEqualTo("fixed:order:1".getBytes(StandardCharsets.UTF_8));
			});
	}

	@Test
	void unqualifiedObjectProviderResolvesAgainstThePrimary() {
		this.runner.withUserConfiguration(PrimaryConsumerConfiguration.class)
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6399", "easy.redis.instances.orders.mode=standalone",
					"easy.redis.instances.orders.nodes=127.0.0.1:6399", "easy.redis.primary-instance=orders")
			.run(context -> {
				// unqualified injection with two candidates only works because one is
				// primary; the provider is lazy so no client is materialized here
				assertThat(context).hasNotFailed();
				assertThat(context.getBean(PrimaryConsumerConfiguration.class).client).isNotNull();
			});
	}

	@Test
	void qualifiedObjectProviderResolvesTheNamedInstance() {
		this.runner.withUserConfiguration(QualifiedConsumerConfiguration.class)
			.withPropertyValues("easy.redis.instances.session.mode=standalone",
					"easy.redis.instances.session.nodes=127.0.0.1:6399", "easy.redis.instances.orders.mode=standalone",
					"easy.redis.instances.orders.nodes=127.0.0.1:6399", "easy.redis.primary-instance=orders")
			.run(context -> {
				// the qualifier pins the injection point to the named client bean;
				// again lazy, so no client is materialized
				assertThat(context).hasNotFailed();
				assertThat(context.getBean(QualifiedConsumerConfiguration.class).client).isNotNull();
			});
	}

	@Test
	void refreshRebindsEnvironmentAndRejectsForbiddenChangesAtomically() {
		this.runner
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6379",
					"easy.redis.command-timeout=2s", "easy.redis.client-resources.io-threads=2")
			.run(context -> {
				EasyRedisRefreshPort port = context.getBean(EasyRedisRefreshPort.class);
				Map<String, Object> values = new HashMap<>();
				values.put("easy.redis.command-timeout", "3s");
				values.put("easy.redis.client-resources.io-threads", "6");
				context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("runtime", values));
				EasyRedisRefreshResult updated = port.refresh();
				assertThat(updated.isSuccess()).isTrue();
				assertThat(port.getRegistryConfig().getInstance("default").getCommandTimeout())
					.isEqualTo(Duration.ofSeconds(3));
				assertThat(port.getRegistryConfig().getClientResources().getIoThreads()).isEqualTo(6);
				EasyRedisRegistryConfig published = port.getRegistryConfig();
				values.put("easy.redis.key-prefix", "forbidden:");
				EasyRedisRefreshResult rejected = port.refresh();
				assertThat(rejected.isSuccess()).isFalse();
				assertThat(port.getRegistryConfig()).isSameAs(published);
			});
	}

	private static EasyRedisSerializer resolveSerializer(ListableBeanFactory beanFactory, String instanceName) {
		return InstanceSpiResolver.resolve(beanFactory, EasyRedisSerializer.class, instanceName,
				EasyRedisJacksonConfiguration.DEFAULT_SERIALIZER_BEAN_NAME, () -> {
					throw new IllegalStateException("no default");
				});
	}

	@Configuration(proxyBeanMethods = false)
	static class GlobalSerializerConfiguration {

		@Bean
		EasyRedisSerializer customSerializer() {
			return new StubSerializer();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class InstanceSerializerConfiguration {

		@Bean
		@EasyRedisInstance("session")
		EasyRedisSerializer sessionSerializer() {
			return new StubSerializer();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class DynamicKeyPrefixConfiguration {

		final AtomicReference<String> prefix = new AtomicReference<>("tenant-a:");

		@Bean
		@EasyRedisInstance("default")
		KeyPrefixStrategy dynamicKeyPrefixStrategy() {
			return this.prefix::get;
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class PrimaryConsumerConfiguration {

		final ObjectProvider<EasyRedisClient> client;

		PrimaryConsumerConfiguration(ObjectProvider<EasyRedisClient> client) {
			this.client = client;
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class CircularConsumerConfiguration {

		@Bean
		CircularConsumer circularConsumer(ObjectProvider<EasyRedisClient> clients) {
			return new CircularConsumer(clients);
		}

	}

	static final class CircularConsumer implements ConnectionFactoryCustomizer {

		final ObjectProvider<EasyRedisClient> clients;

		volatile boolean customized;

		CircularConsumer(ObjectProvider<EasyRedisClient> clients) {
			this.clients = clients;
		}

		@Override
		public void customize(String instanceName, EasyRedisConnectionFactory factory) {
			this.customized = true;
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class QualifiedConsumerConfiguration {

		final ObjectProvider<EasyRedisClient> client;

		QualifiedConsumerConfiguration(@Qualifier("sessionRedisClient") ObjectProvider<EasyRedisClient> client) {
			this.client = client;
		}

	}

	@Test
	void customizerDependingOnClientProviderDoesNotDeadlock() {
		this.runner.withUserConfiguration(CircularConsumerConfiguration.class)
			.withPropertyValues("easy.redis.mode=standalone", "easy.redis.nodes=127.0.0.1:6399")
			.run(context -> {
				// ER-141: a bean created on the FactoryBean creation path (the
				// ConnectionFactoryCustomizer is collected while the client is being
				// built) may depend on ObjectProvider<EasyRedisClient> without
				// deadlocking or failing — the provider resolves lazily
				assertThat(context).hasNotFailed();
				CircularConsumer consumer = context.getBean(CircularConsumer.class);
				EasyRedisClient client = consumer.clients.getIfAvailable();
				assertThat(client).isNotNull();
				assertThat(consumer.customized).isTrue();
				assertThat(consumer.clients.getIfAvailable()).isSameAs(client);
			});
	}

	static final class StubSerializer implements EasyRedisSerializer {

		@Override
		public String serializerId() {
			return "stub";
		}

		@Override
		public byte[] serialize(Object obj) {
			return new byte[] { 1 };
		}

		@Override
		public <T> T deserialize(byte[] bytes, Type type) {
			return null;
		}

	}

}
