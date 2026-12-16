#!/usr/bin/env node
'use strict';
// Snapshot of the web interface for the README: the real index.html, style.css and scripts from the
// app's assets, served to headless Chromium together with a fake device that answers with fixed
// example cameras. The picture is drawn twice, once with the dark theme and once with the light
// theme, and each is the same on every run, apart from fonts, so the same runner (the GUI snapshot
// workflow) always gives the same files.
//
// Needs Playwright, which is not a dependency of the app and is not saved in the repository:
//
//   npm install --no-save playwright@1.66.0
//   npx playwright install chromium
//   node scripts/ci/gui-snapshot.js [output folder]
//
// The default output folder is docs/images. It gets web-interface-dark.png and
// web-interface-light.png.

const fs = require('fs');
const http = require('http');
const path = require('path');
const { chromium } = require('playwright');

const ROOT = path.join(__dirname, '..', '..');
const WEB = path.join(ROOT, 'app', 'src', 'main', 'assets', 'web');
const OUT_DIR = path.resolve(process.argv[2] || path.join(ROOT, 'docs', 'images'));

const THEMES = ['dark', 'light'];
const WIDTH = 960;
const SCALE = 2;
// The status bar shows when the page last heard from the device. A fixed text keeps the picture
// the same on every run.
const UPDATED = 'Updated 12:00:00';
const PLAYING = 'front_door';

// Example cameras. The page sorts them by order. The last one is switched off.
const CAMERAS = [
    { id: 'front-door', name: 'Front Door', streamName: 'front_door', enabled: true, protocol: 'mse', order: 0 },
    { id: 'driveway', name: 'Driveway', streamName: 'driveway', enabled: true, protocol: 'webrtc', order: 1 },
    { id: 'garden', name: 'Garden', streamName: 'garden', enabled: true, protocol: 'mse', order: 2 },
    { id: 'hallway', name: 'Hallway', streamName: 'hallway', enabled: false, protocol: 'mse', order: 3 },
];
const STATUS = {
    playing: true,
    displayAttached: true,
    streamName: PLAYING,
    protocol: 'mse',
    player: 'media3',
    lowPower: false,
    tourInterval: 10,
    go2rtcUrl: 'http://192.168.1.50:1984',
    playback: {
        player: 'media3',
        transport: 'rtsp',
        codec: 'H.264',
        width: 1920,
        height: 1080,
        fps: 15,
        droppedFrames: 2,
        totalFrames: 5400,
        liveEdgeLagMs: null,
        reconnects: 0,
    },
};
const TOUR = { active: false };
const BURN_IN = { enabled: true };
const ESPHOME_STATUS = { enabled: true, running: true, name: 'stream-viewer-1a2b', port: 6053, clients: 1 };

const TYPES = {
    '.html': 'text/html; charset=utf-8',
    '.js': 'application/javascript; charset=utf-8',
    '.css': 'text/css; charset=utf-8',
    '.svg': 'image/svg+xml; charset=utf-8',
};
const JSON_TYPE = 'application/json';

const unanswered = new Set();

function send(res, status, type, body) {
    res.writeHead(status, { 'Content-Type': type, 'Cache-Control': 'no-store' });
    res.end(body);
}

function json(res, value) {
    send(res, 200, JSON_TYPE, JSON.stringify(value));
}

