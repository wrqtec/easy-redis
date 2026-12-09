#!/usr/bin/env node
/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
'use strict';

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

const root = path.resolve(__dirname, '..');
const dashboardPath = path.join(root, 'deploy', 'grafana', 'easy-redis-dashboard.json');
const alertsPath = path.join(root, 'deploy', 'prometheus', 'easy-redis-alerts.yml');
const alertTestsPath = path.join(root, 'deploy', 'prometheus', 'easy-redis-alerts.tests.yml');
const catalogPath = path.join(root, 'docs', 'meter-catalog.md');

function assert(condition, message) {
	if (!condition) {
		throw new Error(message);
	}
}

function read(file) {
	return fs.readFileSync(file, 'utf8');
}

function loadCatalog() {
	const catalog = read(catalogPath);
	assert(catalog.includes('**目录版本：v5**'), 'meter catalog is not v5');
	const metrics = new Map();
	const rowPattern = /^\| `(easyredis(?:\.[a-z0-9]+)+)`(?:（v\d+ 新增）)? \| (Timer|Counter|FunctionCounter|Gauge) \| ([^|]+?)\s*\|/gm;
	for (const match of catalog.matchAll(rowPattern)) {
		const [, logicalName, type, labelCell] = match;
		const labels = new Set([...labelCell.matchAll(/`([^`]+)`/g)].map((label) => label[1]));
		const exported = [];
		if (type === 'Timer') {
			for (const suffix of ['_seconds_bucket', '_seconds_count', '_seconds_sum']) {
				exported.push(logicalName.replaceAll('.', '_') + suffix);
			}
		} else {
			exported.push(logicalName.replaceAll('.', '_') + (type === 'Counter' || type === 'FunctionCounter' ? '_total' : ''));
		}
		for (const name of exported) {
			const exportedLabels = new Set(labels);
			if (name.endsWith('_seconds_bucket')) {
				exportedLabels.add('le');
			}
			metrics.set(name, { logicalName, type, labels: exportedLabels });
		}
	}
	assert(metrics.size === 28, `expected 28 exported v5 metrics, found ${metrics.size}`);
	return metrics;
}

function collectPanelExpressions(dashboard) {
	const expressions = [];
	for (const panel of dashboard.panels || []) {
		for (const target of panel.targets || []) {
			if (typeof target.expr === 'string') {
				expressions.push({ source: `panel ${panel.id} (${panel.title}) target ${target.refId}`, expr: target.expr });
			}
		}
	}
	return expressions;
}

function loadOptionalYaml(text) {
	try {
		const yaml = require('js-yaml');
		return { value: yaml.load(text), parser: 'js-yaml' };
	} catch (error) {
		if (error.code !== 'MODULE_NOT_FOUND') {
			throw error;
		}
	}
	try {
		const yaml = require('yaml');
		return { value: yaml.parse(text), parser: 'yaml' };
	} catch (error) {
		if (error.code !== 'MODULE_NOT_FOUND') {
			throw error;
		}
	}
	return null;
}

function duration(value, field, rule) {
	assert(/^(?:0m|[1-9]\d*(?:ms|[smhdwy]))$/.test(value), `${rule}: invalid ${field} duration ${value}`);
}

function readAlertsWithoutDependency(text) {
	const lines = text.split(/\r?\n/);
	const starts = [];
	lines.forEach((line, index) => {
		const match = line.match(/^\s*- alert:\s*([A-Za-z_][A-Za-z0-9_]*)\s*$/);
		if (match) {
			starts.push({ index, name: match[1] });
		}
	});
	const rules = starts.map((start, position) => {
		const end = position + 1 < starts.length ? starts[position + 1].index : lines.length;
		const block = lines.slice(start.index, end);
		const exprIndex = block.findIndex((line) => /^\s+expr:/.test(line));
		assert(exprIndex >= 0, `${start.name}: missing expr`);
		const inline = block[exprIndex].match(/^\s+expr:\s*([^|>\s].*)$/);
		let expr;
		if (inline) {
			expr = inline[1].trim();
		} else {
			assert(/^\s+expr:\s*\|-?\s*$/.test(block[exprIndex]), `${start.name}: unsupported expr YAML style`);
			const body = [];
			for (let i = exprIndex + 1; i < block.length; i += 1) {
				if (block[i].trim() && !/^\s{10,}/.test(block[i])) {
					break;
				}
				body.push(block[i].slice(10));
			}
			expr = body.join('\n').trim();
		}
		const field = (name) => {
			const match = block.join('\n').match(new RegExp(`^\\s+${name}:\\s*(.+?)\\s*$`, 'm'));
			return match && match[1].replace(/^"(.*)"$/, '$1');
		};
		return {
			alert: start.name,
			expr,
			for: field('for'),
			labels: { severity: field('severity') },
			annotations: { summary: field('summary'), description: field('description'), runbook_url: field('runbook_url') }
		};
	});
	return rules;
}

function normalizeAlerts(rules) {
	assert(rules.length > 0, 'no alert rules found');
	const names = new Set();
	return rules.map((rule) => {
		assert(rule.alert && rule.expr, 'alert and expr are required');
		assert(!names.has(rule.alert), `duplicate alert ${rule.alert}`);
		names.add(rule.alert);
		assert(rule.for !== undefined, `${rule.alert}: missing for`);
		duration(String(rule.for), 'for', rule.alert);
		assert(['warning', 'critical'].includes(rule.labels && rule.labels.severity), `${rule.alert}: missing/invalid severity`);
		assert(rule.annotations && rule.annotations.summary, `${rule.alert}: missing summary`);
		assert(rule.annotations.description, `${rule.alert}: missing description`);
		assert(rule.annotations.runbook_url, `${rule.alert}: missing runbook_url`);
		return { source: `alert ${rule.alert}`, expr: String(rule.expr), runbookUrl: String(rule.annotations.runbook_url) };
	});
}

function validateExpression(entry, catalog) {
	const metricPattern = /\beasyredis_[a-z0-9_]+/g;
	const matches = [...entry.expr.matchAll(metricPattern)];
	assert(matches.length > 0, `${entry.source}: no easyredis metric found`);
	for (const match of matches) {
		const name = match[0];
		const meter = catalog.get(name);
		assert(meter, `${entry.source}: ${name} is absent from meter-catalog.md v5`);
		const suffix = entry.expr.slice(match.index + name.length);
		if (suffix.startsWith('{')) {
			const close = suffix.indexOf('}');
			assert(close >= 0, `${entry.source}: unclosed matcher for ${name}`);
			const matcher = suffix.slice(1, close);
			for (const label of matcher.matchAll(/([a-zA-Z_][a-zA-Z0-9_]*)\s*(?:=~|!~|!=|=)/g)) {
				assert(meter.labels.has(label[1]), `${entry.source}: label ${label[1]} is not published for ${name}`);
			}
		}
	}
	for (const match of entry.expr.matchAll(/\b(?:by|without|on|group_left|group_right)\s*\(([^)]*)\)/g)) {
		for (const label of match[1].split(',').map((item) => item.trim()).filter(Boolean)) {
			assert(['instance', 'command', 'outcome', 'resource', 'le'].includes(label), `${entry.source}: forbidden aggregation/vector-match label ${label}`);
		}
	}
	return matches.map((match) => match[0]);
}

function validateRunbookLinks(alertRules, dashboard) {
	const runbook = read(path.join(root, 'docs', 'observability', 'runbook.md'));
	const anchors = new Set([...runbook.matchAll(/^#{2,6}\s+(.+?)\s*$/gm)].map((match) => match[1]
		.toLowerCase().replace(/[`*_~]/g, '').replace(/[^\p{L}\p{N} _-]/gu, '').replace(/\s/g, '-')));
	for (const rule of alertRules) {
		const match = rule.runbookUrl.match(/^docs\/observability\/runbook\.md#(.+)$/);
		assert(match && anchors.has(match[1]), `${rule.source}: runbook_url must target an existing alert section`);
	}
	for (const panel of dashboard.panels || []) {
		if ((panel.targets || []).some((target) => target.expr)) {
			assert(/docs\/observability\/runbook\.md#[\p{L}\p{N}_-]+/u.test(panel.description || ''),
				`panel ${panel.id}: missing runbook link`);
		}
	}
}

