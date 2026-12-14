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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.scope.EasyRedisWorkScope;
import io.github.easyredis.core.script.LuaScript;

/** ScriptOps-backed Bloom filter with server-driven rebuild generation. */
final class RedisBloomFilter implements BloomFilter {

	private static final String META_SUFFIX = ":easyredis:bf:meta";

	private static final String BITMAP_SUFFIX = ":easyredis:bf:bitmap";

	private static final String CANDIDATE_META_SUFFIX = ":easyredis:bf:candidate:meta";

	private static final String CANDIDATE_BITMAP_SUFFIX = ":easyredis:bf:candidate:bitmap";

	private static final LuaScript[] SCRIPTS = { BloomScripts.ENSURE, BloomScripts.ADD, BloomScripts.CONTAINS,
			BloomScripts.COUNT, BloomScripts.CLEAR, BloomScripts.CURRENT, BloomScripts.BEGIN, BloomScripts.DUAL,
			BloomScripts.BACKFILL, BloomScripts.READY, BloomScripts.PREPARE_SWITCH, BloomScripts.SWITCH,
			BloomScripts.FINISH, BloomScripts.ABORT };

	private final EasyRedisClient client;

	private final EasyRedisWorkScope scope;

	private final List<String> keys;

	private final AtomicBoolean open = new AtomicBoolean(true);

	private volatile BloomFilterMetadata metadata;

	private volatile BloomFilterMetadata candidateMetadata;

	private volatile BloomFilterState state;

	private volatile String bitmapRole;

