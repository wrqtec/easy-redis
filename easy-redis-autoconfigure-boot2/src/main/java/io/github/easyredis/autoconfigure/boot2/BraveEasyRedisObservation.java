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
package io.github.easyredis.autoconfigure.boot2;

import brave.Span;
import brave.Tracer;

import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.observability.EasyRedisObservations;

/**
 * Brave binding for Boot 2, whose Micrometer 1.x line does not provide the Observation
 * API. The span name and four low-cardinality tags are identical to the Boot 3
 * Observation binding; key, value and channel material is never accepted by this API.
 *
 * @author Easy Redis contributors
 */
public final class BraveEasyRedisObservation implements EasyRedisObservation {

	private final Tracer tracer;

	/**
	 * Create the binding.
	 * @param tracer application Brave tracer, never {@code null}
	 */
	public BraveEasyRedisObservation(Tracer tracer) {
		if (tracer == null) {
			throw new IllegalArgumentException("tracer must not be null");
		}
		this.tracer = tracer;
	}

	@Override
	public CommandObservation start(String instanceName, String operation) {
		Span span = this.tracer.nextSpan()
			.name(operation)
			.kind(Span.Kind.CLIENT)
			.tag(EasyRedisObservations.TAG_OPERATION, operation)
			.tag(EasyRedisObservations.TAG_DB_SYSTEM, EasyRedisObservations.DB_SYSTEM_REDIS)
			.tag(EasyRedisObservations.TAG_INSTANCE, instanceName)
			.tag(EasyRedisObservations.TAG_COMMAND, operation)
			.start();
		return new BraveCommandObservation(this.tracer, span);
	}

	private static final class BraveCommandObservation implements CommandObservation {

		private final Tracer tracer;

		private final Span span;

		private BraveCommandObservation(Tracer tracer, Span span) {
			this.tracer = tracer;
			this.span = span;
		}

		@Override
		public Scope openScope() {
			Tracer.SpanInScope scope = this.tracer.withSpanInScope(this.span);
			return scope::close;
		}

		@Override
		public void error(Throwable error) {
			this.span.error(EasyRedisObservations.sanitizeError(error));
			this.span.tag("error", error.getClass().getName());
		}

		@Override
		public void stop() {
			this.span.finish();
		}

	}

}
