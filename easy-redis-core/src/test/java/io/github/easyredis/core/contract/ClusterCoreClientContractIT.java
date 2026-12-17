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

package io.github.easyredis.core.contract;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.ReadPreference;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.exception.CrossSlotException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.EasyRedisException;
import io.github.easyredis.core.ops.MultiHandle;
import io.github.easyredis.core.ops.MultiResult;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.cluster.PartitionSelectorException;
import io.lettuce.core.cluster.SlotHash;
import io.lettuce.core.cluster.api.StatefulRedisClusterConnection;
import io.lettuce.core.resource.ClientResources;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Binds the core client contract against a three-master cluster. Adds the
 * cluster-specific multi-key contract: implicit multi-key commands are rejected across
 * slots with a stable {@link EasyRedisErrorCode#CROSS_SLOT} signal, same-slot batches
 * (hash tags) stay atomic, and {@code multiSetAcrossSlots} is the explicit opt-in for
 * cross-slot batches.
 *
 * @author Easy Redis contributors
 */
@Tag("redis-contract")
class ClusterCoreClientContractIT extends CoreClientContract {

	@Override
	protected RedisDeploymentMode deploymentMode() {
		return RedisDeploymentMode.CLUSTER;
	}

	@Test
	@Order(99)
	void replicaReadConnectionIsReadyBeforeItsFirstCommand() {
		client().string().set("{replica-readiness}key", "value");
		RedisTopology topology = environment().getTopology();
		List<RedisNodeAddress> nodes = new ArrayList<>();
		topology.getNodes(RedisNodeRole.MASTER)
			.forEach(node -> nodes
				.add(RedisNodeAddress.of(node.getClientEndpoint().getHost(), node.getClientEndpoint().getPort())));
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("cluster-replica-ready", RedisMode.CLUSTER)
			.nodes(nodes)
			.cluster(ClusterSettings.defaults())
			.readPreference(ReadPreference.REPLICA)
			.commandTimeout(Duration.ofSeconds(10))
			.build();
		ClientResources lettuceResources = ClientResources.builder()
			.socketAddressResolver(new ContainerSocketAddressResolver(topology.addressResolver()))
			.build();
		LettuceConnectionFactory replicaFactory = null;
		try {
			long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
			while (true) {
				replicaFactory = new LettuceConnectionFactory(config,
						EasyRedisClientResources.external(lettuceResources));
				String response;
				try {
					StatefulRedisClusterConnection<byte[], byte[]> connection = (StatefulRedisClusterConnection<byte[], byte[]>) replicaFactory
						.getReadConnection();
					response = connection.sync().ping();
				}
				catch (PartitionSelectorException ex) {
					// A fresh Cluster can report replica offset zero until its first
					// replication event. Wait for a read candidate, never for a failed
					// connection or an UNKNOWN command result.
					replicaFactory.close();
					replicaFactory = null;
					if (System.nanoTime() >= deadline) {
						throw ex;
					}
					java.util.concurrent.locks.LockSupport.parkNanos(Duration.ofMillis(25).toNanos());
					continue;
				}
				// Replica reads are eventually consistent; PING proves readiness without
				// incorrectly requiring an immediate read of the triggering write.
				assertThat(response).isEqualTo("PONG");
				break;
			}
		}
		finally {
			if (replicaFactory != null) {
				replicaFactory.close();
			}
			lettuceResources.shutdown();
		}
	}

	@Test
	@Order(100)
	void implicitMultiKeyAcrossSlotsIsRejectedAtomically() {
		List<String> keys = keysOnDifferentSlots(2);
		String first = keys.get(0);
		String second = keys.get(1);
		Map<String, Object> values = new LinkedHashMap<>();
		values.put(first, "one");
		values.put(second, "two");
		assertThatThrownBy(() -> client().string().multiSet(values)).isInstanceOf(CrossSlotException.class)
			.satisfies((ex) -> {
				EasyRedisException unified = (EasyRedisException) ex;
				assertThat(unified.getErrorCode()).isEqualTo(EasyRedisErrorCode.CROSS_SLOT);
				assertThat(unified.getErrorCode().code()).isEqualTo("ER-CMD-003");
				assertThat(((CrossSlotException) unified).getSlots().size()).isGreaterThanOrEqualTo(2);
			});
		// The rejection is atomic: neither key was written.
		assertThat(client().string().get(first, String.class)).isNull();
		assertThat(client().string().get(second, String.class)).isNull();
	}

	@Test
	@Order(101)
	void explicitMultiSetAcrossSlotsIsTheOptInForCrossSlotBatches() {
		List<String> keys = keysOnDifferentSlots(2);
		String first = keys.get(0);
		String second = keys.get(1);
		Map<String, Object> values = new LinkedHashMap<>();
		values.put(first, "one");
		values.put(second, "two");
		client().string().multiSetAcrossSlots(values);
		assertThat(client().string().get(first, String.class)).isEqualTo("one");
		assertThat(client().string().get(second, String.class)).isEqualTo("two");
	}

	@Test
	@Order(102)
	void sameSlotMultiKeyStaysAtomicWithHashTags() {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("{contract-cluster}.a", "va");
		values.put("{contract-cluster}.b", "vb");
		client().string().multiSet(values);
		assertThat(
				client().string().multiGet(Arrays.asList("{contract-cluster}.a", "{contract-cluster}.b"), String.class))
			.containsExactly("va", "vb");
	}

	@Test
	@Order(103)
	void transactionAcrossSlotsIsRejected() {
		List<String> keys = keysOnDifferentSlots(2);
		String first = keys.get(0);
		String second = keys.get(1);
		AtomicReference<MultiHandle> handle = new AtomicReference<>();
		assertThatThrownBy(() -> {
			MultiResult result = client().transaction((commands) -> {
				commands.set(first, "one");
				handle.set(commands.set(second, "two"));
			});
			assertThat(result).isNotNull();
		}).isInstanceOf(EasyRedisException.class)
			.satisfies((ex) -> assertThat(((EasyRedisException) ex).getErrorCode())
				.isEqualTo(EasyRedisErrorCode.CROSS_SLOT));
	}

	/**
	 * Finds {@code count} logical keys that hash to different cluster slots. Slots are
	 * computed on the encoded keys (the client applies the configured {@code tck:} prefix
	 * before dispatch).
	 */
	private static List<String> keysOnDifferentSlots(int count) {
		Map<Integer, String> bySlot = new LinkedHashMap<>();
		for (int i = 0; i < 10_000 && bySlot.size() < count; i++) {
			String candidate = "contract-cluster-xslot-" + i;
			String encoded = KEY_PREFIX + candidate;
			int slot = SlotHash.getSlot(encoded.getBytes(StandardCharsets.UTF_8));
			bySlot.putIfAbsent(slot, candidate);
		}
		if (bySlot.size() < count) {
			throw new IllegalStateException("Unable to find " + count + " keys on different slots");
		}
		return new ArrayList<>(bySlot.values());
	}

}
