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
package io.github.easyredis.core.admin;

/**
 * Security SPI supplying the calling principal for management-plane auditing.
 * Implementations typically bridge to the application security context. Raw credentials
 * are never collected — only an identity name.
 *
 * @author Easy Redis contributors
 */
@FunctionalInterface
public interface PrincipalProvider {

	/**
	 * The principal used when no security SPI is configured.
	 */
	String UNSPECIFIED = "unspecified";

	/**
	 * Resolve the current calling principal.
	 * @return the principal name, never null and never a credential
	 */
	String currentPrincipal();

	/**
	 * A provider that always reports {@link #UNSPECIFIED UNSPECIFIED}.
	 * @return the default provider
	 */
	static PrincipalProvider unspecified() {
		return () -> UNSPECIFIED;
	}

}
