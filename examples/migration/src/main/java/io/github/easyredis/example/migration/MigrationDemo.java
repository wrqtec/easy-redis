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
package io.github.easyredis.example.migration;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.ops.KeyTtl;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Copies one application-converted value without changing the legacy rollback source.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.migration.demo.enabled", matchIfMissing = true)
public class MigrationDemo implements ApplicationRunner {

	private static final Logger logger = LoggerFactory.getLogger(MigrationDemo.class);

	private static final Duration SOURCE_TTL = Duration.ofMinutes(5);

	private final EasyRedisClient easyRedisClient;

	private final StringRedisTemplate legacyStringRedisTemplate;

	private final String keyPrefix;

	private volatile MigrationResult lastResult;

	MigrationDemo(EasyRedisClient easyRedisClient,
			@Qualifier("legacyStringRedisTemplate") StringRedisTemplate legacyStringRedisTemplate,
			@Value("${example.migration.key-prefix:easy-redis:example:migration:}") String keyPrefix) {
		this.easyRedisClient = easyRedisClient;
		this.legacyStringRedisTemplate = legacyStringRedisTemplate;
		this.keyPrefix = keyPrefix;
	}

	@Override
	public void run(ApplicationArguments args) {
		String runId = UUID.randomUUID().toString();
		String runPrefix = this.keyPrefix + runId + ":";
		String legacyKey = runPrefix + "legacy";
		String easyRedisKey = runPrefix + "easy";
		String legacyValue = "legacy-value-" + runId;

		this.legacyStringRedisTemplate.opsForValue()
			.set(legacyKey, legacyValue, SOURCE_TTL.toMillis(), TimeUnit.MILLISECONDS);
		String rawLegacyValue = this.legacyStringRedisTemplate.opsForValue().get(legacyKey);
		if (!legacyValue.equals(rawLegacyValue)) {
			throw new IllegalStateException("Legacy source is missing or changed before migration");
		}
		long legacyPttl = readLegacyPttl(legacyKey);
		String migratedValue = convertInApplicationCode(rawLegacyValue);
		writeTarget(easyRedisKey, migratedValue, legacyPttl);

		String targetValueReadBack = this.easyRedisClient.string().get(easyRedisKey, String.class);
		KeyTtl targetTtl = this.easyRedisClient.keys().timeToLive(easyRedisKey);
		validateTarget(migratedValue, targetValueReadBack, targetTtl, legacyPttl);

		String rollbackLegacyValue = this.legacyStringRedisTemplate.opsForValue().get(legacyKey);
		long rollbackLegacyPttl = readLegacyPttl(legacyKey);
		validateRollbackSource(legacyValue, rollbackLegacyValue, legacyPttl, rollbackLegacyPttl);

		this.lastResult = new MigrationResult(runId, legacyKey, easyRedisKey, rawLegacyValue, migratedValue, legacyPttl,
				targetValueReadBack, targetTtl.getState(), toPttlMillis(targetTtl), rollbackLegacyValue,
				rollbackLegacyPttl);
		logger.info("Migration completed with rollback source retained: {}", this.lastResult);
	}

	public MigrationResult getLastResult() {
		return this.lastResult;
	}

	private static String convertInApplicationCode(String rawLegacyValue) {
		return "migrated:" + rawLegacyValue;
	}

	private long readLegacyPttl(String key) {
		Long pttl = this.legacyStringRedisTemplate.getExpire(key, TimeUnit.MILLISECONDS);
		if (pttl == null) {
			throw new IllegalStateException("Redis returned no PTTL for " + key);
		}
		return pttl;
	}

	private void writeTarget(String key, String value, long legacyPttl) {
		if (legacyPttl == -2 || legacyPttl == 0) {
			throw new IllegalStateException("Legacy source is missing or expired; target was not written");
		}
		if (legacyPttl == -1) {
			this.easyRedisClient.string().set(key, value);
			return;
		}
		if (legacyPttl > 0) {
			this.easyRedisClient.string().set(key, value, Duration.ofMillis(legacyPttl));
			return;
		}
		throw new IllegalStateException("Unexpected legacy PTTL " + legacyPttl + "; target was not written");
	}

	private static long toPttlMillis(KeyTtl ttl) {
		if (ttl.isExpiring()) {
			return ttl.getTtl().toMillis();
		}
		return ttl.isPersistent() ? -1 : -2;
	}

	private static void validateTarget(String expectedValue, String actualValue, KeyTtl targetTtl, long legacyPttl) {
		if (!expectedValue.equals(actualValue)) {
			throw new IllegalStateException("Easy Redis target value did not round-trip");
		}
		if (legacyPttl == -1) {
			if (!targetTtl.isPersistent()) {
				throw new IllegalStateException("Persistent legacy source must produce a persistent target");
			}
			return;
		}
		if (!targetTtl.isExpiring()) {
			throw new IllegalStateException("Expiring legacy source must produce a finite target TTL");
		}
		long targetPttl = targetTtl.getTtl().toMillis();
		if (targetPttl <= 0 || targetPttl > legacyPttl) {
			throw new IllegalStateException("Expiring legacy source must produce a finite, non-increasing target TTL");
		}
	}

	private static void validateRollbackSource(String expectedValue, String actualValue, long pttlBefore,
			long pttlAfter) {
		if (!expectedValue.equals(actualValue)) {
			throw new IllegalStateException("Legacy rollback source value changed during migration");
		}
		if (pttlBefore == -1) {
			if (pttlAfter != -1) {
				throw new IllegalStateException("Legacy rollback source unexpectedly gained a TTL");
			}
			return;
		}
		if (pttlAfter <= 0 || pttlAfter > pttlBefore) {
			throw new IllegalStateException("Legacy rollback source TTL changed unexpectedly");
		}
	}

}
