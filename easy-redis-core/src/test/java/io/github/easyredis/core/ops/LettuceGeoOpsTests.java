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
package io.github.easyredis.core.ops;

import java.util.Collections;
import java.util.List;

import io.lettuce.core.GeoArgs;
import io.lettuce.core.GeoCoordinates;
import io.lettuce.core.GeoWithin;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.exception.TtlRequiredException;
import io.github.easyredis.core.ops.OpsTestSupport.Harness;
import io.github.easyredis.core.policy.ExistingTtlMode;
import io.github.easyredis.core.policy.RequireTtlMode;
import io.github.easyredis.core.policy.TtlPolicy;

import static io.github.easyredis.core.ops.OpsTestSupport.bytes;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link LettuceGeoOps}: key prefixing, require-ttl enforcement, unit mapping,
 * position decoding and geo-search member decoding. The Redis side is faked with JDK
 * proxies — no server needed.
 *
 * @author Easy Redis contributors
 */
class LettuceGeoOpsTests {

	private final Harness harness = new Harness((method, args) -> {
		switch (method) {
			case "geoadd":
				return 1L;
			case "geopos":
				return Collections.singletonList(GeoCoordinates.create(13.4d, 52.5d));
			case "geodist":
				return 3.2d;
			case "geosearch":
				return Collections.singletonList(new GeoWithin<>(bytes("S:place"), null, null, null));
			default:
				throw new UnsupportedOperationException(method);
		}
	});

	@Test
	void addAppliesKeyCodecPrefixAndPassesCoordinates() {
		LettuceGeoOps ops = this.harness.geoOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.add("geo1", 13.4d, 52.5d, "place")).isTrue();
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:geo1"));
		assertThat(args[1]).isEqualTo(13.4d);
		assertThat(args[2]).isEqualTo(52.5d);
		assertThat(args[3]).isEqualTo(bytes("S:place"));
	}

	@Test
	void requireTtlRejectsAddBeforeDispatch() {
		LettuceGeoOps ops = this.harness.geoOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT,
				TtlPolicy.of(RequireTtlMode.REJECT, ExistingTtlMode.PRESERVE));
		assertThatThrownBy(() -> ops.add("geo1", 13.4d, 52.5d, "place")).isInstanceOf(TtlRequiredException.class);
		assertThat(this.harness.calls).isEmpty();
	}

	@Test
	void distanceMapsUnitsToLettuce() {
		LettuceGeoOps ops = this.harness.geoOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		assertThat(ops.distance("geo1", "a", "b", GeoOps.Unit.KILOMETERS)).isEqualTo(3.2d);
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[3]).isEqualTo(GeoArgs.Unit.km);
	}

	@Test
	void positionMapsCoordinates() {
		LettuceGeoOps ops = this.harness.geoOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		GeoPosition position = ops.position("geo1", "place");
		assertThat(position.getLongitude()).isEqualTo(13.4d);
		assertThat(position.getLatitude()).isEqualTo(52.5d);
	}

	@Test
	void searchWithinDecodesMembers() {
		LettuceGeoOps ops = this.harness.geoOps(RedisMode.STANDALONE, CrossSlotPolicy.STRICT, TtlPolicy.defaults());
		List<String> members = ops.searchWithin("geo1", 13.4d, 52.5d, 5d, GeoOps.Unit.KILOMETERS, 10, String.class);
		assertThat(members).containsExactly("place");
		Object[] args = this.harness.callArgs.get(0);
		assertThat(args[0]).isEqualTo(bytes("app:geo1"));
	}

}
