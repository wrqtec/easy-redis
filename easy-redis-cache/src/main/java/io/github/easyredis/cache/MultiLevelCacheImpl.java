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
package io.github.easyredis.cache;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.RemovalCause;
import com.github.benmanes.caffeine.cache.Scheduler;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.PubSubSubscription;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/** Default local/remote cache implementation. */
final class MultiLevelCacheImpl<K, V> implements MultiLevelCache<K, V> {

	private static final ConcurrentMap<SharedKey, SharedSubscription> SHARED = new ConcurrentHashMap<>();

	private final EasyRedisClient client;

	private final String name;

	private final CacheLoader<K, V> loader;

	private final EasyRedisSerializer serializer;

	private final Type valueType;

	private final CacheSettings settings;

	private final CacheKeyEncoder<K> keyEncoder;

	private final Cache<K, LocalEntry<V>> local;

	private final ConcurrentMap<String, K> keysByEncoded = new ConcurrentHashMap<>();

	private final ConcurrentMap<K, CompletableFuture<CacheGetResult<V>>> flights = new ConcurrentHashMap<>();

	private final ExecutorService loaderExecutor;

	private final EasyRedisWorkScope scope;

	private final SharedSubscription shared;

	private final SharedKey sharedKey;

	private final String channel;

	private final AtomicBoolean open = new AtomicBoolean(true);

	MultiLevelCacheImpl(EasyRedisClient client, String name, CacheLoader<K, V> loader, EasyRedisSerializer serializer,
			CacheSettings settings, CacheKeyEncoder<K> keyEncoder, Type valueType) {
		this.client = client;
		this.name = name;
		this.loader = loader;
		this.serializer = serializer;
		this.settings = settings;
		this.keyEncoder = keyEncoder;
		this.valueType = valueType;
		this.scope = client.openScope();
		this.channel = name + ":easyredis:cache:invalidate";
		this.loaderExecutor = Executors.newFixedThreadPool(settings.getLoaderThreads(), new ThreadFactory());
		this.local = Caffeine.newBuilder()
			.maximumSize(settings.getMaxLocalEntries())
			.scheduler(Scheduler.systemScheduler())
			.expireAfter(new Expiry<K, LocalEntry<V>>() {
				@Override
				public long expireAfterCreate(K key, LocalEntry<V> value, long now) {
					return remaining(value, now);
				}

				@Override
				public long expireAfterUpdate(K key, LocalEntry<V> value, long now, long current) {
					return remaining(value, now);
				}

				@Override
				public long expireAfterRead(K key, LocalEntry<V> value, long now, long current) {
					return remaining(value, now);
				}
			})
			.removalListener((key, value, cause) -> {
				if (key != null && cause != RemovalCause.REPLACED) {
					this.keysByEncoded.remove(encode(key), key);
				}
			})
			.build();
		client.script().register(CacheScripts.GET_SCRIPT);
		client.script().register(CacheScripts.PUT_SCRIPT);
		client.script().register(CacheScripts.VERSION_SCRIPT);
		try {
			this.sharedKey = new SharedKey(client, this.channel);
			this.shared = acquire(this.sharedKey, this);
		}
		catch (RuntimeException | Error ex) {
			this.scope.close();
			this.loaderExecutor.shutdownNow();
			throw ex;
		}
	}

	@Override
	public CacheGetResult<V> get(K key) {
		return get(key, CacheGetOptions.defaults());
	}