function validateDashboard(dashboard, catalog) {
	assert(dashboard.uid === 'easy-redis-overview-v3', 'unexpected dashboard uid');
	assert(dashboard.schemaVersion >= 39, 'dashboard schema is too old for the delivered provisioning');
	const ids = new Set();
	const rectangles = [];
	for (const panel of dashboard.panels || []) {
		assert(!ids.has(panel.id), `duplicate panel id ${panel.id}`);
		ids.add(panel.id);
		const rect = panel.gridPos;
		assert(rect && rect.w > 0 && rect.h > 0 && rect.x >= 0 && rect.y >= 0, `panel ${panel.id}: invalid gridPos`);
		assert(rect.x + rect.w <= 24, `panel ${panel.id}: exceeds 24-column grid`);
		for (const other of rectangles) {
			const overlaps = rect.x < other.x + other.w && rect.x + rect.w > other.x && rect.y < other.y + other.h && rect.y + rect.h > other.y;
			assert(!overlaps, `panels ${panel.id} and ${other.id} overlap`);
		}
		rectangles.push({ ...rect, id: panel.id });
	}
	const expressions = collectPanelExpressions(dashboard);
	for (const entry of expressions) {
		assert(entry.expr.includes('instance=~"$instance"'), `${entry.source}: instance variable filter is missing`);
	}
	const variableText = JSON.stringify(dashboard.templating || {});
	for (const match of variableText.matchAll(/label_values\((easyredis_[a-z0-9_]+),\s*([a-zA-Z_][a-zA-Z0-9_]*)\)/g)) {
		const meter = catalog.get(match[1]);
		assert(meter, `template variable uses unknown metric ${match[1]}`);
		assert(meter.labels.has(match[2]), `template variable uses unpublished label ${match[2]} on ${match[1]}`);
	}
	return expressions;
}

