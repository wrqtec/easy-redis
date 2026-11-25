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
package io.github.easyredis.core.scope;

import java.util.function.Supplier;

/**
 * Admission helper for the public API surface (design §14, WorkScope lifecycle): when an
 * ambient {@link CommandContext} exists the call joins the current work untouched;
 * otherwise a short-lived root scope is opened for exactly this call and closed when it
 * returns. Component internals never open implicit long-lived scopes.
 *
 * @author Easy Redis contributors
 */
public final class WorkScopes {

	private WorkScopes() {
	}

	/**
	 * Execute the supplier under scope admission.
	 * @param manager the instance scope manager
	 * @param supplier the work to run
	 * @return the supplier result
	 * @param <T> the result type
	 */
	public static <T> T execute(WorkScopeManager manager, Supplier<T> supplier) {
		if (CommandContext.current() != null) {
			return supplier.get();
		}
		EasyRedisWorkScope scope = manager.openScope();
		try {
			WorkToken token = scope.capture();
			try {
				return token.call(supplier::get);
			}
			catch (RuntimeException | Error ex) {
				throw ex;
			}
			catch (Exception ex) {
				// Callable forces a checked branch; Supplier never raises one
				throw new IllegalStateException("unexpected checked exception", ex);
			}
		}
		finally {
			scope.close();
		}
	}

	/**
	 * Runnable variant of {@link #execute(WorkScopeManager, Supplier)}.
	 * @param manager the instance scope manager
	 * @param runnable the work to run
	 */
	public static void execute(WorkScopeManager manager, Runnable runnable) {
		execute(manager, () -> {
			runnable.run();
			return null;
		});
	}

}
