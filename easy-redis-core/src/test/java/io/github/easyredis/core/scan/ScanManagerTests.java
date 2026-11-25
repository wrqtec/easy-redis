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
package io.github.easyredis.core.scan;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.codec.ByteArrayCodec;
import io.lettuce.core.protocol.CommandArgs;
import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.ScanCursorInvalidatedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for the composite scan cursor lifecycle.
 */
class ScanManagerTests {

	private static final String INSTANCE = "test";

	private static CompositeScanCursor twoNodeCursor(long epoch) {
		List<NodeCursor> nodes = new ArrayList<>();
		nodes.add(new NodeCursor("node-a", Arrays.asList(0, 5460)));
		nodes.add(new NodeCursor("node-b", Arrays.asList(5461, 10922)));
		return new CompositeScanCursor(epoch, nodes);
	}

	private static byte[] bytes(String value) {
		return value.getBytes(StandardCharsets.UTF_8);
	}

	private static KeyScanCursor<byte[]> batch(String nextCursor, String... keys) {
		List<byte[]> keyList = new ArrayList<>();
		for (String key : keys) {
			keyList.add(bytes(key));
		}
		KeyScanCursor<byte[]> cursor = new KeyScanCursor<byte[]>() {
			@Override
			public List<byte[]> getKeys() {
				return keyList;
			}
		};
		cursor.setCursor(nextCursor);
		cursor.setFinished("0".equals(nextCursor));
		return cursor;
	}

