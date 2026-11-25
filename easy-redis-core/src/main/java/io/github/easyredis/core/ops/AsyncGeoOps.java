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
import java.util.concurrent.CompletableFuture;

/**
 * Asynchronous {@link GeoOps}. Async operations never auto-retry.
 *
 * @author Easy Redis contributors
 */
public interface AsyncGeoOps {

	/**
	 * Async variant of {@link GeoOps#add(String, double, double, Object)}.
	 * @param key the logical key
	 * @param longitude the longitude
	 * @param latitude the latitude
	 * @param member the member
	 * @return a future of whether a new member was added
	 */
	CompletableFuture<Boolean> add(String key, double longitude, double latitude, Object member);

	/**
	 * Async variant of {@link GeoOps#position(String, Object)}.
	 * @param key the logical key
	 * @param member the member
	 * @return a future of the position, or {@code null}
	 */
	CompletableFuture<GeoPosition> position(String key, Object member);

	/**
	 * Async variant of {@link GeoOps#distance(String, Object, Object, GeoOps.Unit)}.
	 * @param key the logical key
	 * @param firstMember the first member
	 * @param secondMember the second member
	 * @param unit the distance unit
	 * @return a future of the distance, or {@code null}
	 */
	CompletableFuture<Double> distance(String key, Object firstMember, Object secondMember, GeoOps.Unit unit);

	/**
	 * Async variant of {@link GeoOps#remove(String, Object...)}.
	 * @param key the logical key
	 * @param members the members, non-empty
	 * @return a future of the number of members removed
	 */
	CompletableFuture<Long> remove(String key, Object... members);

	/**
	 * Async variant of
	 * {@link GeoOps#searchWithin(String, double, double, double, GeoOps.Unit, int, Class)}.
	 * @param key the logical key
	 * @param longitude the center longitude
	 * @param latitude the center latitude
	 * @param radius the radius
	 * @param unit the radius unit
	 * @param count the maximum number of members
	 * @param type the target type
	 * @param <T> the member type
	 * @return a future of the members within the radius, ascending by distance
	 */
	<T> CompletableFuture<List<T>> searchWithin(String key, double longitude, double latitude, double radius,
			GeoOps.Unit unit, int count, Class<T> type);

}
