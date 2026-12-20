// REST client for the api-gateway (same origin). Every call sends the tab's session ID so
// watchlist changes made here aren't announced back to this tab (DESIGN.md §3.7).

export const sessionId = crypto.randomUUID();

const TOKEN_KEY = 'mockstocks.auth';

export class ApiError extends Error {
    constructor(status, message, traceId) {
        super(message);
        this.status = status;
        this.traceId = traceId;
    }
}

export const auth = {
    /** @returns {{token: string, expiresAt: number, user: {userId, name, email}} | null} */
    load() {
        const raw = sessionStorage.getItem(TOKEN_KEY);
        if (!raw) return null;
        const a = JSON.parse(raw);
        return a.expiresAt > Date.now() ? a : (sessionStorage.removeItem(TOKEN_KEY), null);
    },
    save(login) {
        const a = {token: login.token, expiresAt: Date.now() + login.expiresIn * 1000, user: login.user};
        sessionStorage.setItem(TOKEN_KEY, JSON.stringify(a));
        return a;
    },
    clear() {
        sessionStorage.removeItem(TOKEN_KEY);
    },
};

let onUnauthorized = () => {};
export function setUnauthorizedHandler(fn) {
    onUnauthorized = fn;
}

async function request(method, path, body) {
    const headers = {'X-Session-Id': sessionId};
    const a = auth.load();
    if (a) headers['Authorization'] = `Bearer ${a.token}`;
    if (body !== undefined) headers['Content-Type'] = 'application/json';

    let res;
    try {
        res = await fetch(path, {method, headers, body: body === undefined ? undefined : JSON.stringify(body)});
    } catch {
        throw new ApiError(0, 'Cannot reach the server. Check your connection and try again.', null);
    }
    const traceId = res.headers.get('X-Trace-Id');
    if (res.status === 204) return null;
    const data = await res.json().catch(() => null);
    if (!res.ok) {
        if (res.status === 401 && !path.startsWith('/api/auth/')) onUnauthorized();
        throw new ApiError(res.status, data?.message ?? `Request failed (${res.status})`, data?.traceId ?? traceId);
    }
    return data;
}

export const api = {
    register: (name, email, password) => request('POST', '/api/auth/register', {name, email, password}),
    login: (email, password) => request('POST', '/api/auth/login', {email, password}),
    symbols: () => request('GET', '/api/symbols'),
    watchlist: () => request('GET', '/api/watchlist'),
    addToWatchlist: symbol => request('POST', '/api/watchlist', {symbol}),
    removeFromWatchlist: symbol => request('DELETE', `/api/watchlist/${encodeURIComponent(symbol)}`),
    /** Latest prices for up to 100 symbols: [{symbol, price, ts, seq, src}]. */
    prices: symbols => request('GET', `/api/prices?symbols=${symbols.map(encodeURIComponent).join(',')}`),
};
