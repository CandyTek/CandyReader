(function (action, x, y) {
    var state = window.__candyElementPicker;
    if (state && state.mark) state.mark.cancel();
    if (action === 'close') {
        delete window.__candyElementPicker;
        return;
    }
    function selectable(node) {
        return node && node.isConnected && node !== document.body && node !== document.documentElement;
    }
    if (action === 'pick') {
        var viewport = window.visualViewport;
        var hit = document.elementFromPoint(x * (viewport ? viewport.width : innerWidth),
                                            y * (viewport ? viewport.height : innerHeight));
        state = window.__candyElementPicker = { path: [], index: 0 };
        while (selectable(hit) && state.path.length < 64) {
            state.path.push(hit);
            hit = hit.parentElement;
        }
    }
    if (!state) return null;
    if (action === 'larger' && state.index + 1 < state.path.length) state.index++;
    if (action === 'smaller' && state.index > 0) state.index--;
    var target = state.path[state.index];
    if (!selectable(target)) return null;

    // Anchor to a named element where possible. Use sibling position only to resolve ambiguity.
    var ident = /^[A-Za-z_][A-Za-z0-9_-]{0,79}$/;
    function unique(selector, element) {
        var matches = document.querySelectorAll(selector);
        return matches.length === 1 && matches[0] === element;
    }
    var parts = [];
    for (var node = target; node && parts.length < 64; node = node.parentElement) {
        if (node === document.body) { parts.unshift('body'); break; }
        var tag = node.localName;
        if (!ident.test(tag)) return null;
        if (ident.test(node.id) && unique('#' + node.id, node)) {
            parts.unshift('#' + node.id);
            break;
        }
        var segment = tag;
        for (var name of Array.from(node.classList).slice(0, 6)) {
            if (!ident.test(name)) continue;
            segment += '.' + name;
            if (unique(segment, node)) break;
        }
        if (segment !== tag && unique(segment, node)) { parts.unshift(segment); break; }
        var parent = node.parentElement;
        if (!parent) return null;
        var siblings = Array.from(parent.children);
        if (siblings.some(function (other) { return other !== node && other.matches(segment); })) {
            segment += ':nth-of-type(' + (1 + siblings.slice(0, siblings.indexOf(node))
                .filter(function (other) { return other.localName === tag; }).length) + ')';
        }
        parts.unshift(segment);
    }
    var selector = parts.join(' > ');
    if (!unique(selector, target)) return null;
    var highlight = { outline: '3px solid #ff6038', outlineOffset: '-3px', backgroundColor: 'rgba(255,112,72,.28)' };
    state.mark = target.animate([highlight, highlight], {duration: 1000, iterations: Infinity});
    return [selector, state.index > 0, state.index + 1 < state.path.length];
})
