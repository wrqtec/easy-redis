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
package io.github.easyredis.lock;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import io.github.easyredis.core.ops.ScriptOps;
import io.github.easyredis.core.script.LuaScript;

/**
 * Deterministic {@link ScriptOps} stubs for lock tests: every script invocation is routed
 * by script name to a {@link ScriptHandler}. No Redis and no I/O is involved, so tests
 * control each reply precisely (success, definitive failure, injected timeout).
 */
final class ScriptStubs {

	private ScriptStubs() {
	}

	/**
	 * Handler of one named script.
	 */
	interface ScriptHandler {

		/**
		 * Compute the raw single-bulk reply.
		 * @param keys the logical keys
		 * @param args the arguments
		 * @return the raw reply bytes, or {@code null} for a nil reply
		 */
		byte[] execute(List<String> keys, List<Object> args);

	}

	/**
	 * Recording stub keyed by script name; unregistered names throw, mirroring the core
	 * registry contract.
	 */
	static final class StubScriptOps implements ScriptOps {

		private final ConcurrentMap<String, ScriptHandler> handlers = new ConcurrentHashMap<>();

		private final ConcurrentMap<String, LuaScript> scripts = new ConcurrentHashMap<>();

		private final AtomicLong invocations = new AtomicLong();

		void on(String scriptName, ScriptHandler handler) {
			this.handlers.put(scriptName, handler);
		}

		long invocations() {
			return this.invocations.get();
		}

		@Override
		public void register(LuaScript script) {
			this.scripts.put(script.getName(), script);
		}

		@Override
		public <T> T execute(String name, List<String> keys, List<Object> args, Class<T> resultType) {
			this.invocations.incrementAndGet();
			ScriptHandler handler = this.handlers.get(name);
			if (handler == null) {
				throw new IllegalStateException("no stub handler registered for script " + name);
			}
			byte[] raw = handler.execute(keys, args);
			if (raw == null) {
				return null;
			}
			if (resultType == String.class) {
				return resultType.cast(new String(raw, StandardCharsets.UTF_8));
			}
			throw new IllegalArgumentException("unsupported result type " + resultType);
		}

		@Override
		public byte[] executeRaw(String name, List<String> keys, List<Object> args) {
			this.invocations.incrementAndGet();
			ScriptHandler handler = this.handlers.get(name);
			if (handler == null) {
				throw new IllegalStateException("no stub handler registered for script " + name);
			}
			return handler.execute(keys, args);
		}

		@Override
		public <T> T eval(String source, List<String> keys, List<Object> args, Class<T> resultType) {
			throw new UnsupportedOperationException("arbitrary eval is disabled");
		}

		@Override
		public boolean isRegistered(String name) {
			return this.scripts.containsKey(name);
		}

	}

	/**
	 * Convenience handler factory from a lambda returning the reply string.
	 * @param fn the reply function
	 * @return the handler
	 */
	static ScriptHandler reply(Function<List<Object>, String> fn) {
		return (keys, args) -> {
			String value = fn.apply(args);
			return (value != null) ? value.getBytes(StandardCharsets.UTF_8) : null;
		};
	}

	/**
	 * Dynamic proxy based stub of an interface, for rarely used core types.
	 * @param type the interface
	 * @param handler the invocation handler
	 * @param <T> the interface type
	 * @return the proxy
	 */
	@SuppressWarnings("unchecked")
	static <T> T proxy(Class<T> type, InvocationHandler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler);
	}

	/**
	 * Invocation handler from a method dispatch function.
	 */
	abstract static class Dispatch implements InvocationHandler {

		@Override
		public Object invoke(Object proxy, Method method, Object[] args) {
			if (method.getDeclaringClass() == Object.class) {
				throw new UnsupportedOperationException(method.getName());
			}
			return doInvoke(method, args);
		}

		abstract Object doInvoke(Method method, Object[] args);

	}

}
