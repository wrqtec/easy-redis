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

import java.util.Arrays;

/**
 * Redis ACL credentials. The password is held as a mutable {@code char[]} so it can be
 * wiped on close, and {@link #toString() toString} never reveals it. Sentinel deployments
 * use a separate instance of this type for the Sentinel nodes themselves.
 *
 * @author Easy Redis contributors
 */
public final class Credentials {

	/**
	 * Shared constant for "no authentication".
	 */
	public static final Credentials NONE = new Credentials(null, null);

	private final String username;

	private final char[] password;

	private Credentials(String username, char[] password) {
		this.username = username;
		this.password = password;
	}

	/**
	 * Create credentials.
	 * @param username the ACL user, or {@code null} for the default user
	 * @param password the password characters, or {@code null} for no authentication; the
	 * array is defensively copied
	 * @return the credentials
	 */
	public static Credentials of(String username, char[] password) {
		if (password == null || password.length == 0) {
			return NONE;
		}
		return new Credentials(username, Arrays.copyOf(password, password.length));
	}

	/**
	 * Return the ACL user name.
	 * @return the user name, or {@code null} for the default user
	 */
	public String getUsername() {
		return this.username;
	}

	/**
	 * Return a defensive copy of the password characters.
	 * @return the password, or {@code null} when no authentication is configured
	 */
	public char[] getPassword() {
		return (this.password != null) ? Arrays.copyOf(this.password, this.password.length) : null;
	}

	/**
	 * Whether authentication is configured.
	 * @return {@code true} when a password is present
	 */
	public boolean isPresent() {
		return this.password != null && this.password.length > 0;
	}

	/**
	 * Wipe the password from memory. Called by the owning instance lifecycle on close;
	 * {@link #NONE NONE} is unaffected.
	 */
	public void wipe() {
		if (this.password != null) {
			Arrays.fill(this.password, '\0');
		}
	}

	@Override
	public String toString() {
		if (!isPresent()) {
			return "Credentials[anonymous]";
		}
		return "Credentials[username=" + ((this.username != null) ? this.username : "default") + ", password=******]";
	}

}