	@Override
	public CacheGetResult<V> get(K key, CacheGetOptions options) {
		requireOpen();
		Objects.requireNonNull(key, "key must not be null");
		Objects.requireNonNull(options, "options must not be null");
		String encoded = encode(key);
		LocalEntry<V> entry = this.local.getIfPresent(key);
		long now = System.nanoTime();
		if (entry != null && entry.version >= options.getMinimumVersion()) {
			long age = Math.max(0, now - entry.createdNanos);
			if (age < entry.freshNanos) {
				if (age >= this.settings.getLocalRefreshAfter().toNanos()) {
					refreshLocal(key, entry);
				}
				return found(entry, CacheSource.LOCAL, false, null);
			}
			if (options.isAllowStale() && !options.isStaleIfError() && withinStale(entry, age, options)) {
				refreshLocal(key, entry);
				return found(entry, CacheSource.LOCAL, true, null);
			}
		}
		RemoteValue<V> remote;
		try {
			remote = readRemote(encoded);
		}
		catch (RuntimeException ex) {
			if (entry != null && entry.version >= options.getMinimumVersion() && options.isAllowStale()
					&& options.isStaleIfError() && withinStale(entry, Math.max(0, now - entry.createdNanos), options)) {
				return found(entry, CacheSource.LOCAL, true, ex);
			}
			throw new EasyRedisCacheException(CacheErrorCode.STATE, "remote cache lookup failed", ex);
		}
		if (remote != null && remote.version >= options.getMinimumVersion()) {
			return cacheRemote(key, remote);
		}
		if (entry != null && entry.version >= options.getMinimumVersion() && options.isAllowStale()
				&& withinStale(entry, Math.max(0, now - entry.createdNanos), options)) {
			return found(entry, CacheSource.LOCAL, true, null);
		}
		return loadSingleFlight(key, 0, options.getMinimumVersion());
	}

	@Override
	public long put(K key, V value) {
		return putInternal(key, value, 0, false);
	}

	@Override
	public long put(K key, V value, long dataVersion) {
		if (dataVersion < 0) {
			throw new CacheUsageException("dataVersion must not be negative");
		}
		return putInternal(key, value, dataVersion, true);
	}

	private long putInternal(K key, V value, long dataVersion, boolean versioned) {
		requireOpen();
		Objects.requireNonNull(key, "key must not be null");
		String encoded = encode(key);
		boolean nullValue = value == null;
		byte[] payload = nullValue ? new byte[0] : serialize(value);
		Duration ttl = nullValue ? jittered(this.settings.getNullTtl()) : jittered(this.settings.getRemoteTtl());
		WriteResult written = writeRemote(encoded, nullValue, payload, ttl, Long.MAX_VALUE, dataVersion);
		if (versioned && written.skipped) {
			throw new EasyRedisCacheException(CacheErrorCode.STATE, "stale cache data version was not written");
		}
		cacheLocal(key, written.version, value, nullValue);
		publish(encoded, written.version);
		return written.version;
	}

	@Override
	public long invalidate(K key) {
		requireOpen();
		Objects.requireNonNull(key, "key must not be null");
		String encoded = encode(key);
		WriteResult written = writeRemote(encoded, true, new byte[0], jittered(this.settings.getNullTtl()),
				Long.MAX_VALUE, 0);
		invalidateLocal(key);
		publish(encoded, written.version);
		return written.version;
	}

	@Override
	public long getVersion(K key) {
		requireOpen();
		Objects.requireNonNull(key, "key must not be null");
		long remote = remoteVersion(encode(key));
		LocalEntry<V> entry = this.local.getIfPresent(key);
		return entry == null ? remote : Math.max(remote, entry.version);
	}

	private CacheGetResult<V> loadSingleFlight(K key, long baseline, long minimumVersion) {
		CompletableFuture<CacheGetResult<V>> future = new CompletableFuture<>();
		CompletableFuture<CacheGetResult<V>> existing = this.flights.putIfAbsent(key, future);
		if (existing == null) {
			try {
				future.complete(loadAfterRemoteRecheck(key, baseline, minimumVersion));
			}
			catch (Throwable ex) {
				future.completeExceptionally(ex);
			}
			finally {
				this.flights.remove(key, future);
			}
		}
		else {
			future = existing;
		}
		try {
			return future.join();
		}
		catch (CompletionException | CancellationException ex) {
			Throwable cause = ex instanceof CompletionException ? ex.getCause() : ex;
			if (cause instanceof RuntimeException) {
				throw (RuntimeException) cause;
			}
			if (cause instanceof Error) {
				throw (Error) cause;
			}
			throw new CacheLoaderException("cache loader failed", cause);
		}
	}

