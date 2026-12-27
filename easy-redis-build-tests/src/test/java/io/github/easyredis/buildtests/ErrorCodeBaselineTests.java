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
package io.github.easyredis.buildtests;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.easyredis.bloom.BloomErrorCode;
import io.github.easyredis.cache.CacheErrorCode;
import io.github.easyredis.core.exception.EasyRedisErrorCode;
import io.github.easyredis.core.generation.GenerationErrorCode;
import io.github.easyredis.idempotency.IdempotencyErrorCode;
import io.github.easyredis.lock.LockErrorCode;
import io.github.easyredis.ratelimit.RateLimitErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorCodeBaselineTests {

	private static final String BASELINE_RESOURCE = "/compatibility/error-codes-v1.txt";

	private static final List<Class<?>> ERROR_CODE_ENUMS = Arrays.asList(EasyRedisErrorCode.class,
			GenerationErrorCode.class, CacheErrorCode.class, BloomErrorCode.class, IdempotencyErrorCode.class,
			RateLimitErrorCode.class, LockErrorCode.class);

	@Test
	void declarationOrderAndStableCodesMatchV1Baseline() throws Exception {
		StringBuilder actual = new StringBuilder();
		Map<String, String> ownersByCode = new HashMap<>();
		for (Class<?> enumType : ERROR_CODE_ENUMS) {
			assertThat(enumType.isEnum()).as(enumType.getName()).isTrue();
			for (Object value : enumType.getEnumConstants()) {
				Enum<?> constant = (Enum<?>) value;
				String code = stableCode(constant);
				String owner = enumType.getName() + "#" + constant.name();
				String previousOwner = ownersByCode.putIfAbsent(code, owner);
				assertThat(previousOwner).as("duplicate stable code " + code + " used by " + owner).isNull();
				actual.append(owner).append('=').append(code).append('\n');
			}
		}

		assertThat(actual.toString())
			.as("Error code contract differs from " + BASELINE_RESOURCE
					+ "; review additions, removals, renames, numbering and declaration order deliberately")
			.isEqualTo(readBaseline());
	}

	private static String stableCode(Enum<?> constant) throws Exception {
		Method accessor;
		try {
			accessor = constant.getDeclaringClass().getMethod("code");
		}
		catch (NoSuchMethodException ex) {
			accessor = constant.getDeclaringClass().getMethod("getCode");
		}
		return (String) accessor.invoke(constant);
	}

	private static String readBaseline() throws Exception {
		try (InputStream input = ErrorCodeBaselineTests.class.getResourceAsStream(BASELINE_RESOURCE)) {
			assertThat(input).as("error code baseline " + BASELINE_RESOURCE).isNotNull();
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			byte[] buffer = new byte[4096];
			int count;
			while ((count = input.read(buffer)) != -1) {
				output.write(buffer, 0, count);
			}
			return new String(output.toByteArray(), StandardCharsets.UTF_8);
		}
	}

}
