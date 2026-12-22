#!/usr/bin/env node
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
'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

function assert(condition, message) {
	if (!condition) {
		throw new Error(message);
	}
}

function readJson(file, description) {
	let value;
	try {
		value = JSON.parse(fs.readFileSync(file, 'utf8'));
	}
	catch (error) {
		throw new Error(`Cannot read ${description} ${file}: ${error.message}`);
	}
	assert(value && typeof value === 'object' && !Array.isArray(value), `${description} must be a JSON object`);
	return value;
}

function parseExpression(source) {
	assert(typeof source === 'string' && source.trim().length > 0, 'license expression is empty');
	const tokens = source.match(/[A-Za-z0-9.+-]+|\(|\)|\s+|./g);
	assert(tokens && tokens.join('') === source, `invalid license expression: ${source}`);
	let index = 0;
	function peek() {
		while (index < tokens.length && /^\s+$/.test(tokens[index])) {
			index++;
		}
		return tokens[index];
	}
	function consume(expected) {
		const token = peek();
		assert(token === expected, `expected ${expected} in license expression: ${source}`);
		index++;
		return token;
	}
	function primary() {
		const token = peek();
		assert(token, `unexpected end of license expression: ${source}`);
		if (token === '(') {
			index++;
			const value = disjunction();
			consume(')');
			return value;
		}
		assert(/^[A-Za-z0-9.+-]+$/.test(token) && !['AND', 'OR', 'WITH'].includes(token),
			`invalid license identifier ${token} in: ${source}`);
		index++;
		return { type: 'license', id: token };
	}
	function exception() {
		let value = primary();
		if (peek() === 'WITH') {
			index++;
			const id = peek();
			assert(id && /^[A-Za-z0-9.-]+$/.test(id) && !['AND', 'OR', 'WITH'].includes(id),
				`invalid exception in license expression: ${source}`);
			index++;
			value = { type: 'with', license: value, exception: id };
		}
		return value;
	}
	function conjunction() {
		let value = exception();
		while (peek() === 'AND') {
			index++;
			value = { type: 'and', left: value, right: exception() };
		}
		return value;
	}
	function disjunction() {
		let value = conjunction();
		while (peek() === 'OR') {
			index++;
			value = { type: 'or', left: value, right: conjunction() };
		}
		return value;
	}
	const result = disjunction();
	assert(peek() === undefined, `unexpected token ${peek()} in license expression: ${source}`);
	return result;
}

function evaluate(node, policy) {
	if (node.type === 'license') {
		return policy.allowedLicenses.has(node.id);
	}
	if (node.type === 'with') {
		return node.license.type === 'license' &&
			policy.allowedExceptions.get(node.exception)?.has(node.license.id) === true;
	}
	if (node.type === 'and') {
		return evaluate(node.left, policy) && evaluate(node.right, policy);
	}
	return evaluate(node.left, policy) || evaluate(node.right, policy);
}

function loadPolicy(file) {
	const value = readJson(file, 'license policy');
	assert(value.schemaVersion === 1, 'unsupported license policy schemaVersion');
	assert(Array.isArray(value.allowedLicenses) && value.allowedLicenses.length > 0 &&
		value.allowedLicenses.every((id) => typeof id === 'string' && /^[A-Za-z0-9.+-]+$/.test(id)),
		'license policy allowedLicenses must contain non-empty SPDX identifiers');
	assert(value.allowedExceptions && typeof value.allowedExceptions === 'object' &&
		!Array.isArray(value.allowedExceptions) && Object.entries(value.allowedExceptions).every(
			([id, licenses]) => /^[A-Za-z0-9.-]+$/.test(id) && Array.isArray(licenses) &&
			licenses.length > 0 && licenses.every((license) => typeof license === 'string' &&
			/^[A-Za-z0-9.+-]+$/.test(license))),
		'license policy allowedExceptions must map exception identifiers to allowed license identifiers');
	assert(new Set(value.allowedLicenses).size === value.allowedLicenses.length,
		'license policy contains duplicate allowed licenses');
	return {
		allowedLicenses: new Set(value.allowedLicenses),
		allowedExceptions: new Map(Object.entries(value.allowedExceptions).map(
			([id, licenses]) => [id, new Set(licenses)]))
	};
}

