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

import java.util.Arrays;
import java.util.function.BiFunction;

/**
 * One delivered Pub/Sub message. Channel names are logical (the channel prefix is
 * stripped); the payload is the raw published bytes and can be decoded with the instance
 * serializer via {@link #payload(Class) payload}.
 */
public final class PubSubMessage {

	private final String instanceName;

	private final String channel;

	private final String pattern;

	private final byte[] payload;

	private final BiFunction<byte[], java.lang.reflect.Type, ?> decoder;

	PubSubMessage(String instanceName, String channel, String pattern, byte[] payload,
			BiFunction<byte[], java.lang.reflect.Type, ?> decoder) {
		this.instanceName = instanceName;
		this.channel = channel;
		this.pattern = pattern;
		this.payload = payload;
		this.decoder = decoder;
	}

	/**
	 * The owning instance.
	 * @return the instance name
	 */
	public String getInstanceName() {
		return this.instanceName;
	}

	/**
	 * The logical channel this message arrived on (prefix stripped).
	 * @return the channel name
	 */
	public String getChannel() {
		return this.channel;
	}

	/**
	 * The pattern that matched, for pattern subscriptions.
	 * @return the pattern, or {@code null} for plain channel subscriptions
	 */
	public String getPattern() {
		return this.pattern;
	}

	/**
	 * The raw payload bytes.
	 * @return a copy of the payload
	 */
	public byte[] getPayload() {
		return Arrays.copyOf(this.payload, this.payload.length);
	}

	/**
	 * Decode the payload with the instance serializer.
	 * @param <T> the target type
	 * @param type the target type
	 * @return the decoded value
	 */
	@SuppressWarnings("unchecked")
	public <T> T payload(Class<T> type) {
		return (T) payload((java.lang.reflect.Type) type);
	}

	/**
	 * Decode the payload with the instance serializer to an arbitrary target type,
	 * including parameterized types (e.g. {@code List<OrderEvent>}).
	 * @param type the target type
	 * @return the decoded value
	 */
	public Object payload(java.lang.reflect.Type type) {
		return this.decoder.apply(this.payload, type);
	}

	@Override
	public String toString() {
		return "PubSubMessage{instance=" + this.instanceName + ", channel=" + this.channel + ", pattern=" + this.pattern
				+ ", payloadBytes=" + this.payload.length + "}";
	}

}
