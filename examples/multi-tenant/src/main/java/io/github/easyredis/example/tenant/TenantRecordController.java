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

import java.util.concurrent.CompletableFuture;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-aware cache-aside REST API.
 *
 * @author Easy Redis contributors
 */
@RestController
@RequestMapping("/api/records")
public class TenantRecordController {

	private final TenantContext tenants;

	private final TenantRecordService records;

	private final AsyncTenantRecordService asyncRecords;

	public TenantRecordController(TenantContext tenants, TenantRecordService records,
			AsyncTenantRecordService asyncRecords) {
		this.tenants = tenants;
		this.records = records;
		this.asyncRecords = asyncRecords;
	}

	@GetMapping("/{id}")
	public ResponseEntity<TenantRecord> find(@PathVariable long id) {
		return ResponseEntity.of(this.records.find(id));
	}

	@GetMapping("/{id}/async")
	public CompletableFuture<ResponseEntity<TenantRecord>> findAsync(@PathVariable long id) {
		Tenant capturedTenant = this.tenants.required();
		return this.asyncRecords.find(capturedTenant, id).thenApply(ResponseEntity::of);
	}

	@PutMapping("/{id}")
	public TenantRecord save(@PathVariable long id, @RequestBody RecordValue value) {
		return this.records.save(id, value.value());
	}

}
