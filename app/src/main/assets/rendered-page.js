(function (requested) {
    var root = document.documentElement, inert, copy;
    function clone() {
        if (!copy) {
            inert = document.implementation.createHTMLDocument('');
            copy = inert.importNode(root, true);
        }
        return copy;
    }

    var imgs = root.querySelectorAll('img'), targets, seen = new Set(), sum = 0;
    for (var j = 0; j < imgs.length && j < 4000 && sum < 1600000; j++) {
        try {
            var img = imgs[j], u = img.src;
            if (!img.complete || !img.naturalWidth || img.naturalWidth > 256 || img.naturalHeight > 256 ||
                seen.has(u)) continue;
            if (!(/\/(?:fonts?|glyphs?|characters?|chars?)\//i.test(u) ||
                img.style.width === '1em' || img.style.height === '1em')) {
                if (!img.className || !img.parentElement || img.parentElement.tagName !== 'P') continue;
                var box = img.getBoundingClientRect(), em = parseFloat(getComputedStyle(img.parentElement).fontSize);
                if (!(box.width >= em * 0.6 && box.width <= em * 1.5 &&
                      box.height >= em * 0.6 && box.height <= em * 1.5)) continue;
            }
            var cv = document.createElement('canvas');
            cv.width = img.naturalWidth;
            cv.height = img.naturalHeight;
            cv.getContext('2d').drawImage(img, 0, 0);
            var png = cv.toDataURL('image/png');
            if (png.length > 128000) continue;
            if (!targets) targets = clone().querySelectorAll('img');
            targets[j].setAttribute('data-reader-glyph', png);
            seen.add(u);
            sum += png.length;
        } catch (e) {}
    }

    // Stylesheet rules can hide duplicate paragraphs while leaving them in outerHTML.
    // Preserve the displayed rows in the snapshot taken for either reading entry point.
    var rows = root.querySelectorAll('div[class] > p'), copies;
    for (var r = 0; r < rows.length && r < 5000; r++) {
        var row = rows[r].parentElement;
        if (row.parentElement.childElementCount < 3 || row.getClientRects().length ||
                getComputedStyle(row).display !== 'none') continue;
        if (!copies) copies = clone().querySelectorAll('div[class] > p');
        copies[r].parentElement.hidden = true;
    }
    if (root.querySelector('div > div > p img[class]')) clone().setAttribute('data-reader-layout', '');

    var frames = root.querySelectorAll('iframe'), slots;
    for (var i = 0; i < frames.length && i < 32; i++) {
        try {
            var f = frames[i], d = f.contentDocument;
            if (!d || !d.body || !/^about:(blank|srcdoc)$/.test(d.URL) || f.clientHeight < 100 ||
                f.clientWidth < 100 || !d.body.querySelector('p') || d.body.textContent.trim().length < 60) continue;
            if (!slots) slots = clone().querySelectorAll('iframe');
            var article = inert.createElement('article');
            for (var child = d.body.firstChild; child; child = child.nextSibling)
                article.appendChild(inert.importNode(child, true));
            slots[i].parentNode.insertBefore(article, slots[i]);
        } catch (e) {}
    }

    // Some readers address a chapter by ID and position but keep the ordered directory
    // in client state. Use only the directory already loaded for the visible chapter.
    var pending = false, shownUrl = location.href;
    function chapterNavigation() {
        if (!location.search) return;
        // Older WebViews lack URL.searchParams. Replace just the two numeric fields, keeping
        // the spelling, escaping and order of every other field (including repeated keys).
        var fields = location.search.slice(1).split('&');
        function field(suffix) {
            var match = null;
            for (var i = 0; i < fields.length; i++) {
                var part = fields[i], eq = part.indexOf('=');
                if (eq < 0 || !suffix.test(decodeURIComponent(part.slice(0, eq)))) continue;
                if (match) return null;
                match = {at: i, prefix: part.slice(0, eq + 1), value: decodeURIComponent(part.slice(eq + 1))};
            }
            return match;
        }
        var idField = field(/chapter_?id$/i), indexField = field(/chapter_?index$/i);
        if (!idField || !indexField) return;
        var id = idField.value, index = indexField.value;
        if (!/^\d{1,18}$/.test(id) || !/^\d{1,7}$/.test(index)) return;
        var titles = Array.prototype.map.call((copy || root).querySelectorAll('h1,h2,h3'), function (h) {
            return h.textContent.replace(/\s+/g, '');
        });
        if (requested && !titles.some(function (t) { return t.length > 0; }) &&
                document.body && document.body.innerText.length < 300) pending = true;
        function name(row) {
            var title = row && (row.chapterName || row.title || row.name);
            return typeof title === 'string' ? title.replace(/\s+/g, '') : '';
        }
        function controls(label) {
            return Array.prototype.filter.call(document.querySelectorAll('a,button,[role=button],p,span'), function (el) {
                return !el.children.length && !el.hasAttribute('disabled') && !el.getAttribute('href') &&
                    el.getAttribute('aria-disabled') !== 'true' && label.test(el.textContent.trim());
            });
        }
        function turnToRequested(step, title) {
            var key = Symbol.for('novelreader.requestedChapter'), turn = document[key];
            if (!turn || turn.id !== id) turn = document[key] = {id: id, tried: 0, menus: 0, time: 0};
            if (Date.now() - turn.time < 1400) return;
            var entries = document.querySelectorAll('li,[role=option],button[data-index]'), button;
            for (var i = 0; i < entries.length; i++) {
                if (entries[i].offsetWidth > 0 && entries[i].textContent.replace(/\s+/g, '') === title) {
                    button = entries[i];
                    break;
                }
            }
            if (!button && step) {
                var buttons = controls(step > 0 ? /^(下一章|下章|next chapter)$/i : /^(上一章|上章|previous chapter)$/i);
                button = buttons[turn.tried++];
            }
            if (!button) button = controls(/^(目录|章节目录|目錄|contents|chapters)$/i)[turn.menus++];
            if (button) {
                turn.time = Date.now();
                button.click();
            }
        }
        function chapterUrl(row, position) {
            var other = row && String(row.chapterId || row.id);
            if (!other || !/^\d{1,18}$/.test(other)) return null;
            var url = new URL(location.href), query = fields.slice();
            query[idField.at] = idField.prefix + other;
            query[indexField.at] = indexField.prefix + position;
            url.search = query.join('&');
            return url.href;
        }
        function append(list) {
            if (!Array.isArray(list)) return false;
            for (var base = 0; base <= 1; base++) {
                var at = Number(index) - base, here = list[at];
                if (!here || String(here.chapterId || here.id) !== id) continue;
                var title = name(here);
                if (!title) continue;
                if (titles.indexOf(title) < 0) {
                    // Require a unique heading from the same directory before interpreting a
                    // restored position. Visible tabs only report what the user is looking at.
                    var shown = -1;
                    for (var k = 0; k < list.length && k < 20000; k++) {
                        if (!name(list[k]) || titles.indexOf(name(list[k])) < 0) continue;
                        if (shown >= 0) return false;
                        shown = k;
                    }
                    if (requested) {
                        pending = true;
                        if (shown >= 0) turnToRequested(Math.abs(at - shown) === 1 ? at - shown : 0, title);
                        return true;
                    }
                    if (shown < 0 || !chapterUrl(list[shown], shown + base)) return false;
                    at = shown;
                    shownUrl = chapterUrl(list[at], at + base);
                }
                pending = false;
                [-1, 1].forEach(function (step) {
                    var url = chapterUrl(list[at + step], at + step + base);
                    if (!url || url === shownUrl) return;
                    var head = clone().querySelector('head'), rel = step > 0 ? 'next' : 'prev';
                    if (head && !head.querySelector('link[rel=' + rel + '][href]')) {
                        var link = inert.createElement('link');
                        link.rel = rel;
                        link.setAttribute('href', url);
                        head.appendChild(link);
                    }
                });
                return true;
            }
            return false;
        }
        function directory(state) {
            if (!state) return false;
            var modules = [state, state.chapter, state.chapters, state.reader, state.book];
            return modules.some(function (m) {
                return m && (append(m) || append(m.chapters) || append(m.chapterList) || append(m.catalog));
            });
        }
        // Hydrated pages and Vue's reactive store are both common sources of chapter lists.
        var json = document.querySelectorAll('script[type="application/json"]');
        for (var n = 0; n < json.length && n < 8; n++) {
            try {
                var raw = json[n].textContent;
                if (raw.length <= 1000000 && /"chapter(?:s|List)"\s*:/.test(raw) && directory(JSON.parse(raw))) return;
            } catch (e) {}
        }
        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT), node = document.body;
        var stores = new Set();
        for (var count = 0; node && count < 160; count++, node = walker.nextNode()) {
            var vm = node.__vue__, store = vm && vm.$store;
            if (store && !stores.has(store)) {
                stores.add(store);
                if (directory(store.state)) return;
            }
        }
    }
    try { chapterNavigation(); } catch (e) {}
    return pending ? '' : (requested ? '' : shownUrl + '\n') + (copy || root).outerHTML;
})
