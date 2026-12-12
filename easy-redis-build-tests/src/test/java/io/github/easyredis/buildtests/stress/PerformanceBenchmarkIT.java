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

package io.github.easyredis.buildtests.stress;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in Surefire launcher that supplies the real test runtime classpath. */
class PerformanceBenchmarkIT {

	@Test
	void realRedisMatrix() throws Exception {
		assumeTrue(Boolean.getBoolean("easy.redis.tests.performance"), "opt-in performance benchmark");
		PerformanceBenchmark.main(new String[0]);
	}

}
