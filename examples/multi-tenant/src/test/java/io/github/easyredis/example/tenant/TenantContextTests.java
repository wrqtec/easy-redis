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

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * Explicit async propagation must not inherit or leak a request ThreadLocal.
 *
 * @author Easy Redis contributors
 */
class TenantContextTests {

	@Test
	void asyncThreadReceivesOnlyTheExplicitlyCapturedTenant() throws Exception {
		TenantContext tenants = new TenantContext();
		ExecutorService executor = Executors.newSingleThreadExecutor();
		try {
			try (TenantContext.Scope ignored = tenants.open(Tenant.ALPHA)) {
				Tenant captured = tenants.required();
				executor.submit(() -> {
					assertThatIllegalStateException().isThrownBy(tenants::required);
					try (TenantContext.Scope asyncScope = tenants.open(captured)) {
						assertThat(tenants.required()).isEqualTo(Tenant.ALPHA);
					}
					assertThatIllegalStateException().isThrownBy(tenants::required);
				}).get();
				assertThat(tenants.required()).isEqualTo(Tenant.ALPHA);
			}
			assertThatIllegalStateException().isThrownBy(tenants::required);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void nestedScopeRestoresThePreviousTenant() {
		TenantContext tenants = new TenantContext();
		try (TenantContext.Scope ignored = tenants.open(Tenant.ALPHA)) {
			try (TenantContext.Scope nested = tenants.open(Tenant.BETA)) {
				assertThat(tenants.required()).isEqualTo(Tenant.BETA);
			}
			assertThat(tenants.required()).isEqualTo(Tenant.ALPHA);
		}
	}

}
