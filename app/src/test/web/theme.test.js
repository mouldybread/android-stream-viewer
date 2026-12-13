const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const webDir = path.join(__dirname, '..', '..', 'main', 'assets', 'web');
const read = (name) => fs.readFileSync(path.join(webDir, name), 'utf8');
const Theme = require(path.join(webDir, 'theme.js'));

// ---- a fake page ---------------------------------------------------------------------

function fakeDoc(readyState) {
    const listeners = {};
    const buttonListeners = [];
    const root = {
        attrs: {},
        setAttribute(name, value) { this.attrs[name] = value; },
        removeAttribute(name) { delete this.attrs[name]; }
    };
    const button = {
        textContent: '',
        addEventListener(name, fn) { if (name === 'click') buttonListeners.push(fn); },
        click() { buttonListeners.forEach((fn) => fn()); }
    };
    return {
        readyState,
        documentElement: root,
        button,
        getElementById: (id) => (id === 'theme-button' ? button : null),
        addEventListener(name, fn) { (listeners[name] = listeners[name] || []).push(fn); },
        fire(name) { (listeners[name] || []).forEach((fn) => fn()); }
    };
}

function fakeStorage(initial, options = {}) {
    const data = Object.assign({}, initial);
    const writes = [];
    return {
        data,
        writes,
        getItem(key) {
            if (options.blocked) throw new Error('SecurityError');
            return Object.prototype.hasOwnProperty.call(data, key) ? data[key] : null;
        },
        setItem(key, value) {
            if (options.blocked) throw new Error('SecurityError');
            data[key] = value;
            writes.push(value);
        }
    };
}

// ---- behaviour ---------------------------------------------------------------------------

test('the saved theme is applied before the page is ready', () => {
    const doc = fakeDoc('loading');
    Theme.init(doc, fakeStorage({ 'sv-theme': 'dark' }));
    assert.equal(doc.documentElement.attrs['data-theme'], 'dark');
    assert.equal(doc.button.textContent, '', 'the button is wired only when the page is ready');
    doc.fire('DOMContentLoaded');
    assert.equal(doc.button.textContent, 'Theme: Dark');
});

test('Auto leaves no attribute, so the system setting decides', () => {
    const doc = fakeDoc('complete');
    Theme.init(doc, fakeStorage({}));
    assert.ok(!('data-theme' in doc.documentElement.attrs));
    assert.equal(doc.button.textContent, 'Theme: Auto');
});

test('the button cycles Auto, Light, Dark, Auto and stores each choice', () => {
    const doc = fakeDoc('complete');
    const storage = fakeStorage({});
    Theme.init(doc, storage);
    doc.button.click();
    assert.equal(doc.documentElement.attrs['data-theme'], 'light');
    assert.equal(doc.button.textContent, 'Theme: Light');
    doc.button.click();
    assert.equal(doc.documentElement.attrs['data-theme'], 'dark');
    doc.button.click();
    assert.ok(!('data-theme' in doc.documentElement.attrs));
    assert.deepEqual(storage.writes, ['light', 'dark', 'auto']);
});

test('an unknown saved value is treated as Auto', () => {
    const doc = fakeDoc('complete');
    Theme.init(doc, fakeStorage({ 'sv-theme': '<script>' }));
    assert.ok(!('data-theme' in doc.documentElement.attrs));
});

test('blocked or missing storage breaks nothing', () => {
    for (const storage of [fakeStorage({}, { blocked: true }), null, undefined]) {
        const doc = fakeDoc('complete');
        const handle = Theme.init(doc, storage);
        assert.equal(handle.getMode(), 'auto');
        doc.button.click();
        assert.equal(doc.documentElement.attrs['data-theme'], 'light');
        assert.equal(doc.button.textContent, 'Theme: Light');
    }
});

// ---- the stylesheet --------------------------------------------------------------------------

const css = read('style.css');

function blockAt(text, start) {
    const open = text.indexOf('{', start);
    let depth = 0;
    for (let i = open; i < text.length; i++) {
        if (text[i] === '{') depth++;
        if (text[i] === '}') {
            depth--;
            if (depth === 0) return { body: text.slice(open + 1, i), end: i + 1, start };
        }
    }
    throw new Error('unbalanced braces');
}

function variablesOf(body) {
    const vars = {};
    for (const m of body.matchAll(/--([a-z0-9-]+)\s*:\s*([^;]+);/g)) vars[m[1]] = m[2].trim();
    return vars;
}

const lightBlock = blockAt(css, css.indexOf(':root {'));
const darkBlock = blockAt(css, css.indexOf(':root[data-theme="dark"]'));
const mediaStart = css.indexOf('@media (prefers-color-scheme: dark)');
const mediaBlock = blockAt(css, mediaStart);
const mediaInner = blockAt(mediaBlock.body, mediaBlock.body.indexOf(':root:not'));
const light = variablesOf(lightBlock.body);
const dark = variablesOf(darkBlock.body);
const auto = variablesOf(mediaInner.body);

