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
package io.github.easyredis.core.generation;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.health.RedisHealth;
import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.AsyncEasyRedisClient;
import io.github.easyredis.core.ops.AsyncStringOps;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.StringOps;
import io.github.easyredis.core.scope.EasyRedisWorkScope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GenerationRoutingClientTests {

	@Test
	void directInjectedClientReceivesNewCommandsAndUnusedOldClientCloses() {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofSeconds(1));
		router.string().set("key", "one");
		assertThat(first.values.get("key")).isEqualTo("one");
		assertThat(router.publish(second.client())).isEqualTo(1);
		router.string().set("key", "two");
		assertThat(second.values.get("key")).isEqualTo("two");
		assertThat(first.closed).isTrue();
		assertThat(router.currentGeneration()).isEqualTo(1);
		router.close();
		assertThat(second.closed).isTrue();
	}

	@Test
	void scopeLeasePinsOldClientUntilClose() {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofSeconds(1));
		EasyRedisWorkScope scope = router.openScope();
		router.publish(second.client());
		assertThat(first.closed).isFalse();
		scope.close();
		assertThat(first.closed).isTrue();
		router.close();
	}

	@Test
	void asyncLeaseEndsOnlyWhenFutureCompletes() {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofSeconds(1));
		CompletableFuture<String> pending = first.pending;
		first.asyncResult = pending;
		assertThat(router.async().string().get("key", String.class)).isSameAs(pending);
		router.publish(second.client());
		assertThat(first.closed).isFalse();
		pending.complete("done");
		assertThat(first.closed).isTrue();
		router.close();
	}

	@Test
	void readinessFailureRejectsAndClosesNewClient() {
		FakeClient first = new FakeClient("first");
		FakeClient rejected = new FakeClient("rejected");
		rejected.healthy = false;
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofSeconds(1));
		assertThatThrownBy(() -> router.publish(rejected.client())).isInstanceOf(GenerationNotReadyException.class);
		assertThat(rejected.closed).isTrue();
		assertThat(router.currentGeneration()).isZero();
		router.close();
	}

	@Test
	void oldGenerationHasBoundedRetentionEvenWithHeldScope() throws Exception {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofMillis(40));
		EasyRedisWorkScope scope = router.openScope();
		router.publish(second.client());
		Thread.sleep(100);
		assertThat(first.closed).isTrue();
		scope.close();
		router.close();
	}

	@Test
	void closedManagerRejectsNewWork() {
		FakeClient first = new FakeClient("first");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofSeconds(1));
		router.close();
		assertThatThrownBy(() -> router.string().get("key", String.class))
			.isInstanceOf(EasyRedisGenerationException.class);
	}

	private static final class FakeClient {

		private final String name;

		private final Map<String, Object> values = new ConcurrentHashMap<>();

		private final CompletableFuture<String> pending = new CompletableFuture<>();

		private CompletableFuture<String> asyncResult;

		private boolean closed;

		private boolean healthy = true;

		private final EasyRedisClient proxy;

		private FakeClient(String name) {
			this.name = name;
			this.proxy = (EasyRedisClient) Proxy.newProxyInstance(EasyRedisClient.class.getClassLoader(),
					new Class<?>[] { EasyRedisClient.class }, handler());
		}

		private EasyRedisClient client() {
			return this.proxy;
		}

		private InvocationHandler handler() {
			return (proxy, method, args) -> {
				switch (method.getName()) {
					case "getInstanceName":
						return this.name;
					case "close":
						this.closed = true;
						return null;
					case "healthChecker":
						return healthChecker();
					case "string":
						return stringOps();
					case "async":
						return asyncClient();
					case "openScope":
						return scope();
					case "pubSub":
						return pubSub();
					case "metrics":
						return EasyRedisMetrics.noop();
					default:
						throw new UnsupportedOperationException(method.getName());
				}
			};
		}

		private RedisHealthChecker healthChecker() {
			return new RedisHealthChecker() {
				@Override
				public String instanceName() {
					return FakeClient.this.name;
				}

				@Override
				public RedisHealth check() {
					return FakeClient.this.healthy ? RedisHealth.up() : RedisHealth.down();
				}
			};
		}

		private StringOps stringOps() {
			return (StringOps) Proxy.newProxyInstance(StringOps.class.getClassLoader(),
					new Class<?>[] { StringOps.class }, (proxy, method, args) -> {
						if ("get".equals(method.getName())) {
							return this.values.get(args[0]);
						}
						if ("set".equals(method.getName())) {
							this.values.put((String) args[0], args[1]);
							return null;
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

		private AsyncEasyRedisClient asyncClient() {
			return (AsyncEasyRedisClient) Proxy.newProxyInstance(AsyncEasyRedisClient.class.getClassLoader(),
					new Class<?>[] { AsyncEasyRedisClient.class }, (proxy, method, args) -> {
						if ("string".equals(method.getName())) {
							return asyncString();
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

		private AsyncStringOps asyncString() {
			return (AsyncStringOps) Proxy.newProxyInstance(AsyncStringOps.class.getClassLoader(),
					new Class<?>[] { AsyncStringOps.class }, (proxy, method, args) -> {
						if ("get".equals(method.getName())) {
							return this.asyncResult == null
									? CompletableFuture.completedFuture(this.values.get(args[0])) : this.asyncResult;
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

		private EasyRedisWorkScope scope() {
			return (EasyRedisWorkScope) Proxy.newProxyInstance(EasyRedisWorkScope.class.getClassLoader(),
					new Class<?>[] { EasyRedisWorkScope.class }, (proxy, method, args) -> {
						if ("close".equals(method.getName())) {
							return null;
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

		private Object pubSub() {
			return Proxy.newProxyInstance(io.github.easyredis.core.ops.PubSubOps.class.getClassLoader(),
					new Class<?>[] { io.github.easyredis.core.ops.PubSubOps.class }, (proxy, method, args) -> {
						if ("subscribe".equals(method.getName())) {
							return Proxy.newProxyInstance(PubSubSubscription.class.getClassLoader(),
									new Class<?>[] { PubSubSubscription.class },
									(subscription, subscriptionMethod, subscriptionArgs) -> {
										if ("close".equals(subscriptionMethod.getName())) {
											return null;
										}
										return null;
									});
						}
						if ("publish".equals(method.getName())) {
							return null;
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

	}

}
