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
package io.github.easyredis.serializer.kryo;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import io.github.easyredis.core.exception.RedisSerializationException;
import io.github.easyredis.core.serializer.AbstractSerializerContractTests.ContractBean;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Kryo-specific tests: envelope structure fixture, class registration guarantees and
 * {@link ThreadLocal} concurrency safety.
 *
 * @author Easy Redis contributors
 */
class KryoEasyRedisSerializerTests {

	private final KryoEasyRedisSerializer serializer = KryoEasyRedisSerializer.builder()
		.allowedTypePackages("java.lang", "java.util", "io.github.easyredis.core.serializer")
		.register(String.class, Integer.class, Long.class, ArrayList.class, LinkedHashMap.class, ContractBean.class)
		.build();

	@Test
	void goldenV1StringFixtureMatchesWriterExactly() {
		assertThat(this.serializer.serialize("hello")).containsExactly(fixture("string.envelopeBase64"));
	}

	@Test
	void goldenV1StringFixtureRestoresOriginalValue() {
		String value = this.serializer.deserializeSelfDescribing(fixture("string.envelopeBase64"));
		assertThat(value).isEqualTo("hello");
	}

	@Test
	void unregisteredClassIsRejectedOnWrite() {
		KryoEasyRedisSerializer unregistered = KryoEasyRedisSerializer.builder().build();
		assertThatThrownBy(() -> unregistered.serialize(new ContractBean("x", 1)))
			.isInstanceOf(RedisSerializationException.class)
			.hasCauseInstanceOf(IllegalArgumentException.class)
			.hasStackTraceContaining("not registered");
	}

	@Test
	void whitelistedButUnregisteredTypeIsRejectedOnSelfDescribingRead() {
		byte[] bytes = this.serializer.serialize(new ContractBean("x", 1));
		KryoEasyRedisSerializer reader = KryoEasyRedisSerializer.builder()
			.allowedTypePackages("java.lang", "java.util", "io.github.easyredis.core.serializer")
			.register(String.class, Integer.class, Long.class, ArrayList.class, LinkedHashMap.class)
			.build();
		assertThatThrownBy(() -> reader.deserializeSelfDescribing(bytes))
			.isInstanceOf(RedisSerializationException.class)
			.hasStackTraceContaining("not registered");
	}

	@Test
	void typedReadNeedsNoWhitelist() {
		KryoEasyRedisSerializer typedOnly = KryoEasyRedisSerializer.builder()
			.register(String.class, Long.class)
			.build();
		byte[] bytes = typedOnly.serialize(42L);
		Long value = typedOnly.deserialize(bytes, Long.class);
		assertThat(value).isEqualTo(42L);
	}

	@Test
	void selfDescribingReadDisabledWithoutWhitelist() {
		KryoEasyRedisSerializer typedOnly = KryoEasyRedisSerializer.builder().register(String.class).build();
		byte[] bytes = typedOnly.serialize("hello");
		assertThatThrownBy(() -> typedOnly.deserializeSelfDescribing(bytes))
			.isInstanceOf(RedisSerializationException.class)
			.hasMessageContaining("whitelist");
	}

	@Test
	void threadLocalKryoIsSafeUnderConcurrency() throws Exception {
		int threads = 8;
		int iterations = 50;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int t = 0; t < threads; t++) {
				futures.add(pool.submit(() -> {
					for (int i = 0; i < iterations; i++) {
						ContractBean bean = new ContractBean("name-" + i, i);
						Object value = this.serializer.deserializeSelfDescribing(this.serializer.serialize(bean));
						assertThat(value).isEqualTo(bean);
					}
				}));
			}
			for (Future<?> future : futures) {
				future.get();
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

	private static byte[] fixture(String key) {
		Properties properties = new Properties();
		try (InputStream input = KryoEasyRedisSerializerTests.class
			.getResourceAsStream("/compatibility/serializer-v1.properties")) {
			assertThat(input).as("Kryo v1 compatibility fixture").isNotNull();
			properties.load(input);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		return Base64.getDecoder().decode(properties.getProperty(key));
	}

}
