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

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * H2 repository using allowlisted, fully qualified tenant tables.
 *
 * @author Easy Redis contributors
 */
@Repository
public class TenantRecordRepository {

	private final JdbcTemplate jdbc;

	private final TenantContext tenants;

	public TenantRecordRepository(JdbcTemplate jdbc, TenantContext tenants) {
		this.jdbc = jdbc;
		this.tenants = tenants;
	}

	public Optional<TenantRecord> find(long id) {
		Tenant tenant = this.tenants.required();
		return this.jdbc.query("SELECT record_value FROM " + table(tenant) + " WHERE id = ?", (rs) -> {
			if (rs.next()) {
				return Optional.of(new TenantRecord(id, rs.getString(1)));
			}
			return Optional.empty();
		}, id);
	}

	public TenantRecord save(long id, String value) {
		Tenant tenant = this.tenants.required();
		this.jdbc.update("MERGE INTO " + table(tenant) + " KEY(id) VALUES (?, ?)", id, value);
		return new TenantRecord(id, value);
	}

	private String table(Tenant tenant) {
		return switch (tenant) {
			case ALPHA -> "tenant_alpha.records";
			case BETA -> "tenant_beta.records";
		};
	}

}
