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
package io.github.easyredis.core.config.spec;

/**
 * Binding DTO for TLS properties. This is a binding DTO, not the runtime model — see
 * {@link RedisSpec}. Only {@link #enabled enabled} and {@link #verifyPeer verifyPeer} are
 * consumed by the core conversion ({@link io.github.easyredis.core.config.TlsSettings}).
 * The keystore/truststore fields are reserved and are not currently consumed by the Boot
 * layers; trust material must come from the runtime JVM. No public mutual-TLS or custom
 * native-client configuration recipe is currently provided.
 *
 * @author Easy Redis contributors
 */
public class TlsSpec {

	/**
	 * Whether TLS is used; {@code null} or {@code false} means plain connections.
	 */
	private Boolean enabled;

	/**
	 * Path to the client key store (mutual TLS); reserved, not consumed by core
	 * conversion.
	 */
	private String keystorePath;

	/**
	 * Password of the client key store; reserved, never logged.
	 */
	private String keystorePassword;

	/**
	 * Path to the trust store; reserved, not consumed by core conversion.
	 */
	private String truststorePath;

	/**
	 * Password of the trust store; reserved, never logged.
	 */
	private String truststorePassword;

	/**
	 * Whether the peer hostname is verified; {@code null} means verify. Should only be
	 * disabled for controlled test environments.
	 */
	private Boolean verifyPeer;

	/**
	 * @return whether TLS is enabled, or {@code null} for disabled
	 */
	public Boolean getEnabled() {
		return this.enabled;
	}

	/**
	 * @param enabled whether TLS is enabled
	 */
	public void setEnabled(Boolean enabled) {
		this.enabled = enabled;
	}

	/**
	 * @return the client key store path (reserved), or {@code null}
	 */
	public String getKeystorePath() {
		return this.keystorePath;
	}

	/**
	 * @param keystorePath the client key store path
	 */
	public void setKeystorePath(String keystorePath) {
		this.keystorePath = keystorePath;
	}

	/**
	 * @return the client key store password (reserved), or {@code null}
	 */
	public String getKeystorePassword() {
		return this.keystorePassword;
	}

	/**
	 * @param keystorePassword the client key store password
	 */
	public void setKeystorePassword(String keystorePassword) {
		this.keystorePassword = keystorePassword;
	}

	/**
	 * @return the trust store path (reserved), or {@code null}
	 */
	public String getTruststorePath() {
		return this.truststorePath;
	}

	/**
	 * @param truststorePath the trust store path
	 */
	public void setTruststorePath(String truststorePath) {
		this.truststorePath = truststorePath;
	}

	/**
	 * @return the trust store password (reserved), or {@code null}
	 */
	public String getTruststorePassword() {
		return this.truststorePassword;
	}

	/**
	 * @param truststorePassword the trust store password
	 */
	public void setTruststorePassword(String truststorePassword) {
		this.truststorePassword = truststorePassword;
	}

	/**
	 * @return whether peer hostnames are verified, or {@code null} for verify
	 */
	public Boolean getVerifyPeer() {
		return this.verifyPeer;
	}

	/**
	 * @param verifyPeer whether peer hostnames are verified
	 */
	public void setVerifyPeer(Boolean verifyPeer) {
		this.verifyPeer = verifyPeer;
	}

}
