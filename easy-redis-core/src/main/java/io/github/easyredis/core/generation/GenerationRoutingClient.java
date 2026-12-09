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

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.hotkey.HotKeyView;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.AsyncEasyRedisClient;
import io.github.easyredis.core.ops.AsyncGeoOps;
import io.github.easyredis.core.ops.AsyncHashOps;
import io.github.easyredis.core.ops.AsyncHyperLogLogOps;
import io.github.easyredis.core.ops.AsyncKeyOps;
import io.github.easyredis.core.ops.AsyncListOps;
import io.github.easyredis.core.ops.AsyncPubSubOps;
import io.github.easyredis.core.ops.AsyncScriptOps;
import io.github.easyredis.core.ops.AsyncSetOps;
import io.github.easyredis.core.ops.AsyncStringOps;
import io.github.easyredis.core.ops.AsyncZSetOps;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.GeoOps;
import io.github.easyredis.core.ops.HashOps;
import io.github.easyredis.core.ops.HyperLogLogOps;
import io.github.easyredis.core.ops.KeyOps;
import io.github.easyredis.core.ops.ListOps;
import io.github.easyredis.core.ops.MultiResult;
import io.github.easyredis.core.ops.PipelineCallback;
import io.github.easyredis.core.ops.PipelineResult;
import io.github.easyredis.core.ops.PubSubOps;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.ops.ScanOps;
import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.ops.SetOps;
import io.github.easyredis.core.ops.StringOps;
import io.github.easyredis.core.ops.TransactionCallback;
import io.github.easyredis.core.ops.ZSetOps;
import io.github.easyredis.core.scan.CompositeScanCursor;
import io.github.easyredis.core.scan.ScanSession;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scope.WorkToken;

/** Stable facade that routes every operation through the current client generation. */
public final class GenerationRoutingClient implements EasyRedisClient {

	private final GenerationManager generations;

	private final String instanceName;

	private final EasyRedisMetrics metrics;

	private final ConcurrentMap<Class<?>, Object> routes = new ConcurrentHashMap<>();

	public GenerationRoutingClient(EasyRedisClient initial, Duration maxRetention) {
		this(initial, maxRetention, GenerationReadiness.requireUp());
	}

	public GenerationRoutingClient(EasyRedisClient initial, Duration maxRetention, GenerationReadiness readiness) {
		this.generations = new GenerationManager(initial, maxRetention, readiness);
		this.instanceName = initial.getInstanceName();
		this.metrics = initial.metrics();
	}

	/** Validate and publish a new caller-created client generation. */
	public long publish(EasyRedisClient next) {
		return this.generations.publish(next);
	}

	public long currentGeneration() {
		return this.generations.currentGeneration();
	}

	/** Return the number of physical generations still retiring. */
	public int retiringGenerations() {
		return this.generations.retiringGenerations();
	}

	/** Return leases held by current and retiring generations. */
	public long activeReferences() {
		return this.generations.activeReferences();
	}

	public boolean drain(Duration timeout) {
		return this.generations.drain(timeout);
	}

	@Override
	public StringOps string() {
		return route(StringOps.class);
	}

	@Override
	public HashOps hash() {
		return route(HashOps.class);
	}

	@Override
	public ListOps list() {
		return route(ListOps.class);
	}

	@Override
	public SetOps set() {
		return route(SetOps.class);
	}

	@Override
	public ZSetOps zset() {
		return route(ZSetOps.class);
	}

	@Override
	public GeoOps geo() {
		return route(GeoOps.class);
	}

	@Override
	public HyperLogLogOps hyperLogLog() {
		return route(HyperLogLogOps.class);
	}

	@Override
	public ScriptOps script() {
		return route(ScriptOps.class);
	}

	@Override
	public PubSubOps pubSub() {
		return route(PubSubOps.class);
	}

	@Override
	public ScanOps scan() {
		return route(ScanOps.class);
	}

	@Override
	public KeyOps keys() {
		return route(KeyOps.class);
	}

	@Override
	public RedisHealthChecker healthChecker() {
		return route(RedisHealthChecker.class);
	}

	@Override
	public AsyncEasyRedisClient async() {
		return route(AsyncEasyRedisClient.class);
	}

	@Override
	public EasyRedisWorkScope openScope() {
		GenerationLease lease = this.generations.acquire();
		try {
			EasyRedisWorkScope scope = this.generations.currentClient().openScope();
			return (EasyRedisWorkScope) resourceRoute(scope, lease);
		}
		catch (RuntimeException | Error ex) {
			lease.close();
			throw ex;
		}
	}

	@Override
	public HotKeyView hotKeys() {
		return route(HotKeyView.class);
	}

