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
package io.github.easyredis.autoconfigure.boot3;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.boot.web.context.WebServerGracefulShutdownLifecycle;
import org.springframework.context.SmartLifecycle;

/**
 * Bridges Spring container shutdown into the ER-133 graceful shutdown of every
 * materialized {@code EasyRedisClient}. Spring stops lifecycle beans in descending phase
 * order, so {@link #PHASE PHASE} is deliberately lower than
 * {@link WebServerGracefulShutdownLifecycle#SMART_LIFECYCLE_PHASE SMART_LIFECYCLE_PHASE}:
 * web ingress stops accepting and drains in-flight requests first, and only then do Redis
 * clients reject new commands ({@code STOP_ACCEPTING}), drain their work scopes and
 * release connections. Requests still being processed by the web tier never lose Redis
 * mid-flight.
 * <p>
 * Closing is delegated to {@link EasyRedisClientFactoryBean#closeIfCreated()
 * closeIfCreated}, which is idempotent and overlaps safely with the later
 * {@code DisposableBean.destroy()} of the factory beans. Each instance close is bounded
 * by its configured {@code easy.redis.shutdown.drain-timeout} plus a fixed margin; on
 * timeout the container shutdown proceeds and the close keeps running in the background
 * (a WARN is logged). Clients that were never materialized are not created here.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisClientLifecycle implements SmartLifecycle, BeanFactoryAware {

	/**
	 * Lifecycle phase of the Redis client shutdown: strictly below
	 * {@link WebServerGracefulShutdownLifecycle#SMART_LIFECYCLE_PHASE
	 * SMART_LIFECYCLE_PHASE}. Boot 2.7 sets the web graceful-shutdown phase to
	 * {@code SmartLifecycle.DEFAULT_PHASE} ({@code Integer.MAX_VALUE}), so this resolves
	 * to {@code Integer.MAX_VALUE - 1024}; Boot 3.5 sets it to
	 * {@code DEFAULT_PHASE - 1024}, so there it resolves to {@code DEFAULT_PHASE - 2048}.
	 * Referencing the Boot constant keeps the alignment explicit and compile-time inlined
	 * (no runtime dependency on the web layer).
	 */
	public static final int PHASE = WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE - 1024;

	/**
	 * Extra time granted on top of the per-instance drain timeout when waiting for a
	 * client close during lifecycle stop.
	 */
	static final long CLOSE_MARGIN_MILLIS = 5000;

	private static final Log logger = LogFactory.getLog(EasyRedisClientLifecycle.class);

	private final EasyRedisRegistryConfig registryConfig;

	private final AtomicBoolean running = new AtomicBoolean();

	private volatile ListableBeanFactory beanFactory;

	/**
	 * Create the lifecycle bridge.
	 * @param registryConfig the registry configuration
	 */
	public EasyRedisClientLifecycle(EasyRedisRegistryConfig registryConfig) {
		this.registryConfig = registryConfig;
	}

	@Override
	public void setBeanFactory(BeanFactory beanFactory) {
		this.beanFactory = (ListableBeanFactory) beanFactory;
	}

	@Override
	public void start() {
		this.running.set(true);
	}

	@Override
	public void stop() {
		this.running.set(false);
	}

	@Override
	public boolean isRunning() {
		return this.running.get();
	}

	@Override
	public boolean isAutoStartup() {
		return true;
	}

	@Override
	public int getPhase() {
		return PHASE;
	}

	@Override
	public void stop(Runnable callback) {
		this.running.set(false);
		try {
			closeCreatedClients();
		}
		finally {
			callback.run();
		}
	}

	private void closeCreatedClients() {
		ListableBeanFactory beans = this.beanFactory;
		if (beans == null) {
			return;
		}
		ExecutorService executor = Executors.newCachedThreadPool(new ShutdownThreadFactory());
		try {
			List<CloseTask> tasks = new ArrayList<>();
			for (String name : this.registryConfig.getInstanceNames()) {
				EasyRedisInstanceConfig config = this.registryConfig.getInstance(name);
				long budgetMillis = config.getShutdown().getDrainTimeout().toMillis() + CLOSE_MARGIN_MILLIS;
				tasks.add(new CloseTask(name, executor.submit(() -> closeIfCreated(beans, name)), budgetMillis));
			}
			for (CloseTask task : tasks) {
				await(task);
			}
		}
		finally {
			executor.shutdown();
		}
	}

	private static void await(CloseTask task) {
		try {
			task.future.get(task.budgetMillis, TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			logger.warn("Timed out after " + task.budgetMillis + "ms while closing Redis client '" + task.instanceName
					+ "'; continuing container shutdown (the close keeps running in the background)");
			task.future.cancel(true);
		}
		catch (Exception ex) {
			logger.warn("Failed to close Redis client '" + task.instanceName + "': " + ex);
		}
	}

	private static boolean closeIfCreated(ListableBeanFactory beans, String instanceName) {
		String beanName = EasyRedisClientRegistrar.clientBeanName(instanceName);
		if (!beans.containsBean(beanName)) {
			return false;
		}
		EasyRedisClientFactoryBean factoryBean = beans.getBean(BeanFactory.FACTORY_BEAN_PREFIX + beanName,
				EasyRedisClientFactoryBean.class);
		return factoryBean.closeIfCreated();
	}

	/**
	 * One in-flight client close with its bounded wait budget.
	 */
	private static final class CloseTask {

		private final String instanceName;

		private final Future<Boolean> future;

		private final long budgetMillis;

		private CloseTask(String instanceName, Future<Boolean> future, long budgetMillis) {
			this.instanceName = instanceName;
			this.future = future;
			this.budgetMillis = budgetMillis;
		}

	}

	/**
	 * Daemon thread factory: lifecycle-stop threads must never keep the JVM alive.
	 */
	private static final class ShutdownThreadFactory implements ThreadFactory {

		private int count;

		@Override
		public Thread newThread(Runnable runnable) {
			Thread thread = new Thread(runnable, "easy-redis-lifecycle-shutdown-" + (++this.count));
			thread.setDaemon(true);
			return thread;
		}

	}

}
