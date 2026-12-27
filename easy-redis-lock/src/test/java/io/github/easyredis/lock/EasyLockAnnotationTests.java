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

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Metadata and default-SPI tests for the pure-Java {@code @EasyLock} annotation API
 * (ER-204). The annotation lives in the lock module without any Spring dependency.
 *
 * @author Easy Redis contributors
 */
class EasyLockAnnotationTests {

	@Test
	void annotationIsRuntimeRetainedOnMethodsOnly() {
		assertThat(EasyLock.class.getAnnotation(Retention.class).value()).isEqualTo(RetentionPolicy.RUNTIME);
		assertThat(EasyLock.class.getAnnotation(java.lang.annotation.Target.class).value())
			.containsExactly(java.lang.annotation.ElementType.METHOD);
	}

	@Test
	void defaultsMatchTheUnifiedAnnotationContract() throws Exception {
		EasyLock annotation = locked("defaults");
		assertThat(annotation.key()).isEqualTo("#id");
		assertThat(annotation.waitTime()).isEqualTo("3s");
		assertThat(annotation.leaseTime()).isEmpty();
		assertThat(annotation.instance()).isEmpty();
		assertThat(annotation.fencing()).isFalse();
		assertThat(annotation.failurePolicy()).isEqualTo(LockFailurePolicy.FAIL_CLOSED);
	}

	@Test
	void customizedAttributesAreExposed() throws Exception {
		EasyLock annotation = locked("customized");
		assertThat(annotation.key()).isEqualTo("'order:' + #p0");
		assertThat(annotation.waitTime()).isEqualTo("500ms");
		assertThat(annotation.leaseTime()).isEqualTo("10s");
		assertThat(annotation.instance()).isEqualTo("session");
		assertThat(annotation.fencing()).isTrue();
		assertThat(annotation.failurePolicy()).isEqualTo(LockFailurePolicy.FAIL_OPEN);
	}

	@Test
	void lockModuleHasNoSpringDependency() {
		for (Class<?> type : new Class<?>[] { EasyLock.class, LockFailureHandler.class, LockFailureContext.class,
				LockFailurePolicy.class, LockDurations.class }) {
			for (Annotation annotation : type.getAnnotations()) {
				assertThat(annotation.annotationType().getPackage().getName()).doesNotStartWith("org.springframework");
			}
			assertThat(type.getProtectionDomain().getCodeSource().getLocation().toString()).doesNotContain("spring");
		}
	}

	@Test
	void defaultFailureHandlerThrowsLockNotAcquiredCarryingTheLockName() throws Exception {
		LockFailureHandler handler = LockFailureHandler.throwing();
		LockFailureContext context = new LockFailureContext("default", "order:42", lockedMethod("defaults"),
				new Object[] { "42" }, this);
		assertThatThrownBy(() -> handler.handle(context)).isInstanceOfSatisfying(LockNotAcquiredException.class,
				(ex) -> {
					assertThat(ex.getLockName()).isEqualTo("order:42");
					assertThat(ex.getErrorCode()).isEqualTo(LockErrorCode.LOCK_NOT_ACQUIRED);
				});
	}

	@Test
	void failureContextIsImmutableAndCopiesArguments() throws Exception {
		Object[] arguments = { "42" };
		LockFailureContext context = new LockFailureContext("session", "lock:a", lockedMethod("customized"), arguments,
				this);
		arguments[0] = "mutated";
		assertThat(context.getArguments()[0]).isEqualTo("42");
		Object[] exposed = context.getArguments();
		exposed[0] = "again";
		assertThat(context.getArguments()[0]).isEqualTo("42");
		assertThat(context.getInstanceName()).isEqualTo("session");
		assertThat(context.getLockName()).isEqualTo("lock:a");
		assertThat(context.getTarget()).isSameAs(this);
		assertThat(context.toString()).contains("session").contains("lock:a");
	}

	@Test
	void failureContextRejectsNullComponents() throws Exception {
		Method method = lockedMethod("defaults");
		assertThatThrownBy(() -> new LockFailureContext(null, "k", method, new Object[0], this))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new LockFailureContext("i", null, method, new Object[0], this))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new LockFailureContext("i", "k", null, new Object[0], this))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new LockFailureContext("i", "k", method, null, this))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new LockFailureContext("i", "k", method, new Object[0], null))
			.isInstanceOf(IllegalArgumentException.class);
	}

	private static EasyLock locked(String methodName) throws Exception {
		return lockedMethod(methodName).getAnnotation(EasyLock.class);
	}

	private static Method lockedMethod(String methodName) throws Exception {
		for (Method method : AnnotatedService.class.getDeclaredMethods()) {
			if (method.getName().equals(methodName)) {
				return method;
			}
		}
		throw new NoSuchMethodException(methodName);
	}

	/**
	 * Annotated fixture.
	 */
	@SuppressWarnings("unused")
	static final class AnnotatedService {

		@EasyLock(key = "#id")
		void defaults(String id) {
		}

		@EasyLock(key = "'order:' + #p0", waitTime = "500ms", leaseTime = "10s", instance = "session", fencing = true,
				failurePolicy = LockFailurePolicy.FAIL_OPEN)
		void customized(String id) {
		}

	}

}
