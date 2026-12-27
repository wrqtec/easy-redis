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

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

/**
 * Async boundary with explicit tenant capture and restoration. No ThreadLocal inheriting
 * task decorator is installed.
 *
 * @author Easy Redis contributors
 */
@Service
public class AsyncTenantRecordService {

	private final TenantContext tenants;

	private final TenantRecordService records;

	public AsyncTenantRecordService(TenantContext tenants, TenantRecordService records) {
		this.tenants = tenants;
		this.records = records;
	}

	@Async("tenantTaskExecutor")
	public CompletableFuture<Optional<TenantRecord>> find(Tenant capturedTenant, long id) {
		try (TenantContext.Scope ignored = this.tenants.open(capturedTenant)) {
			return CompletableFuture.completedFuture(this.records.find(id));
		}
	}

}
