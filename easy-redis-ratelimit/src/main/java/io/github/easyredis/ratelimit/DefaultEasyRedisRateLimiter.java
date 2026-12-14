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
package io.github.easyredis.ratelimit;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.easyredis.core.metrics.EasyRedisMetrics;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.scope.EasyRedisWorkScope;

/**
 * Default ScriptOps-backed implementation; each call executes exactly one named script.
 */
final class DefaultEasyRedisRateLimiter implements EasyRedisRateLimiter {

	private final EasyRedisClient client;

	private final RateLimitSettings settings;

	private final RateLimitEventListener listener;

	private final EasyRedisMetrics metrics;

	private final EasyRedisWorkScope scope;

	private final AtomicBoolean open = new AtomicBoolean(true);

	DefaultEasyRedisRateLimiter(EasyRedisClient client, RateLimitSettings settings, RateLimitEventListener listener) {
		this.client = client;
		this.settings = settings;
		this.listener = listener;
		this.metrics = client.metrics();
		this.scope = client.openScope();
		client.script().register(RateLimitScripts.TOKEN_BUCKET);
		client.script().register(RateLimitScripts.SLIDING_WINDOW);
	}

	@Override
	public RateLimitDecision tryAcquire(String key, RateLimitRule rule) {
		if (key == null || key.trim().isEmpty()) {
			throw new RateLimitUsageException("key must not be blank");
		}
		if (rule == null) {
			throw new RateLimitUsageException("rule must not be null");
		}
		if (!this.open.get()) {
			throw new EasyRedisRateLimitException(RateLimitErrorCode.RATE_LIMIT_MANAGER_CLOSED,
					"rate-limit manager is closed");
		}
		String stateKey = rule.stateKey(key);
		long ttl = rule.stateTtlMillis(this.settings);
		RateLimitScripts.Reply reply;
		try {
			reply = this.scope.capture().call(() -> execute(stateKey, rule, ttl));
		}
		catch (RuntimeException ex) {
			this.metrics.recordRateLimitFailure();
			this.listener.onFailure(key, rule, ex);
			throw ex;
		}
		catch (Exception ex) {
			RuntimeException wrapped = new EasyRedisRateLimitException(RateLimitErrorCode.RATE_LIMIT_SCRIPT,
					"unexpected checked rate-limit script failure", ex);
			this.metrics.recordRateLimitFailure();
			this.listener.onFailure(key, rule, wrapped);
			throw wrapped;
		}
		if (reply.isRollback()) {
			this.metrics.recordRateLimitClockRollback();
			this.listener.onClockRollback(key, rule, reply.getPreviousMicros(), reply.getNowMicros());
		}
		RateLimitDecision decision = toDecision(reply, rule);
		if (!decision.isAllowed()) {
			this.metrics.recordRateLimitRejection();
			this.listener.onRejected(key, decision);
		}
		return decision;
	}

	private RateLimitScripts.Reply execute(String stateKey, RateLimitRule rule, long ttl) {
		List<String> keys = Collections.singletonList(stateKey);
		if (rule.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET) {
			List<Object> args = Arrays.<Object>asList(rule.signature(), rule.capacityUnits(), rule.rateUnits(),
					rule.periodMicros(), rule.costUnits(), ttl);
			String raw = decode(this.client.script().executeRaw(RateLimitScripts.TOKEN_BUCKET_SCRIPT, keys, args));
			RateLimitScripts.Reply reply = RateLimitScripts.Reply.token(raw);
			requireStatus(reply, 0, 1);
			return reply;
		}
		String requestId = UUID.randomUUID().toString();
		List<Object> args = Arrays.<Object>asList(rule.getCapacity(), rule.periodMicros(), rule.getCost(), requestId,
				ttl, this.settings.getMaxWindowEntries());
		String raw = decode(this.client.script().executeRaw(RateLimitScripts.SLIDING_WINDOW_SCRIPT, keys, args));
		RateLimitScripts.Reply reply = RateLimitScripts.Reply.window(raw);
		if (reply.getStatus() == 2) {
			throw new EasyRedisRateLimitException(RateLimitErrorCode.WINDOW_BUDGET_EXCEEDED,
					"exact sliding-window log would exceed maxWindowEntries=" + this.settings.getMaxWindowEntries());
		}
		requireStatus(reply, 0, 1);
		return reply;
	}

	private static String decode(byte[] reply) {
		return (reply != null) ? new String(reply, StandardCharsets.UTF_8) : null;
	}

	private static void requireStatus(RateLimitScripts.Reply reply, int... expected) {
		for (int value : expected) {
			if (reply.getStatus() == value) {
				return;
			}
		}
		throw new EasyRedisRateLimitException(RateLimitErrorCode.RATE_LIMIT_SCRIPT,
				"rate-limit script returned unsupported status " + reply.getStatus());
	}

	private static RateLimitDecision toDecision(RateLimitScripts.Reply reply, RateLimitRule rule) {
		boolean allowed = reply.getStatus() == 1;
		if (rule.getAlgorithm() == RateLimitAlgorithm.TOKEN_BUCKET) {
			long remainingUnits = reply.getRemainingUnits();
			try {
				long frozenMicros = Math.max(0L, Math.subtractExact(reply.getPreviousMicros(), reply.getNowMicros()));
				long retryMicros = allowed ? 0L : Math.addExact(frozenMicros, RateLimitMath.timeUntil(rule.costUnits(),
						remainingUnits, reply.getRemainder(), rule.rateUnits(), rule.periodMicros()));
				long resetMicros = Math.addExact(frozenMicros, RateLimitMath.timeUntil(rule.capacityUnits(),
						remainingUnits, reply.getRemainder(), rule.rateUnits(), rule.periodMicros()));
				Instant resetAt = RateLimitMath.instantAfter(reply.getNowMicros(), resetMicros);
				return new RateLimitDecision(allowed, remainingUnits / RateLimitMath.SCALE,
						RateLimitMath.durationOfMicros(retryMicros), resetAt, rule.getAlgorithm());
			}
			catch (ArithmeticException ex) {
				throw new RateLimitUsageException("token-bucket recovery time exceeds exact arithmetic bounds", ex);
			}
		}
		long retryMicros = 0L;
		if (!allowed) {
			try {
				long retryAt = Math.addExact(reply.getRetryBaseMicros(), rule.periodMicros());
				retryMicros = Math.max(0L, Math.subtractExact(retryAt, reply.getNowMicros()));
			}
			catch (ArithmeticException ex) {
				throw new RateLimitUsageException("sliding-window retry time exceeds exact arithmetic bounds", ex);
			}
		}
		Instant resetAt = (reply.getResetBaseMicros() < 0) ? RateLimitMath.instantAfter(reply.getNowMicros(), 0L)
				: RateLimitMath.instantAfter(reply.getResetBaseMicros(), rule.periodMicros());
		return new RateLimitDecision(allowed, reply.getRemainingUnits(), RateLimitMath.durationOfMicros(retryMicros),
				resetAt, rule.getAlgorithm());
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
