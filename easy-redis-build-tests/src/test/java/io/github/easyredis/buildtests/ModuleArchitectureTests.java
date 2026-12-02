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

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

class ModuleArchitectureTests {

    private static final Path ROOT = Paths.get("..").toAbsolutePath().normalize();

    private static final List<String> JAVA8_MODULES = Arrays.asList("easy-redis-core", "easy-redis-serializer-jackson",
        "easy-redis-serializer-fastjson2", "easy-redis-serializer-kryo", "easy-redis-lock", "easy-redis-ratelimit",
        "easy-redis-resilience4j", "easy-redis-cache", "easy-redis-monitor", "easy-redis-autoconfigure-boot2",
        "easy-redis-spring-boot2-starter");

    @Test
    void publishedLibrariesDoNotDependOnWiringStartersOrExamples() {
        JavaClasses classes = importPublishedModules();
        assertThat(classes).isNotEmpty();

        ArchRule rule = noClasses().that()
            .resideInAnyPackage("io.github.easyredis.core..", "io.github.easyredis.serializer..",
                "io.github.easyredis.lock..", "io.github.easyredis.ratelimit..", "io.github.easyredis.resilience4j..",
                "io.github.easyredis.cache..", "io.github.easyredis.monitor..")
            .should()
            .dependOnClassesThat()
            .resideInAnyPackage("io.github.easyredis.autoconfigure..", "io.github.easyredis.starter..",
                "io.github.easyredis.example..");
        rule.check(classes);
    }

    @Test
    void architectureEngineDetectsAnIntentionalViolation() {
        JavaClasses fixtures = new ClassFileImporter().importClasses(CoreFixture.class, WiringFixture.class);
        ArchRule rule = noClasses().that()
            .haveSimpleName("CoreFixture")
            .should()
            .dependOnClassesThat()
            .haveSimpleName("WiringFixture");

        EvaluationResult result = rule.evaluate(fixtures);
        assertThat(result.hasViolation()).as("negative architecture fixture must fail").isTrue();
    }

    @Test
    void java8ModulesHaveClassFileVersion52() throws IOException {
        for (String module : JAVA8_MODULES) {
            Path packageInfo = findPackageInfo(module);
            assertThat(classFileMajorVersion(packageInfo)).as(module).isEqualTo(52);
        }
    }

    @Test
    void boot3ModulesHaveClassFileVersion61WhenBuilt() throws IOException {
        for (String module : Arrays.asList("easy-redis-autoconfigure-boot3", "easy-redis-spring-boot3-starter")) {
            Path classes = ROOT.resolve(module).resolve("target/classes");
            if (Files.exists(classes)) {
                assertThat(classFileMajorVersion(findPackageInfo(module))).as(module).isEqualTo(61);
            }
        }
    }

    private static JavaClasses importPublishedModules() {
        List<Path> paths = new ArrayList<>();
        for (String module : JAVA8_MODULES) {
            paths.add(ROOT.resolve(module).resolve("target/classes"));
        }
        for (String module : Arrays.asList("easy-redis-autoconfigure-boot3", "easy-redis-spring-boot3-starter")) {
            Path path = ROOT.resolve(module).resolve("target/classes");
            if (Files.exists(path)) {
                paths.add(path);
            }
        }
        return new ClassFileImporter().importPaths(paths);
    }

    private static Path findPackageInfo(String module) throws IOException {
        Path classes = ROOT.resolve(module).resolve("target/classes");
        try (java.util.stream.Stream<Path> paths = Files.walk(classes)) {
            return paths.filter((path) -> path.getFileName().toString().equals("package-info.class"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing package-info.class in " + module));
        }
    }

    private static int classFileMajorVersion(Path classFile) throws IOException {
        try (InputStream input = Files.newInputStream(classFile); DataInputStream data = new DataInputStream(input)) {
            assertThat(data.readInt()).isEqualTo(0xCAFEBABE);
            data.readUnsignedShort();
            return data.readUnsignedShort();
        }
    }

    static class CoreFixture {

        private WiringFixture wiring;

    }

    static class WiringFixture {

    }

}
