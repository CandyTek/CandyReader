(function (action, x, y) {
    var state = window.__candyElementPicker;
    function selectable(node) {
        return node && node !== document.body && node !== document.documentElement
            && document.documentElement.contains(node);
    }
    function visible(node) {
        return selectable(node) && node.getClientRects().length && getComputedStyle(node).visibility === 'visible'
            && /^[A-Za-z_][A-Za-z0-9_-]{0,79}$/.test(node.localName);
    }
    function sibling(node, direction) {
        while ((node = node[direction])) if (visible(node)) return node;
        return null;
    }
    function firstChild(node) {
        var child = node.firstElementChild;
        return !child || visible(child) ? child : sibling(child, 'nextElementSibling');
    }
    function setPath(hit) {
        state = window.__candyElementPicker = { path: [], index: 0 };
        while (selectable(hit) && state.path.length < 64) {
            if (visible(hit)) state.path.push(hit);
            hit = hit.parentElement;
        }
    }
    if (action === 'pick') {
        var viewport = window.visualViewport;
        // Touch coordinates are relative to the visible portion after pinch zoom and pan.
        var px = viewport ? viewport.offsetLeft + x * viewport.width : x * innerWidth;
        var py = viewport ? viewport.offsetTop + y * viewport.height : y * innerHeight;
        var hit = document.elementFromPoint(px, py);
    }
    if (action === 'confirm') {
        if (!state || !state.preview || !unique(state.selector, state.path[state.index])) return null;
        return [state.selector];
    }
    if (state && state.mark && typeof state.mark.cancel === 'function') state.mark.cancel();
    if (action === 'close') {
        delete window.__candyElementPicker;
        return;
    }
    if (action === 'pick') setPath(hit);
    if (!state) return null;
    state.preview = false;
    if (action === 'larger' && state.index + 1 < state.path.length) state.index++;
    if (action === 'smaller') {
        if (state.index > 0) state.index--;
        else if (selectable(state.path[0])) {
            // A sibling chosen with an arrow has no previously tapped descendant.
            var child = firstChild(state.path[0]);
            if (child) setPath(child);
        }
    }
    var target = state.path[state.index];
    if (!selectable(target)) return null;
    if (action === 'previous' || action === 'next') {
        var adjacent = sibling(target, action + 'ElementSibling');
        if (adjacent) {
            setPath(adjacent);
            target = adjacent;
            target.scrollIntoView({block: 'nearest', inline: 'nearest'});
        }
    }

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
        if (!ident.test(tag)) break;
        if (ident.test(node.id) && unique('#' + node.id, node)) {
            parts.unshift('#' + node.id);
            break;
        }
        var segment = tag;
        for (var i = 0; i < node.classList.length && i < 6; i++) {
            var name = node.classList[i];
            if (!ident.test(name)) continue;
            segment += '.' + name;
            if (unique(segment, node)) break;
        }
        if (segment !== tag && unique(segment, node)) { parts.unshift(segment); break; }
        var parent = node.parentElement;
        if (!parent) return null;
        var position = 1, ambiguous = false;
        for (var other = parent.firstElementChild; other; other = other.nextElementSibling) {
            if (other === node || other.localName !== tag) continue;
            if (other.matches(segment)) ambiguous = true;
            if (other.compareDocumentPosition(node) & 4) position++;
        }
        if (ambiguous) segment += ':nth-of-type(' + position + ')';
        parts.unshift(segment);
    }
    var selector = parts.join(' > ');
    if (!selector || !unique(selector, target)) return null;
    var result = [selector, state.index > 0 || !!firstChild(target), state.index + 1 < state.path.length,
        !!sibling(target, 'previousElementSibling'), !!sibling(target, 'nextElementSibling')];
    if (action === 'hide') {
        if (state.selector !== selector) return null;
        var inline = target.style;
        var display = inline.getPropertyValue('display'), priority = inline.getPropertyPriority('display');
        inline.setProperty('display', 'none', 'important');
        state.mark = {cancel: function () {
            if (inline.display === 'none' && inline.getPropertyPriority('display') === 'important')
                inline.setProperty('display', display, priority);
        }};
        state.preview = true;
        return result;
    }
    state.selector = selector;
    var highlight = { outline: '3px solid #ff6038', outlineOffset: '-3px', backgroundColor: 'rgba(255,112,72,.28)' };
    try {
        state.mark = target.animate([highlight, highlight], {duration: 1000, iterations: Infinity});
        if (!state.mark || typeof state.mark.cancel !== 'function') throw Error();
    } catch (ignored) {
        // Older WebViews and pages that replace Element.animate still allow picking.
        var style = target.style;
        var old = ['outline', 'outline-offset'].map(function (key) {
            return [key, style.getPropertyValue(key), style.getPropertyPriority(key)];
        });
        style.setProperty('outline', highlight.outline, 'important');
        style.setProperty('outline-offset', highlight.outlineOffset, 'important');
        state.mark = {cancel: function () {
            old.forEach(function (v) { style.setProperty(v[0], v[1], v[2]); });
        }};
    }
    return result;
})