	@Override
	public EasyRedisMetrics metrics() {
		return route(EasyRedisMetrics.class);
	}

	@Override
	public PipelineResult pipeline(PipelineCallback callback) {
		try (GenerationLease lease = this.generations.acquire()) {
			return this.generations.currentClient().pipeline(callback);
		}
	}

	@Override
	public MultiResult transaction(TransactionCallback callback) {
		try (GenerationLease lease = this.generations.acquire()) {
			return this.generations.currentClient().transaction(callback);
		}
	}

	@Override
	public String getInstanceName() {
		return this.instanceName;
	}

	@Override
	public void close() {
		this.generations.close();
	}

	@SuppressWarnings("unchecked")
	private <T> T route(Class<T> type) {
		return (T) this.routes.computeIfAbsent(type, key -> Proxy.newProxyInstance(type.getClassLoader(),
				new Class<?>[] { type }, (proxy, method, args) -> invokeRoute(type, proxy, method, args)));
	}

	private Object invokeRoute(Class<?> routeType, Object proxy, Method method, Object[] args) throws Throwable {
		if (method.getDeclaringClass() == Object.class) {
			return objectMethod(proxy, method, args);
		}
		GenerationLease lease = this.generations.acquire();
		Object result;
		try {
			validateScanResume(routeType, method, args, lease);
			result = method.invoke(currentTarget(routeType), args);
		}
		catch (InvocationTargetException ex) {
			lease.close();
			throw ex.getCause();
		}
		catch (Throwable ex) {
			lease.close();
			throw ex;
		}
		if (result != null && isNestedOps(method.getReturnType())) {
			lease.close();
			return route(method.getReturnType());
		}
		if (result instanceof CompletionStage) {
			CompletionStage<?> stage = (CompletionStage<?>) result;
			stage.whenComplete((value, failure) -> lease.close());
			return result;
		}
		if (result instanceof ScanSession) {
			return scanSessionRoute((ScanSession) result, lease);
		}
		if (result instanceof AutoCloseable) {
			return resourceRoute((AutoCloseable) result, lease, routeType, method, args);
		}
		lease.close();
		return result;
	}

	private Object currentTarget(Class<?> routeType) {
		EasyRedisClient client = this.generations.currentClient();
		if (routeType == StringOps.class) {
			return client.string();
		}
		if (routeType == HashOps.class) {
			return client.hash();
		}
		if (routeType == ListOps.class) {
			return client.list();
		}
		if (routeType == SetOps.class) {
			return client.set();
		}
		if (routeType == ZSetOps.class) {
			return client.zset();
		}
		if (routeType == GeoOps.class) {
			return client.geo();
		}
		if (routeType == HyperLogLogOps.class) {
			return client.hyperLogLog();
		}
		if (routeType == ScriptOps.class) {
			return client.script();
		}
		if (routeType == PubSubOps.class) {
			return client.pubSub();
		}
		if (routeType == ScanOps.class) {
			return client.scan();
		}
		if (routeType == KeyOps.class) {
			return client.keys();
		}
		if (routeType == AsyncEasyRedisClient.class) {
			return client.async();
		}
		if (routeType == AsyncStringOps.class) {
			return client.async().string();
		}
		if (routeType == AsyncHashOps.class) {
			return client.async().hash();
		}
		if (routeType == AsyncListOps.class) {
			return client.async().list();
		}
		if (routeType == AsyncSetOps.class) {
			return client.async().set();
		}
		if (routeType == AsyncZSetOps.class) {
			return client.async().zset();
		}
		if (routeType == AsyncGeoOps.class) {
			return client.async().geo();
		}
		if (routeType == AsyncHyperLogLogOps.class) {
			return client.async().hyperLogLog();
		}
		if (routeType == AsyncScriptOps.class) {
			return client.async().script();
		}
		if (routeType == AsyncPubSubOps.class) {
			return client.async().pubSub();
		}
		if (routeType == AsyncKeyOps.class) {
			return client.async().keys();
		}
		if (routeType == RedisHealthChecker.class) {
			return client.healthChecker();
		}
		if (routeType == AsyncEasyRedisClient.class) {
			return client.async();
		}
		if (routeType == EasyRedisWorkScope.class) {
			return client.openScope();
		}
		if (routeType == EasyRedisMetrics.class) {
			return client.metrics();
		}
		if (routeType == HotKeyView.class) {
			return client.hotKeys();
		}
		throw new GenerationUsageException("unsupported generation route " + routeType.getName());
	}

