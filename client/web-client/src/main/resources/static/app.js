import {api, ApiError, auth, sessionId, setUnauthorizedHandler} from './api.js';
import {PriceStream} from './stream.js';

const MIN_QUERY = 3;
const MAX_RESULTS = 20;
const MAX_WATCHLIST = 100;

const $ = id => document.getElementById(id);

const state = {
    symbols: [],                 // [{symbol, name}], loaded once
    names: new Map(),            // symbol -> name
    watchlist: new Map(),        // symbol -> {symbol, name, addedAt}
    prices: new Map(),           // symbol -> {p, ts, q, src}
    rows: new Map(),             // symbol -> {price, time} cells in the watchlist table
    tab: 'search',
    letter: 'All',               // browse filter: All, A–Z or 0–9
    adding: new Set(),           // symbols with an add request in flight
    removing: new Set(),         // symbols with a remove request in flight
};

let stream = null;
let expiryTimer = null;

// ================================================================ auth screens

function showAuth(message) {
    $('app-view').hidden = true;
    $('auth-view').hidden = false;
    showForm('login');
    const err = $('login-form').querySelector('.form-error');
    err.textContent = message ?? '';
}

function showForm(which) {
    $('login-form').hidden = which !== 'login';
    $('register-form').hidden = which !== 'register';
    document.querySelectorAll('.form-error').forEach(e => (e.textContent = ''));
    $(`${which}-form`).querySelector('input').focus();
}

document.querySelectorAll('[data-switch]').forEach(a =>
    a.addEventListener('click', e => {
        e.preventDefault();
        showForm(a.dataset.switch);
    }));

$('login-form').addEventListener('submit', async e => {
    e.preventDefault();
    const f = e.target;
    await submitForm(f, async () => {
        const login = await api.login(f.email.value.trim(), f.password.value);
        f.reset();
        startApp(auth.save(login));
    });
});

$('register-form').addEventListener('submit', async e => {
    e.preventDefault();
    const f = e.target;
    const name = f.name.value.trim(), email = f.email.value.trim(), password = f.password.value;
    const problem = !name ? 'Name is required.'
        : !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email) ? 'Enter a valid email address.'
        : password.length < 8 || password.length > 72 ? 'Password must be 8 to 72 characters.' : null;
    if (problem) {
        f.querySelector('.form-error').textContent = problem;
        return;
    }
    await submitForm(f, async () => {
        await api.register(name, email, password);
        const login = await api.login(email, password);
        f.reset();
        startApp(auth.save(login));
    });
});

async function submitForm(form, action) {
    const button = form.querySelector('button[type=submit]');
    const error = form.querySelector('.form-error');
    error.textContent = '';
    button.disabled = true;
    try {
        await action();
    } catch (err) {
        error.textContent = err instanceof ApiError ? err.message : 'Something went wrong. Please try again.';
    } finally {
        button.disabled = false;
    }
}

function logout(message) {
    clearTimeout(expiryTimer);
    stream?.stop();
    stream = null;
    auth.clear();
    state.watchlist.clear();
    state.prices.clear();
    $('banner').hidden = true;
    showAuth(message);
}

setUnauthorizedHandler(() => logout('Your session has expired. Please log in again.'));
$('logout').addEventListener('click', () => logout());

// ================================================================ app start

async function startApp(session) {
    $('auth-view').hidden = true;
    $('app-view').hidden = false;
    $('user-name').textContent = session.user.name;
    selectTab('search');
    $('search').focus();

    clearTimeout(expiryTimer);
    expiryTimer = setTimeout(() => logout('Your session has expired. Please log in again.'),
        Math.max(0, session.expiresAt - Date.now()));

    stream = new PriceStream(() => auth.load()?.token, sessionId, {
        onPrices: applyPrices,
        onStatus: setConnection,
        onWatchlistChanged: () => ($('banner').hidden = false),
        onAuthLost: () => logout('Your session has expired. Please log in again.'),
        onError: msg => toast(msg, 'error'),
    });
    stream.start();

    try {
        const [symbols] = await Promise.all([
            state.symbols.length ? state.symbols : api.symbols(),
            loadWatchlist(),
        ]);
        state.symbols = symbols;
        state.names = new Map(symbols.map(s => [s.symbol, s.name]));
        renderResults();
    } catch (err) {
        if (!(err instanceof ApiError && err.status === 401)) toast(errorText(err), 'error');
    }
}

async function loadWatchlist() {
    const items = await api.watchlist();
    state.watchlist = new Map(items.map(i => [i.symbol, i]));
    for (const s of [...state.prices.keys()]) {
        if (!state.watchlist.has(s)) state.prices.delete(s);
    }
    stream?.setSymbols([...state.watchlist.keys()]);
    renderWatchlist();
    renderResults();
}

