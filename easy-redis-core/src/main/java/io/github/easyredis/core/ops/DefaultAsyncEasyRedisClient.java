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

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.script.ScriptManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Default {@link AsyncEasyRedisClient} facade over the same executor as the sync facade.
 *
 * @author Easy Redis contributors
 */
final class DefaultAsyncEasyRedisClient implements AsyncEasyRedisClient {

	private final AsyncStringOps stringOps;

	private final AsyncHashOps hashOps;

	private final AsyncListOps listOps;

	private final AsyncSetOps setOps;

	private final AsyncZSetOps zsetOps;

	private final AsyncGeoOps geoOps;

	private final AsyncHyperLogLogOps hyperLogLogOps;

	private final AsyncKeyOps keyOps;

	private final AsyncScriptOps scriptOps;

	private final AsyncPubSubOps pubSubOps;

	DefaultAsyncEasyRedisClient(EasyRedisInstanceConfig config, KeyCodec keyCodec, EasyRedisSerializer serializer,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor, ScriptManager scriptManager,
			AsyncPubSubOps pubSubOps) {
		CrossSlotPolicy crossSlotPolicy = DefaultEasyRedisClient.crossSlotPolicyOf(config);
		this.stringOps = new LettuceAsyncStringOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.hashOps = new LettuceAsyncHashOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.listOps = new LettuceAsyncListOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.setOps = new LettuceAsyncSetOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec, serializer,
				config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.zsetOps = new LettuceAsyncZSetOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.geoOps = new LettuceAsyncGeoOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec, serializer,
				config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.hyperLogLogOps = new LettuceAsyncHyperLogLogOps(config.getName(), config.getMode(), crossSlotPolicy,
				keyCodec, serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.keyOps = new LettuceAsyncKeyOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec, serializer,
				config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor);
		this.scriptOps = new LettuceAsyncScriptOps(config.getName(), config.getMode(), crossSlotPolicy, keyCodec,
				serializer, config.getTtlPolicy(), config.getBigKeyPolicy(), bigKeyWarningListener, executor,
				scriptManager, config.getScripting().isAllowArbitraryEval());
		this.pubSubOps = pubSubOps;
	}

	@Override
	public AsyncStringOps string() {
		return this.stringOps;
	}

	@Override
	public AsyncHashOps hash() {
		return this.hashOps;
	}

	@Override
	public AsyncListOps list() {
		return this.listOps;
	}

	@Override
	public AsyncSetOps set() {
		return this.setOps;
	}

	@Override
	public AsyncZSetOps zset() {
		return this.zsetOps;
	}

	@Override
	public AsyncGeoOps geo() {
		return this.geoOps;
	}

	@Override
	public AsyncHyperLogLogOps hyperLogLog() {
		return this.hyperLogLogOps;
	}

	@Override
	public AsyncKeyOps keys() {
		return this.keyOps;
	}

	@Override
	public AsyncScriptOps script() {
		return this.scriptOps;
	}

	@Override
	public AsyncPubSubOps pubSub() {
		return this.pubSubOps;
	}

}
