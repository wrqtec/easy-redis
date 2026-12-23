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

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.jar.JarFile;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.assertj.core.api.Assertions.assertThat;

class PublishedArtifactContractTests {

	private static final Path ROOT = Paths.get("..").toAbsolutePath().normalize();

	private static final String EXPECTED_GROUP_ID = requiredProperty("easyredis.build.groupId");

	private static final String EXPECTED_OWNER = requiredProperty("easyredis.build.owner");

	/**
	 * Supported 2.x publications; mirrors config/release/published-modules.txt (ADR-29).
	 */
	private static final List<String> PUBLISHED_MODULES = java.util.Arrays.asList("easy-redis-bom", "easy-redis-core",
			"easy-redis-serializer-jackson", "easy-redis-serializer-fastjson2", "easy-redis-serializer-kryo",
			"easy-redis-autoconfigure-boot4", "easy-redis-spring-boot4-starter", "easy-redis-lock",
			"easy-redis-ratelimit", "easy-redis-idempotency", "easy-redis-bloom", "easy-redis-resilience4j",
			"easy-redis-cache", "easy-redis-monitor");

	/**
	 * ADR-29: frozen legacy, still built and covered by packaging contracts, never
	 * published.
	 */
	private static final List<String> LEGACY_MODULES = java.util.Arrays.asList("easy-redis-autoconfigure-boot2",
			"easy-redis-autoconfigure-boot3", "easy-redis-spring-boot2-starter", "easy-redis-spring-boot3-starter");

	private static final List<String> REPOSITORY_MODULES = Stream
		.concat(PUBLISHED_MODULES.stream(), LEGACY_MODULES.stream())
		.collect(Collectors.toList());

	@Test
	void bomManagesOnlyEasyRedisModules() throws Exception {
		DocumentBuilderFactory factory = newDocumentBuilderFactory();
		Document document = factory.newDocumentBuilder().parse(ROOT.resolve("easy-redis-bom/pom.xml").toFile());
		NodeList nodes = document.getElementsByTagName("dependency");
		// The BOM manages every published module except itself (ADR-29 scope).
		assertThat(nodes.getLength()).isEqualTo(PUBLISHED_MODULES.size() - 1);
		for (int index = 0; index < nodes.getLength(); index++) {
			Element dependency = (Element) nodes.item(index);
			assertThat(childText(dependency, "groupId")).isEqualTo(EXPECTED_GROUP_ID);
			String artifactId = childText(dependency, "artifactId");
			assertThat(artifactId).startsWith("easy-redis-");
			assertThat(PUBLISHED_MODULES).as("BOM entry " + artifactId).contains(artifactId);
		}
	}

	@Test
	void emptyJavadocMarkerCannotHideProductionSources() throws Exception {
		for (String module : REPOSITORY_MODULES) {
			if ("easy-redis-bom".equals(module)) {
				continue;
			}
			Path sources = ROOT.resolve(module).resolve("src/main/java");
			assertThat(sources).isDirectory();
			boolean hasImplementationSources;
			try (Stream<Path> paths = Files.walk(sources)) {
				hasImplementationSources = paths.filter((path) -> path.toString().endsWith(".java"))
					.anyMatch((path) -> !path.getFileName().toString().equals("package-info.java"));
			}
			Path marker = ROOT.resolve(module).resolve("src/main/javadoc/empty-api.marker");
			assertThat(Files.exists(marker)).as("empty Javadoc marker in " + module)
				.isEqualTo(!hasImplementationSources);
		}
	}

	@Test
	void starterProductionSourcesContainOnlyPackageDocumentation() throws Exception {
		for (String module : java.util.Arrays.asList("easy-redis-spring-boot2-starter",
				"easy-redis-spring-boot3-starter", "easy-redis-spring-boot4-starter")) {
			Path sources = ROOT.resolve(module).resolve("src/main/java");
			try (Stream<Path> paths = Files.walk(sources)) {
				List<Path> javaFiles = paths.filter((path) -> path.toString().endsWith(".java"))
					.collect(Collectors.toList());
				assertThat(javaFiles).isNotEmpty();
				assertThat(javaFiles).allMatch((path) -> path.getFileName().toString().equals("package-info.java"));
			}
		}
	}

