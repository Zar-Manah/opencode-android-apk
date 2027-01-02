(function () {
  if (window._ocRuneBridgeInstalled) return;
  window._ocRuneBridgeInstalled = true;

  var hideSuppressUntilMs = 0;
  var missingBoxStreak = 0;
  var lastMicTapMs = 0;
  var micShownAtMs = 0;
  var micOwnPress = false;
  var activeExternalPress = false;
  var lastBarVisible = null;
  var lastReportedSession = '';
  var trackUntilMs = 0;
  var trackRafId = 0;
  window._ocImeOpen = (typeof window._ocImeOpen === 'boolean') ? window._ocImeOpen : null;
  window._ocRuneSlotOccupied = (typeof window._ocRuneSlotOccupied === 'boolean') ? window._ocRuneSlotOccupied : null;

  function trackFormPosition(ms) {
    var end = Date.now() + (ms || 450);
    if (end > trackUntilMs) trackUntilMs = end;
    if (trackRafId) return;
    function step() {
      trackRafId = 0;
      var bar = document.getElementById('oc-rune-voice-bar');
      if (bar) syncVoiceBarPosition(bar);
      if (Date.now() < trackUntilMs) {
        trackRafId = requestAnimationFrame(step);
      }
    }
    trackRafId = requestAnimationFrame(step);
  }

  window._ocOnSlotState = function (occupied) {
    window._ocRuneSlotOccupied = !!occupied;
    updateVoiceBarVisibility();
    trackFormPosition(450);
  };

  function isPromptTextarea(el) {
    return !!(el && el.tagName === 'TEXTAREA' && !hasOpenModal());
  }

  window._ocOnImeVisibility = function (open) {
    var next = !!open;
    var wasOpen = window._ocImeOpen === true;
    window._ocImeOpen = next;
    if (wasOpen && !next && !hasOpenModal()) {
      var ae = document.activeElement;
      if (isPromptTextarea(ae)) {
        try { ae.blur(); } catch (e) {}
      }
    }
    updateVoiceBarVisibility();
    trackFormPosition(450);
  };

  // Ensure initial notice & sign-in modals never block Android WebView
  try {
    localStorage.setItem('opencode-rune.notice-seen', '1');
    var srv = 'http://127.0.0.1:4096';
    var d = JSON.parse(localStorage.getItem('opencode-rune.signin-declined') || '[]');
    if (!Array.isArray(d)) d = [];
    if (d.indexOf(srv) === -1) d.push(srv);
    localStorage.setItem('opencode-rune.signin-declined', JSON.stringify(d));
  } catch (e) {}

  function reportCurrentSession() {
    try {
      var sid = new URLSearchParams(location.search).get('session') || '';
      if (!sid) {
        var m = location.pathname.match(/\/session\/([^\/?#]+)/);
        if (m && m[1]) sid = decodeURIComponent(m[1]);
      }
      if (sid && sid !== lastReportedSession) {
        lastReportedSession = sid;
        if (window.AndroidBridge && window.AndroidBridge.saveLastSession) {
          window.AndroidBridge.saveLastSession(sid);
        }
      }
    } catch (e) {}
  }

  function notifyReady() {
    if (window._ocNotifiedReady) return;
    if (document.querySelector('canvas')) {
      window._ocNotifiedReady = true;
      if (window.AndroidBridge && window.AndroidBridge.notifyUiReady) {
        window.AndroidBridge.notifyUiReady();
      }
    }
  }
  document.addEventListener('runepresent', notifyReady, { once: true });
  setTimeout(notifyReady, 600);

  function isEsUi() {
    var lang = (document.documentElement.lang || navigator.language || '').toLowerCase();
    return lang.indexOf('es') === 0;
  }

  function isOwnOverlayEl(el) {
    if (!el) return false;
    if (el.hasAttribute && el.hasAttribute('data-oc-voice-ui')) return true;
    return !!(el.closest && el.closest('#oc-rune-voice-bar'));
  }

  function findRuneButtonByText(candidates) {
    var btns = document.querySelectorAll('button, [role="button"]');
    for (var i = 0; i < btns.length; i++) {
      var btn = btns[i];
      if (isOwnOverlayEl(btn)) continue;
      var r = btn.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0) continue;
      var t = (btn.innerText || btn.getAttribute('aria-label') || '').trim().toLowerCase();
      for (var k = 0; k < candidates.length; k++) {
        if (t === candidates[k]) return btn;
      }
    }
    return null;
  }

  window._ocFindPromptBox = function () {
    return document.querySelector(
      'textarea[aria-label="Prompt"], textarea[aria-label="Text input"], textarea[aria-label*="mensaje" i], textarea'
    );
  };

  function tapNativeElement(el) {
    if (!el) return false;
    var r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) return false;
    var cx = r.left + r.width / 2;
    var cy = r.top + r.height / 2;
    if (window.AndroidBridge && window.AndroidBridge.tapCanvasCss) {
      window.AndroidBridge.tapCanvasCss(cx, cy);
      return true;
    }
    el.click();
    return true;
  }

  window._ocToggleSidebar = function () {
    var tabsBtn = findRuneButtonByText(['tabs', 'pestañas']);
    return tapNativeElement(tabsBtn);
  };

  window._ocOpenNewSession = function () {
    window._ocToggleSidebar();
    setTimeout(function () {
      var nb = findRuneButtonByText(['new session', 'nueva sesión']);
      tapNativeElement(nb);
    }, 180);
  };

  function injectStyle() {
    if (document.getElementById('oc-rune-voice-css')) return;
    var parent = document.head || document.documentElement;
    if (!parent) return;
    var st = document.createElement('style');
    st.id = 'oc-rune-voice-css';
    st.textContent =
      '#oc-rune-voice-bar{position:fixed;right:22px;bottom:69px;z-index:9999;display:flex;align-items:center;gap:6px;pointer-events:auto;touch-action:manipulation;}' +
      '#oc-rune-mic{box-sizing:border-box;width:36px;height:36px;min-width:36px;min-height:36px;padding:0;border-radius:10px;display:inline-flex;align-items:center;justify-content:center;cursor:pointer;touch-action:manipulation;-webkit-tap-highlight-color:transparent;user-select:none;transition:opacity 120ms,transform 100ms;background:#242424;border:1px solid rgba(255,255,255,0.12);color:#ededed;}' +
      '#oc-rune-mic:active{background:rgba(60,60,60,0.95);transform:scale(0.95);}';
    parent.appendChild(st);
  }

  function makeSvg(svgInner, color) {
    var span = document.createElement('span');
    span.style.cssText = 'display:inline-flex;align-items:center;justify-content:center;pointer-events:none;color:' + color + ';';
    span.innerHTML = svgInner;
    return span;
  }

  function stopBubbleOnly(e) {
    e.stopPropagation();
  }

  function ensureVoiceBar() {
    injectStyle();
    if (!document.body) return null;
    var bar = document.getElementById('oc-rune-voice-bar');
    if (bar) return bar;

    bar = document.createElement('div');
    bar.id = 'oc-rune-voice-bar';
    bar.setAttribute('data-oc-voice-ui', '1');
    bar.addEventListener('pointerdown', stopBubbleOnly);
    bar.addEventListener('touchstart', stopBubbleOnly, { passive: true });
    bar.addEventListener('mousedown', stopBubbleOnly);

    var mic = document.createElement('button');
    mic.id = 'oc-rune-mic';
    mic.type = 'button';
    mic.setAttribute('data-oc-voice-ui', '1');
    mic.setAttribute('aria-label', isEsUi() ? 'Dictar por voz' : 'Voice input');
    mic.appendChild(makeSvg(
      '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
      '<path d="M12 1a3 3 0 0 0-3 3v8a3 3 0 0 0 6 0V4a3 3 0 0 0-3-3z"/>' +
      '<path d="M19 10v2a7 7 0 0 1-14 0v-2"/>' +
      '<line x1="12" y1="19" x2="12" y2="23"/>' +
      '<line x1="8" y1="23" x2="16" y2="23"/></svg>',
      '#ededed'
    ));
    mic.addEventListener('pointerdown', function () {
      if (!activeExternalPress && Date.now() - micShownAtMs >= 350) micOwnPress = true;
    });
    mic.addEventListener('touchstart', function () {
      if (!activeExternalPress && Date.now() - micShownAtMs >= 350) micOwnPress = true;
    }, { passive: true });
    mic.addEventListener('pointercancel', function () { micOwnPress = false; });
    mic.addEventListener('touchcancel', function () { micOwnPress = false; }, { passive: true });
    mic.onclick = function (e) {
      e.preventDefault();
      e.stopPropagation();
      var armed = micOwnPress;
      micOwnPress = false;
      var now = Date.now();
      if (!armed || now - micShownAtMs < 350) return;
      if (now - lastMicTapMs < 400) return;
      lastMicTapMs = now;
      if (window.AndroidBridge && window.AndroidBridge.suppressKeyboard) {
        window.AndroidBridge.suppressKeyboard(250);
      }
      if (window.AndroidBridge && window.AndroidBridge.startVoice) {
        window.AndroidBridge.startVoice();
      }
    };
    bar.appendChild(mic);

    document.body.appendChild(bar);
    return bar;
  }

  function hasOpenModal() {
    var conn = document.querySelector('#connect');
    if (conn && getComputedStyle(conn).display !== 'none') return true;
    var stay = document.querySelector('#stay');
    if (stay && getComputedStyle(stay).display === 'block') return true;
    var dlg = document.querySelector('[role="dialog"], [data-slot="dialog-content"]');
    if (dlg) {
      var dr = dlg.getBoundingClientRect();
      if (dr.width > 0 && dr.height > 0) return true;
    }
    return false;
  }

  function syncVoiceBarPosition(bar) {
    var form = document.querySelector('[role="form"]');
    if (!form) return;
    var r = form.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) return;
    var right = Math.max(0, window.innerWidth - r.right + 8);
    var bottom = Math.max(0, window.innerHeight - r.bottom + 48);
    var rCss = right.toFixed(1) + 'px';
    var bCss = bottom.toFixed(1) + 'px';
    if (bar.style.right !== rCss) bar.style.right = rCss;
    if (bar.style.bottom !== bCss) bar.style.bottom = bCss;
  }

  function updateVoiceBarVisibility() {
    reportCurrentSession();
    var bar = ensureVoiceBar();
    if (!bar) return;
    syncVoiceBarPosition(bar);

    var hasCanvas = !!document.querySelector('canvas');
    var modalOpen = hasOpenModal();
    var onHome = !!findRuneButtonByText(['all projects', 'todos los proyectos']);
    var isSessionUrl = /[?&]session=/.test(location.search) || /\/session\//.test(location.pathname);
    var tbEl = document.querySelector('[role="textbox"][aria-label]');
    var taEl = document.querySelector('textarea');
    var hasBoxNow = !!(tbEl || taEl);
    if (hasBoxNow) {
      missingBoxStreak = 0;
    } else {
      missingBoxStreak++;
    }

    var kbOpen = (typeof window._ocImeOpen === 'boolean') ? window._ocImeOpen : null;
    var typingNow;
    if (kbOpen === true) {
      typingNow = true;
    } else if (kbOpen === false) {
      typingNow = false;
    } else {
      var runeSendBtn = findRuneButtonByText(['send', 'enviar']);
      var taFocused = !!(taEl && document.activeElement === taEl);
      typingNow = !!(runeSendBtn || taFocused);
    }
    var slotOccupied = (typeof window._ocRuneSlotOccupied === 'boolean')
      ? window._ocRuneSlotOccupied
      : !!findRuneButtonByText(['stop', 'detener', 'send', 'enviar']);
    var shouldShowBar = hasCanvas && !modalOpen && !onHome && !typingNow && !slotOccupied
      && (isSessionUrl || hasBoxNow || missingBoxStreak < 12);

    if (lastBarVisible !== shouldShowBar) {
      lastBarVisible = shouldShowBar;
      micOwnPress = false;
      if (shouldShowBar) micShownAtMs = Date.now();
      bar.style.display = shouldShowBar ? 'flex' : 'none';
    }
  }

  function submitViaNativeButton(attempt) {
    var sendBtn = findRuneButtonByText(['send', 'enviar']);
    if (sendBtn) {
      tapNativeElement(sendBtn);
      return;
    }
    if (attempt < 3) {
      setTimeout(function () { submitViaNativeButton(attempt + 1); }, 75);
      return;
    }
    var curTa = window._ocFindPromptBox();
    if (curTa) {
      curTa.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', metaKey: true, keyCode: 13, which: 13, bubbles: true, cancelable: true }));
    }
  }

  window._ocInsertPrompt = function (text, autoSubmit) {
    if (!text) return false;
    hideSuppressUntilMs = Date.now() + 250;
    // Keep soft keyboard suppressed while inserting & keeping Rune's native composer footer (big Send button) open
    if (window.AndroidBridge && window.AndroidBridge.suppressKeyboard) {
      window.AndroidBridge.suppressKeyboard(650);
    }
    var pBox = document.querySelector('[role="textbox"][aria-label]');
    if (pBox) {
      try { pBox.click(); } catch (e) {}
    }
    var curTa = window._ocFindPromptBox();
    if (!curTa) return false;
    try { curTa.focus(); } catch (e) {}
    var prev = curTa.value || '';
    var chunk = prev && !/\s$/.test(prev) ? (' ' + text) : text;
    var ok = false;
    try { ok = document.execCommand('insertText', false, chunk); } catch (e) {}
    if (!ok) {
      var setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value');
      var next = prev + chunk;
      if (setter && setter.set) setter.set.call(curTa, next);
      else curTa.value = next;
      curTa.dispatchEvent(new InputEvent('input', { bubbles: true, inputType: 'insertText', data: chunk }));
    }
    // Keep composer focused so Rune shows its single native large rectangular Send/Stop button below
    if (autoSubmit) {
      setTimeout(function () { submitViaNativeButton(0); }, 80);
    } else {
      setTimeout(updateVoiceBarVisibility, 80);
    }
    return true;
  };

  document.addEventListener('pointerdown', function (e) {
    if (!isOwnOverlayEl(e.target)) activeExternalPress = true;
  }, true);
  document.addEventListener('touchstart', function (e) {
    if (!isOwnOverlayEl(e.target)) activeExternalPress = true;
  }, { capture: true, passive: true });
  document.addEventListener('pointerup', function () { activeExternalPress = false; }, true);
  document.addEventListener('pointercancel', function () { activeExternalPress = false; }, true);
  document.addEventListener('touchend', function () { activeExternalPress = false; }, { capture: true, passive: true });
  document.addEventListener('touchcancel', function () { activeExternalPress = false; }, { capture: true, passive: true });

  window.addEventListener('resize', function () {
    var b = document.getElementById('oc-rune-voice-bar');
    if (b) syncVoiceBarPosition(b);
    trackFormPosition(450);
  });
  document.addEventListener('focusin', function () {
    updateVoiceBarVisibility();
    trackFormPosition(450);
  }, true);
  document.addEventListener('focusout', function (e) {
    var target = e && e.target;
    if (isPromptTextarea(target)) {
      setTimeout(function () {
        if (!isPromptTextarea(document.activeElement)) {
          window._ocImeOpen = false;
        }
        updateVoiceBarVisibility();
        trackFormPosition(450);
      }, 0);
    } else {
      setTimeout(updateVoiceBarVisibility, 0);
    }
  }, true);
  setInterval(updateVoiceBarVisibility, 200);
  ensureVoiceBar();
  reportCurrentSession();
})();
