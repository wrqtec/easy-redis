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
package io.github.easyredis.core.transport;

import java.util.Arrays;
import java.util.Collections;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.RedisURI;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.config.Credentials;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.RedisMode;
import io.github.easyredis.core.config.RedisNodeAddress;
import io.github.easyredis.core.config.TlsSettings;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Configuration-plane verification of the TLS and ACL surface: the assembled
 * {@link RedisURI} and {@link ClientOptions} must carry the TLS flags, the ACL
 * username/password and the outage behaviour exactly as configured. No TLS handshake or
 * Redis server is involved — these tests assert the objects the factory wires into
 * lettuce.
 *
 * @author Easy Redis contributors
 */
class TlsAclConfigurationTests {

	@Test
	void tlsDataUriEnablesSslAndCarriesAclCredentials() {
		EasyRedisInstanceConfig config = standalone(Credentials.of("svc-cache", "s3cret".toCharArray()),
				TlsSettings.of(true, false));
		RedisURI uri = RedisUris.dataUris(config).get(0);
		assertThat(uri.isSsl()).isTrue();
		assertThat(uri.isVerifyPeer()).isFalse();
		assertThat(uri.getUsername()).isEqualTo("svc-cache");
		assertThat(uri.getPassword()).isEqualTo("s3cret".toCharArray());
	}

	@Test
	void hostnameVerificationEnabledMapsToVerifyPeer() {
		EasyRedisInstanceConfig config = standalone(Credentials.of("svc", "pw".toCharArray()),
				TlsSettings.of(true, true));
		RedisURI uri = RedisUris.dataUris(config).get(0);
		assertThat(uri.isSsl()).isTrue();
		assertThat(uri.isVerifyPeer()).isTrue();
	}

	@Test
	void tlsAppliesToEveryMasterReplicaDataUri() {
		EasyRedisInstanceConfig config = EasyRedisInstanceConfig.builder("orders", RedisMode.MASTER_REPLICA)
			.nodes(Arrays.asList(RedisNodeAddress.of("m.internal", 6379), RedisNodeAddress.of("r.internal", 6379)))
			.tls(TlsSettings.of(true, true))
			.credentials(Credentials.of("svc-orders", "pw".toCharArray()))
			.build();
		assertThat(RedisUris.dataUris(config)).hasSize(2).allSatisfy((uri) -> {
			assertThat(uri.isSsl()).isTrue();
			assertThat(uri.getUsername()).isEqualTo("svc-orders");
		});
	}

	@Test
	void aclUsernameWithoutPasswordIsNormalizedToNoCredentials() {
		// Credentials.of treats a missing/empty password as "no credential": a lone ACL
		// username never reaches the wire, so the URI stays unauthenticated
		Credentials credentials = Credentials.of("readonly-svc", null);
		assertThat(credentials).isSameAs(Credentials.NONE);
		EasyRedisInstanceConfig config = standalone(credentials, TlsSettings.disabled());
		RedisURI uri = RedisUris.dataUris(config).get(0);
		assertThat(uri.getUsername()).isNull();
		assertThat(uri.getPassword()).isNullOrEmpty();
		assertThat(uri.isSsl()).isFalse();
	}

	@Test
	void baseOptionsRejectCommandsWhileDisconnectedAndKeepLettuceAutoReconnect() {
		ClientOptions options = LettuceConnectionFactory.baseOptions(standalone(null, TlsSettings.disabled()));
		// outage behaviour: commands fail fast while lettuce reconnects in the
		// background with its default backoff (design §13 reconnect policy)
		assertThat(options.getDisconnectedBehavior()).isEqualTo(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
		assertThat(options.isAutoReconnect()).isTrue();
	}

	/**
	 * Standalone config with the given ACL credentials and TLS settings.
	 * @param credentials ACL credentials, {@code null} for none
	 * @param tls TLS settings
	 * @return the config
	 */
	private static EasyRedisInstanceConfig standalone(Credentials credentials, TlsSettings tls) {
		EasyRedisInstanceConfig.Builder builder = EasyRedisInstanceConfig.builder("cache", RedisMode.STANDALONE)
			.nodes(Collections.singletonList(RedisNodeAddress.of("redis.internal", 6380)))
			.tls(tls);
		if (credentials != null) {
			builder.credentials(credentials);
		}
		return builder.build();
	}

}
