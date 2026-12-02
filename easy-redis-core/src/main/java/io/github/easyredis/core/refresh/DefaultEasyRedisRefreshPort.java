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
package io.github.easyredis.core.refresh;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.instance.InstanceRegistry;
import io.github.easyredis.core.transport.SharedClientResources;

/**
 * Serialized, transactional refresh coordinator. A refresh either publishes the complete
 * candidate registry and prepared shared resources, or leaves both previous snapshots in
 * place. Event observers are isolated from the transaction and from one another.
 *
 * @author Easy Redis contributors
 */
public final class DefaultEasyRedisRefreshPort implements EasyRedisRefreshPort, AutoCloseable {

	private final Object monitor = new Object();

	private final SharedClientResources resources;

	private final Consumer<EasyRedisRefreshEvent> eventPublisher;

	private final Supplier<EasyRedisRegistryConfig> configurationSource;

	private final CopyOnWriteArrayList<Consumer<EasyRedisRefreshEvent>> listeners = new CopyOnWriteArrayList<>();

	private final Map<String, List<EasyRedisInstanceRefresher>> refreshers = new LinkedHashMap<>();

	private volatile EasyRedisRegistryConfig registryConfig;

	private volatile InstanceRegistry instanceRegistry;

	private long sequence;

	private boolean closed;

	/**
	 * Create a coordinator with framework-owned shared resources.
	 * @param initialConfig validated initial configuration
	 */
	public DefaultEasyRedisRefreshPort(EasyRedisRegistryConfig initialConfig) {
		this(initialConfig, SharedClientResources.owned(initialConfig.getClientResources()), event -> {
		});
	}

	/**
	 * Create a coordinator with explicit shared resources.
	 * @param initialConfig validated initial configuration
	 * @param resources shared resource coordinator
	 * @param eventPublisher integration event publisher; observer failures are isolated
	 */
	public DefaultEasyRedisRefreshPort(EasyRedisRegistryConfig initialConfig, SharedClientResources resources,
			Consumer<EasyRedisRefreshEvent> eventPublisher) {
		this(initialConfig, resources, eventPublisher, () -> {
			throw new IllegalStateException("No bound configuration source; use refresh(candidate)");
		});
	}

	/**
	 * Create a coordinator backed by a complete configuration source.
	 * @param initialConfig validated initial configuration
	 * @param resources shared resource coordinator
	 * @param eventPublisher integration event publisher
	 * @param configurationSource source re-read by each no-argument refresh
	 */
	public DefaultEasyRedisRefreshPort(EasyRedisRegistryConfig initialConfig, SharedClientResources resources,
			Consumer<EasyRedisRefreshEvent> eventPublisher, Supplier<EasyRedisRegistryConfig> configurationSource) {
		this.registryConfig = Objects.requireNonNull(initialConfig, "initialConfig");
		this.instanceRegistry = InstanceRegistry.of(initialConfig);
		this.resources = Objects.requireNonNull(resources, "resources");
		this.eventPublisher = Objects.requireNonNull(eventPublisher, "eventPublisher");
		this.configurationSource = Objects.requireNonNull(configurationSource, "configurationSource");
		for (String name : initialConfig.getInstanceNames()) {
			this.refreshers.put(name, new ArrayList<>());
		}
	}

	@Override
	public EasyRedisRefreshResult refresh() {
		return refresh(this.configurationSource);
	}

	@Override
	public EasyRedisRefreshResult refresh(Supplier<EasyRedisRegistryConfig> configurationSource) {
		Objects.requireNonNull(configurationSource, "configurationSource");
		synchronized (this.monitor) {
			EasyRedisRegistryConfig previous = this.registryConfig;
			EasyRedisRegistryConfig candidate;
			HotUpdatePolicy.Diff diff;
			try {
				if (this.closed) {
					throw new IllegalStateException("Refresh port is closed");
				}
				candidate = configurationSource.get();
				diff = HotUpdatePolicy.compare(previous, candidate);
			}
			catch (RuntimeException | Error ex) {
				return failed(previous, ex);
			}
			if (!diff.isChanged()) {
				return publish(previous, previous, Collections.emptySet(), EasyRedisRefreshEvent.Status.UNCHANGED,
						null);
			}
			SharedClientResources.PreparedRebuild prepared = null;
			InstanceRegistry candidateRegistry = InstanceRegistry.of(candidate);
			List<Attempt> attempts = new ArrayList<>();
			try {
				if (diff.isResourcesChanged()) {
					prepared = this.resources.prepare(candidate.getClientResources());
				}
				for (String name : previous.getInstanceNames()) {
					if (!diff.isInstanceChanged(name)) {
						continue;
					}
					EasyRedisInstanceConfig oldConfig = previous.getInstance(name);
					EasyRedisInstanceConfig newConfig = candidate.getInstance(name);
					for (EasyRedisInstanceRefresher refresher : this.refreshers.get(name)) {
						Attempt attempt = new Attempt(refresher, oldConfig, newConfig);
						attempts.add(attempt);
						refresher.apply(oldConfig, newConfig);
					}
				}
				if (prepared != null) {
					prepared.commit();
				}
				this.registryConfig = candidate;
				this.instanceRegistry = candidateRegistry;
				return publish(previous, candidate, diff.changedKeys(), EasyRedisRefreshEvent.Status.UPDATED, null);
			}
			catch (RuntimeException | Error ex) {
				rollback(attempts, ex);
				if (prepared != null) {
					abortPrepared(prepared, ex);
				}
				return failed(previous, ex);
			}
		}
	}

