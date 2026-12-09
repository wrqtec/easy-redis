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

import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * Tenant allowlist and cleanup tests for the HTTP boundary.
 *
 * @author Easy Redis contributors
 */
class TenantRequestFilterTests {

	private final TenantContext tenants = new TenantContext();

	private final TenantRequestFilter filter = new TenantRequestFilter(this.tenants);

	@Test
	void missingAndUnknownTenantsAreRejected() throws Exception {
		assertRejected(new MockHttpServletRequest("GET", "/api/records/1"));
		MockHttpServletRequest unknown = new MockHttpServletRequest("GET", "/api/records/1");
		unknown.addHeader(TenantRequestFilter.TENANT_HEADER, "other");
		assertRejected(unknown);
	}

	@Test
	void validTenantIsClearedAfterTheRequest() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/records/1");
		request.addHeader(TenantRequestFilter.TENANT_HEADER, "alpha");
		MockHttpServletResponse response = new MockHttpServletResponse();
		this.filter.doFilter(request, response,
				(req, res) -> assertThat(this.tenants.required()).isEqualTo(Tenant.ALPHA));
		assertThat(response.getStatus()).isEqualTo(200);
		assertThatIllegalStateException().isThrownBy(this.tenants::required);
	}

	private void assertRejected(MockHttpServletRequest request) throws Exception {
		MockHttpServletResponse response = new MockHttpServletResponse();
		this.filter.doFilter(request, response, (req, res) -> {
			throw new AssertionError("Rejected tenant reached the business chain");
		});
		assertThat(response.getStatus()).isEqualTo(400);
		assertThatIllegalStateException().isThrownBy(this.tenants::required);
	}

}
