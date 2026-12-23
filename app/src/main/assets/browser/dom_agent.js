(() => {
  if (window !== top || window.__tarx) return;
  const blocked = /(^|\.)(accounts\.google\.com|myaccount\.google\.com|oauth2\.googleapis\.com|challenges\.cloudflare\.com|hcaptcha\.com|recaptcha\.net|auth0\.com|appleid\.apple\.com|login\.microsoftonline\.com)$/;
  if (blocked.test(location.hostname) || (location.hostname === 'github.com' && /^\/(login|session)/.test(location.pathname))) return;
  const sel = (__SELECTORS__)[location.hostname] || {};
  const ACT = 'button,a[href],input:not([type=hidden]),textarea,select,[contenteditable=true],[role=button],[role=link],[role=textbox],[role=combobox],[role=option],[role=checkbox],[role=radio],[role=switch],[role=tab],[role=menuitem],[onclick],h1,h2,h3,pre';
  let els = [];

  function walk(root, out) {
    for (const e of root.querySelectorAll('*')) {
      if (e.matches(ACT)) out.push(e);
      if (e.shadowRoot) walk(e.shadowRoot, out);
      if (e.tagName === 'IFRAME') { try { if (e.contentDocument) walk(e.contentDocument, out); } catch (_) {} }
    }
    return out;
  }
  const visible = e => {
    const r = e.getBoundingClientRect(), s = getComputedStyle(e);
    return r.width > 0 && r.height > 0 && s.visibility !== 'hidden' && s.opacity !== '0';
  };
  const inView = e => { const r = e.getBoundingClientRect(); return r.bottom > 0 && r.top < innerHeight; };
  const clean = t => (t || '').replace(/\s+/g, ' ').replace(/,/g, ';').trim().slice(0, 60);
  const label = e => clean(e.getAttribute('aria-label') || e.placeholder || e.innerText || e.title || e.name);
  const find = q => sel.composer && q === 'composer' ? document.querySelector(sel.composer) : null;

  function pick(t) {
    if (typeof t === 'number' || /^\d+$/.test(t)) return els[t - 1];
    if (find(t)) return find(t);
    const q = String(t).toLowerCase();
    const all = walk(document, []).filter(visible);
    let hit = all.filter(e => label(e).toLowerCase() === q);
    if (!hit.length) hit = all.filter(e => label(e).toLowerCase().includes(q));
    const near = hit.filter(inView);
    if (near.length) hit = near;
    if (hit.length > 1) throw new Error('ambiguous: ' + hit.length + ' matches for ' + t);
    return hit[0];
  }

  const busy = () => !!(sel.stop && document.querySelector(sel.stop));
  const lastReply = () => {
    const r = sel.reply ? document.querySelectorAll(sel.reply) : [];
    return r.length ? r[r.length - 1].innerText : '';
  };

  function snapshot() {
    els = walk(document, []).filter(visible).slice(0, 250);
    const rows = els.map((e, i) => {
      const kind = e.tagName.toLowerCase();
      const value = e.type === 'password' ? '' : clean(e.value);
      const state = [e.disabled ? 'd' : 'e', document.activeElement === e ? 'f' : '', e.checked ? 'c' : '', inView(e) ? 'v' : ''].filter(Boolean).join('|');
      return `  ${i + 1},${kind},${e.getAttribute('role') || ''},${label(e)},${value},${state}`;
    });
    return `url: ${location.origin + location.pathname}  title: ${clean(document.title)}  gen: ${busy() ? 1 : 0}\nel[${rows.length}]{id,k,r,lbl,val,st}:\n${rows.join('\n')}`;
  }

  function setText(e, text, append, submit) {
    e.focus();
    if (e.isContentEditable) {
      const s = getSelection();
      s.selectAllChildren(e);
      if (append) s.collapseToEnd();
      document.execCommand('insertText', false, text);
    } else {
      const proto = e.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      Object.getOwnPropertyDescriptor(proto, 'value').set.call(e, append ? e.value + text : text);
      e.dispatchEvent(new Event('input', { bubbles: true }));
      e.dispatchEvent(new Event('change', { bubbles: true }));
    }
    if (submit) setTimeout(() => {
      const b = sel.send && document.querySelector(sel.send);
      if (b) b.click();
      else if (e.form) e.form.requestSubmit();
      else e.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, bubbles: true }));
    }, 150);
  }

  // ---- chat relay: exact text in, only the new reply out ----
  const squash = t => (t || '').replace(/\s+/g, '');
  const composer = () => sel.composer && document.querySelector(sel.composer);
  const textOf = e => e.isContentEditable ? e.innerText : e.value;
  const replies = () => sel.reply ? [...document.querySelectorAll(sel.reply)].filter(e => !e.hasAttribute('data-tarx-old')) : [];
  const moreButton = () => [...document.querySelectorAll('button')].find(b => visible(b) && !b.disabled && /^continue( generating)?$/i.test(b.innerText.trim()));
  const sendButton = () => sel.send && document.querySelector(sel.send);

  function answer() {
    return replies().map(r => {
      const code = [...r.querySelectorAll('pre')].map(p => (p.querySelector('code') || p).innerText);
      return code.length ? code.join('\n') : r.innerText;
    }).join('\n');
  }
  function probe() {
    const c = composer(), b = sendButton(), text = replies().map(r => r.innerText).join('\n');
    let h = 0;
    for (let i = 0; i < text.length; i++) h = (h * 31 + text.charCodeAt(i)) | 0;
    return JSON.stringify({ ready: !!c, left: c ? squash(textOf(c)).length : 0, send: !!b && !b.disabled,
      busy: busy(), n: replies().length, sig: text.length + ':' + h, more: !!moreButton(),
      old: sel.reply ? document.querySelectorAll(sel.reply).length : 0 });
  }
  /** Puts text in the composer and checks that every non-space character arrived. */
  function compose(text) {
    const c = composer();
    if (!c) return 'error: no message box';
    const same = () => squash(textOf(c)) === squash(text);
    c.focus();
    if (!c.isContentEditable) setText(c, text, false, false);
    else {
      getSelection().selectAllChildren(c);
      document.execCommand('insertText', false, text);
      if (!same()) {   // some editors take a paste better than typed text
        getSelection().selectAllChildren(c);
        const d = new DataTransfer();
        d.setData('text/plain', text);
        c.dispatchEvent(new ClipboardEvent('paste', { clipboardData: d, bubbles: true, cancelable: true }));
      }
    }
    return same() ? 'ok' : 'error: the message box changed the text';
  }
  function submit() {
    const b = sendButton();
    if (!b || b.disabled) return 'wait';
    if (sel.reply) document.querySelectorAll(sel.reply).forEach(e => e.setAttribute('data-tarx-old', ''));
    b.click();
    return 'ok';
  }

  function run(cmd, a) {
    try {
      if (cmd === 'snapshot') return snapshot();
      if (cmd === 'lastReply') return lastReply();
      if (cmd === 'probe') return probe();
      if (cmd === 'compose') return compose(a.text);
      if (cmd === 'submit') return submit();
      if (cmd === 'answer') return answer();
      if (cmd === 'continue') { const b = moreButton(); if (b) b.click(); return 'ok'; }
      if (cmd === 'code') return [...document.querySelectorAll('pre')].map(p => p.innerText)[a.index || 0] || '';
      if (cmd === 'page') return document.body.innerText.slice(0, 4000);
      if (cmd === 'edge') { scrollTo(0, a.up ? 0 : document.documentElement.scrollHeight); return 'ok'; }
      if (cmd === 'stop' || cmd === 'send') {
        const b = sel[cmd] && document.querySelector(sel[cmd]);
        if (!b) return 'error: no ' + cmd + ' button';
        b.click(); return 'ok';
      }
      if (cmd === 'scroll') { scrollBy(0, (a.up ? -0.8 : 0.8) * innerHeight); return 'ok'; }
      if (cmd === 'find') return window.find(a.text) ? 'ok' : 'not found';
      const e = pick(a.target);
      if (!e) return 'error: not found';
      e.scrollIntoView({ block: 'center', behavior: 'instant' });
      if (cmd === 'click' && /\b(pay|buy|purchase|place order|checkout|delete|remove|log ?out|sign ?out|uninstall|send money)\b/i.test(label(e))) return 'error: tap that one yourself';
      if (cmd === 'show') return 'ok';
      if (cmd === 'click') { e.focus(); e.click(); return 'ok'; }
      if (cmd === 'type') { setText(e, a.text, a.append, a.submit); return 'ok'; }
      if (cmd === 'where') { const r = e.getBoundingClientRect(); return JSON.stringify({ x: r.x + r.width / 2, y: r.y + r.height / 2, w: innerWidth }); }
      return 'error: unknown command';
    } catch (err) { return 'error: ' + err.message; }
  }
  window.__tarx = { run };

  let timer = 0, was = false, url = location.href;
  new MutationObserver(() => {
    if (timer) return;
    timer = setTimeout(() => {
      timer = 0;
      const now = busy();
      if (now === was && url === location.href) return;
      was = now; url = location.href;
      if (window.tarxBus) tarxBus.postMessage(JSON.stringify({ type: 'state', gen: now ? 1 : 0, url }));
    }, 150);
  }).observe(document, { childList: true, subtree: true, attributes: true });
})();
