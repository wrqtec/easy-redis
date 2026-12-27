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

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Validates the tenant allowlist before any business or Redis code runs.
 *
 * @author Easy Redis contributors
 */
@Component
public class TenantRequestFilter extends OncePerRequestFilter {

	public static final String TENANT_HEADER = "X-Tenant-ID";

	private final TenantContext tenants;

	public TenantRequestFilter(TenantContext tenants) {
		this.tenants = tenants;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !request.getRequestURI().startsWith("/api/");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws java.io.IOException, jakarta.servlet.ServletException {
		Optional<Tenant> tenant = Tenant.fromId(request.getHeader(TENANT_HEADER));
		if (tenant.isEmpty()) {
			response.sendError(HttpServletResponse.SC_BAD_REQUEST, "X-Tenant-ID must be alpha or beta");
			return;
		}
		try (TenantContext.Scope ignored = this.tenants.open(tenant.get())) {
			filterChain.doFilter(request, response);
		}
	}

}
