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

import java.util.List;

/**
 * Geospatial operations backed by Redis GEO commands. Members pass through the
 * serializer; coordinates are plain doubles.
 *
 * @author Easy Redis contributors
 */
public interface GeoOps {

	/**
	 * Distance units supported by Redis.
	 */
	enum Unit {

		/**
		 * Meters.
		 */
		METERS("m"),

		/**
		 * Kilometers.
		 */
		KILOMETERS("km"),

		/**
		 * Miles.
		 */
		MILES("mi"),

		/**
		 * Feet.
		 */
		FEET("ft");

		private final String redisToken;

		Unit(String redisToken) {
			this.redisToken = redisToken;
		}

		/**
		 * Return the token used on the wire.
		 * @return the Redis unit token
		 */
		public String redisToken() {
			return this.redisToken;
		}

	}

	/**
	 * Add one member at a position (GEOADD).
	 * @param key the logical key
	 * @param longitude the longitude
	 * @param latitude the latitude
	 * @param member the member
	 * @return {@code true} when a new member was added
	 */
	boolean add(String key, double longitude, double latitude, Object member);

	/**
	 * Get the position of a member (GEOPOS), or {@code null} when absent.
	 * @param key the logical key
	 * @param member the member
	 * @return the position, or {@code null}
	 */
	GeoPosition position(String key, Object member);

	/**
	 * Distance between two members (GEODIST), or {@code null} when either is absent.
	 * @param key the logical key
	 * @param firstMember the first member
	 * @param secondMember the second member
	 * @param unit the distance unit
	 * @return the distance, or {@code null}
	 */
	Double distance(String key, Object firstMember, Object secondMember, Unit unit);

	/**
	 * Remove members (ZREM on the geo key).
	 * @param key the logical key
	 * @param members the members, non-empty
	 * @return the number of members removed
	 */
	long remove(String key, Object... members);

	/**
	 * Members within a radius of a point (GEOSEARCH FROMLONLAT BYRADIUS), ascending by
	 * distance. The result count is capped by {@code count}.
	 * @param key the logical key
	 * @param longitude the center longitude
	 * @param latitude the center latitude
	 * @param radius the radius
	 * @param unit the radius unit
	 * @param count the maximum number of members, must be positive
	 * @param type the target type
	 * @param <T> the member type
	 * @return the members within the radius, ascending by distance
	 */
	<T> List<T> searchWithin(String key, double longitude, double latitude, double radius, Unit unit, int count,
			Class<T> type);

}
