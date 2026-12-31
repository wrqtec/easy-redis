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
package io.github.easyredis.core.ops;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.CapacitySettings;
import io.github.easyredis.core.config.ClusterSettings;
import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.health.LettuceRedisHealthChecker;
import io.github.easyredis.core.health.RedisHealthChecker;
import io.github.easyredis.core.hotkey.HotKeyDetector;
import io.github.easyredis.core.hotkey.HotKeyView;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.lifecycle.EasyRedisShutdownCoordinator;
import io.github.easyredis.core.lifecycle.NamedCloseable;
import io.github.easyredis.core.lifecycle.ShutdownReport;
import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.observability.SlowCommandListener;
import io.github.easyredis.core.observability.SlowCommandLogger;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.refresh.EasyRedisInstanceRefresher;
import io.github.easyredis.core.resilience.RedisCommandExecutor;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.scan.ScanManager;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.script.ScriptManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisConnectionFactory;

/**
 * Default {@link EasyRedisClient} implementation. It owns no connections: the shared
 * {@link EasyRedisConnectionFactory} lifecycle belongs to the instance registry, and
 * {@link #close() close} only stops this facade from admitting new work.
 *
 * @author Easy Redis contributors
 */
public final class DefaultEasyRedisClient implements EasyRedisClient, EasyRedisInstanceRefresher {

	private final EasyRedisConnectionFactory factory;

	private final WorkScopeManager scopeManager;

	private final CapacitySettings factoryCapacity;

	private final Duration commandTimeout;

	private final String nodeLabel;

	private final LettuceCommandExecutor executor;

	private final RedisMode mode;

	private final CrossSlotPolicy crossSlotPolicy;

	private final KeyCodec keyCodec;

	private final EasyRedisSerializer serializer;

	private final TtlPolicy ttlPolicy;

	private final BigKeyPolicy bigKeyPolicy;

	private final BigKeyWarningListener bigKeyWarningListener;

	private final StringOps stringOps;

	private final HashOps hashOps;

	private final ListOps listOps;

	private final SetOps setOps;

	private final ZSetOps zsetOps;

	private final GeoOps geoOps;

	private final HyperLogLogOps hyperLogLogOps;

	private final KeyOps keyOps;

	private final ScriptOps scriptOps;

	private final LettucePubSubOps pubSubOps;

	private final ScanManager scanManager;

	private final ScanOps scanOps;

	private final AsyncEasyRedisClient asyncClient;

	private final SlowCommandLogger slowCommandLogger;

	private final LettuceRedisHealthChecker healthChecker;

	private final EasyRedisShutdownCoordinator shutdownCoordinator;

	private final Duration shutdownDrainTimeout;

	private final EasyRedisMetrics metrics;

	private final HotKeyDetector hotKeyDetector;

	private volatile ShutdownReport shutdownReport;

	private final AtomicBoolean closed = new AtomicBoolean();

	/**
	 * Create the facade over a shared connection factory.
	 * @param factory the shared connection factory, not owned by this client
	 * @param config the resolved instance configuration
	 * @param keyCodec the single key codec for every key
	 * @param serializer the value serializer
	 * @param scopeManager the per-instance work scope manager
	 * @param backpressure the per-instance backpressure guard
	 * @param retrySettings the retry defaults for retryable categories
	 * @param bigKeyWarningListener listener for big-key warnings, never {@code null} (use
	 * the interface default methods for a no-op)
	 */
	public DefaultEasyRedisClient(EasyRedisConnectionFactory factory, EasyRedisInstanceConfig config, KeyCodec keyCodec,
			EasyRedisSerializer serializer, WorkScopeManager scopeManager, BackpressureGuard backpressure,
			RetrySettings retrySettings, BigKeyWarningListener bigKeyWarningListener) {
		this(factory, config, keyCodec, serializer, scopeManager, backpressure, retrySettings, bigKeyWarningListener,
				null, null);
	}

