(function (strict) {
  var originalOpen = window.open, previous = new WeakMap();
  function noPopup() { return null; }
  if (strict) { try { window.open = noPopup; } catch (e) {} }

  var host = location.hostname;
  function reg(h) { var p = h.split('.'); return p.slice(-2).join('.'); }
  function ext(u) {
    try { var h = new URL(u, location.href).hostname; return !!h && reg(h) !== reg(host); } catch (e) { return false; }
  }
  function hide(el) {
    previous.set(el, [el.style.display, el.style.getPropertyPriority('display')]);
    el.style.setProperty('display', 'none', 'important');
    el.setAttribute('data-ns-hidden', '1');
  }

  function sweep(root, deep) {
    if (!root || !document.documentElement.contains(root)) return;
    var vw = window.innerWidth || 1, vh = window.innerHeight || 1;
    var all = deep ? root.getElementsByTagName('*') : [];
    for (var i = -1; i < all.length && i < 8000; i++) {
      var el = i < 0 ? root : all[i];
      if (previous.has(el)) continue;
      var tag = el.tagName;
      if (tag === 'IFRAME') {
        if (strict && el.src && ext(el.src)) hide(el);
        continue;
      }
      if (tag !== 'DIV' && tag !== 'A' && tag !== 'SECTION' && tag !== 'ASIDE' && tag !== 'P' && tag !== 'IMG' &&
          tag !== 'SPAN' && tag !== 'UL' && tag !== 'FOOTER' && tag !== 'INS') continue;
      var cs = getComputedStyle(el), pos = cs.position, z = parseInt(cs.zIndex, 10) || 0;
      if (pos !== 'fixed' && pos !== 'sticky' && !(pos === 'absolute' && z >= 1000)) continue;
      var r = el.getBoundingClientRect();
      if (r.width < 8 || r.height < 8) continue;
      if (el.matches('[role="dialog"],[role="navigation"],[aria-modal="true"]') ||
          el.querySelector('video,input,textarea,select,button,[contenteditable="true"]')) continue;
      var cover = (r.width * r.height) / (vw * vh);
      var txt = (el.innerText || '').replace(/\s+/g, '');
      // 1) transparent / empty layer over the whole page: click hijacker
      if (cover > 0.6 && txt.length < 4 && z >= 10 && cs.pointerEvents !== 'none' &&
          (parseFloat(cs.opacity) < 0.2 || (!el.querySelector('img,canvas,svg,iframe') &&
           tag !== 'IMG' && cs.backgroundImage === 'none'))) { hide(el); continue; }
      var extMedia = false, extLink = (tag === 'A' && ext(el.href));
      var kids = el.querySelectorAll('a[href],iframe[src],img[src]');
      for (var j = 0; j < kids.length && j < 24; j++) {
        var k = kids[j], u = k.href || k.src;
        if (!u || !ext(u)) continue;
        if (k.tagName === 'A') { extLink = true; if (k.querySelector('img')) extMedia = true; }
        else extMedia = true;
      }
      // 2) floating box that shows third-party media, or (strict) links off-site
      if (cover < 0.7 && (extMedia || (strict && extLink))) { hide(el); continue; }
      // 3) strict: floating picture-only box (banner / "download app" bubble)
      if (strict && z >= 100 && txt.length < 12 && cover < 0.5 && el.querySelector('img,iframe,canvas')) hide(el);
    }
  }
  // Avoid rescanning a whole chapter for every DOM update. Check inserted trees and their
  // containers, including late overlays beyond the initial scan's 8000-element limit.
  var timer, pending = new Set();
  var observer = new MutationObserver(function (changes) {
    changes.forEach(function (change) {
      if (change.type === 'attributes') {
        if (!previous.has(change.target)) pending.add(change.target);
      } else {
        for (var i = 0; i < change.addedNodes.length; i++) {
          var node = change.addedNodes[i];
          if (node.nodeType === 1) pending.add(node);
        }
      }
    });
    if (!timer && pending.size) timer = setTimeout(function () {
      timer = null;
      var parents = new Set();
      pending.forEach(function (el) {
        if (!pending.has(el.parentElement)) sweep(el, true);
        if (el.parentElement) parents.add(el.parentElement);
      });
      parents.forEach(function (el) { sweep(el, false); });
      pending.clear();
    }, 250);
  });
  sweep(document.body, true);
  observer.observe(document.documentElement, {childList:true, subtree:true, attributes:true,
    attributeFilter:['class','style','src','href']});
  window.__nsStop = function () {
    observer.disconnect();
    clearTimeout(timer);
    if (window.open === noPopup) window.open = originalOpen;
    var hidden = document.querySelectorAll('[data-ns-hidden]');
    for (var i = 0; i < hidden.length; i++) {
      var el = hidden[i], old = previous.get(el);
      if (!old) continue;
      el.style.setProperty('display', old[0], old[1]);
      el.removeAttribute('data-ns-hidden');
    }
    delete window.__nsStop;
  };
})(__STRICT__);
