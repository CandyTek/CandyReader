// The reading view can reflow hard wraps or strip watermarks. Match each spoken phrase
// independently, ignoring whitespace, and keep offsets into the original text nodes.
(function (selector, selectionOnly) {
    if (window.__candySpeech) window.__candySpeech.close();
    var root, selection = window.getSelection(), selected;
    if (selectionOnly && selection && selection.rangeCount && !selection.isCollapsed) {
        selected = selection.getRangeAt(0).cloneRange();
        root = selected.commonAncestorContainer;
        if (root.nodeType === 3) root = root.parentElement;
    } else {
        try { if (selector) root = document.querySelector(selector); } catch (ignored) {}
    }
    if (!root) {
        var best = 0;
        document.querySelectorAll('article,main,[role=main]').forEach(function (el) {
            var n = (el.innerText || '').length;
            if (n > best) { best = n; root = el; }
        });
    }
    root = root || document.body;
    if (!root) return;
    var runs = [], parts = [], length = 0;
    var walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
        acceptNode: function (node) {
            if (selected && !selected.intersectsNode(node)) return NodeFilter.FILTER_REJECT;
            if (node.nodeType === 3) return NodeFilter.FILTER_ACCEPT;
            if (node.matches('script,style,noscript,template,[hidden]') ||
                    getComputedStyle(node).display === 'none') return NodeFilter.FILTER_REJECT;
            return NodeFilter.FILTER_SKIP;
        }
    });
    for (var node; length < 1100000 && (node = walker.nextNode()); ) {
        var start = selected && node === selected.startContainer ? selected.startOffset : 0;
        var end = selected && node === selected.endContainer ? selected.endOffset : node.length;
        var data = node.data.slice(start, Math.min(end, start + 1100000));
        var clean = data.replace(/\s/g, '');
        if (!clean.length) continue;
        runs.push({pos: length, node: node, start: start, size: clean.length,
            spaces: clean.length !== data.length, offsets: null});
        parts.push(clean);
        length += clean.length;
    }
    var flat = parts.join(''), cursor = 0, known = new Map(), base = -1, phrase = '';
    var css = window.CSS && CSS.highlights && typeof Highlight === 'function';
    var style = document.createElement('style');
    style.textContent = '::highlight(candy-speech-phrase){background:#ffeb9e;color:#242015}' +
        '::highlight(candy-speech-word){background:#24574d;color:white}';
    if (css) (document.head || root).appendChild(style);

    function runAt(pos) {
        var lo = 0, hi = runs.length;
        while (lo + 1 < hi) {
            var mid = (lo + hi) >>> 1;
            if (runs[mid].pos <= pos) lo = mid;
            else hi = mid;
        }
        return runs[lo];
    }
    function offsetAt(run, pos) {
        var i = pos - run.pos;
        if (!run.spaces) return run.start + i;
        // Resolve whitespace only in nodes actually reached by the voice, once per node.
        if (!run.offsets) {
            run.offsets = new Uint32Array(run.size);
            var data = run.node.data, count = 0;
            for (var j = run.start; j < data.length && count < run.size; j++) {
                if (!/\s/.test(data.charAt(j))) run.offsets[count++] = j;
            }
        }
        return run.offsets[i];
    }
    function paint(name, start, end, follow) {
        if (css) CSS.highlights.delete(name);
        if (start < 0 || end <= start || end > length) return;
        var a = runAt(start), b = runAt(end - 1);
        if (!root.contains(a.node) || !root.contains(b.node)) return;
        var from = offsetAt(a, start), to = offsetAt(b, end - 1) + 1;
        if (from > a.node.length || to > b.node.length) return;
        var range = document.createRange();
        range.setStart(a.node, from);
        range.setEnd(b.node, to);
        if (range.toString().replace(/\s/g, '') !== flat.slice(start, end)) return;
        if (css) CSS.highlights.set(name, new Highlight(range));
        if (follow) {
            var rect = range.getBoundingClientRect();
            if (rect.height && (rect.bottom < 0 || rect.top >= innerHeight || (rect.top < 0 && rect.bottom < innerHeight))) {
                a.node.parentElement.scrollIntoView({block: 'nearest'});
                rect = range.getBoundingClientRect();
                if (rect.bottom < 0 || rect.top < 0 || rect.top >= innerHeight)
                    window.scrollBy(0, rect.top - innerHeight / 3);
            }
        }
    }
    window.__candySpeech = {
        show: function (key, text, follow) {
            phrase = text;
            var query = text.replace(/\s/g, '');
            base = known.has(key) ? known.get(key) : flat.indexOf(query, cursor);
            if (base < 0) base = flat.indexOf(query);
            if (base >= 0) { known.set(key, base); cursor = base + query.length; }
            if (css) CSS.highlights.delete('candy-speech-word');
            paint('candy-speech-phrase', base, base + query.length, follow);
        },
        word: function (a, b, follow) {
            if (base < 0) return;
            paint('candy-speech-word', base + phrase.slice(0, a).replace(/\s/g, '').length,
                base + phrase.slice(0, b).replace(/\s/g, '').length, follow);
        },
        close: function () {
            if (css) {
                CSS.highlights.delete('candy-speech-phrase');
                CSS.highlights.delete('candy-speech-word');
                style.remove();
            }
            delete window.__candySpeech;
        }
    };
    return root.closest('[lang]') && root.closest('[lang]').lang || '';
})