function validateAlertTests(alertExpressions, catalog) {
	const testText = read(alertTestsPath);
	const testExpressions = [...testText.matchAll(/^\s+- expr:\s*(.+?)\s*$/gm)].map((match, index) => ({
		source: `sample expression ${index + 1}`,
		expr: match[1]
	}));
	assert(testExpressions.length === alertExpressions.length * 2,
		`expected firing and non-firing samples for all ${alertExpressions.length} alerts, found ${testExpressions.length} expressions`);
	const normalize = (expr) => expr.replace(/\s+/g, ' ').trim();
	const sampleCounts = new Map();
	for (const entry of testExpressions) {
		validateExpression(entry, catalog);
		sampleCounts.set(normalize(entry.expr), (sampleCounts.get(normalize(entry.expr)) || 0) + 1);
	}
	for (const alert of alertExpressions) {
		assert(sampleCounts.get(normalize(alert.expr)) === 2, `${alert.source}: sample expression is missing or differs from the rule`);
	}
	return testExpressions.length;
}

function run(command, args) {
	const result = spawnSync(command, args, {
		encoding: 'utf8',
		maxBuffer: 10 * 1024 * 1024,
		shell: process.platform === 'win32'
	});
	if (result.error || result.status !== 0) {
		throw new Error(`${command} ${args.join(' ')} failed\n${result.error || ''}${result.stdout || ''}${result.stderr || ''}`);
	}
	return `${result.stdout || ''}${result.stderr || ''}`.trim();
}