	private CacheGetResult<V> loadAfterRemoteRecheck(K key, long baseline, long minimumVersion) {
		// The first read may predate a flight that has already completed and been
		// removed.
		RemoteValue<V> remote;
		try {
			remote = readRemote(encode(key));
		}
		catch (RuntimeException ex) {
			throw new EasyRedisCacheException(CacheErrorCode.STATE, "remote cache lookup failed", ex);
		}
		if (remote != null && remote.version >= minimumVersion) {
			return cacheRemote(key, remote);
		}
		return loadAndCache(key, baseline);
	}

	private CacheGetResult<V> cacheRemote(K key, RemoteValue<V> remote) {
		cacheLocal(key, remote.version, remote.value, remote.nullValue);
		return CacheGetResult.found(remote.value, remote.nullValue, remote.version, CacheSource.REMOTE, false, null);
	}

	private CacheGetResult<V> loadAndCache(K key, long baseline) {
		CacheLoadResult<V> loaded;
		try {
			loaded = this.loader.load(key);
		}
		catch (Exception ex) {
			throw new CacheLoaderException("authoritative cache loader failed", ex);
		}
		if (loaded == null) {
			throw new CacheLoaderException("cache loader returned null instead of CacheLoadResult", null);
		}
		if (!loaded.isFound()) {
			return CacheGetResult.miss();
		}
		boolean nullValue = loaded.isNullValue();
		V value = nullValue ? null : loaded.getValue();
		if (!nullValue && value == null) {
			throw new CacheLoaderException("a found non-null result must contain a value", null);
		}
		byte[] payload = nullValue ? new byte[0] : serialize(value);
		Duration ttl = nullValue ? jittered(this.settings.getNullTtl()) : jittered(this.settings.getRemoteTtl());
		WriteResult written = writeRemote(encode(key), nullValue, payload, ttl, baseline, loaded.getDataVersion());
		if (written.skipped) {
			RemoteValue<V> latest = readRemote(encode(key));
			if (latest != null) {
				cacheLocal(key, latest.version, latest.value, latest.nullValue);
				return CacheGetResult.found(latest.value, latest.nullValue, latest.version, CacheSource.REMOTE, false,
						null);
			}
			written = writeRemote(encode(key), nullValue, payload, ttl, written.version, loaded.getDataVersion());
			if (written.skipped) {
				latest = readRemote(encode(key));
				if (latest != null) {
					cacheLocal(key, latest.version, latest.value, latest.nullValue);
					return CacheGetResult.found(latest.value, latest.nullValue, latest.version, CacheSource.REMOTE,
							false, null);
				}
				throw new EasyRedisCacheException(CacheErrorCode.STATE,
						"cache version advanced while the authoritative value was unavailable");
			}
		}
		cacheLocal(key, written.version, value, nullValue);
		return CacheGetResult.found(value, nullValue, written.version, CacheSource.LOADER, false, null);
	}

	private void refreshLocal(K key, LocalEntry<V> entry) {
		if (!entry.refreshing.compareAndSet(false, true) || !this.open.get()) {
			return;
		}
		try {
			this.loaderExecutor.execute(() -> {
				try {
					loadAndCache(key, entry.version);
				}
				catch (RuntimeException ignored) {
					// The current local value remains usable within its explicit stale
					// window.
				}
				finally {
					entry.refreshing.set(false);
				}
			});
		}
		catch (RuntimeException ex) {
			entry.refreshing.set(false);
		}
	}