	private void rollback(List<Attempt> attempts, Throwable failure) {
		for (int i = attempts.size() - 1; i >= 0; i--) {
			Attempt attempt = attempts.get(i);
			try {
				attempt.refresher.rollback(attempt.previous, attempt.candidate);
			}
			catch (RuntimeException | Error rollbackFailure) {
				failure.addSuppressed(rollbackFailure);
			}
		}
	}

	private void abortPrepared(SharedClientResources.PreparedRebuild prepared, Throwable failure) {
		try {
			prepared.abort();
		}
		catch (RuntimeException | Error abortFailure) {
			failure.addSuppressed(abortFailure);
		}
	}

	/**
	 * Register a runtime participant for an existing instance. Dynamic instance addition
	 * is deliberately rejected.
	 * @param instanceName stable configured instance name
	 * @param refresher participant
	 * @return idempotent deregistration handle
	 */
	public AutoCloseable register(String instanceName, EasyRedisInstanceRefresher refresher) {
		Objects.requireNonNull(refresher, "refresher");
		synchronized (this.monitor) {
			List<EasyRedisInstanceRefresher> registered = this.refreshers.get(instanceName);
			if (registered == null) {
				throw new IllegalArgumentException(
						"Cannot register refresher for dynamic instance '" + instanceName + "'");
			}
			registered.add(refresher);
			return () -> {
				synchronized (this.monitor) {
					registered.remove(refresher);
				}
			};
		}
	}

	/** Add an isolated in-process event listener. */
	public void addListener(Consumer<EasyRedisRefreshEvent> listener) {
		this.listeners.add(Objects.requireNonNull(listener, "listener"));
	}

	/**
	 * @return a lease pinned to the current shared resource generation
	 */
	public SharedClientResources.Lease acquireClientResources() {
		return this.resources.acquire();
	}

	@Override
	public InstanceRegistry getInstanceRegistry() {
		return this.instanceRegistry;
	}

	@Override
	public EasyRedisRegistryConfig getRegistryConfig() {
		return this.registryConfig;
	}

	private EasyRedisRefreshResult failed(EasyRedisRegistryConfig current, Throwable failure) {
		return publish(current, current, Collections.emptySet(), EasyRedisRefreshEvent.Status.FAILED, failure);
	}

	private EasyRedisRefreshResult publish(EasyRedisRegistryConfig previous, EasyRedisRegistryConfig current,
			java.util.Set<String> changedKeys, EasyRedisRefreshEvent.Status status, Throwable failure) {
		EasyRedisRefreshEvent event = new EasyRedisRefreshEvent(++this.sequence, status, previous, current, changedKeys,
				failure);
		notifyOne(this.eventPublisher, event);
		for (Consumer<EasyRedisRefreshEvent> listener : this.listeners) {
			notifyOne(listener, event);
		}
		return new EasyRedisRefreshResult(event);
	}

	private static void notifyOne(Consumer<EasyRedisRefreshEvent> listener, EasyRedisRefreshEvent event) {
		try {
			listener.accept(event);
		}
		catch (RuntimeException ex) {
			// Administrative observers must not roll back or suppress later
			// notifications.
		}
	}

	/** Close the manager reference after clients have released their own leases. */
	public void close() {
		synchronized (this.monitor) {
			if (!this.closed) {
				this.closed = true;
				this.resources.close();
			}
		}
	}

	private static final class Attempt {

		private final EasyRedisInstanceRefresher refresher;

		private final EasyRedisInstanceConfig previous;

		private final EasyRedisInstanceConfig candidate;

		private Attempt(EasyRedisInstanceRefresher refresher, EasyRedisInstanceConfig previous,
				EasyRedisInstanceConfig candidate) {
			this.refresher = refresher;
			this.previous = previous;
			this.candidate = candidate;
		}

	}

}