function main() {
	const promtoolIndex = process.argv.indexOf('--promtool');
	if (promtoolIndex >= 0) {
		assert(process.argv[promtoolIndex + 1], '--promtool requires an executable path');
	}
	const promtool = promtoolIndex >= 0 ? process.argv[promtoolIndex + 1] : process.env.PROMTOOL;
	const catalog = loadCatalog();
	const dashboard = JSON.parse(read(dashboardPath));
	const dashboardExpressions = validateDashboard(dashboard, catalog);
	const alertText = read(alertsPath);
	const parsedYaml = loadOptionalYaml(alertText);
	let alertRules;
	let yamlParser;
	if (parsedYaml) {
		yamlParser = parsedYaml.parser;
		alertRules = (parsedYaml.value.groups || []).flatMap((group) => group.rules || []);
	} else {
		yamlParser = 'built-in structural reader (promtool required for full YAML parsing)';
		alertRules = readAlertsWithoutDependency(alertText);
	}
	const alertExpressions = normalizeAlerts(alertRules);
	validateRunbookLinks(alertExpressions, dashboard);
	const sampleExpressionCount = validateAlertTests(alertExpressions, catalog);
	const referenced = new Set();
	for (const expression of [...dashboardExpressions, ...alertExpressions]) {
		for (const name of validateExpression(expression, catalog)) {
			referenced.add(name);
		}
	}
	for (const name of referenced) {
		assert(catalog.has(name), `internal error: unknown metric ${name}`);
	}

	let promtoolChecks = 'not requested';
	if (promtool) {
		const alertCheck = run(promtool, ['check', 'rules', alertsPath]);
		assert(/SUCCESS/.test(alertCheck), `promtool did not confirm alert rules:\n${alertCheck}`);
		const temporary = fs.mkdtempSync(path.join(os.tmpdir(), 'easy-redis-dashboard-'));
		try {
			const queryRules = {
				groups: [{
					name: 'easy-redis-dashboard-query-syntax-v5',
					rules: dashboardExpressions.map((entry, index) => ({
						record: `easyredis_dashboard_query_syntax_${String(index).padStart(2, '0')}`,
						expr: entry.expr.replaceAll('$instance', '.*')
					}))
				}]
			};
			const queryRulesPath = path.join(temporary, 'dashboard-queries.json');
			fs.writeFileSync(queryRulesPath, JSON.stringify(queryRules));
			const dashboardCheck = run(promtool, ['check', 'rules', queryRulesPath]);
			assert(/SUCCESS/.test(dashboardCheck), `promtool did not confirm dashboard queries:\n${dashboardCheck}`);
			const testOutput = run(promtool, ['test', 'rules', alertTestsPath]);
			promtoolChecks = `alert YAML/PromQL, ${dashboardExpressions.length} dashboard queries and sample-data tests passed`;
			if (testOutput) {
				console.log(testOutput);
			}
		} finally {
			fs.rmSync(temporary, { recursive: true, force: true });
		}
	}

	const queryPanels = (dashboard.panels || []).filter((panel) => (panel.targets || []).some((target) => target.expr));
	console.log(`Dashboard JSON: OK (${dashboard.panels.length} panels, ${queryPanels.length} query panels, ${dashboardExpressions.length} PromQL expressions)`);
	console.log(`Alert structure: OK (${alertExpressions.length} rules; ${yamlParser})`);
	console.log(`Sample definitions: OK (${sampleExpressionCount} expression evaluations, firing and non-firing for every alert)`);
	console.log(`Meter catalog v5 consistency: OK (${referenced.size} referenced exported names; every name and matcher label is published)`);
	console.log(`Referenced metrics: ${[...referenced].sort().join(', ')}`);
	console.log(`promtool: ${promtoolChecks}`);
}

try {
	main();
} catch (error) {
	console.error(`ER-224 verification failed: ${error.message}`);
	process.exitCode = 1;
}