	private RemoteValue<V> readRemote(String encoded) {
		String raw = rawScript(CacheScripts.GET, Collections.singletonList(dataKey(encoded)), Collections.emptyList());
		if ("-".equals(raw)) {
			return null;
		}
		try {
			String[] parts = raw.split(" ", 6);
			if (parts.length != 6) {
				throw new EasyRedisCacheException(CacheErrorCode.SERIALIZATION, "malformed remote cache envelope");
			}
			long version = Long.parseLong(parts[0]);
			long ttlNanos = Long.parseLong(parts[2]);
			long dataVersion = Long.parseLong(parts[5]);
			if (version <= 0 || ttlNanos <= 0 || dataVersion < 0 || !this.serializer.serializerId().equals(parts[3])) {
				throw new EasyRedisCacheException(CacheErrorCode.SERIALIZATION,
						"remote cache version, TTL or serializer is invalid");
			}
			if ("N".equals(parts[1])) {
				return new RemoteValue<>(version, null, true, dataVersion);
			}
			if (!"V".equals(parts[1])) {
				throw new EasyRedisCacheException(CacheErrorCode.SERIALIZATION, "unknown remote cache value kind");
			}
			byte[] payload = Base64.getDecoder().decode(parts[4]);
			@SuppressWarnings("unchecked")
			V value = (V) this.serializer.deserialize(payload, this.valueType);
			return new RemoteValue<>(version, value, false, dataVersion);
		}
		catch (EasyRedisCacheException ex) {
			throw ex;
		}
		catch (RuntimeException ex) {
			throw new EasyRedisCacheException(CacheErrorCode.SERIALIZATION, "cannot decode remote cache envelope", ex);
		}
	}

	private long remoteVersion(String encoded) {
		String raw = rawScript(CacheScripts.VERSION, Collections.singletonList(versionKey(encoded)),
				Collections.emptyList());
		try {
			return Long.parseLong(raw);
		}
		catch (NumberFormatException ex) {
			throw new EasyRedisCacheException(CacheErrorCode.STATE, "malformed cache version reply", ex);
		}
	}

	private WriteResult writeRemote(String encoded, boolean nullValue, byte[] payload, Duration ttl, long baseline,
			long dataVersion) {
		List<Object> args = new ArrayList<>();
		args.add(nullValue ? "N" : "V");
		args.add(ttl.toNanos());
		args.add(this.serializer.serializerId());
		args.add(nullValue ? "-" : Base64.getEncoder().encodeToString(payload));
		args.add(Math.max(1, ttl.toMillis()));
		args.add(baseline);
		args.add(dataVersion);
		String raw = rawScript(CacheScripts.PUT, java.util.Arrays.asList(dataKey(encoded), versionKey(encoded)), args);
		try {
			if (raw.startsWith("SKIPPED ")) {
				return new WriteResult(Long.parseLong(raw.substring(8)), true);
			}
			long version = Long.parseLong(raw);
			if (version <= 0) {
				throw new EasyRedisCacheException(CacheErrorCode.STATE, "cache version did not advance");
			}
			return new WriteResult(version, false);
		}
		catch (NumberFormatException ex) {
			throw new EasyRedisCacheException(CacheErrorCode.STATE, "malformed cache write reply", ex);
		}
	}

	private String rawScript(String script, List<String> keys, List<Object> args) {
		try {
			byte[] raw = this.scope.capture().call(() -> this.client.script().executeRaw(script, keys, args));
			return new String(raw, StandardCharsets.UTF_8);
		}
		catch (RuntimeException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new EasyRedisCacheException(CacheErrorCode.STATE, "unexpected cache script failure", ex);
		}
	}

	private void publish(String encoded, long version) {
		this.client.pubSub().publish(this.channel, encoded + ":" + version);
	}

	private void onInvalidation(String message) {
		int separator = message.lastIndexOf(':');
		if (separator <= 0) {
			return;
		}
		String encoded = message.substring(0, separator);
		long version = Long.parseLong(message.substring(separator + 1));
		K key = this.keysByEncoded.get(encoded);
		if (key != null) {
			LocalEntry<V> entry = this.local.getIfPresent(key);
			if (entry != null && version > entry.version) {
				invalidateLocal(key);
			}
		}
	}

