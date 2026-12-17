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

package io.github.easyredis.testsupport.redis;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

import io.lettuce.core.RedisURI;
import io.lettuce.core.resource.SocketAddressResolver;

/**
 * Maps container-announced addresses to host-reachable endpoints. This internal
 * test-support class is compiled against the consumer's selected Lettuce version so
 * shared contract bytecode does not link a removed RedisURI accessor.
 *
 * @author Easy Redis contributors
 */
public final class ContainerSocketAddressResolver extends SocketAddressResolver {

	private final RedisAddressResolver delegate;

	public ContainerSocketAddressResolver(RedisAddressResolver delegate) {
		super();
		this.delegate = delegate;
	}

	@Override
	public SocketAddress resolve(RedisURI redisURI) {
		try {
			RedisEndpoint endpoint = this.delegate.resolve(redisURI.getHost(), redisURI.getPort());
			return new InetSocketAddress(endpoint.getHost(), endpoint.getPort());
		}
		catch (IllegalArgumentException ex) {
			return super.resolve(redisURI);
		}
	}

}
