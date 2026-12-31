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
package io.github.easyredis.monitor;

import java.util.Set;

/** Bounded process-local metrics and 30-minute trends for multiple logical instances. */
public interface ClientMetricsMonitor extends AutoCloseable {

	static ClientMetricsMonitor create(ClientMetricsSettings settings) {
		return new DefaultClientMetricsMonitor(settings);
	}

	/** Register a source; no scheduler starts until {@link #start() start}. */
	void register(ClientMetricsSource source);

	/** Start local collection for all registered sources. */
	void start();

	/** Return registered logical instance names. */
	Set<String> instanceNames();

	/** Return the current single-instance snapshot, or null for an unknown instance. */
	ClientMetricsSnapshot snapshot(String instanceName);

	/** Return bounded single-instance trends, or null for an unknown instance. */
	ClientTrendSnapshot trends(String instanceName);

	@Override
	void close();

}