// The fake device. Every route the page asks for while it is drawn has a fixed answer; anything
// else is a 404 and makes the script fail, so a new request in the page is noticed.
function handle(req, res) {
    const url = new URL(req.url, 'http://localhost');
    const route = url.pathname;
    if (req.method === 'POST') {
        req.resume();
        req.on('end', () => json(res, { success: true, message: 'ok' }));
        return;
    }
    if (route === '/api/status') return json(res, STATUS);
    if (route === '/api/cameras') return json(res, CAMERAS);
    if (route === '/api/tour/status') return json(res, TOUR);
    if (route === '/api/burn-in/status') return json(res, BURN_IN);
    if (route === '/api/esphome/status') return json(res, ESPHOME_STATUS);
    if (route === '/api/health') return json(res, { status: 'ok' });
    if (route === '/api/logs') return send(res, 200, 'text/plain; charset=utf-8', '');

    const name = route === '/' ? 'index.html' : route.slice(1);
    const file = path.join(WEB, name);
    if (!/^[A-Za-z0-9._-]+$/.test(name) || !fs.existsSync(file)) {
        if (route !== '/favicon.ico') unanswered.add(req.method + ' ' + route);
        return send(res, 404, 'text/plain', 'Not Found');
    }
    return send(res, 200, TYPES[path.extname(name)] || 'application/octet-stream', fs.readFileSync(file));
}

function listen() {
    return new Promise((resolve) => {
        const server = http.createServer(handle);
        server.listen(0, '127.0.0.1', () => resolve(server));
    });
}

async function draw(browser, base, theme, problems) {
    const context = await browser.newContext({
        viewport: { width: WIDTH, height: 2400 },
        deviceScaleFactor: SCALE,
        colorScheme: theme,
    });
    // theme.js reads this before the first paint, so the page uses this theme whatever the browser prefers.
    await context.addInitScript((mode) => {
        try { window.localStorage.setItem('sv-theme', mode); } catch (e) { /* storage blocked */ }
    }, theme);
    const page = await context.newPage();
    page.on('pageerror', (error) => problems.push(theme + ' page error: ' + error.message));
    page.on('console', (message) => {
        if (message.type() === 'error') problems.push(theme + ' console: ' + message.text());
    });

    await page.goto(base + '/');
    await page.waitForSelector('.camera-item');
    await page.waitForFunction(() => document.getElementById('connection-state').className === 'conn conn-connected');
    await page.waitForFunction((text) => document.getElementById('now-playing').textContent === text, PLAYING + ' (mse)');
    await page.waitForFunction(() => document.getElementById('esphome-state').textContent === 'On');
    await page.waitForFunction(() => document.getElementById('burn-in-state').textContent.length > 0);
    const applied = await page.evaluate(() => document.documentElement.getAttribute('data-theme'));
    if (applied !== theme) throw new Error('The page used the theme "' + applied + '", not "' + theme + '"');

    // Move the pointer away so no button is drawn in its hover state, and let the transitions end.
    await page.mouse.move(0, 0);
    await page.waitForTimeout(600);
    await page.evaluate((text) => { document.getElementById('last-refresh').textContent = text; }, UPDATED);

    const bottom = await page.evaluate(() => document.querySelector('.container').getBoundingClientRect().bottom + window.scrollY);
    const out = path.join(OUT_DIR, 'web-interface-' + theme + '.png');
    await page.screenshot({
        path: out,
        clip: { x: 0, y: 0, width: WIDTH, height: Math.ceil(bottom) + 20 },
        animations: 'disabled',
    });
    await context.close();
    console.log('Wrote ' + out + ' (' + fs.statSync(out).size + ' bytes)');
}

async function main() {
    const server = await listen();
    const base = 'http://127.0.0.1:' + server.address().port;
    const browser = await chromium.launch();
    const problems = [];
    try {
        fs.mkdirSync(OUT_DIR, { recursive: true });
        for (const theme of THEMES) {
            await draw(browser, base, theme, problems);
        }
    } finally {
        await browser.close();
        server.close();
    }
    if (unanswered.size > 0) {
        problems.push('the page asked for routes the fake device does not answer: ' + Array.from(unanswered).join(', '));
    }
    if (problems.length > 0) {
        console.error(problems.join('\n'));
        throw new Error('The page reported errors while it was drawn');
    }
}

main().catch((error) => {
    console.error('FAIL ' + (error && error.message ? error.message : error));
    process.exit(1);
});
