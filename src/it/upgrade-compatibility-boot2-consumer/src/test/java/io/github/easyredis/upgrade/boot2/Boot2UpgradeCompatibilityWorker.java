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
package io.github.easyredis.upgrade.boot2;

import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import io.github.easyredis.autoconfigure.boot2.EasyRedisAutoConfiguration;
import io.github.easyredis.autoconfigure.boot2.EasyRedisJacksonConfiguration;
import io.github.easyredis.autoconfigure.boot2.EasyRedisRefreshAutoConfiguration;
import io.github.easyredis.autoconfigure.boot2.EasyRedisRefreshTrigger;
import io.github.easyredis.core.config.EasyRedisInstanceConfig;
import io.github.easyredis.core.config.EasyRedisRegistryConfig;
import io.github.easyredis.core.config.SlowLogSettings;
import io.github.easyredis.core.ops.EasyRedisClient;
import io.github.easyredis.core.refresh.EasyRedisRefreshPort;
import io.github.easyredis.core.refresh.EasyRedisRefreshResult;
import io.github.easyredis.serializer.jackson.JacksonEasyRedisSerializer;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import static io.github.easyredis.upgrade.boot2.Boot2UpgradeCompatibilitySupport.properties;
import static io.github.easyredis.upgrade.boot2.Boot2UpgradeCompatibilitySupport.require;
import static io.github.easyredis.upgrade.boot2.Boot2UpgradeCompatibilitySupport.required;

/** One isolated old-seed, new-upgrade or fresh-old-rollback Boot 2 worker. */
public final class Boot2UpgradeCompatibilityWorker {

	private static final String OLD_KEY = "upgrade:boot2:old-write";

	private static final String NEW_KEY = "upgrade:boot2:new-write";

	private static final String OLD_VALUE = "written-by-old";

	private static final String NEW_VALUE = "written-by-new";

	private static final String COMMAND_TIMEOUT = "easy.redis.command-timeout";

	private static final String SLOW_LOG_THRESHOLD = "easy.redis.slow-log.threshold";

	private final String mode;

	private final String side;

	private final String revision;

	private final String commit;

	private final String redisUri;

	private final Boot2UpgradeCompatibilitySupport evidence;

	private Boot2UpgradeCompatibilityWorker() {
		this.mode = required("mode");
		this.side = required("side");
		this.revision = required(this.side + "Revision");
		this.commit = required(this.side + "Commit");
		this.redisUri = required("redisUri");
		this.evidence = new Boot2UpgradeCompatibilitySupport(
				Boot2UpgradeCompatibilitySupport.requiredPath("evidenceDir"));
	}

	/** Run one stage with only the selected revision's dependency classpath. */
	public static void main(String[] args) throws IOException {
		new Boot2UpgradeCompatibilityWorker().run();
	}

