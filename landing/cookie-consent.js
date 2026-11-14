(function () {
  const KEY = 'nadoo_cookie_consent_v1';
  const POLICY = '/legal/cookie.html';

  function readChoice() {
    try {
      const raw = localStorage.getItem(KEY);
      if (!raw) return null;
      const parsed = JSON.parse(raw);
      if (!parsed || parsed.v !== 1) return null;
      return {
        necessary: true,
        analytics: Boolean(parsed.analytics),
        marketing: Boolean(parsed.marketing),
      };
    } catch {
      return null;
    }
  }

  function saveChoice(choice) {
    const next = {
      v: 1,
      necessary: true,
      analytics: Boolean(choice.analytics),
      marketing: Boolean(choice.marketing),
      ts: Date.now(),
    };
    localStorage.setItem(KEY, JSON.stringify(next));
    window.nadooCookieConsent = next;
    window.dispatchEvent(new CustomEvent('nadoo-cookie-consent', { detail: next }));
    return next;
  }

  window.nadooCookieConsent = readChoice();
  window.nadooOpenCookieSettings = openBanner;

  function el(tag, className, html) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (html != null) node.innerHTML = html;
    return node;
  }

  function currentOrDefault() {
    return (
      readChoice() || {
        necessary: true,
        analytics: false,
        marketing: false,
      }
    );
  }

  function hideBanner() {
    document.getElementById('nadoo-cookie-banner')?.remove();
    document.body.classList.remove('cookie-banner-open');
  }

  function applyAndClose(choice) {
    saveChoice(choice);
    hideBanner();
  }

  function openBanner(opts) {
    hideBanner();
    const existing = currentOrDefault();
    const showPrefs = Boolean(opts && opts.settings);

    const root = el('div', 'cookie-banner');
    root.id = 'nadoo-cookie-banner';
    root.setAttribute('role', 'dialog');
    root.setAttribute('aria-modal', 'false');
    root.setAttribute('aria-labelledby', 'nadoo-cookie-title');

    root.innerHTML =
      '<div class="cookie-banner__inner">' +
      '<div class="cookie-banner__text">' +
      '<p id="nadoo-cookie-title" class="cookie-banner__title">Мы используем cookie</p>' +
      '<p>Обязательные cookie нужны, чтобы сайт работал. Аналитические и маркетинговые включаются только с вашего согласия. Подробнее — <a href="' +
      POLICY +
      '">Политика Cookie</a>.</p>' +
      '</div>' +
      '<div class="cookie-banner__actions">' +
      '<button type="button" class="btn btn--ghost btn--sm" data-cookie="necessary">Только необходимые</button>' +
      '<button type="button" class="btn btn--ghost btn--sm" data-cookie="settings">Настроить</button>' +
      '<button type="button" class="btn btn--primary btn--sm" data-cookie="all">Принять все</button>' +
      '</div>' +
      '<form class="cookie-banner__prefs"' +
      (showPrefs ? '' : ' hidden') +
      '>' +
      '<label class="cookie-banner__opt"><input type="checkbox" checked disabled> Обязательные <span>всегда включены</span></label>' +
      '<label class="cookie-banner__opt"><input type="checkbox" name="analytics"> Аналитические</label>' +
      '<label class="cookie-banner__opt"><input type="checkbox" name="marketing"> Маркетинговые</label>' +
      '<button type="submit" class="btn btn--primary btn--sm">Сохранить настройки</button>' +
      '</form>' +
      '</div>';

    document.body.appendChild(root);
    document.body.classList.add('cookie-banner-open');

    const prefs = root.querySelector('.cookie-banner__prefs');
    const analytics = root.querySelector('input[name="analytics"]');
    const marketing = root.querySelector('input[name="marketing"]');
    analytics.checked = existing.analytics;
    marketing.checked = existing.marketing;

    root.addEventListener('click', (e) => {
      const btn = e.target.closest('[data-cookie]');
      if (!btn) return;
      const action = btn.getAttribute('data-cookie');
      if (action === 'all') {
        applyAndClose({ analytics: true, marketing: true });
      } else if (action === 'necessary') {
        applyAndClose({ analytics: false, marketing: false });
      } else if (action === 'settings') {
        prefs.hidden = !prefs.hidden;
      }
    });

    prefs.addEventListener('submit', (e) => {
      e.preventDefault();
      applyAndClose({
        analytics: analytics.checked,
        marketing: marketing.checked,
      });
    });
  }

  function addFooterLink() {
    const footer = document.querySelector('.footer .footer__inner') || document.querySelector('.footer');
    if (!footer || footer.querySelector('[data-cookie-settings]')) return;
    const btn = el('button', 'cookie-settings-link');
    btn.type = 'button';
    btn.setAttribute('data-cookie-settings', '');
    btn.textContent = 'Настройки Cookie';
    btn.addEventListener('click', () => openBanner({ settings: true }));
    const copy = footer.querySelector('.footer__copy');
    if (copy) footer.insertBefore(btn, copy);
    else footer.appendChild(btn);
  }

  function boot() {
    addFooterLink();
    if (!readChoice()) openBanner();
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', boot);
  } else {
    boot();
  }
})();