	private void cacheLocal(K key, long version, V value, boolean nullValue) {
		this.keysByEncoded.put(encode(key), key);
		this.local.put(key, new LocalEntry<>(version, value, nullValue, this.settings.getLocalTtl().toNanos(),
				this.settings.getStaleWindow().toNanos()));
	}

	private void invalidateLocal(K key) {
		this.keysByEncoded.remove(encode(key), key);
		this.local.invalidate(key);
	}

	private CacheGetResult<V> found(LocalEntry<V> entry, CacheSource source, boolean stale, Throwable error) {
		return CacheGetResult.found(entry.value, entry.nullValue, entry.version, source, stale, error);
	}

	private boolean withinStale(LocalEntry<V> entry, long age, CacheGetOptions options) {
		Duration configured = options.getMaxStale() == null ? this.settings.getStaleWindow() : options.getMaxStale();
		return age <= saturatingAdd(entry.freshNanos, configured.toNanos());
	}

	private Duration jittered(Duration base) {
		return jittered(base, this.settings.getTtlJitter());
	}

	static Duration jittered(Duration base, Duration jitterDuration) {
		long jitter = jitterDuration.toNanos();
		long extra = jitter == 0 ? 0 : ThreadLocalRandom.current().nextLong(jitter);
		return Duration.ofNanos(saturatingAdd(base.toNanos(), extra));
	}

	private byte[] serialize(V value) {
		try {
			byte[] payload = this.serializer.serialize(value);
			if (payload == null) {
				throw new EasyRedisCacheException(CacheErrorCode.SERIALIZATION, "serializer returned null payload");
			}
			return payload;
		}
		catch (EasyRedisCacheException ex) {
			throw ex;
		}
		catch (RuntimeException ex) {
			throw new EasyRedisCacheException(CacheErrorCode.SERIALIZATION, "cannot serialize cache value", ex);
		}
	}

	private String encode(K key) {
		String encoded = this.keyEncoder.encode(key);
		if (encoded == null || encoded.isEmpty()) {
			throw new CacheUsageException("encoded cache key must not be empty");
		}
		return encoded;
	}

	private String dataKey(String encoded) {
		return this.name + ":{" + encoded + "}:easyredis:cache:data";
	}

	private String versionKey(String encoded) {
		return this.name + ":{" + encoded + "}:easyredis:cache:version";
	}

	private static long remaining(LocalEntry<?> entry, long now) {
		return Math.max(0, saturatingAdd(entry.createdNanos, saturatingAdd(entry.freshNanos, entry.staleNanos)) - now);
	}

	private static long saturatingAdd(long left, long right) {
		if (right > 0 && left > Long.MAX_VALUE - right) {
			return Long.MAX_VALUE;
		}
		return left + right;
	}

	private void requireOpen() {
		if (!this.open.get()) {
			throw new EasyRedisCacheException(CacheErrorCode.CLOSED, "cache is closed");
		}
	}

	@Override
	public String getInstanceName() {
		return this.client.getInstanceName();
	}

	@Override
	public void close() {
		if (this.open.compareAndSet(true, false)) {
			release(this.sharedKey, this.shared, this);
			this.local.invalidateAll();
			this.keysByEncoded.clear();
			this.flights.forEach((key, future) -> future.cancel(true));
			this.flights.clear();
			this.scope.close();
			this.loaderExecutor.shutdownNow();
		}
	}

	private static SharedSubscription acquire(SharedKey key, MultiLevelCacheImpl<?, ?> listener) {
		synchronized (SHARED) {
			SharedSubscription shared = SHARED.computeIfAbsent(key, SharedSubscription::new);
			shared.add(listener);
			return shared;
		}
	}

