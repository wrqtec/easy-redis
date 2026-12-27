package consumer;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.aot.generate.ClassNameGenerator;
import org.springframework.aot.generate.DefaultGenerationContext;
import org.springframework.aot.generate.FileSystemGeneratedFiles;
import org.springframework.aot.generate.GeneratedFiles;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.aot.ApplicationContextAotGenerator;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.javapoet.ClassName;

import static org.assertj.core.api.Assertions.assertThat;

/** Verifies the published auto-configuration entry through the complete AOT lifecycle. */
class Boot3ConsumerAotTests {

    @TempDir
    Path temporaryDirectory;

    @Test
    void generatedContextRefreshesWithTheDeclaredClientTopology() throws Exception {
        Path sources = Files.createDirectories(this.temporaryDirectory.resolve("sources"));
        Path resources = Files.createDirectories(this.temporaryDirectory.resolve("resources"));
        Path classes = Files.createDirectories(this.temporaryDirectory.resolve("classes"));
        GenericApplicationContext buildContext = new GenericApplicationContext();
        ClassName initializerClass;
        try {
            TestPropertyValues.of(Boot3AotRuntimeVerifier.PROPERTIES).applyTo(buildContext);
            new AnnotatedBeanDefinitionReader(buildContext).register(Boot3Consumer.class,
                    ObservationConfiguration.class);
            DefaultGenerationContext generationContext = new DefaultGenerationContext(
                    new ClassNameGenerator(ClassName.get("consumer", "Boot3ConsumerAot")),
                    new FileSystemGeneratedFiles(kind -> generatedDirectory(kind, sources, resources, classes)));
            initializerClass = new ApplicationContextAotGenerator().processAheadOfTime(buildContext, generationContext);
            generationContext.writeGeneratedContent();
        }
        finally {
            buildContext.close();
        }

        compile(sources, classes);
        Path runtimeLog = runGeneratedContext(initializerClass, resources, classes);
        preserveEvidence(sources, resources, classes, runtimeLog);
    }

    private static Path generatedDirectory(GeneratedFiles.Kind kind, Path sources, Path resources, Path classes) {
        return switch (kind) {
            case SOURCE -> sources;
            case RESOURCE -> resources;
            case CLASS -> classes;
        };
    }

    private static void compile(Path sources, Path classes) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertThat(compiler).as("JDK compiler").isNotNull();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, null);
                Stream<Path> paths = Files.walk(sources)) {
            List<File> sourceFiles = paths.filter(path -> path.toString().endsWith(".java"))
                    .map(Path::toFile)
                    .toList();
            assertThat(sourceFiles).as("generated Java sources").isNotEmpty();
            Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromFiles(sourceFiles);
            List<String> options = List.of("-classpath", testClasspath(), "-d", classes.toString());
            boolean compiled = compiler.getTask(null, fileManager, diagnostics, options, null, units).call();
            assertThat(compiled).withFailMessage("Generated sources did not compile: %s", diagnostics.getDiagnostics())
                    .isTrue();
        }
    }

    private Path runGeneratedContext(ClassName initializerClass, Path resources, Path classes) throws Exception {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", executable);
        Path runtimeLog = this.temporaryDirectory.resolve("aot-runtime.log");
        String classpath = String.join(File.pathSeparator, classes.toString(), resources.toString(), testClasspath());
        Process process = new ProcessBuilder(java.toString(), "-cp", classpath,
                Boot3AotRuntimeVerifier.class.getName(), initializerClass.canonicalName())
                .redirectErrorStream(true)
                .redirectOutput(runtimeLog.toFile())
                .start();
        boolean completed = process.waitFor(60, TimeUnit.SECONDS);
        if (!completed) {
            process.destroyForcibly();
        }
        String output = Files.readString(runtimeLog);
        assertThat(completed).withFailMessage("AOT runtime did not finish: %s", output).isTrue();
        assertThat(process.exitValue()).withFailMessage("AOT runtime failed: %s", output).isZero();
        assertThat(output).contains("AOT_RUNTIME_PASS");
        return runtimeLog;
    }

    private static void preserveEvidence(Path sources, Path resources, Path classes, Path runtimeLog)
            throws IOException {
        Path root = Path.of(System.getProperty("aot.verification.directory", "target/aot-verification"));
        Path evidence = root.resolve(UUID.randomUUID().toString());
        copyTree(sources, evidence.resolve("sources"));
        copyTree(resources, evidence.resolve("resources"));
        copyTree(classes, evidence.resolve("classes"));
        Files.copy(runtimeLog, evidence.resolve("aot-runtime.log"));
        System.out.println("AOT verification artifacts: " + evidence.toAbsolutePath());
    }

    private static void copyTree(Path source, Path target) throws IOException {
        try (Stream<Path> paths = Files.walk(source)) {
            for (Path path : paths.toList()) {
                Path destination = target.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(destination);
                }
                else {
                    Files.createDirectories(destination.getParent());
                    Files.copy(path, destination);
                }
            }
        }
    }

    private static String testClasspath() {
        return System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
    }

}
