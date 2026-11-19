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
package io.github.easyredis.testsupport.redis.internal;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** LIFO resource registry with bounded close and bounded log capture. */
public final class ResourceStack {

	private final List<Entry> entries = new ArrayList<>();

	private int resourceCount;

	private boolean closed;

	public synchronized void register(String name, AutoCloseable closeable, Callable<String> logs) {
		if (this.closed) {
			throw new IllegalStateException("Resource stack is already closed");
		}
		this.entries.add(new Entry(name, closeable, logs));
		this.resourceCount++;
	}

	public Map<String, String> captureLogs(Duration timeout) {
		List<Entry> snapshot;
		synchronized (this) {
			snapshot = new ArrayList<>(this.entries);
		}
		Map<String, String> logs = new LinkedHashMap<>();
		for (Entry entry : snapshot) {
			if (entry.logs == null) {
				continue;
			}
			try {
				logs.put(entry.name, BoundedExecutor.call("capture logs for " + entry.name, timeout, entry.logs));
			}
			catch (RuntimeException ex) {
				logs.put(entry.name, "LOG CAPTURE FAILED: " + ex);
			}
		}
		return Collections.unmodifiableMap(logs);
	}

	public synchronized int size() {
		return this.resourceCount;
	}

	public List<Throwable> closeReverse(Duration timeout) {
		List<Entry> snapshot;
		synchronized (this) {
			if (this.closed) {
				return Collections.emptyList();
			}
			this.closed = true;
			snapshot = new ArrayList<>(this.entries);
			this.entries.clear();
		}
		Collections.reverse(snapshot);
		List<Throwable> failures = new ArrayList<>();
		for (Entry entry : snapshot) {
			try {
				BoundedExecutor.run("close " + entry.name, timeout, new Runnable() {
					@Override
					public void run() {
						try {
							entry.closeable.close();
						}
						catch (RuntimeException ex) {
							throw ex;
						}
						catch (Exception ex) {
							throw new IllegalStateException(ex);
						}
					}
				});
			}
			catch (Throwable ex) {
				failures.add(new IllegalStateException("Failed to close " + entry.name, ex));
			}
		}
		return failures;
	}

	private static final class Entry {

		private final String name;

		private final AutoCloseable closeable;

		private final Callable<String> logs;

		Entry(String name, AutoCloseable closeable, Callable<String> logs) {
			this.name = name;
			this.closeable = closeable;
			this.logs = logs;
		}

	}

}
