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
package io.github.easyredis.core.admin;

import java.util.Iterator;
import java.util.Map;

/**
 * The management plane, physically separated from the business API (ADR-12). Dangerous
 * commands ({@code FLUSHALL}/{@code FLUSHDB}/{@code CONFIG}/{@code DEBUG}/
 * {@code SHUTDOWN}/{@code KEYS}) never appear on the regular Ops; they live here behind
 * {@code easy.redis.admin.enabled} (default {@code false}).
 *
 * <p>
 * Every operation is audited: an INTENT is persisted synchronously before execution (a
 * sink failure forbids the operation), an OUTCOME after — when the OUTCOME cannot be
 * persisted the result is recorded UNKNOWN for reconciliation, never pretended to be
 * rolled back. The calling principal comes from the {@link PrincipalProvider} security
 * SPI; raw credentials are never collected.
 *
 * <p>
 * {@code KEYS} is not offered at all; {@link #scan(ScanRequest) scan} is the bounded
 * replacement.
 *
 * @author Easy Redis contributors
 */
public interface EasyRedisAdminClient extends AutoCloseable {

	/**
	 * FLUSHDB on the current logical database.
	 */
	void flushDb();

	/**
	 * FLUSHALL on the whole server or cluster.
	 */
	void flushAll();

	/**
	 * CONFIG GET.
	 * @param pattern the parameter pattern
	 * @return the matching parameters
	 */
	Map<String, String> configGet(String pattern);

	/**
	 * CONFIG SET.
	 * @param parameter the parameter name
	 * @param value the new value
	 */
	void configSet(String parameter, String value);

	/**
	 * DBSIZE of the current logical database.
	 * @return the number of keys
	 */
	long dbSize();

	/**
	 * Bounded SCAN — the safe replacement for {@code KEYS}. The returned session is an
	 * {@link Iterator} over the matching keys; exhausting the configured batch budget
	 * fails explicitly with
	 * {@link io.github.easyredis.core.exception.DangerousOperationException}.
	 * @param request the bounded scan request
	 * @return a scan session; close it to release the iteration early
	 */
	ScanSession scan(ScanRequest request);

	/**
	 * Close the client. Idempotent.
	 */
	@Override
	void close();

	/**
	 * A bounded scan iteration.
	 */
	interface ScanSession extends Iterator<byte[]>, AutoCloseable {

		/**
		 * End the iteration early. Idempotent; iterating after close yields no further
		 * elements.
		 */
		@Override
		void close();

	}

}
