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
package io.github.easyredis.core.resilience;

/**
 * Failure context supplied to {@link RedisFallbackHandler}. It exposes the command and
 * optional business key for explicit fallback selection, plus the original failure for
 * diagnostics. Neither this context nor its string representation includes Redis values.
 *
 * @author Easy Redis contributors
 */
public final class RedisFallbackContext {

	private final RedisCommandContext command;

	private final RedisFallbackReason reason;

	private final Throwable cause;

	public RedisFallbackContext(RedisCommandContext command, RedisFallbackReason reason, Throwable cause) {
		if (command == null) {
			throw new IllegalArgumentException("command must not be null");
		}
		if (reason == null) {
			throw new IllegalArgumentException("reason must not be null");
		}
		if (cause == null) {
			throw new IllegalArgumentException("cause must not be null");
		}
		this.command = command;
		this.reason = reason;
		this.cause = cause;
	}

	public RedisCommandContext getCommand() {
		return this.command;
	}

	public String getInstanceName() {
		return this.command.getInstanceName();
	}

	public String getOperation() {
		return this.command.getOperation();
	}

	public String getBusinessKey() {
		return this.command.getBusinessKey();
	}

	public RedisFallbackReason getReason() {
		return this.reason;
	}

	public Throwable getCause() {
		return this.cause;
	}

	@Override
	public String toString() {
		return "RedisFallbackContext[command=" + this.command + ", reason=" + this.reason + "]";
	}

}
