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
package io.github.easyredis.core.health;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.lettuce.core.api.StatefulConnection;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.cluster.models.partitions.Partitions;
import io.lettuce.core.cluster.models.partitions.RedisClusterNode;

import io.github.easyredis.core.config.HealthCheckSettings;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Lettuce-based {@link RedisHealthChecker} (design §12, ER-132). Every probe is an
 * asynchronous PING bounded by the configured probe timeout — no unbounded synchronous
 * call is ever made from a health check. Results are cached for the configured TTL and
 * probes are single-flight: while one thread probes, concurrent callers receive the last
 * known result (or {@link RedisHealthStatus#UNKNOWN UNKNOWN} when nothing was ever
 * observed) instead of piling onto Redis.
 *
 * <p>
 * Standalone, master-replica and sentinel instances are {@link RedisHealthStatus#UP UP}
 * when PING succeeds. For Cluster, PING is only a prerequisite: the partition table must
 * additionally show at least one master and full coverage of all 16384 hash slots,
 * otherwise the instance is {@link RedisHealthStatus#DEGRADED DEGRADED} (or
 * {@link RedisHealthStatus#DOWN DOWN} when the topology holds no node at all). A
 * partition table that cannot be read yields {@link RedisHealthStatus#UNKNOWN UNKNOWN}
 * rather than a guess.
 *
 * @author Easy Redis contributors
 */
public final class LettuceRedisHealthChecker implements RedisHealthChecker {

	/**
	 * Total number of hash slots in a Redis Cluster.
	 */
	public static final int CLUSTER_SLOT_COUNT = 16384;

	private final EasyRedisConnectionFactory connectionFactory;

	private final HealthCheckSettings settings;

	private final AtomicBoolean probeInFlight = new AtomicBoolean();

	private volatile RedisHealth lastResult;

	private volatile long lastProbeNanos;

	/**
	 * Create a checker for one instance.
	 * @param connectionFactory the connection factory owning the probed connections
	 * @param settings health-check tuning
	 */
	public LettuceRedisHealthChecker(EasyRedisConnectionFactory connectionFactory, HealthCheckSettings settings) {
		if (connectionFactory == null) {
			throw new IllegalArgumentException("connectionFactory must not be null");
		}
		if (settings == null) {
			throw new IllegalArgumentException("settings must not be null");
		}
		this.connectionFactory = connectionFactory;
		this.settings = settings;
	}

	@Override
	public String instanceName() {
		return this.connectionFactory.getInstanceName();
	}

	@Override
	public RedisHealth check() {
		RedisHealth cached = this.lastResult;
		if (cached != null && !cacheExpired()) {
			return cached;
		}
		if (!this.probeInFlight.compareAndSet(false, true)) {
			return (cached != null) ? cached : unknownWithoutHistory();
		}
		try {
			RedisHealth probed = probe();
			this.lastResult = probed;
			this.lastProbeNanos = System.nanoTime();
			return probed;
		}
		finally {
			this.probeInFlight.set(false);
		}
	}

	private boolean cacheExpired() {
		long elapsed = System.nanoTime() - this.lastProbeNanos;
		return elapsed < 0 || elapsed >= this.settings.getCacheTtl().toNanos();
	}

	private RedisHealth unknownWithoutHistory() {
		Map<String, Object> details = baseDetails();
		details.put("reason", "probe in flight");
		return RedisHealth.unknown(details);
	}

	private Map<String, Object> baseDetails() {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("mode", this.connectionFactory.getMode().propertyId());
		return details;
	}

	private RedisHealth probe() {
		StatefulConnection<byte[], byte[]> connection = this.connectionFactory.getConnection();
		Map<String, Object> details = baseDetails();
		details.put("probedAtEpochMillis", System.currentTimeMillis());
		try {
			ping(connection).get(this.settings.getProbeTimeout().toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			details.put("lastErrorType", ex.getClass().getSimpleName());
			return RedisHealth.down(details);
		}
		catch (Exception ex) {
			details.put("lastErrorType", errorType(ex));
			return RedisHealth.down(details);
		}
		if (this.connectionFactory.getMode() != RedisMode.CLUSTER) {
			return RedisHealth.up(details);
		}
		return probeClusterTopology(connection, details);
	}

	private RedisHealth probeClusterTopology(StatefulConnection<byte[], byte[]> connection,
			Map<String, Object> details) {
		Partitions partitions = readPartitions(connection, details);
		if (partitions == null) {
			return RedisHealth.unknown(details);
		}
		int nodeCount = 0;
		int masterCount = 0;
		long slotsCovered = 0;
		try {
			for (RedisClusterNode node : partitions) {
				if (node == null) {
					continue;
				}
				nodeCount++;
				if (node.is(RedisClusterNode.NodeFlag.MASTER)) {
					masterCount++;
					List<Integer> slots = node.getSlots();
					if (slots != null) {
						slotsCovered += slots.size();
					}
				}
			}
		}
		catch (Exception ex) {
			details.put("lastErrorType", errorType(ex));
			return RedisHealth.unknown(details);
		}
		details.put("masterCount", masterCount);
		details.put("slotsCovered", slotsCovered);
		if (nodeCount == 0) {
			return RedisHealth.down(details);
		}
		if (masterCount == 0 || slotsCovered < CLUSTER_SLOT_COUNT) {
			return RedisHealth.degraded(details);
		}
		return RedisHealth.up(details);
	}

	private Partitions readPartitions(StatefulConnection<byte[], byte[]> connection, Map<String, Object> details) {
		if (!(connection instanceof StatefulRedisClusterConnection)) {
			details.put("reason", "connection does not expose the cluster topology");
			return null;
		}
		try {
			return ((StatefulRedisClusterConnection<?, ?>) connection).getPartitions();
		}
		catch (Exception ex) {
			details.put("lastErrorType", errorType(ex));
			return null;
		}
	}

	/**
	 * Issue an asynchronous PING on whatever command facade the connection exposes.
	 * @param connection the multiplexed connection
	 * @return the ping future
	 */
	@SuppressWarnings("unchecked")
	static io.lettuce.core.RedisFuture<String> ping(StatefulConnection<byte[], byte[]> connection) {
		if (connection instanceof StatefulRedisClusterConnection) {
			return ((StatefulRedisClusterConnection<byte[], byte[]>) connection).async().ping();
		}
		return ((StatefulRedisConnection<byte[], byte[]>) connection).async().ping();
	}

	private static String errorType(Throwable ex) {
		Throwable current = ex;
		while (current instanceof ExecutionException && current.getCause() != null) {
			current = current.getCause();
		}
		return current.getClass().getSimpleName();
	}

}
