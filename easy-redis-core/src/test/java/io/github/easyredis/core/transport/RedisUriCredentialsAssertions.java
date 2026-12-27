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
package io.github.easyredis.core.transport;

import java.lang.reflect.Method;

import io.lettuce.core.RedisURI;

import static org.assertj.core.api.Assertions.assertThat;

/** Test-only credential assertions for the Lettuce 6.1 and 7.8 public API shapes. */
final class RedisUriCredentialsAssertions {

	private RedisUriCredentialsAssertions() {
	}

	static void assertCredentials(RedisURI uri, String expectedUsername, char[] expectedPassword) {
		try {
			Object source = uri;
			Method usernameReader;
			Method passwordReader;
			try {
				usernameReader = RedisURI.class.getMethod("getUsername");
				passwordReader = RedisURI.class.getMethod("getPassword");
			}
			catch (NoSuchMethodException ex) {
				Object provider = RedisURI.class.getMethod("getCredentialsProvider").invoke(uri);
				Class<?> providerType = Class.forName("io.lettuce.core.RedisCredentialsProvider");
				Object mono = providerType.getMethod("resolveCredentials").invoke(provider);
				source = Class.forName("reactor.core.publisher.Mono").getMethod("block").invoke(mono);
				Class<?> credentialsType = Class.forName("io.lettuce.core.RedisCredentials");
				usernameReader = credentialsType.getMethod("getUsername");
				passwordReader = credentialsType.getMethod("getPassword");
			}
			assertThat(source == null ? null : usernameReader.invoke(source)).isEqualTo(expectedUsername);
			char[] actualPassword = source == null ? null : (char[]) passwordReader.invoke(source);
			if (expectedPassword == null) {
				assertThat(actualPassword).isNullOrEmpty();
			}
			else {
				assertThat(actualPassword).isEqualTo(expectedPassword);
			}
		}
		catch (ReflectiveOperationException ex) {
			throw new AssertionError("Cannot read credentials with the active Lettuce API", ex);
		}
	}

}