	private void run() throws IOException {
		Map<String, Object> values = new HashMap<>();
		values.put("easy.redis.mode", "STANDALONE");
		values.put("easy.redis.nodes", this.redisUri);
		if (!"seed".equals(this.mode)) {
			values.put(COMMAND_TIMEOUT, "2s");
		}
		MapPropertySource propertySource = new MapPropertySource("boot2-upgrade-" + this.mode, values);
		Properties report = commonEvidence();
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.getEnvironment().getPropertySources().addFirst(propertySource);
			context.register(EasyRedisAutoConfiguration.class, EasyRedisRefreshAutoConfiguration.class,
					EasyRedisJacksonConfiguration.class);
			context.refresh();
			EasyRedisClient client = context.getBean(EasyRedisClient.class);
			switch (this.mode) {
				case "seed" -> seed(client, report);
				case "upgrade" -> upgrade(client, context.getBean(EasyRedisRefreshTrigger.class),
						context.getBean(EasyRedisRefreshPort.class), values, report);
				case "rollback" -> rollback(client, context.getBean(EasyRedisRefreshPort.class), report);
				default -> throw new IllegalArgumentException("Unsupported mode " + this.mode);
			}
			report.setProperty("status", "PASS");
			report.setProperty("skipped", "0");
			this.evidence.stageReport(reportFilename(), report);
		}
	}

	private void seed(EasyRedisClient client, Properties report) {
		client.string().set(OLD_KEY, OLD_VALUE);
		require(OLD_VALUE.equals(client.string().get(OLD_KEY, String.class)),
				"Old worker could not read its own value");
		report.setProperty("oldWrite", "true");
	}

	private void upgrade(EasyRedisClient client, EasyRedisRefreshTrigger trigger, EasyRedisRefreshPort refreshPort,
			Map<String, Object> values, Properties report) {
		require(OLD_VALUE.equals(client.string().get(OLD_KEY, String.class)),
				"New Boot 2 worker did not read the old value");
		report.setProperty("oldWriteNewRead", "true");
		requireConfig(refreshPort.getRegistryConfig(), Duration.ofSeconds(2), SlowLogSettings.DEFAULT_THRESHOLD);

		values.put(COMMAND_TIMEOUT, "3s");
		values.put(SLOW_LOG_THRESHOLD, "25ms");
		EasyRedisRefreshResult expanded = trigger.refresh();
		requireRefresh(expanded, Duration.ofSeconds(3), Duration.ofMillis(25), "expand");
		requireConfig(refreshPort.getRegistryConfig(), Duration.ofSeconds(3), Duration.ofMillis(25));
		report.setProperty("expandSuccess", String.valueOf(expanded.isSuccess()));
		report.setProperty("expandChanged", String.valueOf(expanded.isChanged()));
		report.setProperty("expandedCommandTimeoutMillis", "3000");
		report.setProperty("expandedSlowLogThresholdMillis", "25");

		values.put(COMMAND_TIMEOUT, "4s");
		values.remove(SLOW_LOG_THRESHOLD);
		EasyRedisRefreshResult contracted = trigger.refresh();
		requireRefresh(contracted, Duration.ofSeconds(4), SlowLogSettings.DEFAULT_THRESHOLD, "contract");
		requireConfig(refreshPort.getRegistryConfig(), Duration.ofSeconds(4), SlowLogSettings.DEFAULT_THRESHOLD);
		report.setProperty("contractSuccess", String.valueOf(contracted.isSuccess()));
		report.setProperty("contractChanged", String.valueOf(contracted.isChanged()));
		report.setProperty("contractedCommandTimeoutMillis", "4000");
		report.setProperty("contractedSlowLogThresholdMillis",
				String.valueOf(SlowLogSettings.DEFAULT_THRESHOLD.toMillis()));
		report.setProperty("boot2ExpandContract", "true");

		client.string().set(NEW_KEY, NEW_VALUE);
		require(NEW_VALUE.equals(client.string().get(NEW_KEY, String.class)),
				"New worker could not read its own value");
		report.setProperty("newWrite", "true");
	}

	private void rollback(EasyRedisClient client, EasyRedisRefreshPort refreshPort, Properties report) {
		requireConfig(refreshPort.getRegistryConfig(), Duration.ofSeconds(2), SlowLogSettings.DEFAULT_THRESHOLD);
		require(NEW_VALUE.equals(client.string().get(NEW_KEY, String.class)),
				"Fresh old Boot 2 worker did not read the new value");
		report.setProperty("newWriteOldRead", "true");
		report.setProperty("freshOldRollback", "true");
	}

	private Properties commonEvidence() {
		Properties result = properties("mode", this.mode, "side", this.side, "revision", this.revision, "commit",
				this.commit, "formatVersion", "1", "realRedisMode", "STANDALONE", "artifactKind",
				"GIT_REVISION_NOT_RELEASE", "redisUri", this.redisUri);
		result.setProperty("coreCodeSource",
				Boot2UpgradeCompatibilitySupport.codeSource(EasyRedisClient.class, this.revision));
		result.setProperty("boot2CodeSource",
				Boot2UpgradeCompatibilitySupport.codeSource(EasyRedisAutoConfiguration.class, this.revision));
		result.setProperty("serializerCodeSource",
				Boot2UpgradeCompatibilitySupport.codeSource(JacksonEasyRedisSerializer.class, this.revision));
		result.setProperty("boot2BytecodeMajor", String.valueOf(Boot2UpgradeCompatibilitySupport
			.requireJava8Bytecode(EasyRedisAutoConfiguration.class, this.revision)));
		return result;
	}

	private String reportFilename() {
		return switch (this.mode) {
			case "seed" -> "old-seed.properties";
			case "upgrade" -> "new-upgrade.properties";
			case "rollback" -> "old-rollback.properties";
			default -> throw new IllegalArgumentException("Unsupported mode " + this.mode);
		};
	}

	private static void requireRefresh(EasyRedisRefreshResult result, Duration commandTimeout, Duration threshold,
			String phase) {
		require(result.isSuccess(), "Boot 2 " + phase + " refresh failed");
		require(result.isChanged(), "Boot 2 " + phase + " refresh reported no change");
		requireConfig(result.getCurrentConfig(), commandTimeout, threshold);
	}

	private static void requireConfig(EasyRedisRegistryConfig registryConfig, Duration commandTimeout,
			Duration threshold) {
		EasyRedisInstanceConfig config = registryConfig.getInstance("default");
		require(commandTimeout.equals(config.getCommandTimeout()),
				"Unexpected default command timeout " + config.getCommandTimeout());
		require(threshold.equals(config.getSlowLog().getThreshold()),
				"Unexpected default slow-log threshold " + config.getSlowLog().getThreshold());
	}

}
