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
package io.github.easyredis.core.serializer;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;

/**
 * Captures a generic target type at compile time, e.g. {@code new TypeRef<List<String>>()
 * { }}. Use it wherever an explicit target type is required and a plain {@link Class}
 * cannot express the generics.
 *
 * @param <T> the captured type
 * @author Easy Redis contributors
 */
public abstract class TypeRef<T> {

	private final Type type;

	protected TypeRef() {
		Type superClass = getClass().getGenericSuperclass();
		if (!(superClass instanceof ParameterizedType)) {
			throw new IllegalArgumentException("TypeRef must be created with an explicit type argument");
		}
		this.type = ((ParameterizedType) superClass).getActualTypeArguments()[0];
	}

	/**
	 * Return the captured type.
	 * @return the type
	 */
	public final Type getType() {
		return this.type;
	}

}
