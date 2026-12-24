// Used only for the current document. Discovery is read-only. A button is clicked only on request.
(function (action, selector, token) {
    function articleRoot() {
        var blocks = document.querySelectorAll('article,main,[role=main]'), best = document.body, length = 0;
        for (var i = 0; i < blocks.length; i++) {
            if (!blocks[i].getClientRects().length || blocks[i].closest('[hidden],[aria-hidden=true]')) continue;
            var text = blocks[i].innerText || '';
            if (text.length > length) { best = blocks[i]; length = text.length; }
        }
        return best;
    }
    function article() {
        var root = articleRoot();
        return (root && root.innerText || '').trim();
    }
    function signature(value) {
        var hash = 0;
        for (var i = 0; i < value.length; i++) hash = (hash * 31 + value.charCodeAt(i)) | 0;
        return value.length + ':' + hash;
    }
    function stamp() {
        var root = articleRoot();
        if (!root || document.querySelector('article[aria-busy=true],main[aria-busy=true],[role=main][aria-busy=true]')) return null;
        var value = (root.innerText || '').trim();
        if (!value) return null;
        // A directory button can reveal a list outside the article without changing its text.
        return {text: signature(value), page: root === document.body ? '' : signature(document.body.innerText || '')};
    }
    if (action === 'text') {
        // Keep the browser's existing limit on the WebView reply. Never save a truncated book.
        var body = article();
        return body.length > 1000000 ? false : body;
    }
    if (action === 'stamp') return stamp();

    var candidates = 'a,area[href],button,[role=button],[role=link],[role=menuitem],[role=tab],input[type=button],'
        + '[onclick],[data-href],[data-url],[data-link],[data-target-url],select option,link[rel~=prev],link[rel~=next]';
    function visible(el) {
        if (el.disabled || el.closest('[hidden],[aria-hidden=true],[aria-disabled=true],.disabled,[inert],'
                + 'fieldset[disabled],optgroup[disabled]')) return false;
        if (el.tagName === 'OPTION') {
            if (getComputedStyle(el).display === 'none') return false;
            el = el.closest('select');
        }
        if (el && el.tagName === 'AREA') {
            var map = el.closest('map');
            return map && Array.prototype.some.call(document.images, function (image) {
                return image.useMap === '#' + map.name && visible(image);
            });
        }
        if (!el || !el.getClientRects().length || el.disabled
                || el.form && (el.type === 'submit' || el.type === 'reset' || el.type === 'image')) return false;
        var css = getComputedStyle(el);
        return css.visibility === 'visible' && css.pointerEvents !== 'none' && css.opacity !== '0';
    }
    function caption(el) {
        var image = el.querySelector('img[alt],svg title');
        return (el.getAttribute('aria-label') || (el.innerText || '').trim() || el.title || el.alt
            || (image && (image.alt || image.textContent)) || (el.tagName === 'INPUT' && el.value) || '')
            .replace(/\s+/g, ' ').trim();
    }
    // One literal navigation is a regular link. This keeps window.open in the reader and subjects it
    // to the same checks as a manual tap, without granting arbitrary scripts a WebView user gesture.
    function literalLink(code) {
        if (!code) return '';
        code = code.trim().replace(/;\s*(?:return\s+false\s*;?)?$/, '').trim();
        var match = /^(?:window\.)?location(?:\.href)?\s*=\s*(['"])([^'"\\\r\n]+)\1$/.exec(code)
            || /^(?:window\.)?location\.(?:assign|replace)\(\s*(['"])([^'"\\\r\n]+)\1\s*\)$/.exec(code)
            || /^(?:window\.)?open\(\s*(['"])([^'"\\\r\n]+)\1\s*(?:,\s*['"]_(?:self|blank)['"]\s*)?\)$/.exec(code);
        return match ? match[2] : '';
    }
    // Only retain weak references. A delayed tap must never operate a replacement button at the same index.
    var controls = document.querySelectorAll(candidates + ',li,span,div,td,img,[tabindex]');
    if (action === 'tap') {
        var saved = window.__candyReadingControls;
        if (!saved) return false;
        for (var j = 0; j < controls.length; j++) {
            var button = controls[j], binding = saved.get(button);
            if (!binding || binding.id !== token) continue;
            if (!visible(button) || binding.label !== caption(button) || binding.href !== button.getAttribute('href')
                    || binding.handler !== button.onclick || binding.value !== button.value) return false;
            var before = stamp();
            if (button.tagName === 'OPTION') {
                var select = button.closest('select');
                if (select !== binding.select || select.onchange !== binding.change || button.selected) return false;
                select.selectedIndex = button.index;
                select.dispatchEvent(new Event('change', {bubbles: true}));
            } else if (typeof button.click === 'function') button.click();
            else return false;
            return before;
        }
        return false;
    }

    // Offsets are in visible UTF-16 text without whitespace. Keep enough context to relocate links
    // after the chapter cleaner has removed headings, navigation, hard wraps or watermarks.
    var root;
    try { if (selector) root = document.querySelector(selector); } catch (ignored) {}
    root = root || articleRoot();
    var links = {items: [], actions: {}}, fallback = {};
    if (action === 'document') {
        links.text = (root && root.innerText || '').trim();
        if (links.text.length > 1000000) return false;
    }
    var positions = new Map(), parts = [], length = 0;
    if (root) {
        var walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
            acceptNode: function (node) {
                if (node.nodeType === 3) return NodeFilter.FILTER_ACCEPT;
                if (node.matches('script,style,noscript,template,select,[hidden]')
                        || getComputedStyle(node).display === 'none') return NodeFilter.FILTER_REJECT;
                return NodeFilter.FILTER_ACCEPT;
            }
        });
        positions.set(root, 0);
        for (var node; length < 1100000 && (node = walker.nextNode()); ) {
            if (node.nodeType !== 3) { positions.set(node, length); continue; }
            if (getComputedStyle(node.parentElement).visibility !== 'visible') continue;
            var chunk = node.data.replace(/\s/g, '');
            length += chunk.length;
            parts.push(chunk);
        }
    }
    var flat = parts.join('');
    function range(el, text) {
        var pos = positions.get(el);
        if (pos === undefined) return null;
        if (text === undefined) text = flat.slice(pos, pos + 24);
        if (!text || flat.slice(pos, pos + text.length) !== text) return null;
        var end = pos + text.length;
        return [pos, text, flat.slice(Math.max(0, pos - 12), pos), flat.slice(end, end + 12)];
    }
    function anchor(hash) {
        if (!hash) return null;
        var name;
        try { name = decodeURIComponent(hash.slice(1)); } catch (ignored) { return null; }
        var target = document.getElementById(name) || document.getElementsByName(name)[0];
        return range(target || (name.toLowerCase() === 'top' ? root : null));
    }
    links.anchor = anchor(location.hash);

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

    var bindings = new WeakMap();
    window.__candyReadingControls = bindings;
    for (var i = 0; i < controls.length; i++) {
        var el = controls[i], meta = el.tagName === 'LINK';
        // Delegated click listeners are not reflected by onclick. Keep the outer pointer region,
        // not each decorative child of a link, button or form control.
        if (!el.matches(candidates) && (getComputedStyle(el).cursor !== 'pointer' || !el.parentElement
                || getComputedStyle(el.parentElement).cursor === 'pointer'
                || el.closest('a,button,label,form,select,[role=button],[role=link]'))) continue;
        if (!meta && !visible(el)) continue;
        var option = el.tagName === 'OPTION', label = caption(el);
        var key = kind(el.getAttribute('aria-label')) || kind(el.innerText) || kind(el.value) || kind(el.title);
        var rel = (el.getAttribute('rel') || '').toLowerCase().split(/\s+/);
        var dir = rel.indexOf('next') >= 0 ? 'next' : rel.indexOf('prev') >= 0 ? 'prev' : '';
        var href = (el.getAttribute('href') || '').trim();
        var script = /^javascript:/i.test(href);
        var target = href && href.charAt(0) !== '#' && !script ? href
            : el.getAttribute('data-href') || el.getAttribute('data-url') || el.getAttribute('data-link')
            || el.getAttribute('data-target-url') || literalLink(el.getAttribute('onclick'))
            || (script && !el.onclick && literalLink(href.slice(11)));
        if (option) {
            var parent = el.closest('select');
            if (parent.multiple || !el.value || el.selected) continue;
            if (!target && !parent.onchange && !parent.getAttribute('onchange')) {
                if (/^(?:https?:\/\/|[./?#])|\.html?(?:$|[?#])/i.test(el.value)) target = el.value;
                else if (parent.form) continue;
            }
        }
        if (!target && href.charAt(0) === '#' && !el.onclick) target = href;
        var jump = null, local = false;
        if (target) {
            try {
                var url = new URL(target, document.baseURI);
                if (!/^https?:$/.test(url.protocol)) continue;
                target = url.href;
                if (target.split('#')[0] === location.href.split('#')[0]) {
                    local = true;
                    if (!el.onclick) jump = anchor(url.hash);
                    if (!jump) target = null; // The site's hash router may replace the text in place.
                }
            } catch (e) { continue; }
        } else if (meta || el.tagName === 'A' && !el.onclick && !script && !href
                && !/^(button|link)$/.test(el.getAttribute('role')) && getComputedStyle(el).cursor !== 'pointer') continue;

        if (!meta) {
            var item = {label: label, url: target || ''};
            // A delegated click handler on a container must not steal taps on its child links.
            var at = el !== root && !el.querySelector(candidates) && range(el, (el.innerText || '').replace(/\s/g, ''));
            if (at) item.at = at;
            if (jump) item.jump = jump;
            if (!target || local) {
                item.tap = i;
                bindings.set(el, {id: i, label: label, href: el.getAttribute('href'),
                    handler: el.onclick, value: el.value, select: option && parent, change: option && parent.onchange});
                if (!target && key && links.actions[key] === undefined) links.actions[key] = i;
            }
            links.items.push(item);
        }
        if (local && target) continue;
        if (!key || meta) {
            if (dir && target && (!fallback[dir] || !meta)) fallback[dir] = target;
            continue;
        }
        // Java applies the same-site and contents checks to each candidate. An ad or a duplicate
        // navigation bar at the top must not mask a usable control at the bottom.
        var options = links[key] || (links[key] = []);
        if (options.length < 16 && options.indexOf(target || '') < 0) options.push(target || '');
    }
    ['prev', 'next'].forEach(function (dir) {
        if (fallback[dir] && !links[dir + 'Page'] && !links[dir + 'Chapter'])
            links[dir + 'Page'] = [fallback[dir]];
    });
    return links;
})
