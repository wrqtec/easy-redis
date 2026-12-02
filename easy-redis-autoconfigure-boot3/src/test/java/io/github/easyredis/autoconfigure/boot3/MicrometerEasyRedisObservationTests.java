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
package io.github.easyredis.autoconfigure.boot3;

import brave.Tracing;
import brave.handler.MutableSpan;
import brave.propagation.StrictCurrentTraceContext;
import brave.test.TestSpanHandler;
import io.micrometer.observation.Observation;
import io.micrometer.observation.tck.TestObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistryAssert;
import io.micrometer.tracing.brave.bridge.BraveCurrentTraceContext;
import io.micrometer.tracing.brave.bridge.BraveTracer;
import io.micrometer.tracing.handler.DefaultTracingObservationHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.observability.EasyRedisObservation;
import io.github.easyredis.core.observability.EasyRedisObservations;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Observation and real Micrometer Tracing/Brave span tests for the Boot 3 binding.
 *
 * @author Easy Redis contributors
 */
class MicrometerEasyRedisObservationTests {

	private StrictCurrentTraceContext currentTraceContext;

	private Tracing tracing;

	private TestSpanHandler spans;

	private TestObservationRegistry registry;

	private MicrometerEasyRedisObservation observation;

	@BeforeEach
	void setUp() {
		this.currentTraceContext = StrictCurrentTraceContext.create();
		this.spans = new TestSpanHandler();
		this.tracing = Tracing.newBuilder()
			.currentTraceContext(this.currentTraceContext)
			.addSpanHandler(this.spans)
			.build();
		BraveTracer tracer = new BraveTracer(this.tracing.tracer(),
				new BraveCurrentTraceContext(this.currentTraceContext));
		this.registry = TestObservationRegistry.create();
		this.registry.observationConfig().observationHandler(new DefaultTracingObservationHandler(tracer));
		this.observation = new MicrometerEasyRedisObservation(this.registry);
	}

	@AfterEach
	void tearDown() {
		this.tracing.close();
		this.currentTraceContext.close();
	}

	@Test
	void commandObservationProducesChildSpanWithOnlyWhitelistedAttributes() {
		Observation parent = Observation.start("request", this.registry);
		try (Observation.Scope ignored = parent.openScope()) {
			EasyRedisObservation.CommandObservation command = this.observation.start("orders", "string.get");
			try (EasyRedisObservation.Scope commandScope = command.openScope()) {
				assertThat(this.registry.getCurrentObservation().getContext().getName())
					.isEqualTo(EasyRedisObservations.NAME);
				assertThat(this.registry.getCurrentObservation().getContext().getParentObservation()).isSameAs(parent);
			}
			command.stop();
			assertThat(this.registry.getCurrentObservation()).isSameAs(parent);
		}
		finally {
			parent.stop();
		}
		TestObservationRegistryAssert.assertThat(this.registry)
			.hasObservationWithNameEqualTo(EasyRedisObservations.NAME)
			.that()
			.hasContextualNameEqualTo("string.get")
			.hasOnlyKeys(EasyRedisObservations.TAG_OPERATION, EasyRedisObservations.TAG_DB_SYSTEM,
					EasyRedisObservations.TAG_INSTANCE, EasyRedisObservations.TAG_COMMAND)
			.hasLowCardinalityKeyValue(EasyRedisObservations.TAG_OPERATION, "string.get")
			.hasLowCardinalityKeyValue(EasyRedisObservations.TAG_DB_SYSTEM, EasyRedisObservations.DB_SYSTEM_REDIS)
			.hasLowCardinalityKeyValue(EasyRedisObservations.TAG_INSTANCE, "orders")
			.hasLowCardinalityKeyValue(EasyRedisObservations.TAG_COMMAND, "string.get")
			.doesNotHaveError();
		MutableSpan command = this.spans.spans()
			.stream()
			.filter((span) -> "string.get".equals(span.name()))
			.findFirst()
			.orElseThrow(AssertionError::new);
		MutableSpan parentSpan = this.spans.spans()
			.stream()
			.filter((span) -> "request".equals(span.name()))
			.findFirst()
			.orElseThrow(AssertionError::new);
		assertThat(command.parentId()).isEqualTo(parentSpan.id());
		assertThat(command.traceId()).isEqualTo(parentSpan.traceId());
		assertThat(command.tags().keySet()).containsExactlyInAnyOrder(EasyRedisObservations.TAG_OPERATION,
				EasyRedisObservations.TAG_DB_SYSTEM, EasyRedisObservations.TAG_INSTANCE,
				EasyRedisObservations.TAG_COMMAND);
	}

	@Test
	void observationScopePropagatesToWorkerAndIsRemovedAfterCompletion() throws Exception {
		EasyRedisObservation.CommandObservation command = this.observation.start("orders", "string.get");
		Thread worker = new Thread(() -> {
			assertThat(this.registry.getCurrentObservation()).isNull();
			try (EasyRedisObservation.Scope ignored = command.openScope()) {
				assertThat(this.registry.getCurrentObservation().getContext().getName())
					.isEqualTo(EasyRedisObservations.NAME);
			}
			assertThat(this.registry.getCurrentObservation()).isNull();
			command.stop();
		}, "micrometer-observation-worker");
		worker.start();
		worker.join(5000);
		assertThat(worker.isAlive()).isFalse();
		TestObservationRegistryAssert.assertThat(this.registry).hasNumberOfObservationsEqualTo(1);
		assertThat(this.spans.spans()).hasSize(1);
	}

	@Test
	void failureDoesNotAddExceptionMessageOrHighCardinalityAttributes() {
		IllegalStateException failure = new IllegalStateException("key=customer:42 value=secret channel=private");
		EasyRedisObservation.CommandObservation command = this.observation.start("orders", "pubsub:publish");
		command.error(failure);
		command.stop();
		TestObservationRegistryAssert.assertThat(this.registry)
			.hasObservationWithNameEqualTo(EasyRedisObservations.NAME)
			.that()
			.hasOnlyKeys(EasyRedisObservations.TAG_OPERATION, EasyRedisObservations.TAG_DB_SYSTEM,
					EasyRedisObservations.TAG_INSTANCE, EasyRedisObservations.TAG_COMMAND)
			.assertThatError()
			.hasMessage(IllegalStateException.class.getName())
			.hasNoCause();
		assertThat(this.spans.get(0).tags().values()).noneMatch(
				(value) -> value.contains("customer:42") || value.contains("secret") || value.contains("private"));
	}

}
