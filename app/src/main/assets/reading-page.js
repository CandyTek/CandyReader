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

    var found = {}, controls = document.querySelectorAll(
        'a,button,[role=button],input[type=button],link[rel~=prev],link[rel~=next]');
    for (var i = 0; i < controls.length; i++) {
        var el = controls[i], meta = el.tagName === 'LINK';
        if (!meta && (!el.getClientRects().length || el.disabled || el.getAttribute('aria-disabled') === 'true'
                || el.closest('[hidden],[aria-hidden=true],.disabled') || getComputedStyle(el).visibility === 'hidden')) continue;
        if (el.form && el.type === 'submit') continue;
        var label = (el.getAttribute('aria-label') || el.innerText || el.value || el.title || '')
            .toLowerCase().replace(/[\s<>«»‹›←→【】]/g, '');
        var rel = (el.getAttribute('rel') || '').toLowerCase().split(/\s+/);
        var dir = rel.indexOf('next') >= 0 || /^(?:下(?:一)?[页頁章篇节節回]|next(?:page|chapter|part)?)$/.test(label)
            ? 'next' : rel.indexOf('prev') >= 0 || /^(?:上(?:一)?[页頁章篇节節回]|prev(?:ious)?(?:page|chapter|part)?)$/.test(label)
            ? 'prev' : '';
        if (!dir || found[dir] && !found[dir].meta) continue;
        var href = (el.getAttribute('href') || '').trim();
        var target = href && href.charAt(0) !== '#' && !/^javascript:/i.test(href)
            ? el.href : el.getAttribute('data-href') || el.getAttribute('data-url') || el.getAttribute('data-link');
        if (target) {
            try {
                var url = new URL(target, document.baseURI);
                if (!/^https?:$/.test(url.protocol) || url.href === location.href) continue;
                target = url.href;
            } catch (e) { continue; }
        } else if (meta || el.tagName === 'A' && !el.onclick && !/^javascript:/i.test(href)
                && href.charAt(0) !== '#' && el.getAttribute('role') !== 'button') continue;
        found[dir] = {element: el, meta: meta, link: [target || '', /[章节節回]|chapter/.test(label)]};
    }
    if (action === 'links') return [found.prev && found.prev.link, found.next && found.next.link];
    var selected = found[action];
    if (!selected || selected.link[0]) return null;
    var before = stamp();
    selected.element.click();
    return before;
})
