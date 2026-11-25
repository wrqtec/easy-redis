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

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import io.lettuce.core.GeoArgs;
import io.lettuce.core.GeoCoordinates;
import io.lettuce.core.GeoSearch;
import io.lettuce.core.GeoWithin;

import io.github.easyredis.core.config.CrossSlotPolicy;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.key.KeyCodec;
import io.github.easyredis.core.policy.BigKeyPolicy;
import io.github.easyredis.core.policy.BigKeyWarningListener;
import io.github.easyredis.core.policy.TtlPolicy;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link AsyncGeoOps}. Async operations never auto-retry. Removal maps to
 * {@code ZREM} as geo sets are sorted sets underneath.
 *
 * @author Easy Redis contributors
 */
final class LettuceAsyncGeoOps extends OpsSupport implements AsyncGeoOps {

	LettuceAsyncGeoOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public CompletableFuture<Boolean> add(String key, double longitude, double latitude, Object member) {
		enforceRequireTtl(key, "geo.add");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor
			.executeAsync("geo.add", false, encodedKey.length + encodedMember.length,
					connection -> asyncCommands(connection).geoadd(encodedKey, longitude, latitude, encodedMember))
			.thenApply(added -> added != null && added > 0);
	}

	@Override
	public CompletableFuture<GeoPosition> position(String key, Object member) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		return this.executor
			.executeAsync("geo.position", true, encodedKey.length + encodedMember.length,
					connection -> asyncCommands(connection).geopos(encodedKey, encodedMember))
			.thenApply(positions -> {
				if (positions.isEmpty() || positions.get(0) == null) {
					return null;
				}
				GeoCoordinates coordinates = positions.get(0);
				return GeoPosition.of(coordinates.getX().doubleValue(), coordinates.getY().doubleValue());
			});
	}

	@Override
	public CompletableFuture<Double> distance(String key, Object firstMember, Object secondMember, GeoOps.Unit unit) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedFirst = encodeValue(firstMember);
		byte[] encodedSecond = encodeValue(secondMember);
		return this.executor.executeAsync("geo.distance", true,
				encodedKey.length + encodedFirst.length + encodedSecond.length, connection -> asyncCommands(connection)
					.geodist(encodedKey, encodedFirst, encodedSecond, LettuceGeoOps.toLettuceUnit(unit)));
	}

	@Override
	public CompletableFuture<Long> remove(String key, Object... members) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedMembers = encodeValues(members);
		return this.executor.executeAsync("geo.remove", false, encodedKey.length + totalBytes(encodedMembers),
				connection -> asyncCommands(connection).zrem(encodedKey, encodedMembers));
	}

	@Override
	public <T> CompletableFuture<List<T>> searchWithin(String key, double longitude, double latitude, double radius,
			GeoOps.Unit unit, int count, Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		return this.executor.executeAsync("geo.searchWithin", true, encodedKey.length,
				connection -> asyncCommands(connection).geosearch(encodedKey,
						GeoSearch.fromCoordinates(longitude, latitude),
						GeoSearch.byRadius(radius, LettuceGeoOps.toLettuceUnit(unit)),
						new GeoArgs().asc().withCount(count)))
			.thenApply(matches -> {
				List<T> result = new ArrayList<>(matches.size());
				for (GeoWithin<byte[]> match : matches) {
					result.add(decodeValue(match.getMember(), type));
				}
				return result;
			});
	}

	private byte[][] encodeValues(Object[] values) {
		byte[][] encoded = new byte[values.length][];
		for (int i = 0; i < values.length; i++) {
			encoded[i] = encodeValue(values[i]);
		}
		return encoded;
	}

	private static long totalBytes(byte[]... values) {
		long total = 0;
		for (byte[] value : values) {
			total += value.length;
		}
		return total;
	}

}
