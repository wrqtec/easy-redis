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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.github.easyredis.core.ops.EasyRedisClient;

/** A counted lease pinning one client generation for a command or resource. */
public final class GenerationLease implements AutoCloseable {

	private final long generation;

	private final EasyRedisClient client;

	private final Consumer<GenerationLease> release;

	private final AtomicBoolean open = new AtomicBoolean(true);

	private final AtomicBoolean expired = new AtomicBoolean();

	private final List<Runnable> expirationCallbacks = new ArrayList<>();

	GenerationLease(long generation, EasyRedisClient client, Consumer<GenerationLease> release) {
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

	public boolean isExpired() {
		return this.expired.get();
	}

	public void onExpire(Runnable callback) {
		synchronized (this) {
			if (!this.open.get()) {
				return;
			}
			if (!this.expired.get()) {
				this.expirationCallbacks.add(callback);
				return;
			}
		}
		callback.run();
	}

	void expire() {
		if (!this.expired.compareAndSet(false, true)) {
			return;
		}
		List<Runnable> callbacks;
		synchronized (this) {
			callbacks = new ArrayList<>(this.expirationCallbacks);
			this.expirationCallbacks.clear();
		}
		for (Runnable callback : callbacks) {
			callback.run();
		}
	}

	@Override
	public void close() {
		if (this.open.compareAndSet(true, false)) {
			synchronized (this) {
				this.expirationCallbacks.clear();
			}
			this.release.accept(this);
		}
	}

}
