# easy-redis-example-migration

A Spring Boot 3 / Java 17 example of migrating a legacy Spring Data Redis raw `String` without a drop-in adapter. The application owns the conversion and writes a separate Easy Redis key using the starter's default Jackson envelope.

## Topology and safety

- `legacyRedisConnectionFactory` and `legacyStringRedisTemplate` are independently named Spring Data Lettuce beans. Boot's `RedisAutoConfiguration` and `RedisRepositoriesAutoConfiguration` are excluded so no default Spring Data client or repository infrastructure expects a conventional `redisTemplate` bean.
- The starter supplies `EasyRedisClient`; it has its own connection lifecycle and does not reuse the legacy `RedisConnectionFactory`.
- The demo reads the source raw value and `PTTL` through the legacy client. Application code converts the value, then Easy Redis writes a distinct target key. The legacy source is never rewritten or deleted.
- `PTTL=-2` (and an already expired zero TTL) fails before any target write, `PTTL=-1` uses Easy Redis's no-TTL `set`, and a positive `PTTL` is copied with `Duration.ofMillis(...)`.
- The demo verifies the target value and TTL, then rereads the legacy value and TTL as rollback evidence. `MigrationDemo.getLastResult()` exposes an immutable `MigrationResult` containing both keys, values, TTL observations, and rollback evidence.
- Every run uses a UUID under `easy-redis:example:migration:<run-id>:` and logs the complete result. The actual demo source has a five-minute TTL, inherited by the target, so both retained observation keys expire without broad cleanup. The IT deletes only those two example keys after collecting evidence.

This is a migration pattern, not a transparent serializer or compatibility adapter. A real cutover still needs application-specific conversion, dual-read/write decisions, reconciliation, rollback criteria, and production observability.

## Prerequisites

- JDK 17+
- Docker with the Redis test image available for the Failsafe IT
- For a manual run only, a standalone Redis endpoint (default `127.0.0.1:6379`)

Install this module and its reactor dependencies first, then run commands against this module only.

## Lazy tests (no Redis or Docker)

```bash
./mvnw -pl examples/migration -am -DskipTests install
./mvnw -pl examples/migration test
```

The two Surefire tests disable the demo. One also disables Easy Redis; the other verifies the lazy Easy Redis client and independently named legacy beans without connecting.

## Real standalone Redis integration test

```bash
./mvnw -pl examples/migration -am -DskipTests install
./mvnw -Pquality,docker-verify -pl examples/migration verify
```

The IT starts a real standalone Redis through `RedisTestEnvironment`, points both clients at that same endpoint, checks the migrated value and finite TTL, verifies the exact default Jackson v1 envelope as raw bytes through the legacy template, and confirms the rollback source remains unchanged. Docker discovery fails closed: unavailable Docker or a missing required image fails the IT rather than skipping it.

## Manual run

Start Redis, install dependencies, and run the demo:

```bash
./mvnw -pl examples/migration -am -DskipTests install
./mvnw -pl examples/migration spring-boot:run
```

For a non-default endpoint, set all three values so both clients use the same server:

```bash
export REDIS_NODES=127.0.0.1:6379
export LEGACY_REDIS_HOST=127.0.0.1
export LEGACY_REDIS_PORT=6379
./mvnw -pl examples/migration spring-boot:run
```

Use the logged keys to inspect the raw formats and remaining TTLs with `GET` and `PTTL`. To run without executing the migration, add `--example.migration.demo.enabled=false` to the application arguments.
