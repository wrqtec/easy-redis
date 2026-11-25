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
package io.github.easyredis.core.observability;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.metrics.EasyRedisMeters;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contract test binding {@code docs/observability/prometheus-alerts.yml} to the meter
 * catalog in {@link EasyRedisMeters}: every metric name and label matcher referenced by
 * an alert expression must exist in the catalog, and every alert must be documented in
 * {@code runbook.md} and exercised by the promtool simulation file. The promtool
 * simulation itself is executed by {@code PrometheusAlertRulesIT} under the
 * {@code docker-verify} profile.
 *
 * @author Easy Redis contributors
 */
class AlertRulesContractTests {

	private static final Pattern ALERT_NAME = Pattern.compile("^\\s*-\\s*alert:\\s*(\\S+)\\s*$");

	private static final Pattern EXPR_KEY = Pattern.compile("^(\\s*)expr:\\s*(.*)$");

	private static final Pattern METRIC_TOKEN = Pattern.compile("easyredis[._a-z0-9]*");

	private static final Pattern LABEL_BLOCK = Pattern.compile("\\{([^}]*)\\}");

	private static final Pattern LABEL_NAME = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)\\s*(?:=~|!~|!=|=)");

	private static final List<String> ALLOWED_SUFFIXES = Arrays.asList("", "_total", "_bucket", "_count", "_sum",
			"_seconds_bucket", "_seconds_count", "_seconds_sum");

	@Test
	void alertExpressionsOnlyReferenceCatalogMetersAndWhitelistedTags() throws IOException {
		List<AlertExpr> alerts = parseAlerts(readLines(alertsFile()));
		assertThat(alerts).as("at least the ER-131 core alert set").hasSizeGreaterThanOrEqualTo(5);
		Set<String> allowedMetrics = prometheusNames();
		Set<String> allowedTags = whitelistedTags();
		for (AlertExpr alert : alerts) {
			assertThat(alert.expr).as("alert %s has an expression", alert.name).isNotBlank();
			Set<String> metrics = new LinkedHashSet<>();
			Matcher metricMatcher = METRIC_TOKEN.matcher(alert.expr);
			while (metricMatcher.find()) {
				metrics.add(metricMatcher.group());
			}
			assertThat(metrics).as("alert %s references at least one catalog meter", alert.name).isNotEmpty();
			for (String metric : metrics) {
				assertThat(allowedMetrics).as("alert %s references catalog meter %s", alert.name, metric)
					.contains(metric);
			}
			Matcher labelBlock = LABEL_BLOCK.matcher(alert.expr);
			while (labelBlock.find()) {
				Matcher labelName = LABEL_NAME.matcher(labelBlock.group(1));
				while (labelName.find()) {
					assertThat(allowedTags).as("alert %s uses whitelisted tag %s", alert.name, labelName.group(1))
						.contains(labelName.group(1));
				}
			}
		}
	}

	@Test
	void everyAlertIsDocumentedInTheRunbookAndSimulatedByPromtoolTests() throws IOException {
		List<AlertExpr> alerts = parseAlerts(readLines(alertsFile()));
		String runbook = new String(Files.readAllBytes(resolveSibling("runbook.md")), StandardCharsets.UTF_8);
		String promtoolTests = new String(Files.readAllBytes(resolveSibling("prometheus-alerts.tests.yml")),
				StandardCharsets.UTF_8);
		for (AlertExpr alert : alerts) {
			assertThat(runbook).as("runbook.md documents alert %s", alert.name).contains(alert.name);
			assertThat(promtoolTests).as("prometheus-alerts.tests.yml simulates alert %s", alert.name)
				.contains(alert.name);
		}
	}

	private static Path alertsFile() {
		return resolveSibling("prometheus-alerts.yml");
	}

	private static Path resolveSibling(String fileName) {
		List<Path> candidates = Arrays.asList(Paths.get("docs", "observability", fileName),
				Paths.get("..", "docs", "observability", fileName));
		for (Path candidate : candidates) {
			if (Files.isRegularFile(candidate)) {
				return candidate;
			}
		}
		throw new IllegalStateException(
				"cannot locate docs/observability/" + fileName + " from " + Paths.get("").toAbsolutePath());
	}

	private static List<String> readLines(Path file) throws IOException {
		return Files.readAllLines(file, StandardCharsets.UTF_8);
	}

	private static List<AlertExpr> parseAlerts(List<String> lines) {
		List<AlertExpr> alerts = new ArrayList<>();
		String currentName = null;
		for (int i = 0; i < lines.size(); i++) {
			String line = lines.get(i);
			Matcher alertMatcher = ALERT_NAME.matcher(line);
			if (alertMatcher.matches()) {
				currentName = alertMatcher.group(1);
				alerts.add(new AlertExpr(currentName));
				continue;
			}
			Matcher exprMatcher = EXPR_KEY.matcher(line);
			if (exprMatcher.matches() && currentName != null) {
				AlertExpr current = alerts.get(alerts.size() - 1);
				String rest = exprMatcher.group(2).trim();
				if (rest.equals("|") || rest.equals(">-") || rest.equals(">") || rest.isEmpty()) {
					int baseIndent = exprMatcher.group(1).length();
					StringBuilder block = new StringBuilder();
					for (int j = i + 1; j < lines.size(); j++) {
						String blockLine = lines.get(j);
						if (blockLine.trim().isEmpty()) {
							break;
						}
						int indent = blockLine.length() - blockLine.replaceFirst("^\\s+", "").length();
						if (indent <= baseIndent) {
							break;
						}
						block.append(' ').append(blockLine.trim());
						i = j;
					}
					current.expr = block.toString().trim();
				}
				else {
					current.expr = rest;
				}
			}
		}
		return alerts;
	}

	private static Set<String> prometheusNames() {
		Set<String> names = new LinkedHashSet<>();
		for (Field field : EasyRedisMeters.class.getDeclaredFields()) {
			if (isPublicConstant(field) && field.getName().startsWith("TAG") == false
					&& !field.getName().equals("CATALOG_VERSION")) {
				String value = constantValue(field);
				if (value.startsWith("easyredis.")) {
					String prometheusName = value.replace('.', '_');
					for (String suffix : ALLOWED_SUFFIXES) {
						names.add(prometheusName + suffix);
					}
				}
			}
		}
		return names;
	}

	private static Set<String> whitelistedTags() {
		Set<String> tags = new LinkedHashSet<>();
		for (Field field : EasyRedisMeters.class.getDeclaredFields()) {
			if (isPublicConstant(field) && field.getName().startsWith("TAG_")) {
				tags.add(constantValue(field));
			}
		}
		tags.add("le");
		return tags;
	}

	private static boolean isPublicConstant(Field field) {
		return Modifier.isPublic(field.getModifiers()) && Modifier.isStatic(field.getModifiers())
				&& Modifier.isFinal(field.getModifiers()) && field.getType() == String.class;
	}

	private static String constantValue(Field field) {
		try {
			return (String) field.get(null);
		}
		catch (IllegalAccessException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static final class AlertExpr {

		private final String name;

		private String expr = "";

		AlertExpr(String name) {
			this.name = name;
		}

	}

}