	@Test
	void startersDoNotExposeTheMonitorTransitively() throws Exception {
		for (String module : java.util.Arrays.asList("easy-redis-spring-boot2-starter",
				"easy-redis-spring-boot3-starter", "easy-redis-spring-boot4-starter")) {
			Document document = newDocumentBuilderFactory().newDocumentBuilder()
				.parse(ROOT.resolve(module).resolve("pom.xml").toFile());
			NodeList dependencies = directProjectDependencies(document);
			for (int index = 0; index < dependencies.getLength(); index++) {
				assertThat(childText((Element) dependencies.item(index), "artifactId")).as(module)
					.isNotEqualTo("easy-redis-monitor");
			}
		}
	}

	@Test
	void publishedFlattenedPomsKeepRepositoryMetadata() throws Exception {
		int checked = 0;
		for (String module : REPOSITORY_MODULES) {
			Path pom = ROOT.resolve(module).resolve("target/flattened-pom.xml");
			if (!Files.exists(pom)) {
				continue;
			}
			DocumentBuilderFactory factory = newDocumentBuilderFactory();
			Document document = factory.newDocumentBuilder().parse(pom.toFile());
			Element project = document.getDocumentElement();
			assertThat(childText(project, "url")).as(module)
				.isEqualTo("https://github.com/" + EXPECTED_OWNER + "/easy-redis");
			assertThat(childText(project, "connection")).as(module)
				.isEqualTo("scm:git:https://github.com/" + EXPECTED_OWNER + "/easy-redis.git");
			assertThat(childText(project, "developerConnection")).as(module)
				.isEqualTo("scm:git:git@github.com:" + EXPECTED_OWNER + "/easy-redis.git");
			checked++;
		}
		assertThat(checked).as("flattened published POMs checked").isGreaterThanOrEqualTo(9);
	}

	@Test
	void publishedJarsContainLicenseAndNotice() throws Exception {
		int checked = 0;
		for (String module : REPOSITORY_MODULES) {
			if ("easy-redis-bom".equals(module)) {
				continue;
			}
			Path target = ROOT.resolve(module).resolve("target");
			if (!Files.exists(target)) {
				continue;
			}
			Path jarPath;
			try (Stream<Path> paths = Files.list(target)) {
				jarPath = paths.filter((path) -> {
					String name = path.getFileName().toString();
					return name.startsWith(module + "-") && name.endsWith(".jar") && !name.endsWith("-sources.jar")
							&& !name.endsWith("-javadoc.jar") && !name.endsWith("-tests.jar");
				}).findFirst().orElseThrow(() -> new AssertionError("Missing main JAR in " + module));
			}
			try (JarFile jar = new JarFile(jarPath.toFile())) {
				assertThat(jar.getEntry("META-INF/LICENSE")).as(module + " LICENSE").isNotNull();
				assertThat(jar.getEntry("META-INF/NOTICE")).as(module + " NOTICE").isNotNull();
				assertThat(jar.getEntry("META-INF/THIRD-PARTY-NOTICES.md")).as(module + " third-party notices")
					.isNotNull();
			}
			checked++;
		}
		assertThat(checked).as("published JARs checked").isGreaterThanOrEqualTo(8);
	}