// ================================================================ tabs

document.querySelectorAll('[data-tab]').forEach(b => b.addEventListener('click', () => selectTab(b.dataset.tab)));

function selectTab(tab) {
    state.tab = tab;
    document.querySelectorAll('[data-tab]').forEach(b => b.setAttribute('aria-selected', String(b.dataset.tab === tab)));
    $('watchlist-panel').hidden = tab !== 'watchlist';
    renderResults(); // also refreshes the hint text and the browse list for this tab
}

// ================================================================ search

let searchTimer;
$('search').addEventListener('input', () => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(renderResults, 150);
});
$('search').addEventListener('keydown', e => {
    if (e.key === 'Escape') {
        e.target.value = '';
        renderResults();
    }
});

/** Same ranking as the server: symbol prefix, then symbol substring, then name substring. */
function search(query) {
    const q = query.trim().toUpperCase();
    const prefix = [], inSymbol = [], inName = [];
    for (const s of state.symbols) {
        if (s.symbol.startsWith(q)) prefix.push(s);
        else if (s.symbol.includes(q)) inSymbol.push(s);
        else if (s.name.toUpperCase().includes(q)) inName.push(s);
    }
    return [...prefix, ...inSymbol, ...inName].slice(0, MAX_RESULTS);
}

function renderResults() {
    renderBrowse();
    const query = $('search').value.trim();
    const list = $('results');
    list.replaceChildren();
    if (query.length < MIN_QUERY) {
        $('search-hint').textContent = query.length ? `Type ${MIN_QUERY - query.length} more character${MIN_QUERY - query.length > 1 ? 's' : ''}.` : (state.tab === 'search' ? 'Type at least 3 characters, or browse the full list below.' : 'Type at least 3 characters.');
        $('search-hint').hidden = false;
        return;
    }
    const matches = search(query);
    $('search-hint').hidden = matches.length > 0;
    $('search-hint').textContent = `No stocks match “${query}”.`;
    const full = state.watchlist.size >= MAX_WATCHLIST;

    for (const s of matches) list.append(stockRow(s, full));
}

/** One stock row with its "+ Watchlist" button, used by search results and the browse list. */
function stockRow(s, full) {
    const li = el('li', 'result');
    li.append(el('span', 'sym', s.symbol), el('span', 'name', s.name));
    const inList = state.watchlist.has(s.symbol);
    const busy = state.adding.has(s.symbol);
    const btn = el('button', inList ? 'small added' : 'small primary', inList ? 'Added ✓' : busy ? 'Adding…' : '+ Watchlist');
    btn.disabled = inList || busy || full;
    if (full && !inList) btn.title = `Watchlist limit of ${MAX_WATCHLIST} reached`;
    btn.addEventListener('click', () => addSymbol(s.symbol));
    li.append(btn);
    return li;
}

// ================================================================ browse all stocks

const LETTERS = ['All', ...'ABCDEFGHIJKLMNOPQRSTUVWXYZ', '0–9'];

function firstChar(symbol) {
    const c = symbol[0];
    return c >= '0' && c <= '9' ? '0–9' : c;
}

/** The full list on the Search tab while no search is typed, so every subscribable stock can be seen. */
function renderBrowse() {
    const show = state.tab === 'search' && $('search').value.trim().length < MIN_QUERY && state.symbols.length > 0;
    $('browse').hidden = !show;
    if (!show) return;

    const present = new Set(state.symbols.map(s => firstChar(s.symbol)));
    const bar = $('letters');
    bar.replaceChildren();
    for (const l of LETTERS) {
        const b = el('button', 'letter', l);
        b.setAttribute('aria-pressed', String(l === state.letter));
        b.disabled = l !== 'All' && !present.has(l);
        b.addEventListener('click', () => {
            state.letter = l;
            renderBrowse();
        });
        bar.append(b);
    }

    // letters first, numeric tickers (Tokyo, Seoul, Hong Kong…) last
    const isNum = sym => firstChar(sym) === '0–9';
    const sorted = [...state.symbols].sort((a, b) => isNum(a.symbol) - isNum(b.symbol) || a.symbol.localeCompare(b.symbol));
    const shown = state.letter === 'All' ? sorted : sorted.filter(s => firstChar(s.symbol) === state.letter);
    $('browse-count').textContent = state.letter === 'All'
        ? `${state.symbols.length.toLocaleString()} stocks you can add`
        : `${shown.length} of ${state.symbols.length.toLocaleString()} stocks`;
    const full = state.watchlist.size >= MAX_WATCHLIST;
    const list = $('browse-list');
    list.replaceChildren(...shown.map(s => stockRow(s, full)));
}

