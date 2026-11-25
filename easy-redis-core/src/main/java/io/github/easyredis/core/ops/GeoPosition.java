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

import java.util.Objects;

/**
 * A longitude/latitude pair. Immutable.
 *
 * @author Easy Redis contributors
 */
public final class GeoPosition {

	private final double longitude;

	private final double latitude;

	private GeoPosition(double longitude, double latitude) {
		this.longitude = longitude;
		this.latitude = latitude;
	}

	/**
	 * Create a position.
	 * @param longitude the longitude
	 * @param latitude the latitude
	 * @return a new position
	 */
	public static GeoPosition of(double longitude, double latitude) {
		return new GeoPosition(longitude, latitude);
	}

	/**
	 * Return the longitude.
	 * @return the longitude
	 */
	public double getLongitude() {
		return this.longitude;
	}

	/**
	 * Return the latitude.
	 * @return the latitude
	 */
	public double getLatitude() {
		return this.latitude;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof GeoPosition)) {
			return false;
		}
		GeoPosition other = (GeoPosition) obj;
		return Double.doubleToLongBits(this.longitude) == Double.doubleToLongBits(other.longitude)
				&& Double.doubleToLongBits(this.latitude) == Double.doubleToLongBits(other.latitude);
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.longitude, this.latitude);
	}

	@Override
	public String toString() {
		return "GeoPosition[lon=" + this.longitude + ", lat=" + this.latitude + "]";
	}

}
