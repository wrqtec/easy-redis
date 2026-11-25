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
import io.github.easyredis.core.retry.RetryMatrix;
import io.github.easyredis.core.serializer.EasyRedisSerializer;

/**
 * Lettuce-backed {@link GeoOps} on top of {@code GEOADD}/{@code GEOPOS}/
 * {@code GEODIST}/{@code GEOSEARCH}; removal maps to {@code ZREM} as geo sets are sorted
 * sets underneath.
 *
 * @author Easy Redis contributors
 */
final class LettuceGeoOps extends OpsSupport implements GeoOps {

	LettuceGeoOps(String instanceName, RedisMode mode, CrossSlotPolicy crossSlotPolicy, KeyCodec keyCodec,
			EasyRedisSerializer serializer, TtlPolicy ttlPolicy, BigKeyPolicy bigKeyPolicy,
			BigKeyWarningListener bigKeyWarningListener, LettuceCommandExecutor executor) {
		super(instanceName, mode, crossSlotPolicy, keyCodec, serializer, ttlPolicy, bigKeyPolicy, bigKeyWarningListener,
				executor);
	}

	@Override
	public boolean add(String key, double longitude, double latitude, Object member) {
		enforceRequireTtl(key, "geo.add");
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		Long added = this.executor.execute("geo.add", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + encodedMember.length, keyDetail(key),
				connection -> syncCommands(connection).geoadd(encodedKey, longitude, latitude, encodedMember));
		return added != null && added > 0;
	}

	@Override
	public GeoPosition position(String key, Object member) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedMember = encodeValue(member);
		List<GeoCoordinates> positions = this.executor.execute("geo.position", RetryMatrix.CommandCategory.PLAIN_READ,
				true, encodedKey.length + encodedMember.length, keyDetail(key),
				connection -> syncCommands(connection).geopos(encodedKey, encodedMember));
		if (positions.isEmpty() || positions.get(0) == null) {
			return null;
		}
		GeoCoordinates coordinates = positions.get(0);
		return GeoPosition.of(coordinates.getX().doubleValue(), coordinates.getY().doubleValue());
	}

	@Override
	public Double distance(String key, Object firstMember, Object secondMember, Unit unit) {
		byte[] encodedKey = encodeKey(key);
		byte[] encodedFirst = encodeValue(firstMember);
		byte[] encodedSecond = encodeValue(secondMember);
		return this.executor.execute("geo.distance", RetryMatrix.CommandCategory.PLAIN_READ, true,
				encodedKey.length + encodedFirst.length + encodedSecond.length, connection -> syncCommands(connection)
					.geodist(encodedKey, encodedFirst, encodedSecond, toLettuceUnit(unit)));
	}

	@Override
	public long remove(String key, Object... members) {
		byte[] encodedKey = encodeKey(key);
		byte[][] encodedMembers = encodeValues(members);
		return this.executor.execute("geo.remove", RetryMatrix.CommandCategory.PLAIN_WRITE, false,
				encodedKey.length + totalBytes(encodedMembers),
				connection -> syncCommands(connection).zrem(encodedKey, encodedMembers));
	}

	@Override
	public <T> List<T> searchWithin(String key, double longitude, double latitude, double radius, Unit unit, int count,
			Class<T> type) {
		byte[] encodedKey = encodeKey(key);
		List<GeoWithin<byte[]>> matches = this.executor.execute("geo.searchWithin",
				RetryMatrix.CommandCategory.PLAIN_READ, true, encodedKey.length,
				connection -> syncCommands(connection).geosearch(encodedKey,
						GeoSearch.fromCoordinates(longitude, latitude), GeoSearch.byRadius(radius, toLettuceUnit(unit)),
						new GeoArgs().asc().withCount(count)));
		List<T> result = new ArrayList<>(matches.size());
		for (GeoWithin<byte[]> match : matches) {
			result.add(decodeValue(match.getMember(), type));
		}
		return result;
	}

	static GeoArgs.Unit toLettuceUnit(Unit unit) {
		switch (unit) {
			case METERS:
				return GeoArgs.Unit.m;
			case KILOMETERS:
				return GeoArgs.Unit.km;
			case MILES:
				return GeoArgs.Unit.mi;
			case FEET:
				return GeoArgs.Unit.ft;
			default:
				throw new IllegalArgumentException("unsupported geo unit: " + unit);
		}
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
