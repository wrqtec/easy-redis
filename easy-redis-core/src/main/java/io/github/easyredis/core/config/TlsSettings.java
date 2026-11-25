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
package io.github.easyredis.core.config;

/**
 * Immutable TLS settings. Hostname verification is on by default and must be disabled
 * explicitly; custom trust material is supplied through the connection-factory customizer
 * SPI rather than through properties, so private keys never sit in configuration files.
 *
 * @author Easy Redis contributors
 */
public final class TlsSettings {

	private static final TlsSettings DISABLED = new TlsSettings(false, true);

	private final boolean enabled;

	private final boolean hostnameVerification;

	private TlsSettings(boolean enabled, boolean hostnameVerification) {
		this.enabled = enabled;
		this.hostnameVerification = hostnameVerification;
	}

	/**
	 * Return disabled TLS settings.
	 * @return TLS off
	 */
	public static TlsSettings disabled() {
		return DISABLED;
	}

	/**
	 * Create TLS settings.
	 * @param enabled whether TLS is used
	 * @param hostnameVerification whether the peer hostname is verified; should only be
	 * {@code false} for controlled test environments
	 * @return the settings
	 */
	public static TlsSettings of(boolean enabled, boolean hostnameVerification) {
		if (!enabled) {
			return DISABLED;
		}
		return new TlsSettings(true, hostnameVerification);
	}

	/**
	 * Whether TLS is enabled.
	 * @return {@code true} when enabled
	 */
	public boolean isEnabled() {
		return this.enabled;
	}

	/**
	 * Whether peer hostname verification is enabled. Defaults to {@code true}.
	 * @return {@code true} when hostnames are verified
	 */
	public boolean isHostnameVerification() {
		return this.hostnameVerification;
	}

}
