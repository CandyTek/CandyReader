// Page-world runner. No Android interface or privileged callbacks are exposed to the page.
(function (opts, task) {
    if (location.href !== opts.url) return;
    var log = [], timers = [], requests = [], stopped = false, active = 0, settled = false;
    var slot = window[opts.key] = {}, menuKey = opts.menu, commands = [], answer;
    var actual = window.console;
    function format(x) {
        try { return typeof x === 'object' ? JSON.stringify(x, null, 2) : String(x); }
        catch (_) { return String(x); }
    }
    function finish() {
        if (settled && active === 0 && !stopped) {
            answer[2] = log.join('\n').slice(0, 16000);
            answer[4] = commands.map(function (c) { return c.name; });
            if (!opts.command) {
                if (commands.length) window[menuKey] = commands;
                else delete window[menuKey];
            }
            slot.result = answer;
        }
    }
    function fail(e) {
        if (stopped) return;
        var message = String(e), trace = String(e && e.stack || '');
        var at = trace.match(/CandyScript-[\w-]+\.js:(\d+):(\d+)/);
        answer = ['error', message.slice(0, 16000), '', message.length > 16000, [],
            at ? Math.max(1, Number(at[1]) - opts.lines) : 0];
        settled = true;
        active = 0;
        finish();
    }
    slot.stop = function () {
        stopped = true;
        timers.forEach(function (id) { window.clearTimeout(id); window.clearInterval(id); });
        requests.forEach(function (r) { r.abort(); });
        delete window[opts.key];
    };
    var logger = Object.create(actual);
    ['log','info','warn','error','debug'].forEach(function (level) {
        logger[level] = function () {
            if (log.length < 100) log.push(level + '  ' + Array.prototype.map.call(arguments, format).join(' ').slice(0, 2000));
            actual[level].apply(actual, arguments);
        };
    });
    function schedule(repeat) {
        return function (fn, delay) {
            if (stopped) return;
            var args = Array.prototype.slice.call(arguments, 2);
            var id = window[repeat ? 'setInterval' : 'setTimeout'](function () {
                if (!stopped) try { fn.apply(window, args); } catch (e) { fail(e); }
            }, delay);
            timers.push(id);
            return id;
        };
    }
    function style(css) {
        var el = document.createElement('style');
        el.textContent = css;
        (document.head || document.documentElement).appendChild(el);
        return el;
    }
    // Values are scoped to this origin and script. Private tabs use a page-local store.
    var prefix = 'candy.script.' + opts.id + '.';
    var memory = opts.privateTab ? (window[opts.storage] || (window[opts.storage] = Object.create(null))) : null;
    function get(name, fallback) {
        var raw = memory ? memory[prefix + name] : localStorage.getItem(prefix + name);
        return raw == null ? fallback : JSON.parse(raw);
    }
    function set(name, value) {
        if (memory) memory[prefix + name] = JSON.stringify(value);
        else localStorage.setItem(prefix + name, JSON.stringify(value));
    }
    function remove(name) {
        if (memory) delete memory[prefix + name];
        else localStorage.removeItem(prefix + name);
    }
    function list() {
        return Object.keys(memory || localStorage).filter(function (k) {
            return k.indexOf(prefix) === 0;
        }).map(function (k) { return k.slice(prefix.length); });
    }
    function register(name, fn) {
        if (commands.length < 50 && typeof fn === 'function')
            return commands.push({name: String(name).slice(0, 120), run: fn});
    }
    function resource(name) {
        if (Object.prototype.hasOwnProperty.call(opts.resources, name)) return opts.resources[name].url;
    }
    function text(name) {
        var url = resource(name);
        if (url) return decodeURIComponent(Array.prototype.map.call(atob(url.split(',')[1]), function (c) {
            return '%' + ('0' + c.charCodeAt(0).toString(16)).slice(-2);
        }).join(''));
    }
    function xhr(d) {
        if (!opts.network) throw Error(opts.off);
        var r = new XMLHttpRequest();
        r.open(d.method || 'GET', d.url, true);
        Object.keys(d.headers || {}).forEach(function (k) { r.setRequestHeader(k, d.headers[k]); });
        r.timeout = d.timeout || 20000;
        if (d.responseType) r.responseType = d.responseType;
        ['load','error','abort','timeout','progress','readystatechange'].forEach(function (event) {
            r['on' + event] = function () {
                if (!stopped && d['on' + event]) try { d['on' + event](r); } catch (e) { fail(e); }
            };
        });
        r.onloadend = function () { active = Math.max(active - 1, 0); finish(); };
        requests.push(r);
        active++;
        r.send(d.data == null ? null : d.data);
        return r;
    }
    var api = {GM_addStyle:style, GM_getValue:get, GM_setValue:set, GM_deleteValue:remove,
        GM_listValues:list, GM_registerMenuCommand:register, GM_getResourceURL:resource,
        GM_getResourceText:text, GM_xmlhttpRequest:xhr};
    try {
        var args = [logger, schedule(false), schedule(true)];
        opts.apis.forEach(function (key) { args.push(opts.grants.indexOf(key) >= 0 ? api[key] : undefined); });
        var value = opts.command ? window[menuKey][opts.index].run() : task.apply(window, args);
        Promise.resolve(value).then(function (value) {
            if (settled || stopped) return;
            var s = value === undefined ? null : String(format(value));
            answer = ['ok', s === null ? null : s.slice(0, 16000), '', s !== null && s.length > 16000, []];
            settled = true;
            finish();
        }).catch(fail);
    } catch (e) { fail(e); }
    return true;
})
