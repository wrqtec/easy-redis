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
package io.github.easyredis.core.generation;

import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.ops.EasyRedisClient;

/** A counted lease pinning one client generation for a command or resource. */
public final class GenerationLease implements AutoCloseable {

	private final long generation;

	private final EasyRedisClient client;

	private final Runnable release;

	private final AtomicBoolean open = new AtomicBoolean(true);

	GenerationLease(long generation, EasyRedisClient client, Runnable release) {
		this.generation = generation;
		this.client = client;
		this.release = release;
	}

	public long getGeneration() {
		return this.generation;
	}

	public EasyRedisClient getClient() {
		return this.client;
	}

	@Override
	public void close() {
		if (this.open.compareAndSet(true, false)) {
			this.release.run();
		}
	}

}
