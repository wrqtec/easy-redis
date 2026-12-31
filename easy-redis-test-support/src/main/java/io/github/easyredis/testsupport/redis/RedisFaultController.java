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
package io.github.easyredis.testsupport.redis;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import eu.rekawek.toxiproxy.Proxy;
import eu.rekawek.toxiproxy.model.Toxic;
import eu.rekawek.toxiproxy.model.ToxicDirection;
import io.github.easyredis.testsupport.redis.internal.BoundedExecutor;
import org.testcontainers.containers.GenericContainer;

/**
 * Bounded failure-injection operations for a running fixture. Client connections use
 * proxy endpoints, while discovery and reshard control operations can bypass proxies
 * through direct endpoints.
 *
 * @author Easy Redis contributors
 */
public final class RedisFaultController {

	static final String LATENCY_TOXIC = "easy-redis-latency";

	private final RedisTestConfig config;

	private final RedisTopology topology;

	private final Map<String, Proxy> proxies;

	private final Map<String, GenericContainer<?>> containers;

	/**
	 * Create a controller over real proxies and containers. Applications normally obtain
	 * this from {@link RedisTestEnvironment#faults() faults} rather than constructing it.
	 * @param config environment configuration
	 * @param topology current immutable topology
	 * @param proxies proxies keyed by node id, or an empty map when proxies are disabled
	 * @param containers containers keyed by node id
	 */
	public RedisFaultController(RedisTestConfig config, RedisTopology topology, Map<String, Proxy> proxies,
			Map<String, GenericContainer<?>> containers) {
		this.config = config;
		this.topology = topology;
		this.proxies = Collections.unmodifiableMap(new LinkedHashMap<>(proxies));
		this.containers = Collections.unmodifiableMap(new LinkedHashMap<>(containers));
	}

	/**
	 * Disable a node's proxy, dropping its client-facing connectivity.
	 * @param nodeId the stable node id
	 */
	public void disconnect(String nodeId) {
		Proxy proxy = proxy(nodeId);
		bounded("disconnect " + nodeId, new IoAction() {
			@Override
			public void run() throws Exception {
				proxy.disable();
			}
		});
	}

	/**
	 * Create a client-facing partition by disabling the selected proxy.
	 * @param nodeId the stable node id
	 */
	public void partition(String nodeId) {
		disconnect(nodeId);
	}

	/**
	 * Re-enable a previously disconnected or partitioned proxy.
	 * @param nodeId the stable node id
	 */
	public void reconnect(String nodeId) {
		Proxy proxy = proxy(nodeId);
		bounded("reconnect " + nodeId, new IoAction() {
			@Override
			public void run() throws Exception {
				proxy.enable();
			}
		});
	}

	/**
	 * Add downstream latency to a node's client traffic.
	 * @param nodeId the stable node id
	 * @param latency a positive latency accepted by Toxiproxy
	 */
	public void addLatency(String nodeId, Duration latency) {
		if (latency == null || latency.isNegative() || latency.isZero()) {
			throw new IllegalArgumentException("latency must be positive");
		}
		Proxy proxy = proxy(nodeId);
		bounded("add latency to " + nodeId, new IoAction() {
			@Override
			public void run() throws Exception {
				clearLatencyToxic(proxy);
				proxy.toxics().latency(LATENCY_TOXIC, ToxicDirection.DOWNSTREAM, latency.toMillis());
			}
		});
	}

	/**
	 * Remove this fixture's latency toxic without affecting other toxics.
	 * @param nodeId the stable node id
	 */
	public void clearLatency(String nodeId) {
		Proxy proxy = proxy(nodeId);
		bounded("clear latency for " + nodeId, new IoAction() {
			@Override
			public void run() throws Exception {
				clearLatencyToxic(proxy);
			}
		});
	}

	/**
	 * Re-enable every proxy and remove all toxics from this fixture.
	 */
	public void reset() {
		for (Map.Entry<String, Proxy> entry : this.proxies.entrySet()) {
			reconnect(entry.getKey());
		}
		bounded("reset Toxiproxy", new IoAction() {
			@Override
			public void run() throws Exception {
				for (Proxy proxy : RedisFaultController.this.proxies.values()) {
					List<? extends Toxic> toxics = proxy.toxics().getAll();
					for (Toxic toxic : toxics) {
						toxic.remove();
					}
				}
			}
		});
	}

	/**
	 * Stop the first master container to exercise real failover. The operation is
	 * intentionally not automatically undone; recreate the environment for a clean
	 * topology after a kill-master test.
	 */
	public void killMaster() {
		GenericContainer<?> master = this.containers.get(this.topology.getMaster().getId());
		BoundedExecutor.run("kill Redis master " + this.topology.getMaster().getId(), this.config.getShutdownTimeout(),
				new Runnable() {
					@Override
					public void run() {
						master.stop();
					}
				});
	}

	/**
	 * Move an empty Cluster hash slot using raw Redis commands. Non-empty slots are
	 * rejected rather than silently losing keys; full key migration belongs to a
	 * higher-level reshard test.
	 * @param slot slot between 0 and 16383
	 * @param sourceNodeId current master fixture id
	 * @param targetNodeId destination master fixture id
	 */
	public void reshardEmptySlot(int slot, String sourceNodeId, String targetNodeId) {
		RedisProbes.reshardEmptySlot(this.topology, slot, this.topology.getNode(sourceNodeId),
				this.topology.getNode(targetNodeId), this.config.getCommandTimeout());
	}

	/**
	 * Return stable ids for which Toxiproxy fault injection is available.
	 * @return immutable proxy ids, empty when Toxiproxy is disabled
	 */
	public Set<String> getProxiedNodeIds() {
		return Collections.unmodifiableSet(this.proxies.keySet());
	}

	private Proxy proxy(String nodeId) {
		this.topology.getNode(nodeId);
		Proxy proxy = this.proxies.get(nodeId);
		if (proxy == null) {
			throw new IllegalStateException("Toxiproxy is disabled or has no proxy for node " + nodeId);
		}
		return proxy;
	}

	private void bounded(String operation, final IoAction action) {
		BoundedExecutor.call(operation, this.config.getCommandTimeout(), new Callable<Void>() {
			@Override
			public Void call() throws Exception {
				action.run();
				return null;
			}
		});
	}

	private static void clearLatencyToxic(Proxy proxy) throws Exception {
		for (Toxic toxic : proxy.toxics().getAll()) {
			if (LATENCY_TOXIC.equals(toxic.getName())) {
				toxic.remove();
			}
		}
	}

	private interface IoAction {

		void run() throws Exception;

	}

}
