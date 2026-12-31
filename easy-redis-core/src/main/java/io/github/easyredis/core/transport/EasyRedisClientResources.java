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
package io.github.easyredis.core.transport;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.DefaultClientResources;
import io.lettuce.core.resource.SocketAddressResolver;

import io.github.easyredis.core.config.ClientResourcesSettings;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.EasyRedisException;

/**
 * Reference-counted lifecycle manager for Lettuce {@link ClientResources}. One shared
 * instance typically serves every connection factory in the registry; dedicated instances
 * serve instances that must not share event loops. Resources are created on first
 * {@link #acquire() acquire} and shut down exactly when the last {@link #release()
 * release} returns — reconnect storms or instance rebuilds can never leak event loops,
 * because creation and shutdown are both owned here.
 *
 * <p>
 * Externally supplied resources are <em>never</em> shut down by this class: the owner
 * that created them keeps their lifecycle.
 *
 * @author Easy Redis contributors
 */
public final class EasyRedisClientResources {

	private final Supplier<ClientResources> factory;

	private final Consumer<ClientResources> shutdown;

	private final boolean externallyManaged;

	private ClientResources resources;

	private int references;

	private boolean shutdownComplete;

	private EasyRedisClientResources(Supplier<ClientResources> factory, Consumer<ClientResources> shutdown,
			boolean externallyManaged) {
		this.factory = factory;
		this.shutdown = shutdown;
		this.externallyManaged = externallyManaged;
	}

	/**
	 * Create internally managed resources built on first acquire with bounded thread
	 * pools.
	 * @param settings the lifecycle settings
	 * @return an owned, internally managed holder
	 */
	public static EasyRedisClientResources owned(ClientResourcesSettings settings) {
		return owned(settings, null);
	}

	/**
	 * Create internally managed resources with a custom socket address resolver for
	 * container, NAT or other non-default network topologies.
	 * @param settings the lifecycle settings
	 * @param socketAddressResolver resolves Redis addresses; {@code null} uses Lettuce's
	 * default resolver
	 * @return an owned, internally managed holder
	 */
	public static EasyRedisClientResources owned(ClientResourcesSettings settings,
			SocketAddressResolver socketAddressResolver) {
		return new EasyRedisClientResources(() -> createOwnedResources(settings, socketAddressResolver),
				resources -> shutdownOwnedResources(resources, settings), false);
	}

	private static ClientResources createOwnedResources(ClientResourcesSettings settings,
			SocketAddressResolver socketAddressResolver) {
		CommandTimeoutEventExecutorGroup eventExecutors = new CommandTimeoutEventExecutorGroup(
				settings.getComputationThreads());
		try {
			DefaultClientResources.Builder builder = DefaultClientResources.builder()
				.ioThreadPoolSize(settings.getIoThreads())
				.computationThreadPoolSize(settings.getComputationThreads());
			if (socketAddressResolver != null) {
				builder.socketAddressResolver(socketAddressResolver);
			}
			return builder.eventExecutorGroup(eventExecutors).build();
		}
		catch (RuntimeException | Error ex) {
			eventExecutors.shutdownGracefully(0, settings.getShutdownTimeout().toMillis(), TimeUnit.MILLISECONDS);
			throw ex;
		}
	}

	private static void shutdownOwnedResources(ClientResources resources, ClientResourcesSettings settings) {
		try {
			resources.shutdown(settings.getShutdownQuietPeriod().toMillis(), settings.getShutdownTimeout().toMillis(),
					TimeUnit.MILLISECONDS);
		}
		finally {
			resources.eventExecutorGroup()
				.shutdownGracefully(settings.getShutdownQuietPeriod().toMillis(),
						settings.getShutdownTimeout().toMillis(), TimeUnit.MILLISECONDS);
		}
	}

	/**
	 * Wrap externally managed resources. {@link #release() release} never shuts them
	 * down.
	 * @param resources the external resources
	 * @return an externally managed holder
	 */
	public static EasyRedisClientResources external(ClientResources resources) {
		EasyRedisClientResources holder = new EasyRedisClientResources(() -> resources, resourcesToIgnore -> {
		}, true);
		holder.resources = resources;
		return holder;
	}

	/**
	 * Test seam: create an internally managed holder with explicit factory and shutdown
	 * actions.
	 * @param factory creates the resources on first acquire
	 * @param shutdown shuts the resources down at zero references
	 * @return an owned holder
	 */
	static EasyRedisClientResources owned(Supplier<ClientResources> factory, Consumer<ClientResources> shutdown) {
		return new EasyRedisClientResources(factory, shutdown, false);
	}

	/**
	 * Acquire the resources, creating them on first use. Every call must be matched by
	 * exactly one {@link #release() release}.
	 * @return the live resources
	 * @throws EasyRedisException when the holder is already shut down
	 */
	public synchronized ClientResources acquire() {
		if (this.shutdownComplete) {
			throw new EasyRedisException(EasyRedisErrorCode.CONNECTION_DISCONNECTED,
					"ClientResources are shut down; acquire after close is a lifecycle bug");
		}
		if (this.resources == null) {
			this.resources = this.factory.get();
		}
		this.references++;
		return this.resources;
	}

	/**
	 * Release one reference. When the last reference of internally managed resources is
	 * released, the resources are shut down with the configured bounded timeout.
	 */
	public synchronized void release() {
		if (this.references <= 0) {
			throw new EasyRedisException(EasyRedisErrorCode.CONNECTION_DISCONNECTED,
					"ClientResources released more often than acquired; lifecycle accounting is broken");
		}
		this.references--;
		if (this.references == 0 && !this.externallyManaged && !this.shutdownComplete) {
			ClientResources toShutdown = this.resources;
			this.resources = null;
			this.shutdownComplete = true;
			if (toShutdown != null) {
				this.shutdown.accept(toShutdown);
			}
		}
	}

	/**
	 * Return the current reference count.
	 * @return live references
	 */
	public synchronized int getReferences() {
		return this.references;
	}

	/**
	 * Whether the resources are owned externally and therefore never shut down here.
	 * @return {@code true} when externally managed
	 */
	public boolean isExternallyManaged() {
		return this.externallyManaged;
	}

	/**
	 * Whether internally managed resources have been shut down.
	 * @return {@code true} when shut down
	 */
	public synchronized boolean isShutdown() {
		return this.shutdownComplete;
	}

}