	private void validateScanResume(Class<?> routeType, Method method, Object[] args, GenerationLease lease) {
		if (routeType != ScanOps.class || !"resume".equals(method.getName()) || args == null || args.length == 0
				|| !(args[0] instanceof CompositeScanCursor)) {
			return;
		}
		long cursorGeneration = ((CompositeScanCursor) args[0]).getClientGeneration();
		if (cursorGeneration >= 0 && cursorGeneration != lease.getGeneration()) {
			throw new EasyRedisGenerationException(GenerationErrorCode.EXPIRED,
					"scan cursor belongs to retired client generation " + cursorGeneration
							+ "; restart with a fresh scan instead of resuming on generation " + lease.getGeneration());
		}
	}

	private ScanSession scanSessionRoute(ScanSession session, GenerationLease lease) {
		try {
			session.bindClientGeneration(lease.getGeneration());
		}
		catch (RuntimeException | Error ex) {
			session.close();
			lease.close();
			throw ex;
		}
		session.onClose(lease::close);
		lease.onExpire(() -> {
			this.metrics.recordGenerationResourceExpired("scan");
			session
				.invalidate("client generation exceeded its bounded retention; restart the scan with a fresh cursor");
		});
		return session;
	}

	private Object resourceRoute(AutoCloseable resource, GenerationLease lease) {
		return resourceRoute(resource, lease, null, null, null);
	}

	private Object resourceRoute(AutoCloseable resource, GenerationLease lease, Class<?> routeType,
			Method subscribeMethod, Object[] subscribeArgs) {
		Set<Class<?>> interfaces = new LinkedHashSet<>();
		for (Class<?> type : resource.getClass().getInterfaces()) {
			if (Modifier.isPublic(type.getModifiers())) {
				interfaces.add(type);
			}
		}
		if (interfaces.isEmpty()) {
			interfaces.add(AutoCloseable.class);
		}
		AtomicBoolean closed = new AtomicBoolean();
		AtomicReference<AutoCloseable> currentResource = new AtomicReference<>(resource);
		AtomicReference<GenerationLease> currentLease = new AtomicReference<>(lease);
		String resourceKind = resourceKind(resource);
		lease.onExpire(() -> resourceExpired(resourceKind, currentResource, currentLease, closed, routeType,
				subscribeMethod, subscribeArgs));
		try {
			return Proxy.newProxyInstance(resource.getClass().getClassLoader(), interfaces.toArray(new Class<?>[0]),
					(proxy, method, args) -> {
						if (method.getDeclaringClass() == Object.class) {
							return objectMethod(proxy, method, args);
						}
						if ("close".equals(method.getName()) && method.getParameterCount() == 0) {
							synchronized (closed) {
								if (closed.compareAndSet(false, true)) {
									try {
										currentResource.get().close();
									}
									finally {
										currentLease.get().close();
									}
								}
							}
							return null;
						}
						if (resource instanceof EasyRedisWorkScope && "capture".equals(method.getName())) {
							synchronized (closed) {
								GenerationLease capturedLease = currentLease.get();
								checkResourceUsable(capturedLease);
								try {
									WorkToken token = (WorkToken) method.invoke(currentResource.get(), args);
									return new GenerationWorkToken(token, capturedLease);
								}
								catch (InvocationTargetException ex) {
									throw ex.getCause();
								}
							}
						}
						checkResourceUsable(currentLease.get());
						try {
							return method.invoke(currentResource.get(), args);
						}
						catch (InvocationTargetException ex) {
							throw ex.getCause();
						}
					});
		}
		catch (RuntimeException | Error ex) {
			lease.close();
			throw ex;
		}
	}

	private void resourceExpired(String resourceKind, AtomicReference<AutoCloseable> currentResource,
			AtomicReference<GenerationLease> currentLease, AtomicBoolean closed, Class<?> routeType,
			Method subscribeMethod, Object[] subscribeArgs) {
		this.metrics.recordGenerationResourceExpired(resourceKind);
		if (closed.get() || this.generations.isClosed()) {
			return;
		}
		if (currentResource.get() instanceof PubSubSubscription) {
			resubscribe(currentResource, currentLease, closed, routeType, subscribeMethod, subscribeArgs);
		}
		else if (currentResource.get() instanceof EasyRedisWorkScope) {
			reopenScope(currentResource, currentLease, closed);
		}
	}

