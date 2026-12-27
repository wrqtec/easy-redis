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
import brave.Tracing;
import brave.handler.MutableSpan;
import brave.propagation.StrictCurrentTraceContext;
import brave.test.TestSpanHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.observability.EasyRedisObservations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

/**
 * Real Brave span tests for the Boot 2 binding.
 *
 * @author Easy Redis contributors
 */
class BraveEasyRedisObservationTests {

	private StrictCurrentTraceContext currentTraceContext;

	private TestSpanHandler spans;

	private Tracing tracing;

	private Tracer tracer;

	private BraveEasyRedisObservation observation;

	@BeforeEach
	void setUp() {
		this.currentTraceContext = StrictCurrentTraceContext.create();
		this.spans = new TestSpanHandler();
		this.tracing = Tracing.newBuilder()
			.currentTraceContext(this.currentTraceContext)
			.addSpanHandler(this.spans)
			.build();
		this.tracer = this.tracing.tracer();
		this.observation = new BraveEasyRedisObservation(this.tracer);
	}

	@AfterEach
	void tearDown() {
		this.tracing.close();
		this.currentTraceContext.close();
	}

	@Test
	void commandSpanIsAClientChildWithOnlyWhitelistedTags() {
		Span parent = this.tracer.nextSpan().name("request").start();
		try (Tracer.SpanInScope ignored = this.tracer.withSpanInScope(parent)) {
			EasyRedisObservation.CommandObservation command = this.observation.start("orders", "string.get");
			try (EasyRedisObservation.Scope commandScope = command.openScope()) {
				assertThat(this.tracer.currentSpan().context().traceIdString())
					.isEqualTo(parent.context().traceIdString());
				assertThat(this.tracer.currentSpan().context().parentIdString())
					.isEqualTo(parent.context().spanIdString());
			}
			command.stop();
			assertThat(this.tracer.currentSpan().context()).isEqualTo(parent.context());
		}
		finally {
			parent.finish();
		}
		MutableSpan command = this.spans.spans()
			.stream()
			.filter((span) -> "string.get".equals(span.name()))
			.findFirst()
			.orElseThrow(AssertionError::new);
		assertThat(command.kind()).isEqualTo(Span.Kind.CLIENT);
		assertThat(command.traceId()).isEqualTo(parent.context().traceIdString());
		assertThat(command.parentId()).isEqualTo(parent.context().spanIdString());
		assertThat(command.tags()).containsOnly(entry(EasyRedisObservations.TAG_OPERATION, "string.get"),
				entry(EasyRedisObservations.TAG_DB_SYSTEM, EasyRedisObservations.DB_SYSTEM_REDIS),
				entry(EasyRedisObservations.TAG_INSTANCE, "orders"),
				entry(EasyRedisObservations.TAG_COMMAND, "string.get"));
	}

	@Test
	void failureDoesNotExportExceptionMessage() {
		IllegalStateException failure = new IllegalStateException("key=customer:42 value=secret channel=private");
		EasyRedisObservation.CommandObservation command = this.observation.start("orders", "pubsub:publish");
		command.error(failure);
		command.stop();
		MutableSpan span = this.spans.get(0);
		assertThat(span.tags()).containsEntry("error", IllegalStateException.class.getName());
		assertThat(span.tags().values()).noneMatch(
				(value) -> value.contains("customer:42") || value.contains("secret") || value.contains("private"));
	}

	@Test
	void scopeCanBeActivatedOnAnotherThreadWithoutLeaking() throws Exception {
		EasyRedisObservation.CommandObservation command = this.observation.start("orders", "pubsub:publish");
		Thread worker = new Thread(() -> {
			assertThat(this.tracer.currentSpan()).isNull();
			try (EasyRedisObservation.Scope ignored = command.openScope()) {
				assertThat(this.tracer.currentSpan()).isNotNull();
				assertThat(this.tracer.currentSpan().context().spanIdString()).isNotNull();
			}
			assertThat(this.tracer.currentSpan()).isNull();
			command.stop();
		}, "brave-observation-worker");
		worker.start();
		worker.join(5000);
		assertThat(worker.isAlive()).isFalse();
		assertThat(this.spans.spans()).hasSize(1);
		assertThat(this.spans.get(0).tags().keySet()).containsExactlyInAnyOrder(EasyRedisObservations.TAG_OPERATION,
				EasyRedisObservations.TAG_DB_SYSTEM, EasyRedisObservations.TAG_INSTANCE,
				EasyRedisObservations.TAG_COMMAND);
	}

}
