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
import java.util.Collections;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.health.RedisHealth;
import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.admin.ScanRequest;
import io.github.easyredis.core.exception.ScanCursorInvalidatedException;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.AsyncEasyRedisClient;
import io.github.easyredis.core.ops.AsyncStringOps;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.StringOps;
import io.github.easyredis.core.scan.CompositeScanCursor;
import io.github.easyredis.core.scan.NodeCursor;
import io.github.easyredis.core.scan.ScanManager;
import io.github.easyredis.core.scan.ScanSession;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.scope.WorkToken;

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

	@Test
	void scanSessionExpiresWithOldGenerationAndRequiresFreshScan() throws Exception {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofMillis(40));
		ScanSession session = router.scan().scan(ScanRequest.builder().build());
		CompositeScanCursor oldCursor = session.cursor();
		assertThat(oldCursor.getClientGeneration()).isEqualTo(0L);
		router.publish(second.client());
		assertThatThrownBy(() -> router.scan().resume(oldCursor)).isInstanceOf(EasyRedisGenerationException.class)
			.hasMessageContaining("restart with a fresh scan");
		await(first::isClosed);
		assertThatThrownBy(session::hasNext).isInstanceOf(ScanCursorInvalidatedException.class)
			.hasMessageContaining("restart the scan");
		session.close();
		router.close();
	}

	@Test
	void pubSubSubscriptionIsRebuiltAcrossMultipleGenerations() {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		FakeClient third = new FakeClient("third");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofMillis(40));
		PubSubSubscription subscription = router.pubSub().subscribe("events", message -> {
		});
		router.publish(second.client());
		await(() -> second.subscriptionCount == 1);
		router.publish(third.client());
		await(() -> third.subscriptionCount == 1);
		await(first::isClosed);
		await(second::isClosed);
		subscription.close();
		router.close();
	}

	@Test
	void failedPubSubResubscribeRetriesOnTheNextGeneration() {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		second.failNextSubscription = true;
		FakeClient third = new FakeClient("third");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofMillis(40));
		PubSubSubscription subscription = router.pubSub().subscribe("events", message -> {
		});
		router.publish(second.client());
		await(first::isClosed);
		assertThat(second.subscriptionCount).isZero();
		router.publish(third.client());
		await(() -> third.subscriptionCount == 1);
		subscription.close();
		router.close();
	}

	@Test
	void longLivedScopeReopensWhileOldTokensBecomeInvalid() {
		FakeClient first = new FakeClient("first");
		FakeClient second = new FakeClient("second");
		GenerationRoutingClient router = new GenerationRoutingClient(first.client(), Duration.ofMillis(40));
		EasyRedisWorkScope scope = router.openScope();
		WorkToken oldToken = scope.capture();
		router.publish(second.client());
		await(first::isClosed);
		assertThat(oldToken.isValid()).isFalse();
		assertThatThrownBy(() -> oldToken.run(() -> {
		})).isInstanceOf(EasyRedisGenerationException.class);
		WorkToken newToken = scope.capture();
		assertThat(newToken.isValid()).isTrue();
		newToken.close();
		oldToken.close();
		scope.close();
		router.close();
	}

	private static void await(BooleanSupplier condition) {
		long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
		while (!condition.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("condition was not met within five seconds");
			}
			try {
				Thread.sleep(5);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new AssertionError("interrupted while awaiting condition", ex);
			}
		}
	}

	private static final class FakeClient {

		private final String name;

		private final Map<String, Object> values = new ConcurrentHashMap<>();

		private final CompletableFuture<String> pending = new CompletableFuture<>();

		private CompletableFuture<String> asyncResult;

		private boolean closed;

		private boolean healthy = true;

		private final EasyRedisClient proxy;

		private final WorkScopeManager scopes;

		private final ScanManager scans;

		private volatile int subscriptionCount;

		private boolean failNextSubscription;

		private FakeClient(String name) {
			this.name = name;
			this.scopes = new WorkScopeManager(name);
			this.scans = new ScanManager(name);
			this.proxy = (EasyRedisClient) Proxy.newProxyInstance(EasyRedisClient.class.getClassLoader(),
					new Class<?>[] { EasyRedisClient.class }, handler());
		}

		private EasyRedisClient client() {
			return this.proxy;
		}

		private boolean isClosed() {
			return this.closed;
		}

		private InvocationHandler handler() {
			return (proxy, method, args) -> {
				switch (method.getName()) {
					case "getInstanceName":
						return this.name;
					case "close":
						this.closed = true;
						this.scopes.stopAccepting();
						this.scopes.drain(Duration.ZERO);
						this.scans.close();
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
					case "scan":
						return scanOps();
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
			return this.scopes.openScope();
		}

		private Object scanOps() {
			return Proxy.newProxyInstance(io.github.easyredis.core.ops.ScanOps.class.getClassLoader(),
					new Class<?>[] { io.github.easyredis.core.ops.ScanOps.class }, (proxy, method, args) -> {
						if ("scan".equals(method.getName())) {
							CompositeScanCursor cursor = new CompositeScanCursor(0,
									Collections.singletonList(new NodeCursor("node-1", Collections.emptyList())));
							return this.scans.open(cursor, (nodeId, nodeCursor, scanArgs) -> {
								throw new UnsupportedOperationException("no scan batch expected in this test");
							});
						}
						if ("activeSessions".equals(method.getName())) {
							return this.scans.activeSessions();
						}
						throw new UnsupportedOperationException(method.getName());
					});
		}

		private Object pubSub() {
			return Proxy.newProxyInstance(io.github.easyredis.core.ops.PubSubOps.class.getClassLoader(),
					new Class<?>[] { io.github.easyredis.core.ops.PubSubOps.class }, (proxy, method, args) -> {
						if ("subscribe".equals(method.getName())) {
							if (this.failNextSubscription) {
								this.failNextSubscription = false;
								throw new IllegalStateException("injected subscribe failure");
							}
							this.subscriptionCount++;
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
