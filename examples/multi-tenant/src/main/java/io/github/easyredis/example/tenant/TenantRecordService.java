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
import java.util.Optional;

import org.springframework.stereotype.Service;

/**
 * Cache-aside service shared by synchronous and explicitly propagated async calls.
 *
 * @author Easy Redis contributors
 */
@Service
public class TenantRecordService {

	static final Duration CACHE_TTL = Duration.ofMinutes(5);

	private final TenantRecordRepository repository;

	private final TenantCache cache;

	public TenantRecordService(TenantRecordRepository repository, TenantCache cache) {
		this.repository = repository;
		this.cache = cache;
	}

	public Optional<TenantRecord> find(long id) {
		String cached = this.cache.get(id);
		if (cached != null) {
			return Optional.of(new TenantRecord(id, cached));
		}
		Optional<TenantRecord> record = this.repository.find(id);
		record.ifPresent((value) -> this.cache.put(id, value.value(), CACHE_TTL));
		return record;
	}

	public TenantRecord save(long id, String value) {
		TenantRecord record = this.repository.save(id, value);
		this.cache.put(id, value, CACHE_TTL);
		return record;
	}

}