	@Test
	void scansAllMasterNodesSequentially() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			ScanSession.NodeBatchFetcher fetcher = (nodeId, cursor, args) -> {
				if ("node-a".equals(nodeId)) {
					return "0".equals(cursor) ? batch("7", "a1", "a2") : batch("0");
				}
				return batch("0", "b1");
			};
			ScanSession session = manager.open(twoNodeCursor(42L), fetcher);
			List<String> scanned = new ArrayList<>();
			while (session.hasNext()) {
				scanned.add(new String(session.next(), StandardCharsets.UTF_8));
			}
			assertThat(scanned).containsExactly("a1", "a2", "b1");
			assertThat(session.cursor().isExhausted()).isTrue();
			session.close();
			assertThat(manager.activeSessions()).isZero();
		}
	}

	@Test
	void emptyNodeBatchesStillTerminate() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			ScanSession session = manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> batch("0"));
			assertThat(session.hasNext()).isFalse();
			assertThatThrownBy(session::next).isInstanceOf(NoSuchElementException.class);
		}
	}

	@Test
	void cursorSnapshotCapturesProgressForResume() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			ScanSession session = manager.open(twoNodeCursor(9L), (nodeId, cursor, args) -> {
				if ("node-a".equals(nodeId) && "0".equals(cursor)) {
					return batch("5", "a1");
				}
				if ("node-a".equals(nodeId)) {
					return batch("0", "a2");
				}
				return batch("0", "b1");
			});
			assertThat(session.hasNext()).isTrue();
			assertThat(new String(session.next(), StandardCharsets.UTF_8)).isEqualTo("a1");
			CompositeScanCursor snapshot = session.cursor();
			assertThat(snapshot.getTopologyEpoch()).isEqualTo(9L);
			assertThat(snapshot.getNodes().get(0).getCursor()).isEqualTo("5");
			session.close();

			ScanSession resumed = manager.resume(snapshot, (nodeId, cursor, args) -> batch("0", "rest"));
			List<String> scanned = new ArrayList<>();
			while (resumed.hasNext()) {
				scanned.add(new String(resumed.next(), StandardCharsets.UTF_8));
			}
			assertThat(scanned).containsExactly("rest", "rest");
			resumed.close();
		}
	}

	@Test
	void idleExpiryInvalidatesTheCursor() throws InterruptedException {
		try (ScanManager manager = new ScanManager(INSTANCE, Duration.ofMillis(80), Duration.ofMinutes(1))) {
			ScanSession session = manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> batch("0", "k"));
			Thread.sleep(120);
			assertThatThrownBy(session::hasNext).isInstanceOfSatisfying(ScanCursorInvalidatedException.class,
					ex -> assertThat(ex.getMessage()).contains("idle"));
		}
	}

	@Test
	void absoluteExpiryInvalidatesTheCursor() throws InterruptedException {
		try (ScanManager manager = new ScanManager(INSTANCE, Duration.ofMillis(150), Duration.ofMillis(300))) {
			ScanSession session = manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> batch("5", "k"));
			ScanCursorInvalidatedException thrown = null;
			long deadline = System.currentTimeMillis() + 5000;
			while (System.currentTimeMillis() < deadline) {
				Thread.sleep(50);
				try {
					if (session.hasNext()) {
						session.next();
					}
				}
				catch (ScanCursorInvalidatedException ex) {
					thrown = ex;
					break;
				}
			}
			assertThat(thrown).isNotNull();
			assertThat(thrown.getMessage()).contains("absolute lifetime");
		}
	}

	@Test
	void topologyEpochChangeInvalidatesImmediately() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			ScanSession session = manager.open(twoNodeCursor(7L), (nodeId, cursor, args) -> batch("0", "k"));
			manager.invalidateEpoch(7L);
			assertThatThrownBy(session::hasNext).isInstanceOfSatisfying(ScanCursorInvalidatedException.class,
					ex -> assertThat(ex.getMessage()).contains("topology epoch 7 changed"));
		}
	}

	@Test
	void batchFailureInvalidatesInsteadOfSkipping() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			ScanSession session = manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> {
				throw new IllegalStateException("connection lost");
			});
			assertThatThrownBy(session::hasNext).isInstanceOfSatisfying(ScanCursorInvalidatedException.class, ex -> {
				assertThat(ex.getMessage()).contains("scan batch failed on node node-a", "IllegalStateException");
				assertThat(ex.getMessage()).doesNotContain("connection lost");
			});
			assertThatThrownBy(session::hasNext).isInstanceOf(ScanCursorInvalidatedException.class);
		}
	}

	@Test
	void managerCloseInvalidatesAllSessions() {
		ScanManager manager = new ScanManager(INSTANCE);
		ScanSession session = manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> batch("0", "k"));
		manager.close();
		assertThatThrownBy(session::hasNext).isInstanceOf(ScanCursorInvalidatedException.class);
		assertThatThrownBy(() -> manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> batch("0")))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void rejectsInvalidLifetimes() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScanManager(INSTANCE, Duration.ZERO, Duration.ofMinutes(1)));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScanManager(INSTANCE, Duration.ofSeconds(1), Duration.ofMillis(-1)));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScanManager(INSTANCE, Duration.ofMinutes(1), Duration.ofMinutes(1)));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScanManager(INSTANCE, Duration.ofMinutes(2), Duration.ofMinutes(1)));
	}

	@Test
	void remembersInvalidatedEpochsForResumeRejection() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			assertThat(manager.isEpochInvalidated(7L)).isFalse();
			manager.invalidateEpoch(7L);
			assertThat(manager.isEpochInvalidated(7L)).isTrue();
			assertThat(manager.isEpochInvalidated(8L)).isFalse();
		}
	}

	@Test
	void compositeCursorTracksExhaustionAndProgress() {
		CompositeScanCursor cursor = twoNodeCursor(3L);
		assertThat(cursor.isExhausted()).isFalse();
		assertThat(cursor.getCurrentNodeIndex()).isZero();
		cursor.getNodes().get(0).advance("0");
		assertThat(cursor.isExhausted()).isFalse();
		assertThat(cursor.getCurrentNodeIndex()).isOne();
		cursor.getNodes().get(1).advance("0");
		assertThat(cursor.isExhausted()).isTrue();
		assertThat(cursor.getCurrentNodeIndex()).isEqualTo(2);
	}

	@Test
	void fetchReceivesTheConfiguredScanArgs() {
		try (ScanManager manager = new ScanManager(INSTANCE)) {
			List<ScanArgs> seen = new ArrayList<>();
			ScanSession session = manager.open(twoNodeCursor(1L), (nodeId, cursor, args) -> {
				seen.add(args);
				return batch("0", "k");
			});
			assertThat(session.hasNext()).isTrue();
			assertThat(seen).hasSize(1);
			CommandArgs<byte[], byte[]> rendered = new CommandArgs<>(ByteArrayCodec.INSTANCE);
			seen.get(0).build(rendered);
			assertThat(rendered.toString()).contains("COUNT", "100");
		}
	}

}
