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
package io.github.easyredis.example.tenant;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

import io.github.easyredis.autoconfigure.boot3.EasyRedisInstance;
import io.github.easyredis.core.ops.EasyRedisClient;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Instance-isolated mode: tenant selection chooses a named client, never a DB index.
 *
 * @author Easy Redis contributors
 */
@Component
@Profile("instance-isolated")
public class InstanceTenantCache implements TenantCache {

	private final Map<Tenant, EasyRedisClient> clients;

	private final TenantContext tenants;

	public InstanceTenantCache(@EasyRedisInstance("alpha") EasyRedisClient alpha,
			@EasyRedisInstance("beta") EasyRedisClient beta, TenantContext tenants) {
		this.clients = new EnumMap<>(Tenant.class);
		this.clients.put(Tenant.ALPHA, alpha);
		this.clients.put(Tenant.BETA, beta);
		this.tenants = tenants;
	}

	@Override
	public String get(long id) {
		return client().string().get(key(id), String.class);
	}

	@Override
	public void put(long id, String value, Duration ttl) {
		client().string().set(key(id), value, ttl);
	}

	private EasyRedisClient client() {
		return this.clients.get(this.tenants.required());
	}

	private String key(long id) {
		return "record:" + id;
	}

}
