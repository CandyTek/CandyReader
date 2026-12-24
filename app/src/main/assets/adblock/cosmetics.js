(function (rules) {
  if (window.__candyProcedures) window.__candyProcedures.disconnect();
  window.__candyClearFilters = function () {
    if (window.__candyProcedures) window.__candyProcedures.disconnect();
    clearTimeout(timer);
    if (sheet) sheet.replaceSync('');
    if (style) style.remove();
    delete window.__candyFilterVersion;
    delete window.__candyClearFilters;
  };
  // Keep filter text out of outerHTML. The sniffer and offline-page capture read the document.
  if (typeof CSSStyleSheet === 'function' && 'replaceSync' in CSSStyleSheet.prototype && 'adoptedStyleSheets' in document) {
    var sheet = window.__candyFilterSheet;
    if (!sheet) {
      sheet = new CSSStyleSheet();
      document.adoptedStyleSheets = Array.from(document.adoptedStyleSheets).concat(sheet);
      window.__candyFilterSheet = sheet;
    }
    sheet.replaceSync(rules.css);
  } else {
    var old = document.getElementById('__candy_filter_css');
    if (old && old.tagName === 'STYLE') old.remove();
    var style = document.createElement('style');
    style.id = '__candy_filter_css';
    (document.head || document.documentElement).appendChild(style);
    rules.css.split('\n').forEach(function (rule) {
      if (rule) try { style.sheet.insertRule(rule, style.sheet.cssRules.length); } catch (ignored) {}
    });
  }
  if (!rules.actions.length) return;

  function matches(value, pattern) {
    var end = pattern.lastIndexOf('/');
    if (pattern[0] === '/' && end > 0)
      return new RegExp(pattern.slice(1, end), pattern.slice(end + 1)).test(value);
    return value.indexOf(pattern) !== -1;
  }
  function candidates(steps) {
    var nodes = [document];
    for (var i = 0; i < steps.length; i++) {
      var op = steps[i], arg = op.arg;
      if (op.type === 'css-selector') {
        var found = new Set(), selected = [];
        nodes.forEach(function (n) {
          // Old WebViews have Set but lack NodeList.forEach and Array.from.
          Array.prototype.forEach.call(n.querySelectorAll(arg), function (e) {
            if (!found.has(e)) { found.add(e); selected.push(e); }
          });
        });
        nodes = selected;
      } else if (op.type === 'has-text') nodes = nodes.filter(function (n) { return matches(n.textContent, arg); });
      else if (op.type === 'min-text-length') nodes = nodes.filter(function (n) { return n.textContent.length >= Number(arg); });
      else if (op.type === 'matches-path') { if (!matches(location.pathname + location.search, arg)) return []; }
      else if (op.type === 'upward') nodes = nodes.map(function (n) {
        if (!/^\d+$/.test(arg)) return n.parentElement && n.parentElement.closest(arg);
        for (var j = 0; n && j < Number(arg); j++) n = n.parentElement;
        return n;
      }).filter(Boolean);
      else return [];
    }
    return nodes;
  }
  function apply() {
    rules.actions.forEach(function (rule) {
      try {
        candidates(rule.selector).forEach(function (el) {
          var a = rule.action;
          if (!a) {
            if (el.style.getPropertyValue('display') !== 'none') el.style.setProperty('display', 'none', 'important');
          } else if (a.type === 'remove') el.remove();
          else if (a.type === 'remove-attr') el.removeAttribute(a.arg);
          else if (a.type === 'remove-class' && el.classList.contains(a.arg)) el.classList.remove(a.arg);
          else if (a.type === 'style') {
            var parsed = document.createElement('div').style;
            parsed.cssText = a.arg;
            for (var i = 0; i < parsed.length; i++)
              el.style.setProperty(parsed[i], parsed.getPropertyValue(parsed[i]), parsed.getPropertyPriority(parsed[i]));
          }
        });
      } catch (ignored) {}
    });
  }
  var timer;
  window.__candyProcedures = new MutationObserver(function () {
    if (!timer) timer = setTimeout(function () { timer = 0; apply(); }, 150);
  });
  window.__candyProcedures.observe(document.documentElement, {subtree:true, childList:true, characterData:true,
    attributes:true, attributeFilter:['class','id']});
  apply();
})
