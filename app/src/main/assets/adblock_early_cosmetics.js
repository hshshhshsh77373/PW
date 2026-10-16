(function () {
  'use strict';

  var styleId = '__pw_adblock_early_style';
  var css = [
    'ins.adsbygoogle',
    '.adsbygoogle',
    '[data-ad-client]',
    '[data-ad-slot]',
    '[data-adunit]',
    '[id^="google_ads_iframe"]',
    '[id^="google_ads_"]',
    '[id^="div-gpt-ad"]',
    'iframe[src*="doubleclick.net"]',
    'iframe[src*="googlesyndication.com"]',
    'iframe[src*="googleadservices.com"]',
    'iframe[src*="amazon-adsystem.com"]',
    'iframe[src*="taboola.com"]',
    'iframe[src*="outbrain.com"]'
  ].join(',') + '{display:none!important;visibility:hidden!important}';

  function ensureStyle() {
    if (!document.documentElement || document.getElementById(styleId)) return;
    var style = document.createElement('style');
    style.id = styleId;
    style.textContent = css;
    (document.head || document.documentElement).appendChild(style);
  }

  ensureStyle();
  document.addEventListener('DOMContentLoaded', ensureStyle, { once: true });

  // Some single-page apps replace the document head after startup.
  if (document.documentElement && window.MutationObserver) {
    new MutationObserver(function () {
      ensureStyle();
    }).observe(document.documentElement, { childList: true, subtree: true });
  }
})();