async function addSymbol(symbol) {
    state.adding.add(symbol);
    renderResults();
    try {
        const item = await api.addToWatchlist(symbol);
        state.watchlist.set(item.symbol, item);
        stream.add(item.symbol);
        renderWatchlist();
        toast(`Added ${item.symbol} to your watchlist`);
    } catch (err) {
        if (err instanceof ApiError && err.status === 409) {
            await loadWatchlist().catch(() => {}); // already there (e.g. added in another tab)
        } else {
            toast(errorText(err), 'error');
        }
    } finally {
        state.adding.delete(symbol);
        renderResults();
    }
}

async function removeSymbol(symbol) {
    state.removing.add(symbol);
    renderWatchlist();
    try {
        await api.removeFromWatchlist(symbol);
    } catch (err) {
        if (!(err instanceof ApiError && err.status === 404)) { // 404: already gone, fine
            toast(errorText(err), 'error');
            state.removing.delete(symbol);
            renderWatchlist();
            return;
        }
    }
    state.removing.delete(symbol);
    state.watchlist.delete(symbol);
    state.prices.delete(symbol);
    stream.remove(symbol);
    renderWatchlist();
    renderResults();
    toast(`Removed ${symbol}`);
}

// ================================================================ watchlist + live prices

function renderWatchlist() {
    const body = $('wl-body');
    body.replaceChildren();
    state.rows.clear();
    const n = state.watchlist.size;
    $('wl-count').textContent = n;
    $('wl-capacity').textContent = `${n} / ${MAX_WATCHLIST}`;
    $('wl-empty').hidden = n > 0;
    $('wl-table').hidden = n === 0;

    for (const item of state.watchlist.values()) {
        const tr = el('tr');
        const price = el('td', 'num price');
        const time = el('td', 'num muted time');
        const remove = el('button', 'link danger', state.removing.has(item.symbol) ? 'Removing…' : 'Remove');
        remove.disabled = state.removing.has(item.symbol);
        remove.addEventListener('click', () => removeSymbol(item.symbol));
        const action = el('td', 'action');
        action.append(remove);
        tr.append(el('td', 'sym', item.symbol), el('td', 'name', item.name ?? state.names.get(item.symbol) ?? ''), price, time, action);
        body.append(tr);
        state.rows.set(item.symbol, {price, time});
        paintPrice(item.symbol, null);
    }
}

function applyPrices(ticks) {
    for (const t of ticks) {
        const prev = state.prices.get(t.s);
        if (prev && t.q <= prev.q) continue; // never show an older price (the server guarantees this too)
        state.prices.set(t.s, t);
        paintPrice(t.s, prev);
    }
}

const priceFormat = new Intl.NumberFormat(undefined, {minimumFractionDigits: 2, maximumFractionDigits: 2});
const timeFormat = new Intl.DateTimeFormat(undefined, {hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false});

function paintPrice(symbol, prev) {
    const row = state.rows.get(symbol);
    const t = state.prices.get(symbol);
    if (!row) return;
    if (!t) {
        row.price.textContent = '—';
        row.time.textContent = 'waiting…';
        return;
    }
    row.price.textContent = priceFormat.format(t.p);
    row.price.title = t.src === 'LIVE' ? 'Live price' : t.src === 'DB' ? 'Last stored price' : 'Latest known price';
    row.time.textContent = timeFormat.format(t.ts);
    if (prev && t.p !== prev.p) {
        row.price.classList.remove('up', 'down');
        void row.price.offsetWidth; // restart the flash animation
        row.price.classList.add(t.p > prev.p ? 'up' : 'down');
    }
}

// ================================================================ banner, connection, toast

$('banner-refresh').addEventListener('click', async () => {
    $('banner').hidden = true;
    try {
        await loadWatchlist();
        toast('Watchlist refreshed');
    } catch (err) {
        toast(errorText(err), 'error');
    }
});
$('banner-close').addEventListener('click', () => ($('banner').hidden = true));

function setConnection(status) {
    const label = {live: 'Live', connecting: 'Connecting…', reconnecting: 'Reconnecting…', offline: 'Offline'}[status];
    const c = $('conn');
    c.textContent = label;
    c.className = `conn conn-${status}`;
}

let toastTimer;
function toast(message, kind = 'info') {
    const t = $('toast');
    t.textContent = message;
    t.className = `toast toast-${kind}`;
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (t.hidden = true), kind === 'error' ? 6000 : 2500);
}

function errorText(err) {
    if (err instanceof ApiError) return err.traceId ? `${err.message} (trace ${err.traceId})` : err.message;
    return 'Something went wrong. Please try again.';
}

function el(tag, className, text) {
    const e = document.createElement(tag);
    if (className) e.className = className;
    if (text !== undefined) e.textContent = text;
    return e;
}

// ================================================================ boot

const existing = auth.load();
if (existing) startApp(existing);
else showAuth();