	/**
	 * Create the facade over a shared connection factory, with observability bindings.
	 * @param factory the shared connection factory, not owned by this client
	 * @param config the resolved instance configuration
	 * @param keyCodec the single key codec for every key
	 * @param serializer the value serializer
	 * @param scopeManager the per-instance work scope manager
	 * @param backpressure the per-instance backpressure guard
	 * @param retrySettings the retry defaults for retryable categories
	 * @param bigKeyWarningListener listener for big-key warnings, never {@code null} (use
	 * the interface default methods for a no-op)
	 * @param metrics the metrics facade, {@code null} for {@link EasyRedisMetrics#noop()
	 * noop}
	 * @param slowCommandListener optional slow command SPI listener, {@code null} for
	 * none
	 */
	public DefaultEasyRedisClient(EasyRedisConnectionFactory factory, EasyRedisInstanceConfig config, KeyCodec keyCodec,
			EasyRedisSerializer serializer, WorkScopeManager scopeManager, BackpressureGuard backpressure,
			RetrySettings retrySettings, BigKeyWarningListener bigKeyWarningListener, EasyRedisMetrics metrics,
			SlowCommandListener slowCommandListener) {
		this(factory, config, keyCodec, serializer, scopeManager, backpressure, retrySettings, bigKeyWarningListener,
				metrics, slowCommandListener, null);
	}

	/**
	 * Create the facade with observability and an optional command decorator.
	 * @param factory the shared connection factory, not owned by this client
	 * @param config the resolved instance configuration
	 * @param keyCodec the single key codec for every key
	 * @param serializer the value serializer
	 * @param scopeManager the per-instance work scope manager
	 * @param backpressure the per-instance backpressure guard
	 * @param retrySettings the retry defaults for retryable categories
	 * @param bigKeyWarningListener listener for big-key warnings
	 * @param metrics the metrics facade, {@code null} for no-op metrics
	 * @param slowCommandListener optional slow command listener
	 * @param commandExecutor optional resilience decorator, {@code null} for direct
	 * execution
	 */
	public DefaultEasyRedisClient(EasyRedisConnectionFactory factory, EasyRedisInstanceConfig config, KeyCodec keyCodec,
			EasyRedisSerializer serializer, WorkScopeManager scopeManager, BackpressureGuard backpressure,
			RetrySettings retrySettings, BigKeyWarningListener bigKeyWarningListener, EasyRedisMetrics metrics,
			SlowCommandListener slowCommandListener, RedisCommandExecutor commandExecutor) {
		this(factory, config, keyCodec, serializer, scopeManager, backpressure, retrySettings, bigKeyWarningListener,
				metrics, slowCommandListener, commandExecutor, EasyRedisObservation.noop());
	}

