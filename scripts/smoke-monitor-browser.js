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

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { spawn } = require('node:child_process');

const [baseUrl, username, password, explicitBrowser] = process.argv.slice(2);
assert(baseUrl && username && password, 'usage: node scripts/smoke-monitor-browser.js BASE_URL USER PASSWORD [CHROME_BIN]');

function browserExecutable() {
	const candidates = [explicitBrowser, process.env.CHROME_BIN,
		'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
		'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
		'/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
		'/usr/bin/google-chrome', '/usr/bin/chromium', '/usr/bin/chromium-browser'].filter(Boolean);
	const executable = candidates.find((candidate) => fs.existsSync(candidate));
	assert(executable, 'Chrome/Chromium not found; set CHROME_BIN or pass the executable as the fourth argument');
	return executable;
}

class Cdp {
	constructor(socket) {
		this.socket = socket;
		this.nextId = 0;
		this.pending = new Map();
		this.exceptions = [];
		socket.addEventListener('message', (event) => {
			const message = JSON.parse(event.data);
			if (message.id) {
				const pending = this.pending.get(message.id);
				if (pending) {
					this.pending.delete(message.id);
					clearTimeout(pending.timer);
					if (message.error) pending.reject(new Error(JSON.stringify(message.error)));
					else pending.resolve(message.result || {});
				}
			}
			if (message.method === 'Runtime.exceptionThrown') this.exceptions.push(message.params);
		});
	}

	send(method, params = {}, sessionId) {
		const id = ++this.nextId;
		const message = { id, method, params };
		if (sessionId) message.sessionId = sessionId;
		return new Promise((resolve, reject) => {
			const timer = setTimeout(() => {
				this.pending.delete(id);
				reject(new Error(`CDP timeout: ${method}`));
			}, 15000);
			this.pending.set(id, { resolve, reject, timer });
			this.socket.send(JSON.stringify(message));
		});
	}
}

async function openSocket(url) {
	const socket = new WebSocket(url);
	await new Promise((resolve, reject) => {
		socket.addEventListener('open', resolve, { once: true });
		socket.addEventListener('error', reject, { once: true });
	});
	return socket;
}

async function evaluate(cdp, sessionId, expression) {
	const result = await cdp.send('Runtime.evaluate', { expression, returnByValue: true }, sessionId);
	if (result.exceptionDetails) throw new Error(JSON.stringify(result.exceptionDetails));
	return result.result && result.result.value;
}

async function main() {
	const root = baseUrl.replace(/\/$/, '');
	const basic = `Basic ${Buffer.from(`${username}:${password}`).toString('base64')}`;
	const unauthorized = await fetch(`${root}/easy-redis/monitor/api/overview`);
	assert.equal(unauthorized.status, 401, 'unauthenticated API must return 401');
	const forbidden = await fetch(`${root}/easy-redis/monitor/api/overview`, {
		headers: { Authorization: `Basic ${Buffer.from('other:secret').toString('base64')}` }
	});
	assert.equal(forbidden.status, 403, 'wrong role must return 403');
	const overviewResponse = await fetch(`${root}/easy-redis/monitor/api/overview`, {
		headers: { Authorization: basic }
	});
	assert.equal(overviewResponse.status, 200);
	const overview = await overviewResponse.json();
	assert.equal(overview.scope, 'PROCESS_INSTANCE');
	assert(overview.instances.includes('demo'));
	const write = await fetch(`${root}/easy-redis/monitor/api/clients/demo`, { method: 'POST', headers: { Authorization: basic } });
	assert(write.status >= 400 && write.status < 500, 'write methods must not be exposed');

	const profile = path.resolve('target/browser-smoke-profile');
	fs.rmSync(profile, { recursive: true, force: true });
	fs.mkdirSync(profile, { recursive: true });
	const chrome = spawn(browserExecutable(), ['--headless=new', '--disable-gpu', '--no-first-run',
		'--no-default-browser-check', '--remote-debugging-port=0', `--user-data-dir=${profile}`, 'about:blank'],
		{ stdio: ['ignore', 'ignore', 'pipe'] });
	let stderr = '';
	chrome.stderr.on('data', (chunk) => { stderr += chunk.toString(); });
	const socketUrl = await new Promise((resolve, reject) => {
		const timer = setTimeout(() => reject(new Error(`browser did not start: ${stderr}`)), 15000);
		chrome.stderr.on('data', () => {
			const match = stderr.match(/DevTools listening on (ws:\/\/[^\s]+)/);
			if (match) {
				clearTimeout(timer);
				resolve(match[1]);
			}
		});
		chrome.once('exit', (code) => {
			clearTimeout(timer);
			reject(new Error(`browser exited with ${code}: ${stderr}`));
		});
	});
	const socket = await openSocket(socketUrl);
	const cdp = new Cdp(socket);
	try {
		const { targetId } = await cdp.send('Target.createTarget', { url: 'about:blank' });
		const { sessionId } = await cdp.send('Target.attachToTarget', { targetId, flatten: true });
		await cdp.send('Page.enable', {}, sessionId);
		await cdp.send('Runtime.enable', {}, sessionId);
		await cdp.send('Network.enable', {}, sessionId);
		await cdp.send('Network.setExtraHTTPHeaders', { headers: { Authorization: basic } }, sessionId);
		await cdp.send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false }, sessionId);
		await cdp.send('Page.navigate', { url: `${root}/easy-redis/monitor` }, sessionId);
		const deadline = Date.now() + 20000;
		let rendered = false;
		while (Date.now() < deadline && !rendered) {
			rendered = await evaluate(cdp, sessionId,
				"document.readyState === 'complete' && document.querySelector('#scope')?.textContent.includes('PROCESS_INSTANCE') && document.querySelector('#client')?.textContent.includes('demo') && document.querySelector('#status')?.textContent.startsWith('已更新')");
			if (!rendered) await new Promise((resolve) => setTimeout(resolve, 200));
		}
		assert(rendered, 'SPA did not render overview and client data');
		const state = await evaluate(cdp, sessionId, `({
			title: document.title,
			clientText: document.querySelector('#client').textContent,
			scope: document.querySelector('#scope').textContent.includes('PROCESS_INSTANCE')
		})`);
		assert.equal(state.title, 'Easy Redis 只读监控');
		assert(state.clientText.includes('demo'));
		assert.equal(state.scope, true);
		assert.equal(cdp.exceptions.length, 0, `browser exceptions: ${JSON.stringify(cdp.exceptions)}`);
		const screenshot = await cdp.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: true }, sessionId);
		const screenshotPath = path.resolve('target/monitor-browser-smoke.png');
		fs.writeFileSync(screenshotPath, Buffer.from(screenshot.data, 'base64'));
		console.log(JSON.stringify({ result: 'PASS', title: state.title, instance: 'demo', scope: 'PROCESS_INSTANCE',
			unauthorized: unauthorized.status, forbidden: forbidden.status, writeRejected: write.status,
			browserExceptions: cdp.exceptions.length, screenshot: screenshotPath }));
	}
	finally {
		await cdp.send('Browser.close').catch(() => {});
		socket.close();
		chrome.kill();
	}
}

main().catch((error) => {
	console.error(error.stack || error);
	process.exitCode = 1;
});