test('the light set, the dark set and the Auto set define the same variables', () => {
    assert.ok(Object.keys(light).length >= 20);
    assert.deepEqual(Object.keys(dark).sort(), Object.keys(light).sort());
    assert.deepEqual(Object.keys(auto).sort(), Object.keys(light).sort());
});

test('Auto uses the dark values, and an explicit Light choice is not overridden', () => {
    assert.deepEqual(auto, dark);
    assert.match(mediaBlock.body, /:root:not\(\[data-theme="light"\]\)/);
});

// --icon is a shape, not a colour: every .icon-NAME rule sets its own, so it is not in the colour
// sets. Every colour variable is still checked.
const SHAPE_VARIABLES = new Set(['icon']);

test('every variable a rule uses is defined', () => {
    const used = new Set([...css.matchAll(/var\(--([a-z0-9-]+)\)/g)].map((m) => m[1]));
    assert.ok(used.size >= 15);
    for (const name of used) {
        if (SHAPE_VARIABLES.has(name)) continue;
        assert.ok(name in light, '--' + name + ' is not defined in the light set');
    }
});

test('no colour is written outside the variable blocks', () => {
    let rest = css;
    for (const block of [mediaBlock, darkBlock, lightBlock].sort((a, b) => b.start - a.start)) {
        rest = rest.slice(0, block.start) + rest.slice(block.end);
    }
    rest = rest.replace(/\/\*[\s\S]*?\*\//g, '');
    assert.ok(!/#[0-9a-fA-F]{3,8}\b/.test(rest), 'a hex colour is used outside the variable blocks');
    assert.ok(!/\brgba?\(/i.test(rest), 'rgb() is used outside the variable blocks');
    assert.ok(!/\bhsla?\(/i.test(rest), 'hsl() is used outside the variable blocks');
});

function luminance(hex) {
    const h = hex.replace('#', '');
    const [r, g, b] = [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16) / 255)
        .map((c) => (c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4)));
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a, b) {
    const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x);
    return (hi + 0.05) / (lo + 0.05);
}

const PAIRS = [
    ['text', 'bg'], ['text', 'surface'], ['text', 'surface-alt'],
    ['muted', 'bg'], ['muted', 'surface'], ['muted', 'surface-alt'],
    ['accent', 'bg'], ['accent', 'surface'],
    ['btn-text', 'btn'], ['btn-text', 'btn-hover'], ['btn-text', 'btn2'], ['btn-text', 'btn2-hover'],
    ['btn-text', 'btn-danger'], ['btn-text', 'btn-danger-hover'],
    ['btn-text', 'btn-success'], ['btn-text', 'btn-success-hover'], ['btn-text', 'btn-armed'],
    ['ok', 'surface'], ['err', 'surface'], ['warn', 'surface'],
    ['ok', 'bg'], ['err', 'bg'], ['warn', 'bg'],
    ['log-text', 'log-bg']
];

for (const [label, set] of [['light', light], ['dark', dark]]) {
    test('text and button colours reach 4.5:1 in the ' + label + ' set', () => {
        for (const [fg, bg] of PAIRS) {
            const ratio = contrast(set[fg], set[bg]);
            assert.ok(ratio >= 4.5, label + ': --' + fg + ' on --' + bg + ' is ' + ratio.toFixed(2));
        }
    });
}

test('the contrast check itself is right', () => {
    assert.ok(Math.abs(contrast('#000000', '#ffffff') - 21) < 0.01);
    assert.ok(Math.abs(contrast('#777777', '#ffffff') - 4.48) < 0.05);
});

// ---- the pages ----------------------------------------------------------------------------

for (const file of ['index.html', 'login.html']) {
    test(file + ' loads theme.js before the stylesheet and declares both colour schemes', () => {
        const html = read(file);
        const script = html.search(/<script\s+src="theme\.js"><\/script>/);
        const sheet = html.search(/<link\s+rel="stylesheet"\s+href="style\.css">/);
        assert.ok(script >= 0, 'no theme.js');
        assert.ok(sheet >= 0, 'no stylesheet');
        assert.ok(script < sheet, 'theme.js must come first');
        assert.ok(html.indexOf('</head>') > sheet, 'both belong in <head>');
        assert.match(html, /<meta name="color-scheme" content="light dark">/);
        assert.match(html, /id="theme-button"/);
        assert.ok(!/<style[\s>]/i.test(html) && !/\sstyle\s*=/i.test(html));
        assert.ok(!/\son[a-z]+\s*=/i.test(html));
    });
}

test('/theme.js is a public route, so the sign-in page can use it', () => {
    const kotlin = fs.readFileSync(path.join(__dirname, '..', '..', 'main', 'java', 'com', 'tpn', 'streamviewer',
        'security', 'RequestGuard.kt'), 'utf8');
    const open = kotlin.slice(kotlin.indexOf('OPEN_GET_PATHS = setOf('));
    const set = open.slice(0, open.indexOf(')'));
    for (const file of ['/login.html', '/login.js', '/style.css', '/theme.js']) {
        assert.ok(set.includes('"' + file + '"'), file + ' is not in OPEN_GET_PATHS');
    }
    assert.ok(!set.includes('"/index.html"') && !set.includes('"/app.js"'), 'the control page stays behind sign-in');
});
