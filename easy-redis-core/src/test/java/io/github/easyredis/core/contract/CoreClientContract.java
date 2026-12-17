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

import java.io.Serializable;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import io.github.easyredis.core.admin.ScanRequest;
import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.SentinelSettings;
import io.github.easyredis.core.exception.ArbitraryEvalDisabledException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.exception.EasyRedisException;
import io.github.easyredis.core.exception.ScriptNotRegisteredException;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.GeoOps;
import io.github.easyredis.core.ops.GeoPosition;
import io.github.easyredis.core.ops.KeyTtl;
import io.github.easyredis.core.ops.MultiHandle;
import io.github.easyredis.core.ops.MultiResult;
import io.github.easyredis.core.ops.PipelineHandle;
import io.github.easyredis.core.ops.PipelineOutcome;
import io.github.easyredis.core.ops.PipelineResult;
import io.github.easyredis.core.ops.PubSubMessage;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.ScoredValue;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scan.ScanSession;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.script.LuaScript;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.testsupport.redis.ContainerSocketAddressResolver;
import io.github.easyredis.testsupport.redis.RedisDeploymentMode;
import io.github.easyredis.testsupport.redis.RedisEndpoint;
import io.github.easyredis.testsupport.redis.RedisNode;
import io.github.easyredis.testsupport.redis.RedisNodeRole;
import io.github.easyredis.testsupport.redis.RedisTestConfig;
import io.github.easyredis.testsupport.redis.RedisTestEnvironment;
import io.github.easyredis.testsupport.redis.RedisTopology;
import io.lettuce.core.resource.DefaultClientResources;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/**
 * Core client TCK: the mode-independent behaviour contract of the EasyRedis client facade
 * against a real Redis deployment. Covers every ops group (string, hash, list, set, zset,
 * key, geo, hyperloglog, script, pub/sub, scan, pipeline, transaction), the unified
 * exception model and the serializer round-trip wiring. Each of the four deployment modes
 * binds this contract through a concrete {@code *IT} subclass; mode-specific assertions
 * (cross-slot rejection, sentinel discovery) live in the subclasses.
 * <p>
 * Requires Docker. When Docker is unavailable the fixture fails closed with an actionable
 * message instead of skipping, assuming or mocking.
 *
 * @author Easy Redis contributors
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public abstract class CoreClientContract {

	/**
	 * Logical key prefix exercised by every contract method.
	 */
	protected static final String KEY_PREFIX = "tck:";

	/**
	 * Logical pub/sub channel prefix, independent from the key prefix.
	 */
	protected static final String CHANNEL_PREFIX = "tckchan:";

	private static final String INSTANCE_NAME = "core-tck";

	private RedisTestEnvironment environment;

	private io.lettuce.core.resource.ClientResources lettuceResources;

	private EasyRedisClientResources resources;

	private LettuceConnectionFactory factory;

	private DefaultEasyRedisClient client;

	/**
	 * The deployment mode this contract binds.
	 * @return the mode, never null
	 */
	protected abstract RedisDeploymentMode deploymentMode();

	@BeforeAll
	void startEnvironment() {
		this.environment = RedisTestEnvironment.start(RedisTestConfig.builder(deploymentMode()).build());
		RedisTopology topology = this.environment.getTopology();
		this.lettuceResources = DefaultClientResources.builder()
			.socketAddressResolver(new ContainerSocketAddressResolver(topology.addressResolver()))
			.build();
		this.resources = EasyRedisClientResources.external(this.lettuceResources);
		EasyRedisInstanceConfig config = instanceConfig(topology);
		this.factory = new LettuceConnectionFactory(config, this.resources);
		this.client = new DefaultEasyRedisClient(this.factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), CoreContractSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		this.factory.validate();
	}

	@AfterAll
	void stopEnvironment() {
		if (this.client != null) {
			this.client.close();
		}
		if (this.factory != null) {
			this.factory.close();
		}
		if (this.lettuceResources != null) {
			this.lettuceResources.shutdown();
		}
		if (this.environment != null) {
			this.environment.close();
		}
	}

	/**
	 * The client under contract.
	 * @return the client bound to the running topology
	 */
	protected final DefaultEasyRedisClient client() {
		return this.client;
	}

	/**
	 * The running topology fixture.
	 * @return the environment
	 */
	protected final RedisTestEnvironment environment() {
		return this.environment;
	}

	private static EasyRedisInstanceConfig instanceConfig(RedisTopology topology) {
		RedisMode mode = RedisMode.valueOf(topology.getMode().name());
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder(INSTANCE_NAME, mode)
			.keyPrefix(KEY_PREFIX)
			.channelPrefix(CHANNEL_PREFIX)
			.commandTimeout(Duration.ofSeconds(10));
		switch (mode) {
			case SENTINEL: {
				List<RedisNodeAddress> sentinels = clientAddresses(topology.getNodes(RedisNodeRole.SENTINEL));
				builder.nodes(sentinels).sentinel(SentinelSettings.of(topology.getMasterName(), sentinels, null));
				break;
			}
			case CLUSTER:
				builder.nodes(clientAddresses(topology.getNodes(RedisNodeRole.MASTER)))
					.cluster(ClusterSettings.defaults());
				break;
			default:
				builder.nodes(clientAddresses(topology.getNodes()));
		}
		return builder.build();
	}

	private static List<RedisNodeAddress> clientAddresses(List<RedisNode> nodes) {
		return nodes.stream().map((node) -> {
			RedisEndpoint endpoint = node.getClientEndpoint();
			return RedisNodeAddress.of(endpoint.getHost(), endpoint.getPort());
		}).collect(Collectors.toList());
	}

	// ---------------------------------------------------------------------
	// String ops: read/write, missing and TTL semantics
	// ---------------------------------------------------------------------

	@Test
	@Order(1)
	void stringReadWriteMissingAndTtlSemantics() {
		String key = "contract:string:basic";
		client().string().set(key, "hello");
		assertThat(client().string().get(key, String.class)).isEqualTo("hello");
		assertThat(client().string().get("contract:string:absent", String.class)).isNull();

		String ttlKey = "contract:string:ttl";
		client().string().set(ttlKey, "expiring", Duration.ofSeconds(30));
		KeyTtl ttl = client().keys().timeToLive(ttlKey);
		assertThat(ttl.isExpiring()).isTrue();
		assertThat(ttl.getTtl()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(30));

		String guard = "contract:string:nx";
		assertThat(client().string().setIfAbsent(guard, "first")).isTrue();
		assertThat(client().string().setIfAbsent(guard, "second")).isFalse();
		assertThat(client().string().get(guard, String.class)).isEqualTo("first");

		String counter = "contract:string:counter";
		assertThat(client().string().increment(counter)).isEqualTo(1);
		assertThat(client().string().increment(counter, 5)).isEqualTo(6);
		assertThat(client().string().decrement(counter, 2)).isEqualTo(4);

		assertThat(client().keys().delete(key)).isEqualTo(1);
		assertThat(client().string().get(key, String.class)).isNull();
	}

	// ---------------------------------------------------------------------
	// Serializer round-trip contract: String and POJO values
	// ---------------------------------------------------------------------

	@Test
	@Order(2)
	void serializerRoundTripContract() {
		String stringKey = "contract:ser:string";
		client().string().set(stringKey, "round-trip");
		assertThat(client().string().get(stringKey, String.class)).isEqualTo("round-trip");

		SamplePojo pojo = new SamplePojo("alpha", 42);
		String pojoKey = "contract:ser:pojo";
		client().string().set(pojoKey, pojo);
		assertThat(client().string().get(pojoKey, SamplePojo.class)).isEqualTo(pojo);

		String hashKey = "contract:ser:hash";
		client().hash().put(hashKey, "pojo", pojo);
		assertThat(client().hash().get(hashKey, "pojo", SamplePojo.class)).isEqualTo(pojo);
	}

	// ---------------------------------------------------------------------
	// Hash ops
	// ---------------------------------------------------------------------

	@Test
	@Order(3)
	void hashSemantics() {
		String key = "contract:hash:basic";
		client().hash().put(key, "f1", "v1");
		assertThat(client().hash().get(key, "f1", String.class)).isEqualTo("v1");
		Map<String, Object> more = new LinkedHashMap<>();
		more.put("f2", "v2");
		more.put("f3", "v3");
		client().hash().putAll(key, more);
		assertThat(client().hash().size(key)).isEqualTo(3);
		assertThat(client().hash().hasField(key, "f2")).isTrue();
		assertThat(client().hash().hasField(key, "absent")).isFalse();
		assertThat(client().hash().get(key, "absent", String.class)).isNull();
		assertThat(client().hash().fields(key)).containsExactlyInAnyOrder("f1", "f2", "f3");
		assertThat(client().hash().increment(key, "count", 3)).isEqualTo(3);
		assertThat(client().hash().delete(key, "f2")).isEqualTo(1);
		assertThat(client().hash().get(key, "f2", String.class)).isNull();
	}

	// ---------------------------------------------------------------------
	// List ops
	// ---------------------------------------------------------------------

	@Test
	@Order(4)
	void listSemantics() {
		String key = "contract:list:basic";
		assertThat(client().list().rightPush(key, "a", "b", "c")).isEqualTo(3);
		assertThat(client().list().range(key, 0, -1, String.class)).containsExactly("a", "b", "c");
		assertThat(client().list().leftPop(key, String.class)).isEqualTo("a");
		assertThat(client().list().rightPop(key, String.class)).isEqualTo("c");
		assertThat(client().list().size(key)).isEqualTo(1);
		assertThat(client().list().leftPop("contract:list:empty", String.class)).isNull();
	}

	// ---------------------------------------------------------------------
	// Set ops
	// ---------------------------------------------------------------------

	@Test
	@Order(5)
	void setSemantics() {
		String key = "contract:set:basic";
		assertThat(client().set().add(key, "a", "b", "c")).isEqualTo(3);
		assertThat(client().set().add(key, "a")).isEqualTo(0);
		assertThat(client().set().isMember(key, "b")).isTrue();
		assertThat(client().set().isMember(key, "absent")).isFalse();
		assertThat(client().set().size(key)).isEqualTo(3);
		assertThat(client().set().members(key, String.class)).containsExactlyInAnyOrder("a", "b", "c");
		assertThat(client().set().remove(key, "b")).isEqualTo(1);
		assertThat(client().set().isMember(key, "b")).isFalse();
		assertThat(client().set().pop("contract:set:absent", String.class)).isNull();
	}

	// ---------------------------------------------------------------------
	// ZSet ops
	// ---------------------------------------------------------------------

	@Test
	@Order(6)
	void zsetSemantics() {
		String key = "contract:zset:basic";
		assertThat(client().zset().add(key, "a", 1.0)).isTrue();
		assertThat(client().zset().addAll(key, Arrays.asList(ScoredValue.of("b", 2.0), ScoredValue.of("c", 3.0))))
			.isEqualTo(2);
		assertThat(client().zset().score(key, "c")).isEqualTo(3.0);
		assertThat(client().zset().score(key, "absent")).isNull();
		assertThat(client().zset().incrementScore(key, "a", 0.5)).isEqualTo(1.5);
		assertThat(client().zset().range(key, 0, -1, String.class)).containsExactly("a", "b", "c");
		assertThat(client().zset().size(key)).isEqualTo(3);
		assertThat(client().zset().remove(key, "c")).isEqualTo(1);
	}

	// ---------------------------------------------------------------------
	// Key ops: TTL tri-state, type, delete
	// ---------------------------------------------------------------------

	@Test
	@Order(7)
	void keyTtlAndTypeSemantics() {
		String key = "contract:key:basic";
		client().string().set(key, "v");
		assertThat(client().keys().exists(key)).isEqualTo(1);
		assertThat(client().keys().timeToLive(key).isPersistent()).isTrue();
		assertThat(client().keys().expire(key, Duration.ofSeconds(30))).isTrue();
		KeyTtl expiring = client().keys().timeToLive(key);
		assertThat(expiring.isExpiring()).isTrue();
		assertThat(expiring.getTtl()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(30));
		assertThat(client().keys().persist(key)).isTrue();
		assertThat(client().keys().timeToLive(key).isPersistent()).isTrue();
		assertThat(client().keys().type(key)).isEqualTo("string");
		assertThat(client().keys().timeToLive("contract:key:absent").isMissing()).isTrue();
		assertThat(client().keys().delete(key)).isEqualTo(1);
		assertThat(client().keys().exists(key)).isEqualTo(0);
	}

	// ---------------------------------------------------------------------
	// Geo ops
	// ---------------------------------------------------------------------

	@Test
	@Order(8)
	void geoSemantics() {
		String key = "contract:geo:cities";
		client().geo().add(key, 116.4074, 39.9042, "beijing");
		client().geo().add(key, 121.4737, 31.2304, "shanghai");
		GeoPosition position = client().geo().position(key, "beijing");
		assertThat(position.getLongitude()).isCloseTo(116.4074, within(0.01));
		assertThat(position.getLatitude()).isCloseTo(39.9042, within(0.01));
		assertThat(client().geo().position(key, "absent")).isNull();
		Double distance = client().geo().distance(key, "beijing", "shanghai", GeoOps.Unit.KILOMETERS);
		assertThat(distance).isNotNull().isBetween(1000.0, 1150.0);
		assertThat(client().geo().remove(key, "shanghai")).isEqualTo(1);
		assertThat(client().geo().position(key, "shanghai")).isNull();
	}

	// ---------------------------------------------------------------------
	// HyperLogLog ops
	// ---------------------------------------------------------------------

	@Test
	@Order(9)
	void hyperLogLogSemantics() {
		String key = "{contract:hll}.visitors";
		for (int i = 0; i < 100; i++) {
			client().hyperLogLog().add(key, "user-" + i);
		}
		assertThat(client().hyperLogLog().count(key)).isBetween(90L, 110L);
		String other = "{contract:hll}.other";
		client().hyperLogLog().add(other, "user-50", "user-500");
		String merged = "{contract:hll}.merged";
		client().hyperLogLog().merge(merged, key, other);
		assertThat(client().hyperLogLog().count(merged)).isBetween(95L, 115L);
	}

	// ---------------------------------------------------------------------
	// Multi-key same-slot semantics (hash tags keep the contract valid in
	// cluster mode; cross-slot rejection is asserted in the cluster subclass)
	// ---------------------------------------------------------------------

	@Test
	@Order(10)
	void multiKeySameSlotSemantics() {
		Map<String, Object> values = new LinkedHashMap<>();
		values.put("{contract-multi}.a", "va");
		values.put("{contract-multi}.b", "vb");
		client().string().multiSet(values);
		assertThat(client().string().multiGet(Arrays.asList("{contract-multi}.a", "{contract-multi}.b"), String.class))
			.containsExactly("va", "vb");
	}

	// ---------------------------------------------------------------------
	// Script ops: registered EVALSHA round-trip; arbitrary EVAL disabled
	// ---------------------------------------------------------------------

	@Test
	@Order(11)
	void scriptContract() {
		LuaScript script = LuaScript.of("contract-set-get",
				"redis.call('SET', KEYS[1], ARGV[1]); return redis.call('GET', KEYS[1])");
		client().script().register(script);
		assertThat(client().script().isRegistered("contract-set-get")).isTrue();
		String echoed = client().script()
			.execute("contract-set-get", Collections.singletonList("{contract-lua}.k"),
					Collections.singletonList((Object) "lua-value"), String.class);
		assertThat(echoed).isEqualTo("lua-value");
		assertThat(client().string().get("{contract-lua}.k", String.class)).isEqualTo("lua-value");

		assertThatThrownBy(() -> client().script()
			.execute("contract-not-registered", Collections.singletonList("{contract-lua}.k"), Collections.emptyList(),
					String.class))
			.isInstanceOf(ScriptNotRegisteredException.class)
			.satisfies((ex) -> assertThat(((EasyRedisException) ex).getErrorCode())
				.isEqualTo(EasyRedisErrorCode.SCRIPT_NOT_REGISTERED));

		assertThatThrownBy(() -> client().script()
			.eval("return 1", Collections.emptyList(), Collections.emptyList(), String.class))
			.isInstanceOf(ArbitraryEvalDisabledException.class)
			.satisfies((ex) -> assertThat(((EasyRedisException) ex).getErrorCode())
				.isEqualTo(EasyRedisErrorCode.ARBITRARY_EVAL_DISABLED));
	}

	// ---------------------------------------------------------------------
	// Pipeline: callback batch with per-handle outcomes
	// ---------------------------------------------------------------------

	@Test
	@Order(12)
	void pipelineContract() {
		AtomicReference<PipelineHandle> setHandle = new AtomicReference<>();
		AtomicReference<PipelineHandle> incrementHandle = new AtomicReference<>();
		PipelineResult result = client().pipeline((commands) -> {
			setHandle.set(commands.set("{contract-pipe}.a", "pipe-value"));
			commands.set("{contract-pipe}.b", "other");
			incrementHandle.set(commands.increment("{contract-pipe}.n"));
		});
		assertThat(result.size()).isEqualTo(3);
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(result.successCount()).isEqualTo(3);
		assertThat(result.outcome(setHandle.get())).isEqualTo(PipelineOutcome.SUCCESS);
		assertThat(result.value(setHandle.get(), String.class)).isEqualTo("OK");
		assertThat(result.value(incrementHandle.get(), Long.class)).isEqualTo(1L);
		assertThat(client().string().get("{contract-pipe}.a", String.class)).isEqualTo("pipe-value");
		assertThat(client().string().get("{contract-pipe}.b", String.class)).isEqualTo("other");
	}

	// ---------------------------------------------------------------------
	// Transaction: MULTI/EXEC atomicity
	// ---------------------------------------------------------------------

	@Test
	@Order(13)
	void transactionContract() {
		AtomicReference<MultiHandle> incrementHandle = new AtomicReference<>();
		MultiResult result = client().transaction((commands) -> {
			commands.set("{contract-tx}.a", "tx-value");
			incrementHandle.set(commands.increment("{contract-tx}.n"));
		});
		assertThat(result.isFullyResolved()).isTrue();
		assertThat(result.value(incrementHandle.get(), Long.class)).isEqualTo(1L);
		assertThat(client().string().get("{contract-tx}.a", String.class)).isEqualTo("tx-value");
	}

	// ---------------------------------------------------------------------
	// Scan: logical keys, prefix stripped, complete over the match subset
	// ---------------------------------------------------------------------

	@Test
	@Order(14)
	void scanContract() {
		Set<String> expected = new LinkedHashSet<>();
		for (int i = 0; i < 5; i++) {
			String key = "contract-scan:" + i;
			client().string().set(key, "v" + i);
			expected.add(key);
		}
		Set<String> found = new LinkedHashSet<>();
		try (ScanSession session = client().scan()
			.scan(ScanRequest.builder().match("contract-scan:*").count(50).build())) {
			while (session.hasNext()) {
				found.add(new String(session.next(), StandardCharsets.UTF_8));
			}
		}
		assertThat(found).isEqualTo(expected);
	}

	// ---------------------------------------------------------------------
	// Pub/Sub: logical channels, serializer-decoded payloads, idempotent close
	// ---------------------------------------------------------------------

	@Test
	@Order(15)
	void pubSubContract() throws InterruptedException {
		CountDownLatch latch = new CountDownLatch(1);
		AtomicReference<PubSubMessage> received = new AtomicReference<>();
		PubSubSubscription subscription = client().pubSub().subscribe("contract-events", (message) -> {
			received.set(message);
			latch.countDown();
		});
		boolean delivered = false;
		long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
		while (System.nanoTime() < deadline && !delivered) {
			client().pubSub().publish("contract-events", "hello-pubsub");
			delivered = latch.await(150, TimeUnit.MILLISECONDS);
		}
		assertThat(delivered).as("pub/sub message delivered to the subscribed listener").isTrue();
		assertThat(received.get().getChannel()).isEqualTo("contract-events");
		assertThat(received.get().payload(String.class)).isEqualTo("hello-pubsub");
		assertThat(subscription.isActive()).isTrue();
		subscription.close();
		subscription.close();
		assertThat(subscription.isActive()).isFalse();
	}

	// ---------------------------------------------------------------------
	// Unified exception model: stable error code and owning instance name
	// ---------------------------------------------------------------------

	@Test
	@Order(16)
	void unifiedExceptionContract() {
		assertThatThrownBy(() -> client().script()
			.execute("contract-missing-script", Collections.singletonList("{contract-exc}.k"), Collections.emptyList(),
					String.class))
			.isInstanceOf(EasyRedisException.class)
			.satisfies((ex) -> {
				EasyRedisException unified = (EasyRedisException) ex;
				assertThat(unified.getErrorCode()).isEqualTo(EasyRedisErrorCode.SCRIPT_NOT_REGISTERED);
				assertThat(unified.getErrorCode().code()).isEqualTo("ER-CMD-013");
				assertThat(unified.getInstanceName()).isEqualTo(INSTANCE_NAME);
				assertThat(unified.getMessage()).isNotBlank();
			});
	}

	/**
	 * Serializable sample payload for the serializer round-trip contract.
	 */
	public static final class SamplePojo implements Serializable {

		private static final long serialVersionUID = 1L;

		private final String name;

		private final long value;

		SamplePojo(String name, long value) {
			this.name = name;
			this.value = value;
		}

		/**
		 * The sample name.
		 * @return name
		 */
		public String getName() {
			return this.name;
		}

		/**
		 * The sample value.
		 * @return value
		 */
		public long getValue() {
			return this.value;
		}

		@Override
		public boolean equals(Object other) {
			if (this == other) {
				return true;
			}
			if (!(other instanceof SamplePojo)) {
				return false;
			}
			SamplePojo that = (SamplePojo) other;
			return this.value == that.value && Objects.equals(this.name, that.name);
		}

		@Override
		public int hashCode() {
			return Objects.hash(this.name, this.value);
		}

		@Override
		public String toString() {
			return "SamplePojo{name='" + this.name + "', value=" + this.value + "}";
		}

	}

}