	@Test
	void emptyJavadocJarsContainOnlyLegalFiles() throws Exception {
		int checked = 0;
		for (String module : REPOSITORY_MODULES) {
			if ("easy-redis-bom".equals(module)
					|| !Files.exists(ROOT.resolve(module).resolve("src/main/javadoc/empty-api.marker"))) {
				continue;
			}
			Path target = ROOT.resolve(module).resolve("target");
			if (!Files.exists(target)) {
				continue;
			}
			Path jarPath;
			try (Stream<Path> paths = Files.list(target)) {
				jarPath = paths.filter((path) -> path.getFileName().toString().endsWith("-javadoc.jar"))
					.findFirst()
					.orElseThrow(() -> new AssertionError("Missing empty Javadoc JAR in " + module));
			}
			try (JarFile jar = new JarFile(jarPath.toFile())) {
				assertThat(jar.getEntry("META-INF/LICENSE")).as(module + " Javadoc LICENSE").isNotNull();
				assertThat(jar.getEntry("META-INF/NOTICE")).as(module + " Javadoc NOTICE").isNotNull();
				assertThat(jar.getEntry("META-INF/THIRD-PARTY-NOTICES.md")).as(module + " Javadoc third-party")
					.isNotNull();
				assertThat(java.util.Collections.list(jar.entries()))
					.allMatch((entry) -> entry.isDirectory() || entry.getName().equals("META-INF/MANIFEST.MF")
							|| entry.getName().equals("META-INF/LICENSE") || entry.getName().equals("META-INF/NOTICE")
							|| entry.getName().equals("META-INF/THIRD-PARTY-NOTICES.md"));
			}
			checked++;
		}
		// The floor drops as modules gain implementations and delete their marker
		// (marker/impl consistency is enforced by
		// emptyJavadocMarkerCannotHideProductionSources);
		// this assertion only guards against the empty-javadoc packaging silently
		// vanishing.
		assertThat(checked).as("empty Javadoc JARs checked").isGreaterThanOrEqualTo(1);
	}

	@Test
	void packagedThirdPartyNoticesMatchRootDocument() throws Exception {
		assertThat(Files.readAllBytes(ROOT.resolve("src/main/legal/THIRD-PARTY-NOTICES.md")))
			.isEqualTo(Files.readAllBytes(ROOT.resolve("THIRD-PARTY-NOTICES.md")));
	}

	@Test
	void internalTestModulesAreNotListedInTheBom() throws Exception {
		String bom = new String(Files.readAllBytes(ROOT.resolve("easy-redis-bom/pom.xml")),
				java.nio.charset.StandardCharsets.UTF_8);
		assertThat(bom).doesNotContain("easy-redis-test-support", "easy-redis-build-tests");
	}

	@Test
	void legacyModulesAreFrozenAndNeverPublished() throws Exception {
		assertThat(Files.readAllLines(ROOT.resolve("config/release/published-modules.txt"))
			.stream()
			.map((line) -> line.replaceAll("#.*", "").trim())
			.filter((line) -> !line.isEmpty())
			.collect(Collectors.toList())).as("published-module list single source of truth")
			.isEqualTo(PUBLISHED_MODULES);
		String bom = new String(Files.readAllBytes(ROOT.resolve("easy-redis-bom/pom.xml")),
				java.nio.charset.StandardCharsets.UTF_8);
		for (String module : LEGACY_MODULES) {
			assertThat(bom).as("BOM must not manage frozen legacy " + module).doesNotContain(module);
			Document document = newDocumentBuilderFactory().newDocumentBuilder()
				.parse(ROOT.resolve(module).resolve("pom.xml").toFile());
			assertThat(childText(document.getDocumentElement(), "maven.deploy.skip")).as(module).isEqualTo("true");
		}
	}

	private static DocumentBuilderFactory newDocumentBuilderFactory() throws Exception {
		DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
		factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
		factory.setXIncludeAware(false);
		factory.setExpandEntityReferences(false);
		return factory;
	}

	private static NodeList directProjectDependencies(Document document) {
		Element project = document.getDocumentElement();
		NodeList containers = project.getElementsByTagName("dependencies");
		for (int index = 0; index < containers.getLength(); index++) {
			Element container = (Element) containers.item(index);
			if (container.getParentNode() == project) {
				return container.getElementsByTagName("dependency");
			}
		}
		throw new AssertionError("Missing direct project dependencies");
	}

	private static String requiredProperty(String name) {
		String value = System.getProperty(name);
		if (value == null || value.trim().isEmpty()) {
			throw new IllegalStateException("Missing build contract property: " + name);
		}
		return value;
	}

	private static String childText(Element element, String tag) {
		NodeList children = element.getElementsByTagName(tag);
		return children.item(0).getTextContent().trim();
	}

}
