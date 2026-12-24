// Used only for the current document. Discovery is read-only. A button is clicked only on request.
(function (action) {
    function article() {
        var blocks = document.querySelectorAll('article,main,[role=main]'), best = '';
        for (var i = 0; i < blocks.length; i++) {
            if (!blocks[i].getClientRects().length || blocks[i].closest('[hidden],[aria-hidden=true]')) continue;
            var text = blocks[i].innerText || '';
            if (text.length > best.length) best = text;
        }
        return (best || (document.body && document.body.innerText) || '').trim();
    }
    function stamp() {
        var value = article(), hash = 0;
        if (!value || document.querySelector('article[aria-busy=true],main[aria-busy=true],[role=main][aria-busy=true]')) return null;
        for (var i = 0; i < value.length; i++) hash = (hash * 31 + value.charCodeAt(i)) | 0;
        return value.length + ':' + hash;
    }
    if (action === 'text') {
        // Keep the browser's existing limit on the WebView reply. Never save a truncated book.
        var body = article();
        return body.length > 1000000 ? false : body;
    }
    if (action === 'stamp') return stamp();

    // Keep page and chapter controls separate. A split chapter often has both on the same row.
    function kind(label) {
        // Many links include the destination title after a colon, or a page counter in brackets.
        label = (label || '').toLowerCase().split(/[:\uFF1A]/, 1)[0]
            .replace(/[\s<>«»‹›←→【】\u300a\u300b\u3008\u3009\uFF1C\uFF1E]/g, '')
            .replace(/[(\uFF08\[]\d+(?:\/\d+)?[)\uFF09\]]$/, '')
            .replace(/^(?:加载|载入|阅读|继续阅读|继续|进入|点击进入|点击|翻到)/, '');
        var m = /^(上|下|前|后|後)一?(页|頁|章[节節]?|节|節|篇|回|话|話)$/.exec(label)
            || /^(next|prev(?:ious)?)(page|chapter|part|episode)?$/.exec(label);
        if (!m) return '';
        var dir = /^(下|后|後|next)$/.test(m[1]) ? 'next' : 'prev';
        return dir + (!m[2] || /^(页|頁|page)$/.test(m[2]) ? 'Page' : 'Chapter');
    }

    var links = {}, buttons = {}, fallback = {};
    var controls = document.querySelectorAll('a,button,[role=button],[role=link],input[type=button],'
        + '[onclick],[data-href],[data-url],[data-link],link[rel~=prev],link[rel~=next]');
    for (var i = 0; i < controls.length; i++) {
        var el = controls[i], meta = el.tagName === 'LINK';
        if (!meta && (!el.getClientRects().length || el.disabled || el.closest('[hidden],[aria-hidden=true],'
                + '[aria-disabled=true],.disabled') || getComputedStyle(el).visibility === 'hidden')) continue;
        if (el.form && (el.type === 'submit' || el.type === 'reset')) continue;
        var key = kind(el.getAttribute('aria-label')) || kind(el.innerText) || kind(el.value) || kind(el.title);
        var rel = (el.getAttribute('rel') || '').toLowerCase().split(/\s+/);
        var dir = rel.indexOf('next') >= 0 ? 'next' : rel.indexOf('prev') >= 0 ? 'prev' : '';
        if (!key && !dir) continue;
        var href = (el.getAttribute('href') || '').trim();
        var target = href && href.charAt(0) !== '#' && !/^javascript:/i.test(href)
            ? href : el.getAttribute('data-href') || el.getAttribute('data-url') || el.getAttribute('data-link');
        if (target) {
            try {
                var url = new URL(target, document.baseURI);
                if (!/^https?:$/.test(url.protocol) || url.href.split('#')[0] === location.href.split('#')[0]) continue;
                target = url.href;
            } catch (e) { continue; }
        } else if (meta || el.tagName === 'A' && !el.onclick && !/^javascript:/i.test(href)
                && href.charAt(0) !== '#' && el.getAttribute('role') !== 'button') continue;

        if (!key || meta) {
            if (dir && target && (!fallback[dir] || !meta)) fallback[dir] = target;
            continue;
        }
        // Java applies the same-site and contents checks to each candidate. An ad or a duplicate
        // navigation bar at the top must not mask a usable control at the bottom.
        var options = links[key] || (links[key] = []);
        if (options.length < 16 && options.indexOf(target || '') < 0) options.push(target || '');
        if (!target && !buttons[key]) buttons[key] = el;
    }
    ['prev', 'next'].forEach(function (dir) {
        if (fallback[dir] && !links[dir + 'Page'] && !links[dir + 'Chapter'])
            links[dir + 'Page'] = [fallback[dir]];
    });
    if (action === 'links') return links;
    var selected = buttons[action];
    if (!selected) return false;
    var before = stamp();
    selected.click();
    return before;
})
