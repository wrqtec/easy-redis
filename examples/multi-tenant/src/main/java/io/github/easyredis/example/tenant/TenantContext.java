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

import org.springframework.stereotype.Component;

/**
 * Request-scoped tenant context. Async code must open a new scope explicitly.
 *
 * @author Easy Redis contributors
 */
@Component
public class TenantContext {

	private final ThreadLocal<Tenant> current = new ThreadLocal<>();

	public Tenant required() {
		Tenant tenant = this.current.get();
		if (tenant == null) {
			throw new IllegalStateException("No tenant is bound to the current thread");
		}
		return tenant;
	}

	public Scope open(Tenant tenant) {
		Tenant previous = this.current.get();
		this.current.set(tenant);
		return new Scope(previous);
	}

	public final class Scope implements AutoCloseable {

		private final Tenant previous;

		private boolean closed;

		private Scope(Tenant previous) {
			this.previous = previous;
		}

		@Override
		public void close() {
			if (!this.closed) {
				if (this.previous == null) {
					TenantContext.this.current.remove();
				}
				else {
					TenantContext.this.current.set(this.previous);
				}
				this.closed = true;
			}
		}

	}

}