	/**
	 * Create the facade with observability and an optional command decorator.
	 * @param factory the shared connection factory, not owned by this client
	 * @param config the resolved instance configuration
	 * @param keyCodec the single key codec for every key
	 * @param serializer the value serializer
	 * @param scopeManager the per-instance work scope manager
	 * @param backpressure the per-instance backpressure guard
	 * @param retrySettings the retry defaults for retryable categories
	 * @param bigKeyWarningListener listener for big-key warnings
	 * @param metrics the metrics facade, {@code null} for no-op metrics
	 * @param slowCommandListener optional slow command listener
	 * @param commandExecutor optional resilience decorator, {@code null} for direct
	 * execution
	 * @param observation command observation facade, {@code null} for
	 * {@link EasyRedisObservation#noop() noop}
	 */
	public DefaultEasyRedisClient(EasyRedisConnectionFactory factory, EasyRedisInstanceConfig config, KeyCodec keyCodec,
			EasyRedisSerializer serializer, WorkScopeManager scopeManager, BackpressureGuard backpressure,
			RetrySettings retrySettings, BigKeyWarningListener bigKeyWarningListener, EasyRedisMetrics metrics,
			SlowCommandListener slowCommandListener, RedisCommandExecutor commandExecutor,
			EasyRedisObservation observation) {
		this.factory = factory;
		this.scopeManager = scopeManager;
		this.factoryCapacity = config.getCapacity();
		this.commandTimeout = config.getCommandTimeout();
		this.mode = config.getMode();
		this.crossSlotPolicy = crossSlotPolicyOf(config);
		this.nodeLabel = computeNodeLabel(config);
		this.keyCodec = keyCodec;
		this.serializer = serializer;
		this.ttlPolicy = config.getTtlPolicy();
		this.bigKeyPolicy = config.getBigKeyPolicy();
		this.bigKeyWarningListener = bigKeyWarningListener;
		EasyRedisMetrics effectiveMetrics = (metrics != null) ? metrics : EasyRedisMetrics.noop();
		this.metrics = effectiveMetrics;
		effectiveMetrics.bindBackpressureGauges(config.getName(), backpressure);
		this.slowCommandLogger = new SlowCommandLogger(config.getSlowLog(), config.getName(), slowCommandListener);
		this.hotKeyDetector = new HotKeyDetector(config.getHotKey());
		effectiveMetrics.bindHotKeyGauges(config.getName(), this.hotKeyDetector);
		LettuceCommandExecutor executor = new LettuceCommandExecutor(factory, backpressure, scopeManager, retrySettings,
				config.getCommandTimeout(), effectiveMetrics, this.slowCommandLogger, commandExecutor, observation,
				this.hotKeyDetector);
		this.executor = executor;
		this.stringOps = new LettuceStringOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.hashOps = new LettuceHashOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.listOps = new LettuceListOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.setOps = new LettuceSetOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec, serializer,
				config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.zsetOps = new LettuceZSetOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.geoOps = new LettuceGeoOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec, serializer,
				config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.hyperLogLogOps = new LettuceHyperLogLogOps(config.getName(), config.getMode(), this.crossSlotPolicy,
				keyCodec, serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.keyOps = new LettuceKeyOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec, serializer,
				config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		ScriptManager scriptManager = new ScriptManager(config.getName());
		this.scriptOps = new LettuceScriptOps(config.getName(), config.getMode(), this.crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor,
				scriptManager, config.getScripting().isAllowArbitraryEval());
		this.pubSubOps = new LettucePubSubOps(factory, executor, keyCodec, serializer, config.getCapacity(),
				LOGGING_ERROR_HANDLER);
		effectiveMetrics.bindBlockingPoolGauges(config.getName(), factory.getBlockingCommandPool());
		effectiveMetrics.bindPubSubSubscriptionGauge(config.getName(), this.pubSubOps::getActiveSubscriptionCount);
		this.scanManager = new ScanManager(config.getName());
		this.scanOps = new LettuceScanOps(factory, keyCodec, executor, this.scanManager);
		this.asyncClient = new DefaultAsyncEasyRedisClient(config, keyCodec, serializer, bigKeyWarningListener,
				executor, scriptManager, this.pubSubOps.async());
		this.healthChecker = new LettuceRedisHealthChecker(factory, config.getHealthCheck());
		this.shutdownDrainTimeout = config.getShutdown().getDrainTimeout();
		List<NamedCloseable> ingressStoppers = Arrays.asList(
				NamedCloseable.of("command-work-scope", this.executor::close),
				NamedCloseable.of("pub-sub-subscriptions", this.pubSubOps::close),
				NamedCloseable.of("scan-sessions", this.scanManager::close),
				NamedCloseable.of("hot-key-detector", this.hotKeyDetector::close),
				NamedCloseable.of("slow-command-logger", this.slowCommandLogger::close));
		this.shutdownCoordinator = new EasyRedisShutdownCoordinator(config.getName(), scopeManager, ingressStoppers,
				Collections.emptyList());
	}

	private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(DefaultEasyRedisClient.class);

	private static final PubSubErrorHandler LOGGING_ERROR_HANDLER = (instanceName, channel, error) -> logger
		.warn("instance {} pubsub listener failed on {}", instanceName, channel, error);

	@Override
	public StringOps string() {
		return this.stringOps;
	}

	@Override
	public HashOps hash() {
		return this.hashOps;
	}

	@Override
	public ListOps list() {
		return this.listOps;
	}

	@Override
	public SetOps set() {
		return this.setOps;
	}

	@Override
	public ZSetOps zset() {
		return this.zsetOps;
	}

	@Override
	public GeoOps geo() {
		return this.geoOps;
	}

	@Override
	public HyperLogLogOps hyperLogLog() {
		return this.hyperLogLogOps;
	}

	@Override
	public KeyOps keys() {
		return this.keyOps;
	}

	@Override
	public ScriptOps script() {
		return this.scriptOps;
	}

	@Override
	public PubSubOps pubSub() {
		return this.pubSubOps;
	}

	@Override
	public ScanOps scan() {
		return this.scanOps;
	}

	@Override
	public AsyncEasyRedisClient async() {
		return this.asyncClient;
	}

	@Override
	public PipelineResult pipeline(PipelineCallback callback) {
		if (callback == null) {
			throw new IllegalArgumentException("callback must not be null");
		}
		LettuceRedisPipeline pipeline = new LettuceRedisPipeline(this.factory, this.scopeManager, this.factoryCapacity,
				this.commandTimeout, this.nodeLabel, this.executor);
		try {
			callback.execute(new LettucePipelineCommands(pipeline, this.factory.getInstanceName(), this.mode,
					this.crossSlotPolicy, this.keyCodec, this.serializer, this.ttlPolicy, this.bigKeyPolicy,
					this.bigKeyWarningListener, this.executor));
		}
		catch (RuntimeException | Error ex) {
			// connection is returned before the exception propagates
			pipeline.close();
			throw ex;
		}
		return pipeline.execute();
	}

	@Override
	public MultiResult transaction(TransactionCallback callback) {
		if (callback == null) {
			throw new IllegalArgumentException("callback must not be null");
		}
		LettuceRedisTransaction transaction = new LettuceRedisTransaction(this.factory, this.scopeManager,
				this.factoryCapacity, this.commandTimeout, this.executor);
		try {
			callback.execute(new LettuceTransactionCommands(transaction, this.factory.getInstanceName(), this.mode,
					this.crossSlotPolicy, this.keyCodec, this.serializer, this.ttlPolicy, this.bigKeyPolicy,
					this.bigKeyWarningListener, this.executor));
		}
		catch (RuntimeException | Error ex) {
			// discard MULTI and return the connection before the exception propagates
			transaction.close();
			throw ex;
		}
		return transaction.exec();
	}

	@Override
	public EasyRedisWorkScope openScope() {
		return this.scopeManager.openScope();
	}

	@Override
	public String getInstanceName() {
		return this.factory.getInstanceName();
	}

	@Override
	public HotKeyView hotKeys() {
		return this.hotKeyDetector;
	}

	@Override
	public EasyRedisMetrics metrics() {
		return this.metrics;
	}

	@Override
	public RedisHealthChecker healthChecker() {
		return this.healthChecker;
	}

	@Override
	public void apply(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
		if (this.closed.get()) {
			throw new IllegalStateException("Cannot refresh closed client '" + getInstanceName() + "'");
		}
		if (!previous.getCommandTimeout().equals(candidate.getCommandTimeout())) {
			this.executor.updateCommandTimeout(candidate.getCommandTimeout());
			this.factory.updateCommandTimeout(candidate.getCommandTimeout());
		}
		this.slowCommandLogger.updateSettings(candidate.getSlowLog());
	}

	@Override
	public void rollback(EasyRedisInstanceConfig previous, EasyRedisInstanceConfig candidate) {
		if (!previous.getCommandTimeout().equals(candidate.getCommandTimeout())) {
			this.factory.updateCommandTimeout(previous.getCommandTimeout());
			this.executor.updateCommandTimeout(previous.getCommandTimeout());
		}
		this.slowCommandLogger.updateSettings(previous.getSlowLog());
	}

	@Override
	public void close() {
		if (this.closed.compareAndSet(false, true)) {
			this.shutdownReport = this.shutdownCoordinator.shutdown(this.shutdownDrainTimeout);
		}
	}

	/**
	 * Resolve the cross-slot policy. {@link EasyRedisInstanceConfig#getCluster()
	 * getCluster} is {@code null} unless the mode is {@link RedisMode#CLUSTER CLUSTER};
	 * non-cluster deployments fall back to the strict default, which only matters in
	 * cluster mode anyway.
	 * @param config the instance config
	 * @return the cross-slot policy, never {@code null}
	 */
	static CrossSlotPolicy crossSlotPolicyOf(EasyRedisInstanceConfig config) {
		ClusterSettings cluster = config.getCluster();
		return (cluster != null) ? cluster.getCrossSlotPolicy() : CrossSlotPolicy.STRICT;
	}

	/**
	 * Instance-level routing label used for pipeline entries that carry no key and for
	 * non-cluster deployments: the sentinel master id under sentinel, otherwise the first
	 * configured data node address. Cluster entries resolve their concrete node id from
	 * the topology at enqueue time.
	 * @param config the instance config
	 * @return the routing label, never {@code null}
	 */
	private static String computeNodeLabel(EasyRedisInstanceConfig config) {
		if (config.getMode() == RedisMode.SENTINEL && config.getSentinel() != null) {
			return "sentinel:" + config.getSentinel().getMasterId();
		}
		if (config.getNodes() != null && !config.getNodes().isEmpty()) {
			RedisNodeAddress node = config.getNodes().get(0);
			return node.getHost() + ":" + node.getPort();
		}
		return LettuceRedisPipeline.UNKNOWN_NODE;
	}

	/**
	 * Return the report of the graceful shutdown performed by {@link #close() close}, or
	 * {@code null} while the client is still running. The report records every phase,
	 * per-hook failures and the references force-completed on drain timeout.
	 * @return the shutdown report, {@code null} before close
	 */
	public ShutdownReport shutdownReport() {
		return this.shutdownReport;
	}

	/**
	 * Whether {@link #close() close} was called. Closed facades stop admitting new work
	 * through their own scopes; the shared connection factory is unaffected.
	 * @return {@code true} when closed
	 */
	public boolean isClosed() {
		return this.closed.get();
	}

}
