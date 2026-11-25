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
package io.github.easyredis.core.serializer;

/**
 * Serializer capability for formats carrying controlled type metadata, enabling type-less
 * reads ({@code get(key)} without a target type). Type metadata is only trusted when
 * produced by a format with a strict whitelist (e.g. Jackson
 * {@code BasicPolymorphicTypeValidator}); untrusted auto-type mechanisms are never
 * enabled.
 *
 * <p>
 * The untyped read API is only opened when the active serializer implements this
 * interface; otherwise it fails with a capability exception.
 *
 * @author Easy Redis contributors
 */
public interface SelfDescribingRedisSerializer extends EasyRedisSerializer {

	/**
	 * Deserialize bytes whose format carries controlled type metadata.
	 * @param bytes the stored bytes, never {@code null}
	 * @param <T> the value type carried by the envelope metadata
	 * @return the value
	 */
	<T> T deserializeSelfDescribing(byte[] bytes);

}