function inspectChoice(choice, policy) {
	if (!choice || typeof choice !== 'object' || Array.isArray(choice)) {
		return { text: '<invalid license choice>', allowed: false, error: 'license choice must be an object' };
	}
	let text;
	if (typeof choice.expression === 'string') {
		text = choice.expression;
	}
	else if (choice.license && typeof choice.license.id === 'string') {
		text = choice.license.id;
	}
	else if (choice.license && typeof choice.license.name === 'string') {
		text = choice.license.name;
		return { text, allowed: false, error: 'non-SPDX license name is not an allowlist identifier' };
	}
	else {
		return { text: '<missing license>', allowed: false, error: 'license id or expression is required' };
	}
	try {
		return { text, allowed: evaluate(parseExpression(text), policy), error: null };
	}
	catch (error) {
		return { text, allowed: false, error: error.message };
	}
}

function inspectComponent(component, policy) {
	const coordinate = [component.group, component.name, component.version].every(
		(value) => typeof value === 'string' && value.length > 0);
	assert(coordinate, 'every SBOM component must have non-empty group, name and version');
	const choices = Array.isArray(component.licenses) ? component.licenses : [];
	const alternatives = choices.map((choice) => inspectChoice(choice, policy));
	const selected = alternatives.find((choice) => choice.allowed);
	return {
		bomRef: typeof component['bom-ref'] === 'string' ? component['bom-ref'] : null,
		group: component.group,
		name: component.name,
		version: component.version,
		status: selected ? 'PASS' : 'FAIL',
		selectedLicense: selected ? selected.text : null,
		alternatives,
		errors: alternatives.filter((choice) => !choice.allowed)
			.map((choice) => `${choice.text}: ${choice.error || 'not in allowlist'}`)
	};
}

function sha256(file) {
	return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}

function main(argv) {
	assert(argv.length === 3,
		'usage: verify-licenses.js <aggregate-sbom.json> <allowlist.json> <report.json>');
	const [sbomFile, policyFile, reportFile] = argv;
	fs.rmSync(reportFile, { force: true });
	const bom = readJson(sbomFile, 'aggregate SBOM');
	const policy = loadPolicy(policyFile);
	assert(bom.bomFormat === 'CycloneDX' && bom.specVersion === '1.6', 'expected a CycloneDX 1.6 SBOM');
	assert(bom.metadata && bom.metadata.component, 'SBOM metadata.component is missing');
	assert(Array.isArray(bom.components) && bom.components.length > 0, 'SBOM components must be non-empty');
	const results = [bom.metadata.component, ...bom.components].map(
		(component) => inspectComponent(component, policy));
	const failed = results.filter((result) => result.status === 'FAIL');
	const report = {
		schemaVersion: 1,
		status: failed.length === 0 ? 'PASS' : 'FAIL',
		sbom: { file: path.basename(sbomFile), sha256: sha256(sbomFile) },
		policy: { file: path.basename(policyFile), sha256: sha256(policyFile) },
		summary: { components: results.length, passed: results.length - failed.length, failed: failed.length },
		results
	};
	fs.mkdirSync(path.dirname(reportFile), { recursive: true });
	fs.writeFileSync(reportFile, `${JSON.stringify(report, null, 2)}\n`);
	for (const result of failed) {
		console.error(`FAIL ${result.group}:${result.name}:${result.version}: ${result.errors.join('; ')}`);
	}
	console.log(`${report.status} license policy: ${report.summary.passed}/${results.length} components; report ${reportFile}`);
	if (failed.length > 0) {
		process.exitCode = 1;
	}
}

try {
	main(process.argv.slice(2));
}
catch (error) {
	console.error(`License verification error: ${error.message}`);
	process.exitCode = 1;
}
