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
package io.github.easyredis.autoconfigure.boot4;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Qualifier that scopes an SPI bean to a single named redis instance. Beans without this
 * qualifier are global candidates for every instance; beans carrying it are candidates
 * only for the named instance. Resolution order per instance is: instance-qualified bean,
 * then global user bean, then the built-in default (see core {@code InstanceSpi}). An
 * unknown instance name fails startup with {@code ER-CFG-009}.
 *
 * @author Easy Redis contributors
 */
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.METHOD, ElementType.TYPE })
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Inherited
@Qualifier
public @interface EasyRedisInstance {

	/**
	 * The logical redis instance name this bean applies to.
	 * @return the instance name
	 */
	String value();

}
