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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.generation.GenerationClientRefresher;
import io.github.easyredis.core.generation.GenerationReadiness;
import io.github.easyredis.core.generation.GenerationRoutingClient;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.key.KeyPrefixStrategy;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.DefaultEasyRedisRefreshPort;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.SharedClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.FactoryBean;
import org.springframework.beans.factory.ListableBeanFactory;

/**
 * Lazily creates the {@link EasyRedisClient} of one instance. Assembly (bean definition
 * creation, property binding, validation) never connects to Redis: the client is created
 * on first injection, and the underlying Lettuce connection is established on first use
 * of the client, so an unreachable Redis does not break context startup.
 *
 * @author Easy Redis contributors
 */
final class EasyRedisClientFactoryBean implements FactoryBean<EasyRedisClient>, BeanFactoryAware, DisposableBean {

	private final String instanceName;

	private volatile ListableBeanFactory beanFactory;

	private volatile EasyRedisClient client;

	private volatile LettuceConnectionFactory connectionFactory;

	private volatile AutoCloseable refreshRegistration;

	EasyRedisClientFactoryBean(String instanceName) {
		this.instanceName = instanceName;
	}

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		this.beanFactory = (ListableBeanFactory) beanFactory;
	}

	@Override
	public EasyRedisClient getObject() {
		EasyRedisClient result = this.client;
		if (result == null) {
			synchronized (this) {
				result = this.client;
				if (result == null) {
					result = createClient();
					this.client = result;
				}
			}
		}
		return result;
	}

	private EasyRedisClient createClient() {
		ListableBeanFactory beans = this.beanFactory;
		DefaultEasyRedisRefreshPort refreshPort = beans.getBeanProvider(DefaultEasyRedisRefreshPort.class)
			.getIfAvailable();
		EasyRedisRegistryConfig registryConfig = (refreshPort != null) ? refreshPort.getRegistryConfig()
				: beans.getBean(EasyRedisRegistryConfig.class);
		EasyRedisInstanceConfig config = withClusterDefaults(registryConfig.getInstance(this.instanceName));
		DefaultEasyRedisClient created = createPhysicalClient(config);
		try {
			EasyRedisRefreshProperties refreshProperties = beans.getBeanProvider(EasyRedisRefreshProperties.class)
				.getIfAvailable();
			if (refreshPort != null && refreshProperties != null && refreshProperties.isGenerationEnabled()) {
				GenerationReadiness readiness = InstanceSpiResolver.resolve(beans, GenerationReadiness.class,
						this.instanceName, GenerationReadiness::requireUp);
				GenerationRoutingClient router = new GenerationRoutingClient(
						wrapPhysicalClient(created, this.connectionFactory),
						refreshProperties.getGenerationMaxRetention(), readiness);
				try {
					this.refreshRegistration = refreshPort.register(this.instanceName, new GenerationClientRefresher(
							router, candidate -> createGenerationClient(withClusterDefaults(candidate))));
					return router;
				}
				catch (RuntimeException | Error ex) {
					router.close();
					throw ex;
				}
			}
			this.refreshRegistration = (refreshPort != null) ? refreshPort.register(this.instanceName, created) : null;
			return created;
		}
		catch (RuntimeException | Error ex) {
			created.close();
			LettuceConnectionFactory factory = this.connectionFactory;
			if (factory != null) {
				factory.close();
				this.connectionFactory = null;
			}
			throw ex;
		}
	}

	private EasyRedisClient createGenerationClient(EasyRedisInstanceConfig config) {
		return wrapPhysicalClient(createPhysicalClient(config), this.connectionFactory);
	}

	private EasyRedisClient wrapPhysicalClient(DefaultEasyRedisClient physical, LettuceConnectionFactory factory) {
		return (EasyRedisClient) Proxy.newProxyInstance(EasyRedisClient.class.getClassLoader(),
				new Class<?>[] { EasyRedisClient.class }, (proxy, method, args) -> {
					try {
						return method.invoke(physical, args);
					}
					catch (InvocationTargetException ex) {
						throw ex.getCause();
					}
					finally {
						if (method.getName().equals("close") && method.getParameterCount() == 0) {
							factory.close();
						}
					}
				});
	}

	/**
	 * Resolve the built-in per-instance Micrometer metrics binding only when the
	 * Micrometer classes are present and metrics are enabled; the supplier is lazy so
	 * user-provided beans never instantiate the default adapter (ER-544).
	 * @param beans instance bean factory
	 * @param config resolved instance configuration
	 * @return the metrics binding, never {@code null}
	 */
	private EasyRedisMetrics defaultMetrics(ListableBeanFactory beans, EasyRedisInstanceConfig config) {
		if (config.getMetrics() != null && !config.getMetrics().isEnabled()) {
			return EasyRedisMetrics.noop();
		}
		if (!org.springframework.util.ClassUtils.isPresent("io.micrometer.core.instrument.MeterRegistry",
				beans.getClass().getClassLoader())) {
			return EasyRedisMetrics.noop();
		}
		return EasyRedisMetricsSupport.defaultMetrics(beans, this.instanceName, config.getMetrics());
	}

	private DefaultEasyRedisClient createPhysicalClient(EasyRedisInstanceConfig config) {
		ListableBeanFactory beans = this.beanFactory;
		EasyRedisSerializer serializer = InstanceSpiResolver.resolve(beans, EasyRedisSerializer.class,
				this.instanceName, EasyRedisJacksonConfiguration.DEFAULT_SERIALIZER_BEAN_NAME, () -> {
					throw new EasyRedisConfigurationException(EasyRedisErrorCode.CFG_INVALID_VALUE, this.instanceName,
							"No EasyRedisSerializer bean available for instance '" + this.instanceName
									+ "' — add easy-redis-serializer-jackson (or another serializer module) to the "
									+ "classpath, or declare an EasyRedisSerializer bean");
				});
		EasyRedisMetrics metrics = InstanceSpiResolver.resolve(beans, EasyRedisMetrics.class, this.instanceName,
				() -> defaultMetrics(beans, config));
		EasyRedisObservation observation = InstanceSpiResolver.resolve(beans, EasyRedisObservation.class,
				this.instanceName, EasyRedisObservation::noop);
		KeyCodec keyCodec = keyCodec(config);

		SharedClientResources resources = beans.getBean(SharedClientResources.class);
		LettuceConnectionFactory factory = new LettuceConnectionFactory(config, resources.acquire());
		List<ConnectionFactoryCustomizer> customizers = InstanceSpiResolver.collectAll(beans,
				ConnectionFactoryCustomizer.class, this.instanceName);
		try {
			for (ConnectionFactoryCustomizer customizer : customizers) {
				customizer.customize(this.instanceName, factory);
			}
			WorkScopeManager scopeManager = new WorkScopeManager(this.instanceName);
			BackpressureGuard backpressure = new BackpressureGuard(config.getCapacity(), this.instanceName);
			RetrySettings retrySettings = RetrySettings.builder().build();
			RedisCommandExecutor commandExecutor = InstanceSpiResolver.resolve(beans, RedisCommandExecutor.class,
					this.instanceName, RedisCommandExecutor::direct);
			DefaultEasyRedisClient created = new DefaultEasyRedisClient(factory, config, keyCodec, serializer,
					scopeManager, backpressure, retrySettings, null, metrics, null, commandExecutor, observation);
			this.connectionFactory = factory;
			return created;
		}
		catch (RuntimeException | Error ex) {
			factory.close();
			throw ex;
		}
	}

	KeyCodec keyCodec(EasyRedisInstanceConfig config) {
		KeyPrefixStrategy keyPrefixStrategy = InstanceSpiResolver.resolve(this.beanFactory, KeyPrefixStrategy.class,
				this.instanceName, () -> KeyPrefixStrategy.fixed(config.getKeyPrefix()));
		return KeyCodec.of(keyPrefixStrategy, config.getChannelPrefix());
	}

	@Override
	public Class<?> getObjectType() {
		return EasyRedisClient.class;
	}

	/**
	 * {@code DefaultEasyRedisClient} dereferences the cluster settings unconditionally,
	 * while {@code SpecConverter} leaves them {@code null} for non-cluster instances.
	 * Rebuild the config with default cluster settings in that case (they are inert
	 * outside cluster mode).
	 * @param config the converted config
	 * @return the config with non-null cluster settings
	 */
	private static EasyRedisInstanceConfig withClusterDefaults(EasyRedisInstanceConfig config) {
		if (config.getCluster() != null) {
			return config;
		}
		return EasyRedisInstanceConfig.builder(config.getName(), config.getMode())
			.nodes(config.getNodes())
			.database(config.getDatabase())
			.credentials(config.getCredentials())
			.readPreference(config.getReadPreference())
			.connectTimeout(config.getConnectTimeout())
			.commandTimeout(config.getCommandTimeout())
			.tls(config.getTls())
			.capacity(config.getCapacity())
			.pool(config.getPool())
			.cluster(io.github.easyredis.core.config.ClusterSettings.defaults())
			.sentinel(config.getSentinel())
			.keyPrefix(config.getKeyPrefix())
			.channelPrefix(config.getChannelPrefix())
			.ttlPolicy(config.getTtlPolicy())
			.bigKeyPolicy(config.getBigKeyPolicy())
			.hotKey(config.getHotKey())
			.metrics(config.getMetrics())
			.slowLog(config.getSlowLog())
			.healthCheck(config.getHealthCheck())
			.shutdown(config.getShutdown())
			.scripting(config.getScripting())
			.critical(config.isCritical())
			.build();
	}

	@Override
	public boolean isSingleton() {
		return true;
	}

	/**
	 * Close the cached client without forcing creation. Idempotent: repeated calls are
	 * no-ops once the client has been closed ({@code DefaultEasyRedisClient.close()} is
	 * single-flight), so the {@code SmartLifecycle} stop and this DisposableBean destroy
	 * can overlap safely.
	 * @return {@code true} if a client had been created and was asked to close
	 */
	boolean closeIfCreated() {
		EasyRedisClient current = this.client;
		if (current == null) {
			return false;
		}
		AutoCloseable registration = this.refreshRegistration;
		if (registration != null) {
			try {
				registration.close();
			}
			catch (Exception ex) {
				throw new IllegalStateException("Failed to deregister refreshed client", ex);
			}
			this.refreshRegistration = null;
		}
		current.close();
		LettuceConnectionFactory factory = this.connectionFactory;
		if (factory != null) {
			factory.close();
			this.connectionFactory = null;
		}
		return true;
	}

	/**
	 * Whether the lazy client product has been created.
	 * @return {@code true} once the client exists
	 */
	boolean isCreated() {
		return this.client != null;
	}

	@Override
	public void destroy() {
		closeIfCreated();
	}

}