	RedisBloomFilter(EasyRedisClient client, String name, BloomFilterSettings settings) {
		this.client = client;
		this.scope = client.openScope();
		this.metadata = new BloomFilterMetadata(settings);
		this.state = BloomFilterState.ACTIVE;
		this.bitmapRole = "base";
		this.keys = Arrays.asList(name + META_SUFFIX, name + BITMAP_SUFFIX, name + CANDIDATE_META_SUFFIX,
				name + CANDIDATE_BITMAP_SUFFIX);
		try {
			for (LuaScript script : SCRIPTS) {
				client.script().register(script);
			}
			String created = execute(BloomScripts.ENSURE_SCRIPT, configArgs(this.metadata));
			if ("2".equals(created)) {
				throw mismatch();
			}
			if ("3".equals(created)) {
				throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT,
						"bitmap exists without matching Bloom metadata");
			}
			if (!"0".equals(created) && !"1".equals(created)) {
				throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT,
						"unexpected Bloom metadata initialization reply");
			}
			refresh();
		}
		catch (RuntimeException | Error ex) {
			this.scope.close();
			throw ex;
		}
	}

	@Override
	public BloomFilterAddResult add(String value) {
		if (value == null) {
			throw new BloomUsageException("value must not be null");
		}
		return add(value.getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public BloomFilterAddResult add(byte[] value) {
		if (value == null) {
			throw new BloomUsageException("value must not be null");
		}
		requireOpen();
		for (int attempt = 0; attempt < 3; attempt++) {
			BloomFilterMetadata active = this.metadata;
			List<Object> args = operationArgs(active, this.candidateMetadata, value);
			String reply = execute(BloomScripts.ADD_SCRIPT, args);
			if (refreshRequired(reply)) {
				refresh();
				continue;
			}
			checkConfigReply(reply);
			String[] parts = reply.split(" ", -1);
			if (parts.length != 2) {
				throw malformedReply();
			}
			try {
				long changed = Long.parseLong(parts[0]);
				long count = Long.parseLong(parts[1]);
				if (changed < 0 || count < 0) {
					throw malformedReply();
				}
				return new BloomFilterAddResult(changed > 0, count, active.getExpectedInsertions());
			}
			catch (NumberFormatException ex) {
				throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "malformed Bloom add reply", ex);
			}
		}
		throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT,
				"Bloom generation kept changing while adding an item");
	}

	@Override
	public boolean mightContain(String value) {
		if (value == null) {
			throw new BloomUsageException("value must not be null");
		}
		return mightContain(value.getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public boolean mightContain(byte[] value) {
		if (value == null) {
			throw new BloomUsageException("value must not be null");
		}
		requireOpen();
		for (int attempt = 0; attempt < 3; attempt++) {
			List<Object> args = operationArgs(this.metadata, this.candidateMetadata, value);
			String reply = execute(BloomScripts.CONTAINS_SCRIPT, args);
			if (refreshRequired(reply)) {
				refresh();
				continue;
			}
			checkConfigReply(reply);
			if ("1".equals(reply)) {
				return true;
			}
			if ("0".equals(reply)) {
				return false;
			}
			throw malformedReply();
		}
		throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT,
				"Bloom generation kept changing while querying an item");
	}

	@Override
	public long estimatedInsertions() {
		requireOpen();
		for (int attempt = 0; attempt < 3; attempt++) {
			String reply = execute(BloomScripts.COUNT_SCRIPT, configArgs(this.metadata));
			if ("4".equals(reply)) {
				refresh();
				continue;
			}
			checkConfigReply(reply);
			if (!reply.startsWith("OK ")) {
				throw malformedReply();
			}
			try {
				long count = Long.parseLong(reply.substring(3));
				if (count < 0) {
					throw malformedReply();
				}
				return count;
			}
			catch (NumberFormatException ex) {
				throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "malformed Bloom count reply", ex);
			}
		}
		throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "Bloom generation kept changing while counting");
	}

	@Override
	public BloomFilterMetadata getMetadata() {
		return this.metadata;
	}

	@Override
	public BloomFilterState getState() {
		refresh();
		return this.state;
	}

	@Override
	public void clear() {
		requireOpen();
		for (int attempt = 0; attempt < 3; attempt++) {
			String reply = execute(BloomScripts.CLEAR_SCRIPT, configArgs(this.metadata));
			if ("4".equals(reply)) {
				refresh();
				continue;
			}
			if ("5".equals(reply)) {
				throw new BloomUsageException("cannot clear a Bloom filter while a rebuild is in progress");
			}
			checkConfigReply(reply);
			if ("1".equals(reply)) {
				return;
			}
			throw malformedReply();
		}
		throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "Bloom generation kept changing while clearing");
	}

	void refresh() {
		requireOpen();
		String reply = execute(BloomScripts.CURRENT_SCRIPT, new ArrayList<>());
		String[] parts = reply.split(" ", -1);
		if (parts.length != 14) {
			throw malformedReply();
		}
		try {
			BloomFilterMetadata active = metadata(parts, 0);
			BloomFilterMetadata candidate = "-".equals(parts[8]) ? null : metadata(parts, 8);
			String role = parts[5];
			if (!"base".equals(role) && !"candidate".equals(role)) {
				throw malformedReply();
			}
			this.candidateMetadata = candidate;
			this.bitmapRole = role;
			this.state = BloomFilterState.valueOf(parts[6]);
			this.metadata = active;
		}
		catch (IllegalArgumentException ex) {
			throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "malformed Bloom metadata reply", ex);
		}
	}

	String executeRebuild(String script, List<Object> args) {
		requireOpen();
		return execute(script, args);
	}

	BloomFilterMetadata candidateMetadata() {
		return this.candidateMetadata;
	}

	String bitmapRole() {
		return this.bitmapRole;
	}

	private static BloomFilterMetadata metadata(String[] parts, int offset) {
		long expected = Long.parseLong(parts[offset]);
		double probability = Double.parseDouble(parts[offset + 1]);
		long generation = Long.parseLong(parts[offset + 4]);
		BloomFilterMetadata metadata = new BloomFilterMetadata(
				BloomFilterSettings.of(expected, probability, generation));
		if (metadata.getNumBits() != Long.parseLong(parts[offset + 2])
				|| metadata.getNumHashFunctions() != Integer.parseInt(parts[offset + 3])) {
			throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT,
					"persisted Bloom parameters do not match their mathematical derivation");
		}
		return metadata;
	}

	private static List<Object> operationArgs(BloomFilterMetadata active, BloomFilterMetadata candidate, byte[] value) {
		List<Object> args = configArgs(active);
		for (long offset : BloomHashes.offsets(value, active)) {
			args.add(offset);
		}
		if (candidate != null) {
			for (long offset : BloomHashes.offsets(value, candidate)) {
				args.add(offset);
			}
		}
		return args;
	}

	static List<Object> configArgs(BloomFilterMetadata metadata) {
		List<Object> args = new ArrayList<>();
		args.add(metadata.getExpectedInsertions());
		args.add(Double.toString(metadata.getFalsePositiveProbability()));
		args.add(metadata.getNumBits());
		args.add(metadata.getNumHashFunctions());
		args.add(metadata.getGeneration());
		return args;
	}

	private String execute(String script, List<Object> args) {
		try {
			byte[] reply = this.scope.capture().call(() -> this.client.script().executeRaw(script, this.keys, args));
			return (reply != null) ? new String(reply, StandardCharsets.UTF_8) : null;
		}
		catch (RuntimeException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "unexpected checked Bloom script failure",
					ex);
		}
	}

	private void requireOpen() {
		if (!this.open.get()) {
			throw new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "Bloom filter is closed");
		}
	}

	private static boolean refreshRequired(String reply) {
		return "3".equals(reply) || "4".equals(reply);
	}

	private static void checkConfigReply(String reply) {
		if ("2".equals(reply)) {
			throw mismatch();
		}
	}

	private static BloomConfigurationException mismatch() {
		return new BloomConfigurationException("existing Bloom metadata does not match the requested parameters");
	}

	private static EasyRedisBloomException malformedReply() {
		return new EasyRedisBloomException(BloomErrorCode.STATE_SCRIPT, "malformed Bloom script reply");
	}

	@Override
	public String getInstanceName() {
		return this.client.getInstanceName();
	}

	@Override
	public void close() {
		if (this.open.compareAndSet(true, false)) {
			this.scope.close();
		}
	}

}
