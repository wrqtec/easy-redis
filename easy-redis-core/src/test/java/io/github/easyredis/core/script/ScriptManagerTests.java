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
package io.github.easyredis.core.script;

import org.junit.jupiter.api.Test;

import io.github.easyredis.core.exception.ScriptNotRegisteredException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link ScriptManager} and {@link LuaScript}.
 */
class ScriptManagerTests {

	@Test
	void digestMatchesTheRedisSha1Convention() {
		LuaScript script = LuaScript.of("get", "return redis.call('get', KEYS[1])");
		// golden digest: SHA-1 over the UTF-8 source bytes, exactly as Redis computes it
		assertThat(script.getSha1()).isEqualTo("4e6d8fc8bb01276962cce5371fa795a7763657ae");
	}

	@Test
	void blankNamesAndSourcesAreRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> LuaScript.of(" ", "return 1"));
		assertThatIllegalArgumentException().isThrownBy(() -> LuaScript.of("x", ""));
		assertThatIllegalArgumentException().isThrownBy(() -> LuaScript.of(null, "return 1"));
	}

	@Test
	void registerIsIdempotentForIdenticalSource() {
		ScriptManager manager = new ScriptManager("test");
		LuaScript script = LuaScript.of("a", "return 1");
		manager.register(script);
		manager.register(LuaScript.of("a", "return 1"));
		assertThat(manager.registeredScripts()).containsExactly("a");
		assertThat(manager.require("a").getSha1()).isEqualTo(script.getSha1());
	}

	@Test
	void reRegistrationWithDifferentSourceFailsFast() {
		ScriptManager manager = new ScriptManager("test");
		manager.register(LuaScript.of("a", "return 1"));
		assertThatIllegalStateException().isThrownBy(() -> manager.register(LuaScript.of("a", "return 2")))
			.withMessageContaining("already registered");
		// original registration survives the failed replace attempt
		assertThat(manager.require("a").getSource()).isEqualTo("return 1");
	}

	@Test
	void requireUnknownNameThrowsScriptNotRegistered() {
		ScriptManager manager = new ScriptManager("test");
		assertThatThrownBy(() -> manager.require("missing")).isInstanceOfSatisfying(ScriptNotRegisteredException.class,
				ex -> {
					assertThat(ex.getErrorCode().code()).isEqualTo("ER-CMD-013");
					assertThat(ex.getMessage()).contains("missing");
				});
		assertThat(manager.isRegistered("missing")).isFalse();
	}

	@Test
	void registeredScriptsIsAnImmutableSnapshot() {
		ScriptManager manager = new ScriptManager("test");
		manager.register(LuaScript.of("a", "return 1"));
		assertThatThrownBy(() -> manager.registeredScripts().add("b"))
			.isInstanceOf(UnsupportedOperationException.class);
	}

}
