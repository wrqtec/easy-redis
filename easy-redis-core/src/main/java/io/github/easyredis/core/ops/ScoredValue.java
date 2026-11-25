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
 * A sorted-set member together with its score. Immutable.
 *
 * @author Easy Redis contributors
 * @param <T> the member type
 */
public final class ScoredValue<T> {

	private final T value;

	private final double score;

	private ScoredValue(T value, double score) {
		this.value = value;
		this.score = score;
	}

	/**
	 * Create a scored value.
	 * @param value the member
	 * @param score the score
	 * @param <T> the member type
	 * @return a new scored value
	 */
	public static <T> ScoredValue<T> of(T value, double score) {
		return new ScoredValue<>(value, score);
	}

	/**
	 * Return the member.
	 * @return the member
	 */
	public T getValue() {
		return this.value;
	}

	/**
	 * Return the score.
	 * @return the score
	 */
	public double getScore() {
		return this.score;
	}

	@Override
	public boolean equals(Object obj) {
		if (this == obj) {
			return true;
		}
		if (!(obj instanceof ScoredValue)) {
			return false;
		}
		ScoredValue<?> other = (ScoredValue<?>) obj;
		return Objects.equals(this.value, other.value)
				&& Double.doubleToLongBits(this.score) == Double.doubleToLongBits(other.score);
	}

	@Override
	public int hashCode() {
		return Objects.hash(this.value, this.score);
	}

	@Override
	public String toString() {
		return "ScoredValue[score=" + this.score + ", value=" + this.value + "]";
	}

}
