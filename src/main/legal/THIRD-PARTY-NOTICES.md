# Third-party notices and provenance

Easy Redis does not copy third-party source code into its production source tree as of M0. The artifacts below are resolved as Maven dependencies or build/test tools; their copyrights, license texts, and NOTICE files remain part of their upstream distributions.

## Direct runtime and optional integration dependencies

| Component | Upstream | License |
| --- | --- | --- |
| Lettuce 6.1.10.RELEASE | https://github.com/redis/lettuce | Apache License 2.0 |
| Netty 4.1.137.Final (managed explicitly to stay aligned with Lettuce) | https://github.com/netty/netty | Apache License 2.0 |
| Jackson 2.21.7 (Boot 2 compile baseline; Boot 3 uses its managed compatible version) | https://github.com/FasterXML/jackson | Apache License 2.0 |
| Fastjson2 2.0.58 | https://github.com/alibaba/fastjson2 | Apache License 2.0 |
| Kryo 5.6.2 | https://github.com/EsotericSoftware/kryo | BSD 3-Clause |
| Spring Boot 2.7.18 / 3.5.16 and Spring Framework | https://github.com/spring-projects/spring-boot | Apache License 2.0 |
| Apache Commons Pool 2 | https://commons.apache.org/proper/commons-pool/ | Apache License 2.0 |
| SLF4J API | https://github.com/qos-ch/slf4j | MIT License |

Netty, Project Reactor, Reactive Streams, Jackson datatype modules, and other transitive dependencies are recorded with exact versions in each release CycloneDX SBOM. Their licenses are not replaced by this summary.

## Build and test-only components

JUnit 5 (EPL 2.0), AssertJ (Apache 2.0), ArchUnit (Apache 2.0), Testcontainers (MIT), toxiproxy-java (MIT), Spring Java Format (Apache 2.0), Checkstyle (LGPL 2.1 or later), Revapi (Apache 2.0), CycloneDX Maven Plugin (Apache 2.0), Maven plugins (Apache 2.0), and AJV/AJV CLI/AJV Formats (MIT) are not Easy Redis runtime dependencies. Redis and Toxiproxy container images are test fixtures, not redistributed Easy Redis JAR content.

## Release verification

The authoritative machine-readable dependency inventory is `target/easy-redis-sbom.json`. Before a release, maintainers must inspect the SBOM, each direct dependency's upstream LICENSE/NOTICE, Trivy results, and any newly copied source or bundled resource. Adding a bundled dependency requires updating this file and the relevant artifact NOTICE; a dependency version change alone does not require changing the upstream attribution table unless its license or provenance changes.

License references: https://www.apache.org/licenses/LICENSE-2.0 , https://opensource.org/license/BSD-3-Clause , https://opensource.org/license/MIT , https://www.eclipse.org/legal/epl-2.0/ , https://www.gnu.org/licenses/old-licenses/lgpl-2.1.html .