	private void reopenScope(AtomicReference<AutoCloseable> currentResource,
			AtomicReference<GenerationLease> currentLease, AtomicBoolean closed) {
		synchronized (closed) {
			if (closed.get() || this.generations.isClosed()) {
				return;
			}
			GenerationLease replacementLease = null;
			EasyRedisWorkScope replacement = null;
			boolean installed = false;
			try {
				replacementLease = this.generations.acquire();
				replacement = this.generations.currentClient().openScope();
				AutoCloseable previous = currentResource.getAndSet(replacement);
				GenerationLease previousLease = currentLease.getAndSet(replacementLease);
				installed = true;
				replacementLease
					.onExpire(() -> resourceExpired("scope", currentResource, currentLease, closed, null, null, null));
				try {
					previous.close();
				}
				finally {
					previousLease.close();
				}
			}
			catch (Throwable ex) {
				if (!installed) {
					closeReplacement(replacement, replacementLease);
				}
			}
		}
	}

	private void resubscribe(AtomicReference<AutoCloseable> currentResource,
			AtomicReference<GenerationLease> currentLease, AtomicBoolean closed, Class<?> routeType,
			Method subscribeMethod, Object[] subscribeArgs) {
		long started = System.nanoTime();
		synchronized (closed) {
			if (closed.get() || this.generations.isClosed()) {
				return;
			}
			GenerationLease replacementLease = null;
			AutoCloseable replacement = null;
			boolean installed = false;
			try {
				replacementLease = this.generations.acquire();
				Object subscribed = subscribeMethod.invoke(currentTarget(routeType), subscribeArgs);
				if (!(subscribed instanceof AutoCloseable)) {
					throw new GenerationNotReadyException("resubscribe did not return a closeable subscription");
				}
				replacement = (AutoCloseable) subscribed;
				AutoCloseable previous = currentResource.getAndSet(replacement);
				GenerationLease previousLease = currentLease.getAndSet(replacementLease);
				installed = true;
				replacementLease.onExpire(() -> resourceExpired("pubsub", currentResource, currentLease, closed,
						routeType, subscribeMethod, subscribeArgs));
				try {
					previous.close();
				}
				catch (Exception ignored) {
					// The old generation is already being closed; the replacement is
					// active.
				}
				finally {
					previousLease.close();
				}
				this.metrics.recordPubSubResubscribe("success", Duration.ofNanos(System.nanoTime() - started));
			}
			catch (Throwable ex) {
				if (!installed) {
					closeReplacement(replacement, replacementLease);
					if (replacementLease != null) {
						this.generations.afterGeneration(replacementLease.getGeneration(),
								() -> resubscribe(currentResource, currentLease, closed, routeType, subscribeMethod,
										subscribeArgs));
					}
				}
				this.metrics.recordPubSubResubscribe("failure", Duration.ofNanos(System.nanoTime() - started));
			}
		}
	}

	private static void closeReplacement(AutoCloseable replacement, GenerationLease replacementLease) {
		try {
			if (replacement != null) {
				replacement.close();
			}
		}
		catch (Exception ignored) {
			// The failed replacement must not prevent its generation lease being
			// released.
		}
		finally {
			if (replacementLease != null) {
				replacementLease.close();
			}
		}
	}

	private static void checkResourceUsable(GenerationLease lease) {
		if (lease.isExpired()) {
			throw new EasyRedisGenerationException(GenerationErrorCode.EXPIRED,
					"generation resource exceeded its bounded retention");
		}
	}

	private static final class GenerationWorkToken implements WorkToken {

		private final WorkToken delegate;

		private final GenerationLease lease;

		private GenerationWorkToken(WorkToken delegate, GenerationLease lease) {
			this.delegate = delegate;
			this.lease = lease;
		}

		@Override
		public void run(Runnable task) {
			checkResourceUsable(this.lease);
			this.delegate.run(task);
		}

		@Override
		public <T> T call(Callable<T> task) throws Exception {
			checkResourceUsable(this.lease);
			return this.delegate.call(task);
		}

		@Override
		public boolean isValid() {
			return !this.lease.isExpired() && this.delegate.isValid();
		}

		@Override
		public void close() {
			this.delegate.close();
		}

	}

	private static String resourceKind(AutoCloseable resource) {
		if (resource instanceof PubSubSubscription) {
			return "pubsub";
		}
		if (resource instanceof EasyRedisWorkScope) {
			return "scope";
		}
		String name = resource.getClass().getSimpleName().toLowerCase();
		return name.contains("scan") || name.contains("cursor") ? "scan" : "other";
	}

	private static boolean isNestedOps(Class<?> type) {
		return type.isInterface() && type.getName().startsWith("io.github.easyredis.core.ops.")
				&& type.getSimpleName().endsWith("Ops");
	}

	private static Object objectMethod(Object proxy, Method method, Object[] args) {
		switch (method.getName()) {
			case "toString":
				return proxy.getClass().getName();
			case "hashCode":
				return System.identityHashCode(proxy);
			case "equals":
				return proxy == args[0];
			default:
				throw new IllegalStateException("unexpected Object method");
		}
	}

}
