'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webDir = path.join(__dirname, '..', '..', 'main', 'assets', 'web');
const SV = require(path.join(webDir, 'util.js'));
const app = fs.readFileSync(path.join(webDir, 'app.js'), 'utf8');

function fakeDoc() {
    return {
        createElement(tag) {
            return {
                tagName: tag.toUpperCase(),
                className: '',
                textContent: '',
                attributes: {},
                children: [],
                setAttribute(name, value) { this.attributes[name] = String(value); },
                appendChild(child) { this.children.push(child); return child; }
            };
        }
    };
}

function buttons(node, out = []) {
    if (node.tagName === 'BUTTON') out.push(node);
    node.children.forEach((child) => buttons(child, out));
    return out;
}

const cam = { id: 'cam-1', name: 'Front', streamName: 'front', enabled: true, protocol: 'mse' };
const actionsOf = (playing) => buttons(SV.buildCameraItem(fakeDoc(), cam, true, playing))
    .map((b) => b.attributes['data-action']);

test('a camera that is not playing has a play button and no pause button', () => {
    for (const playing of [false, undefined]) {
        const found = actionsOf(playing);
        assert.ok(found.includes('test'));
        assert.ok(!found.includes('pause'));
    }
});

test('a camera that is playing has a pause button in place of the play button', () => {
    const found = actionsOf(true);
    assert.ok(found.includes('pause'));
    assert.ok(!found.includes('test'));
    assert.equal(found.length, actionsOf(false).length);
});

test('the merged button says what it does', () => {
    const pause = buttons(SV.buildCameraItem(fakeDoc(), cam, true, true)).find((b) => b.attributes['data-action'] === 'pause');
    assert.equal(pause.textContent, '\u23F8\uFE0F');
    assert.match(pause.attributes['aria-label'], /Pause/);
    assert.equal(pause.attributes['aria-label'], pause.attributes.title);
});

test('the enable and disable button no longer looks like pause or play', () => {
    for (const enabled of [true, false]) {
        const row = SV.buildCameraItem(fakeDoc(), Object.assign({}, cam, { enabled }), true, false);
        const toggle = buttons(row).find((b) => b.attributes['data-action'] === 'toggle');
        assert.ok(!['\u23F8\uFE0F', '\u25B6\uFE0F'].includes(toggle.textContent));
        assert.match(toggle.attributes['aria-label'], enabled ? /Disable/ : /Enable/);
    }
});

test('the page asks for pause only while that stream is shown, and stops through /api/stop', () => {
    assert.match(app, /case 'pause': pauseCamera\(id\)/);
    assert.match(app, /api\('\/api\/stop',\s*\{\s*method: 'POST'\s*\}\)/);
    assert.match(app, /status\.playing && status\.displayAttached !== false && status\.streamName/);
    assert.match(app, /SV\.buildCameraItem\(document, cam, webrtcSupported, playing\)/);
});
