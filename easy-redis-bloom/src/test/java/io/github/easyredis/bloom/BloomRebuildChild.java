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
package io.github.easyredis.bloom;

import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Arrays;

import io.github.easyredis.core.backpressure.BackpressureGuard;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.ops.DefaultEasyRedisClient;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.retry.RetrySettings;
import io.github.easyredis.core.scope.WorkScopeManager;
import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.core.transport.EasyRedisClientResources;
import io.github.easyredis.core.transport.LettuceConnectionFactory;
import io.lettuce.core.resource.DefaultClientResources;

/** Real OS child used by the rebuild interruption contracts. */
final class BloomRebuildChild {

	private BloomRebuildChild() {
	}

	public static void main(String[] args) throws Exception {
		String host = args[0];
		int port = Integer.parseInt(args[1]);
		String name = args[2];
		Path stage = Paths.get(args[3]);
		String mode = args[4];
		DefaultClientResources resources = (DefaultClientResources) DefaultClientResources.builder().build();
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("bloom-rebuild-child", RedisMode.STANDALONE)
			.nodes(Arrays.asList(RedisNodeAddress.of(host, port)))
			.commandTimeout(Duration.ofSeconds(2))
			.build();
		LettuceConnectionFactory factory = new LettuceConnectionFactory(config,
				EasyRedisClientResources.external(resources));
		DefaultEasyRedisClient client = new DefaultEasyRedisClient(factory, config,
				KeyCodec.of(config.getKeyPrefix(), config.getChannelPrefix()), StringSerializer.INSTANCE,
				new WorkScopeManager(config.getName()), new BackpressureGuard(config.getCapacity(), config.getName()),
				RetrySettings.defaults(), new BigKeyWarningListener() {
				});
		try {
			factory.validate();
			try (BloomFilter filter = BloomFilters.open(client, name, BloomFilterSettings.of(100, 0.05))) {
				BloomFilterRebuild rebuild = BloomFilters.rebuild(filter, 1000, 0.01, Duration.ofMillis(150));
				rebuild.begin(1024 * 1024);
				rebuild.startDualWrite();
				if ("dual-write".equals(mode)) {
					filter.add("dual-member");
					writeStage(stage, "DUAL_WRITING");
					Thread.sleep(60000);
					return;
				}
				rebuild.addCandidate("baseline");
				rebuild.addCandidate("dual-member");
				rebuild.candidateReady();
				rebuild.prepareSwitch();
				filter.add("after-switch-member");
				rebuild.switchActive();
				writeStage(stage, "AFTER_SWITCH");
				Thread.sleep(60000);
			}
		}
		finally {
			client.close();
			factory.close();
			resources.shutdown();
		}
	}

	private static void writeStage(Path stage, String value) throws Exception {
		Files.write(stage, value.getBytes(StandardCharsets.UTF_8));
	}

	private enum StringSerializer implements EasyRedisSerializer {

		INSTANCE;

		@Override
		public String serializerId() {
			return "bloom-rebuild-child-string";
		}

		@Override
		public byte[] serialize(Object obj) {
			return obj.toString().getBytes(StandardCharsets.UTF_8);
		}

		@Override
		@SuppressWarnings("unchecked")
		public <T> T deserialize(byte[] bytes, Type type) {
			return bytes == null ? null : (T) new String(bytes, StandardCharsets.UTF_8);
		}

	}

}