	private static void release(SharedKey key, SharedSubscription shared, MultiLevelCacheImpl<?, ?> listener) {
		synchronized (SHARED) {
			shared.remove(listener);
			if (shared.isEmpty()) {
				SHARED.remove(key, shared);
				shared.close();
			}
		}
	}

	private static final class SharedKey {

		private final EasyRedisClient client;

		private final String channel;

		private SharedKey(EasyRedisClient client, String channel) {
			this.client = client;
			this.channel = channel;
		}

		@Override
		public boolean equals(Object other) {
			if (!(other instanceof SharedKey)) {
				return false;
			}
			SharedKey that = (SharedKey) other;
			return this.client == that.client && this.channel.equals(that.channel);
		}

		@Override
		public int hashCode() {
			return 31 * System.identityHashCode(this.client) + this.channel.hashCode();
		}

	}

	private static final class SharedSubscription {

		private final Set<MultiLevelCacheImpl<?, ?>> listeners = new HashSet<>();

		private final PubSubSubscription subscription;

		private boolean closed;

		private SharedSubscription(SharedKey key) {
			this.subscription = key.client.pubSub().subscribe(key.channel, message -> {
				try {
					String payload = message.payload(String.class);
					for (MultiLevelCacheImpl<?, ?> listener : snapshot()) {
						listener.onInvalidation(payload);
					}
				}
				catch (RuntimeException ignored) {
					// One malformed message or listener must not stop other namespaces.
				}
			}, (instance, channel) -> {
				for (MultiLevelCacheImpl<?, ?> listener : snapshot()) {
					listener.local.invalidateAll();
					listener.keysByEncoded.clear();
				}
			});
		}

		private synchronized void add(MultiLevelCacheImpl<?, ?> listener) {
			if (this.closed) {
				throw new EasyRedisCacheException(CacheErrorCode.CLOSED, "shared cache subscription is closed");
			}
			this.listeners.add(listener);
		}

		private synchronized void remove(MultiLevelCacheImpl<?, ?> listener) {
			this.listeners.remove(listener);
		}

		private synchronized boolean isEmpty() {
			return this.listeners.isEmpty();
		}

		private synchronized Set<MultiLevelCacheImpl<?, ?>> snapshot() {
			return new HashSet<>(this.listeners);
		}

		private synchronized void close() {
			if (!this.closed) {
				this.closed = true;
				try {
					this.subscription.close();
				}
				catch (RuntimeException ignored) {
					// Redis may already be gone during fail-closed fault tests; local
					// resources
					// must still be released.
				}
			}
		}

	}

	private static final class LocalEntry<V> {

		private final long version;

		private final V value;

		private final boolean nullValue;

		private final long createdNanos = System.nanoTime();

		private final long freshNanos;

		private final long staleNanos;

		private final AtomicBoolean refreshing = new AtomicBoolean();

		private LocalEntry(long version, V value, boolean nullValue, long freshNanos, long staleNanos) {
			this.version = version;
			this.value = value;
			this.nullValue = nullValue;
			this.freshNanos = freshNanos;
			this.staleNanos = staleNanos;
		}

	}

	private static final class RemoteValue<V> {

		private final long version;

		private final V value;

		private final boolean nullValue;

		private final long dataVersion;

		private RemoteValue(long version, V value, boolean nullValue, long dataVersion) {
			this.version = version;
			this.value = value;
			this.nullValue = nullValue;
			this.dataVersion = dataVersion;
		}

	}

	private static final class WriteResult {

		private final long version;

		private final boolean skipped;

		private WriteResult(long version, boolean skipped) {
			this.version = version;
			this.skipped = skipped;
		}

	}

	private static final class ThreadFactory implements java.util.concurrent.ThreadFactory {

		private final AtomicInteger sequence = new AtomicInteger();

		@Override
		public Thread newThread(Runnable runnable) {
			Thread thread = new Thread(runnable, "easyredis-cache-loader-" + this.sequence.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		}

	}

}
