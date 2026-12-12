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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;
import org.openjdk.jmh.results.format.ResultFormatType;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.OptionsBuilder;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Opt-in JMH launcher; skipped in the ordinary unit-test suite. */
class SerializerBenchmarkIT {

	@Test
	void serializerRoundTrips() throws Exception {
		assumeTrue(Boolean.getBoolean("easy.redis.tests.jmh"), "opt-in JMH benchmark");
		Path output = Paths.get(System.getProperty("easy.redis.tests.performance.output", "target/performance"),
				"jmh-serializer.json");
		Files.createDirectories(output.getParent());
		new Runner(new OptionsBuilder().include(SerializerBenchmark.class.getSimpleName())
			.result(output.toString())
			.resultFormat(ResultFormatType.JSON)
			.shouldFailOnError(true)
			.build()).run();
	}

}
