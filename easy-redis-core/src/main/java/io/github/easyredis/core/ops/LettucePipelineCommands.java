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
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * {@link PipelineCommands} over a {@link LettuceRedisPipeline}: buffers commands on the
 * exclusively borrowed connection with auto-flush disabled.
 *
 * @author Easy Redis contributors
 */
final class LettucePipelineCommands extends BatchCommandsSupport<PipelineHandle> implements PipelineCommands {

	LettucePipelineCommands(LettuceRedisPipeline pipeline, String instanceName, RedisMode mode,
			CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec, EasyRedisSerializer serializer, TtlPolicy ttlPolicy,
			BigKeyPolicy bigKeyPolicy, BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(pipeline::enqueue, instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy,
				bigKeyWarningListener, executor);
	}

}
