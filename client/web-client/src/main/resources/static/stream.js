// Live price stream over the WebSocket (DESIGN.md §6). Keeps the set of wanted symbols and re-subscribes to
// all of them after every reconnect. Reconnects with exponential backoff (0.5 s to 10 s, with jitter).

const PING_MS = 30_000;              // the server closes connections idle for 90 s
const PONG_TIMEOUT_MS = 10_000;      // no pong by then: the connection is dead even if it looks open
const BACKOFF_MIN_MS = 500;
const BACKOFF_MAX_MS = 10_000;
const CLOSE_AUTH = 1008;             // bad or expired token: don't reconnect

export class PriceStream {
    /**
     * @param {() => string} tokenFn       current JWT
     * @param {string} sessionId           this tab's ID
     * @param {object} handlers            onPrices(ticks, kind), onStatus(state), onWatchlistChanged(msg),
     *                                     onAuthLost(), onError(msg)
     */
    constructor(tokenFn, sessionId, handlers) {
        this.tokenFn = tokenFn;
        this.sessionId = sessionId;
        this.h = handlers;
        this.wanted = new Set();
        this.ws = null;
        this.attempt = 0;
        this.stopped = true;
        this.reqSeq = 0;
    }

    start() {
        this.stopped = false;
        this.#connect();
    }

    stop() {
        this.stopped = true;
        clearTimeout(this.retryTimer);
        if (this.ws) this.#drop(this.ws);
        this.h.onStatus('offline');
    }

    /** Replace the whole wanted set (e.g. after loading the watchlist). */
    setSymbols(symbols) {
        const next = new Set(symbols);
        const removed = [...this.wanted].filter(s => !next.has(s));
        const added = [...next].filter(s => !this.wanted.has(s));
        this.wanted = next;
        if (removed.length) this.#send('unsubscribe', removed);
        if (added.length) this.#send('subscribe', added);
    }

    add(symbol) {
        if (this.wanted.has(symbol)) return;
        this.wanted.add(symbol);
        this.#send('subscribe', [symbol]);
    }

    remove(symbol) {
        if (!this.wanted.delete(symbol)) return;
        this.#send('unsubscribe', [symbol]);
    }

    #url(token) {
        const proto = location.protocol === 'https:' ? 'wss' : 'ws';
        const q = new URLSearchParams({token, sid: this.sessionId});
        return `${proto}://${location.host}/ws/stream?${q}`;
    }

    #connect() {
        if (this.stopped) return;
        // An expired token is refused at the handshake (HTTP 401), which the browser only reports as close 1006,
        // so check expiry here instead of reconnecting forever.
        const token = this.tokenFn();
        if (!token) {
            this.h.onAuthLost();
            return;
        }
        this.h.onStatus(this.attempt === 0 ? 'connecting' : 'reconnecting');
        const ws = new WebSocket(this.#url(token));
        this.ws = ws;

        ws.onopen = () => {
            this.attempt = 0;
            this.h.onStatus('live');
            if (this.wanted.size) this.#send('subscribe', [...this.wanted]);
            clearInterval(this.pingTimer);
            this.pingTimer = setInterval(() => this.#ping(ws), PING_MS);
        };

        ws.onmessage = e => {
            const msg = JSON.parse(e.data);
            switch (msg.type) {
                case 'ticks':
                case 'snapshot':
                    this.h.onPrices(msg.data, msg.type);
                    break;
                case 'watchlist_changed':
                    this.h.onWatchlistChanged(msg);
                    break;
                case 'error':
                    if (msg.code === 'UNAUTHORIZED') break; // followed by close 1008
                    this.h.onError(`${msg.message} (trace ${msg.traceId})`);
                    break;
                case 'pong':
                    clearTimeout(this.pongTimer);
                    break;
                default:
                    break; // subscribed, unsubscribed
            }
        };

        ws.onclose = e => {
            if (this.ws !== ws) return;     // an old socket closing after we replaced it
            if (e.code === CLOSE_AUTH) {
                this.#drop(ws);
                this.h.onAuthLost();
                return;
            }
            // 1001 (server going away), 1013 (we fell behind), network loss: reconnect
            this.#reconnect(ws);
        };
    }

    /** App-level ping; a missing pong means a half-dead connection, so replace it. */
    #ping(ws) {
        this.#send('ping');
        clearTimeout(this.pongTimer);
        this.pongTimer = setTimeout(() => {
            if (this.ws === ws) this.#reconnect(ws);
        }, PONG_TIMEOUT_MS);
    }

    #drop(ws) {
        clearInterval(this.pingTimer);
        clearTimeout(this.pongTimer);
        ws.onclose = ws.onmessage = null;
        if (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING) ws.close();
        if (this.ws === ws) this.ws = null;
    }

    #reconnect(ws) {
        this.#drop(ws);
        if (this.stopped) return;
        const delay = Math.min(BACKOFF_MAX_MS, BACKOFF_MIN_MS * 2 ** this.attempt++);
        this.h.onStatus('reconnecting');
        clearTimeout(this.retryTimer);
        this.retryTimer = setTimeout(() => this.#connect(), delay * (0.5 + Math.random() / 2));
    }

    #send(type, symbols) {
        if (!this.ws || this.ws.readyState !== WebSocket.OPEN) return; // resent on (re)connect
        const msg = symbols ? {type, reqId: `r${++this.reqSeq}`, symbols} : {type};
        this.ws.send(JSON.stringify(msg));
    }
}
