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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Optional local demo data; HTTP requests remain the primary walkthrough.
 *
 * @author Easy Redis contributors
 */
@Component
@ConditionalOnProperty(name = "example.multitenant.demo.enabled", matchIfMissing = true)
public class MultiTenantDemo implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(MultiTenantDemo.class);

	private final TenantContext tenants;

	private final TenantRecordService records;

	public MultiTenantDemo(TenantContext tenants, TenantRecordService records) {
		this.tenants = tenants;
		this.records = records;
	}

	@Override
	public void run(ApplicationArguments args) {
		for (Tenant tenant : Tenant.values()) {
			try (TenantContext.Scope ignored = this.tenants.open(tenant)) {
				this.records.save(1, tenant.id() + "-value");
				log.info("Stored tenant={} physicalKey={}record:1", tenant.id(), tenant.redisPrefix());
			}
		}
	}

}
