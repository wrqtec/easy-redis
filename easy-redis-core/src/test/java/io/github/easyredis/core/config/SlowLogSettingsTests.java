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
package io.github.easyredis.core.config;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.EasyRedisConfigurationException;
import io.github.easyredis.core.exception.EasyRedisErrorCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link SlowLogSettings} deferred validation: setters accumulate values
 * without throwing and {@link SlowLogSettings.Builder#build()} reports invalid
 * configuration through {@link EasyRedisConfigurationException} with a stable error code,
 * mirroring {@link HealthCheckSettings}.
 *
 * @author Easy Redis contributors
 */
class SlowLogSettingsTests {

	@Test
	void defaultsBuildWithoutValidationErrors() {
		SlowLogSettings settings = SlowLogSettings.builder().build();
		assertThat(settings.isEnabled()).isTrue();
	}

	@Test
	void settersDoNotValidateEagerly() {
		SlowLogSettings.Builder builder = SlowLogSettings.builder();
		assertThatCode(() -> builder.threshold(Duration.ZERO)
			.sampleRate(0.0d)
			.queueCapacity(0)
			.minIntervalPerCommand(Duration.ofSeconds(-1))).doesNotThrowAnyException();
	}

	@Test
	void buildRejectsNonPositiveThreshold() {
		assertThatThrownBy(() -> SlowLogSettings.builder().threshold(Duration.ZERO).build())
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_TIMEOUT);
				assertThat(ex.getMessage()).contains("slow-log.threshold");
			});
	}

	@Test
	void buildRejectsSampleRateOutsideUnitInterval() {
		for (double rate : new double[] { 0.0d, 1.5d, Double.NaN }) {
			assertThatThrownBy(() -> SlowLogSettings.builder().sampleRate(rate).build())
				.isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
					assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_VALUE);
					assertThat(ex.getMessage()).contains("slow-log.sample-rate");
				});
		}
	}

	@Test
	void buildRejectsNonPositiveQueueCapacity() {
		assertThatThrownBy(() -> SlowLogSettings.builder().queueCapacity(0).build())
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_CAPACITY);
				assertThat(ex.getMessage()).contains("slow-log.queue-capacity");
			});
	}

	@Test
	void buildRejectsNegativeMinIntervalPerCommand() {
		assertThatThrownBy(() -> SlowLogSettings.builder().minIntervalPerCommand(Duration.ofSeconds(-1)).build())
			.isInstanceOfSatisfying(EasyRedisConfigurationException.class, ex -> {
				assertThat(ex.getErrorCode()).isEqualTo(EasyRedisErrorCode.CFG_INVALID_TIMEOUT);
				assertThat(ex.getMessage()).contains("slow-log.min-interval-per-command");
			});
	}

}
