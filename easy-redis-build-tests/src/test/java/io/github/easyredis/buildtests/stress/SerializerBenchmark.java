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

import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import io.github.easyredis.core.serializer.EasyRedisSerializer;
import io.github.easyredis.serializer.fastjson2.Fastjson2EasyRedisSerializer;
import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;
import io.github.easyredis.serializer.kryo.KryoEasyRedisSerializer;

/** JMH serializer microbenchmark; network/client results are reported separately. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 3)
@Fork(1)
public class SerializerBenchmark {

	@Param({ "64", "4096" })
	private int valueBytes;

	private String value;

	private final EasyRedisSerializer jackson = JacksonEasyRedisSerializer.builder().build();

	private final EasyRedisSerializer fastjson2 = Fastjson2EasyRedisSerializer.builder().build();

	private final EasyRedisSerializer kryo = KryoEasyRedisSerializer.builder().build();

	@Setup
	public void createValue() {
		StringBuilder builder = new StringBuilder(this.valueBytes);
		for (int i = 0; i < this.valueBytes; i++) {
			builder.append((char) ('a' + i % 26));
		}
		this.value = builder.toString();
	}

	@Benchmark
	public Object jacksonRoundTrip() {
		return roundTrip(this.jackson);
	}

	@Benchmark
	public Object fastjson2RoundTrip() {
		return roundTrip(this.fastjson2);
	}

	@Benchmark
	public Object kryoRoundTrip() {
		return roundTrip(this.kryo);
	}

	private Object roundTrip(EasyRedisSerializer serializer) {
		return serializer.deserialize(serializer.serialize(this.value), String.class);
	}

}
