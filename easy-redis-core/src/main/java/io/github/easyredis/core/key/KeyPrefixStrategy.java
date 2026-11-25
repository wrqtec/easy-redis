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
package io.github.easyredis.core.key;

/**
 * Strategy that resolves the physical key prefix at encode time. The default
 * implementation returns a fixed prefix; multi-tenant deployments resolve the prefix from
 * a tenant context. Context propagation is always explicit: the strategy is invoked
 * synchronously on the calling thread by {@link KeyCodec}, and asynchronous executions
 * must capture the prefix on the submitting thread — the library never inherits a plain
 * {@link ThreadLocal} into async work behind the caller's back.
 *
 * <p>
 * Implementations must be thread-safe, side-effect free and fast; they are called for
 * every key operation.
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface KeyPrefixStrategy {

	/**
	 * Resolve the prefix applied to logical keys right now.
	 * @return the prefix, never {@code null}; may be empty
	 */
	String resolvePrefix();

	/**
	 * Return a strategy that always resolves the given fixed prefix.
	 * @param prefix the fixed prefix, may be empty, never {@code null}
	 * @return a fixed strategy
	 */
	static KeyPrefixStrategy fixed(String prefix) {
		if (prefix == null) {
			throw new IllegalArgumentException("prefix must not be null");
		}
		return () -> prefix;
	}

	/**
	 * Return the strategy resolving no prefix at all.
	 * @return the empty strategy
	 */
	static KeyPrefixStrategy none() {
		return fixed("");
	}

}
