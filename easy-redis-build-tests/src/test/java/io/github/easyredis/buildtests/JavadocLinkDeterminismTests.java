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
package io.github.easyredis.buildtests;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JavadocLinkDeterminismTests {

	private static final Path ROOT = Paths.get("..").toAbsolutePath().normalize();

	private static final Pattern LINK_TAG = Pattern.compile("\\{@link\\s+([^{}]*?)}");

	private static final Pattern LABELED_REF = Pattern.compile("\\S+\\s+\\S[\\s\\S]*");

	/**
	 * A {@code {@link Type#member}} without an explicit label renders either
	 * {@code member} or {@code Type.member} depending on the surrounding context. JDK 17
	 * javadoc caches that first-rendered label for summary/index fragments, so reactor or
	 * module-order differences change javadoc.jar bytes (ER-542). Requiring explicit
	 * labels on every member link keeps javadoc output independent of build context.
	 */
	@Test
	void memberLinkTagsCarryExplicitLabels() throws IOException {
		List<Path> sourceFiles = new ArrayList<>();
		try (Stream<Path> modules = Files.list(ROOT)) {
			for (Path module : modules.filter(Files::isDirectory).collect(Collectors.toList())) {
				Path mainJava = module.resolve("src/main/java");
				if (Files.isDirectory(mainJava)) {
					try (Stream<Path> files = Files.walk(mainJava)) {
						sourceFiles.addAll(
								files.filter((path) -> path.toString().endsWith(".java")).collect(Collectors.toList()));
					}
				}
			}
		}
		assertThat(sourceFiles).isNotEmpty();

		List<String> violations = new ArrayList<>();
		int memberLinks = 0;
		for (Path source : sourceFiles) {
			String content = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
			Matcher matcher = LINK_TAG.matcher(content);
			while (matcher.find()) {
				String body = matcher.group(1).trim();
				if (body.contains("#")) {
					memberLinks++;
					if (!LABELED_REF.matcher(body).matches()) {
						violations.add(ROOT.relativize(source) + ": {@link " + body + "}");
					}
				}
			}
		}
		assertThat(memberLinks).as("scanned member {@link} count").isGreaterThan(300);
		assertThat(violations).as("Member {@link} tags must specify an explicit label for reproducible javadoc jars")
			.isEmpty();
	}

}
